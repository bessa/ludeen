/*
 * Quiblo — a free, open source IPTV player.
 * Copyright (C) 2026 The Quiblo Authors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package dev.quiblo.tv.remote

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import dev.quiblo.core.data.ChannelRepository
import dev.quiblo.core.data.SourceRepository
import dev.quiblo.core.data.diagnostics.PlaybackLog
import dev.quiblo.core.model.Channel
import dev.quiblo.core.model.MediaKind
import dev.quiblo.feature.player.reportText
import dev.quiblo.tv.BuildConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * A small HTTP server for looking at, and steering, this television from a laptop (Ludeen).
 *
 * **Off until switched on in Settings**, and every request needs the token shown there, in an
 * `X-Ludeen-Token` header or a `token=` parameter. It answers on the local network only as far as
 * the network allows: it is meant for a home LAN, not for a port forward.
 *
 * Reads are GET, anything that changes what is on screen is POST. Answers are JSON except
 * `/logcat` and `/failures`, which are text. Nothing it returns carries the account's username or
 * password — see [LudeenHttp.redact].
 */
@Suppress("TooManyFunctions")
class LudeenDebugServer(
    private val context: Context,
    private val settings: LudeenDeviceSettings,
    private val bridge: LudeenDebugBridge,
    private val channels: ChannelRepository,
    private val sources: SourceRepository,
    private val playbackLog: PlaybackLog,
) {
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var socket: ServerSocket? = null
    private var workers: ExecutorService? = null

    /** Starts or stops listening to match the switch in Settings. */
    @Synchronized
    fun sync(enabled: Boolean) {
        if (enabled && socket == null) start() else if (!enabled && socket != null) stop()
    }

    /** `http://address:port`, for Settings to show, or null while stopped. */
    fun address(): String? = socket?.let { "http://${localAddress() ?: "?"}:$PORT" }

    private fun start() {
        val server = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PORT), BACKLOG)
            }
        }.getOrElse { error ->
            Log.w(TAG, "debug server could not listen on $PORT", error)
            return
        }
        val pool = Executors.newFixedThreadPool(WORKERS)
        socket = server
        workers = pool
        Thread({ acceptLoop(server, pool) }, "ludeen-debug-accept").apply { isDaemon = true }.start()
        Log.i(TAG, "debug server listening on $PORT")
    }

    private fun stop() {
        runCatching { socket?.close() }
        workers?.shutdownNow()
        socket = null
        workers = null
        Log.i(TAG, "debug server stopped")
    }

    private fun acceptLoop(server: ServerSocket, pool: ExecutorService) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: SocketException) {
                return
            }
            runCatching { pool.execute { serve(client) } }.onFailure { client.close() }
        }
    }

    private fun serve(client: Socket) = client.use { connection ->
        connection.soTimeout = READ_TIMEOUT_MILLIS
        val reader = BufferedReader(InputStreamReader(connection.getInputStream(), Charsets.UTF_8))
        val requestLine = reader.readLine() ?: return@use
        val headers = generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }.take(MAX_HEADERS).toList()
        val out = connection.getOutputStream()
        val request = LudeenHttp.parse(requestLine, headers) ?: return@use respond(out, BAD_REQUEST, "not http")

        if (!LudeenHttp.tokenMatches(request.token, settings.debugToken)) {
            return@use respond(out, UNAUTHORIZED, fail(UNAUTHORIZED, "token").body)
        }
        val (status, body, type) = runCatching { route(request) }.getOrElse { error ->
            Log.w(TAG, "debug request failed: ${request.path}", error)
            fail(SERVER_ERROR, error.toString())
        }
        respond(out, status, body, type)
    }

    @Suppress("CyclomaticComplexMethod")
    private fun route(request: LudeenHttp.Request): Reply {
        val isPost = request.method == "POST"
        return when (request.path.trimEnd('/').ifEmpty { "/" }) {
            "/" -> Reply(OK, HELP, TEXT)
            "/status" -> Reply(OK, status())
            "/failures" -> Reply(OK, failures(), TEXT)
            "/logcat" -> Reply(OK, logcat(request.query), TEXT)
            "/exits" -> Reply(OK, exits(), TEXT)
            "/channels" -> Reply(OK, searchChannels(request.query))
            "/diagnostics" -> diagnostics(request.query["on"])
            "/retry" -> requirePost(isPost) { onPlayer { it.controller.retry() } }
            "/pause" -> requirePost(isPost) { onPlayer { it.controller.pause() } }
            "/play" -> requirePost(isPost) { onPlayer { it.controller.play() } }
            "/zap" -> requirePost(isPost) {
                val by = request.query["by"]?.toIntOrNull() ?: 1
                onPlayer { it.zap(by) }
            }
            "/open" -> requirePost(isPost) { open(request.query["channel"]?.toLongOrNull()) }
            else -> fail(NOT_FOUND, "no such path")
        }
    }

    private fun requirePost(isPost: Boolean, action: () -> Reply): Reply =
        if (isPost) action() else fail(METHOD_NOT_ALLOWED, "use POST")

    private fun status(): String {
        val session = bridge.session
        val state = session?.controller?.state?.value
        val player = if (session == null || state == null) {
            "null"
        } else {
            LudeenHttp.jsonObject(
                "kind" to LudeenHttp.jsonString(session.kind),
                "title" to LudeenHttp.jsonString(session.title),
                "channel" to (session.channel?.let(::channelJson) ?: "null"),
                "queueSize" to session.queueSize.toString(),
                "status" to LudeenHttp.jsonString(state.status.name),
                "error" to LudeenHttp.jsonString(state.error?.name),
                "failure" to LudeenHttp.jsonString(state.failure?.toString()),
                "retryAttempt" to state.retryAttempt.toString(),
                "rebuffers" to state.rebufferCount.toString(),
                "loadTimeMillis" to state.loadTimeMillis.toString(),
                "positionMillis" to state.positionMillis.toString(),
                "durationMillis" to state.durationMillis.toString(),
                "video" to LudeenHttp.jsonString(
                    "${state.videoWidth}x${state.videoHeight}@${state.videoFrameRate ?: "?"}",
                ),
                "audioTracks" to LudeenHttp.jsonArray(state.audioTracks.map { LudeenHttp.jsonString(it.label) }),
                "url" to LudeenHttp.jsonString(state.item?.url?.let(LudeenHttp::redact)),
            )
        }
        return LudeenHttp.jsonObject(
            "app" to LudeenHttp.jsonString(BuildConfig.VERSION_NAME),
            "variant" to LudeenHttp.jsonString(BuildConfig.LUDEEN_APK_VARIANT.ifEmpty { "standard" }),
            "device" to LudeenHttp.jsonString("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"),
            "player" to player,
        )
    }

    private fun diagnostics(on: String?): Reply {
        val session = bridge.session ?: return noPlayer()
        if (on != null) onMain { session.controller.setDiagnosticsEnabled(on == "1" || on == "true") }
        val snapshot = session.controller.diagnostics.value
        return Reply(
            OK,
            LudeenHttp.jsonObject(
                "sampling" to (snapshot != null).toString(),
                "snapshot" to LudeenHttp.jsonString(snapshot?.toString()?.let(LudeenHttp::redact)),
            ),
        )
    }

    private fun failures(): String =
        playbackLog.entries.value.joinToString(separator = "\n") { LudeenHttp.redact(it.reportText()) }
            .ifEmpty { "no playback failures recorded since the app started" }

    /**
     * How the app's last runs ended, as Android recorded them: a crash, a freeze (ANR), a kill for
     * memory. `/logcat` only sees the running process, so this is the only way to read why the
     * previous one died. ANR and native-crash records carry a trace, which is appended.
     */
    private fun exits(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "needs Android 11\n"
        val am = context.getSystemService(ActivityManager::class.java)
        val infos = am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS)
        if (infos.isEmpty()) return "no exits recorded\n"
        return infos.joinToString(separator = "\n\n") { info ->
            val trace = runCatching {
                info.traceInputStream?.bufferedReader()?.use { it.readText().take(MAX_TRACE_CHARS) }
            }.getOrNull()
            buildString {
                append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(info.timestamp))
                append("  reason=").append(info.reason)
                append(" status=").append(info.status)
                append(" importance=").append(info.importance)
                append(" pss=").append(info.pss / KIB).append("MB rss=").append(info.rss / KIB).append("MB\n")
                append("  ").append(info.description.orEmpty())
                if (!trace.isNullOrEmpty()) append("\n").append(trace)
            }
        }.let(LudeenHttp::redact) + "\n"
    }

    /** This process's own log. Android lets an app read its own lines without any permission. */
    private fun logcat(query: Map<String, String>): String {
        val lines = (query["lines"]?.toIntOrNull() ?: DEFAULT_LOG_LINES).coerceIn(1, MAX_LOG_LINES)
        val command = "logcat -d -v threadtime -t $lines --pid ${Process.myPid()}".split(' ')
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor(LOGCAT_WAIT_SECONDS, TimeUnit.SECONDS)
        val filter = query["grep"]
        val kept = if (filter.isNullOrEmpty()) {
            text
        } else {
            text.lineSequence().filter { it.contains(filter, ignoreCase = true) }.joinToString("\n")
        }
        return LudeenHttp.redact(kept)
    }

    private fun searchChannels(query: Map<String, String>): String {
        val text = query["q"].orEmpty()
        val limit = (query["limit"]?.toIntOrNull() ?: DEFAULT_SEARCH_LIMIT).coerceIn(1, MAX_SEARCH_LIMIT)
        val kind = runCatching { MediaKind.valueOf(query["kind"].orEmpty().uppercase()) }.getOrDefault(MediaKind.LIVE)
        val found = runBlocking {
            sources.allSourceIds().flatMap { sourceId ->
                channels.observeBrowse(sourceId = sourceId, kind = kind, query = text).first()
            }.take(limit)
        }
        return LudeenHttp.jsonArray(found.map(::channelJson))
    }

    private fun open(channelId: Long?): Reply {
        channelId ?: return fail(BAD_REQUEST, "channel=<id>")
        val channel = runBlocking { channels.findById(channelId) }
            ?: return fail(NOT_FOUND, "no channel $channelId")
        val queued = bridge.requestOpen(channel)
        return Reply(OK, LudeenHttp.jsonObject("opening" to channelJson(channel), "queued" to queued.toString()))
    }

    private fun onPlayer(action: (PlayerSession) -> Unit): Reply {
        val session = bridge.session ?: return noPlayer()
        onMain { action(session) }
        return Reply(OK, status())
    }

    private fun noPlayer() = fail(CONFLICT, "nothing is playing")

    /** Runs [block] on the main thread and waits for it: the player and the screens live there. */
    private fun onMain(block: () -> Unit) {
        val task = FutureTask(Callable { block() })
        main.post(task)
        task.get(MAIN_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    private fun channelJson(channel: Channel): String = LudeenHttp.jsonObject(
        "id" to channel.id.toString(),
        "name" to LudeenHttp.jsonString(channel.name),
        "group" to LudeenHttp.jsonString(channel.groupTitle),
        "kind" to LudeenHttp.jsonString(channel.kind.name),
        "host" to LudeenHttp.jsonString(runCatching { URI(channel.streamUrl).host }.getOrNull()),
        "url" to LudeenHttp.jsonString(LudeenHttp.redact(channel.streamUrl)),
    )

    private fun respond(out: OutputStream, status: Int, body: String, type: String = JSON) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status ${reason(status)}\r\n" +
            "Content-Type: $type; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun reason(status: Int): String = when (status) {
        OK -> "OK"
        BAD_REQUEST -> "Bad Request"
        UNAUTHORIZED -> "Unauthorized"
        NOT_FOUND -> "Not Found"
        METHOD_NOT_ALLOWED -> "Method Not Allowed"
        CONFLICT -> "Conflict"
        else -> "Error"
    }

    private fun fail(status: Int, message: String) =
        Reply(status, LudeenHttp.jsonObject("error" to LudeenHttp.jsonString(message)))

    private data class Reply(val status: Int, val body: String, val type: String = JSON)

    companion object {
        const val PORT = 8686

        /** The box's IPv4 address on the network it is using, for Settings to show. */
        fun localAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress
        }.getOrNull()

        private const val TAG = "LudeenDebug"
        private const val BACKLOG = 4
        private const val WORKERS = 2
        private const val MAX_HEADERS = 64
        private const val READ_TIMEOUT_MILLIS = 10_000
        private const val MAIN_WAIT_SECONDS = 5L
        private const val LOGCAT_WAIT_SECONDS = 5L
        private const val DEFAULT_LOG_LINES = 300
        private const val MAX_EXITS = 10
        private const val MAX_TRACE_CHARS = 20_000
        private const val KIB = 1024
        private const val MAX_LOG_LINES = 5_000
        private const val DEFAULT_SEARCH_LIMIT = 20
        private const val MAX_SEARCH_LIMIT = 200

        private const val OK = 200
        private const val BAD_REQUEST = 400
        private const val UNAUTHORIZED = 401
        private const val NOT_FOUND = 404
        private const val METHOD_NOT_ALLOWED = 405
        private const val CONFLICT = 409
        private const val SERVER_ERROR = 500

        private const val JSON = "application/json"
        private const val TEXT = "text/plain"

        private val HELP = """
            Ludeen debug server. Send the token from Settings as X-Ludeen-Token or ?token=.

            GET  /status                    version, device, what is playing and how
            GET  /diagnostics[?on=1|0]      the playback info snapshot; on=1 starts sampling
            GET  /failures                  the playback log (last 20 failures)
            GET  /logcat?lines=300&grep=x   this app's own log
            GET  /exits                     how the last runs ended (crash, ANR, low memory) + traces
            GET  /channels?q=name&kind=live search the catalogue; ids are for /open
            POST /open?channel=<id>         play a channel
            POST /zap?by=1|-1               next or previous channel in the list
            POST /retry  /pause  /play
        """.trimIndent() + "\n"
    }
}
