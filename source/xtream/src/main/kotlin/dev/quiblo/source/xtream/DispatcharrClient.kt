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

package dev.quiblo.source.xtream

import dev.quiblo.source.api.Credentials
import dev.quiblo.source.api.LiveVariant
import dev.quiblo.source.api.SourceError
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * Asks a Dispatcharr server for the quality variants of one live channel (Ludeen).
 *
 * Dispatcharr serves the Xtream API on the same base URL as its own REST API, and accepts the same
 * username and password on both. Its REST API lists a channel's streams in the order it plays them
 * (`/api/channels/channels/{id}/streams/`, behind a JWT from `/api/accounts/token/`), and plays any
 * one of them by its hash from `/proxy/ts/stream/{hash}` — which needs no credential.
 *
 * **Quiet by design.** Most Xtream servers are not Dispatcharr, and for them this must cost one
 * failed login per session and nothing more: a server whose login is not Dispatcharr's is
 * remembered, per base URL and user, and never asked again until the app restarts. A server that
 * could not be reached is left alone for [RETRY_AFTER_MILLIS], so zapping through channels on a
 * dead network does not turn into a login per channel.
 *
 * **Nothing it handles is logged or kept beyond memory** — not the password it logs in with, not
 * the token it gets back, and not the `url` field every stream carries, which is the upstream
 * provider's URL with that provider's credentials in it. That field is never even read.
 */
internal class DispatcharrClient(
    private val client: HttpClient,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** Access tokens, per server and user. A token is dropped when the server refuses it. */
    private val tokens = ConcurrentHashMap<String, String>()

    /** Servers that answered the login, but not as Dispatcharr would. Asked nothing more. */
    private val notDispatcharr: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Servers that could not be reached, and until when they are left alone. */
    private val unreachableUntil = ConcurrentHashMap<String, Long>()

    /** The variants of the channel with Dispatcharr id [channelId], best first, or none. */
    suspend fun variants(base: String, credentials: Credentials, channelId: String): List<LiveVariant> {
        val key = "$base|${credentials.username}"
        val worthAsking = key !in notDispatcharr && now() >= (unreachableUntil[key] ?: 0L) &&
            channelId.isNotEmpty() && channelId.all(Char::isDigit)
        return if (worthAsking) ask(base, credentials, channelId, key) else emptyList()
    }

    private suspend fun ask(base: String, credentials: Credentials, channelId: String, key: String): List<LiveVariant> {
        val cached = tokens[key]
        val token = cached ?: login(base, credentials, key) ?: return emptyList()
        return when (val first = streams(base, token, channelId)) {
            is StreamsAnswer.Ok -> first.variants
            StreamsAnswer.Failed -> emptyList()
            StreamsAnswer.TokenRefused -> {
                tokens.remove(key)
                // Access tokens live minutes. Log in again once, and only when the token that was
                // refused was an old one: a fresh token refused is not something a second login fixes.
                if (cached == null) {
                    emptyList()
                } else {
                    val fresh = login(base, credentials, key)
                    val second = fresh?.let { streams(base, it, channelId) }
                    (second as? StreamsAnswer.Ok)?.variants.orEmpty()
                }
            }
        }
    }

    /** Logs in and keeps the token, or records why it could not and returns null. */
    private suspend fun login(base: String, credentials: Credentials, key: String): String? {
        val body = buildJsonObject {
            put("username", credentials.username)
            put("password", credentials.password)
        }.toString()
        val answer = runCatchingApi {
            val response = client.post("$base$TOKEN_PATH") {
                setBody(TextContent(body, ContentType.Application.Json))
            }
            if (!response.status.isSuccess()) {
                ApiResult.Err(SourceError.HttpStatus(response.status.value))
            } else {
                val access = (parse(response) as? JsonObject)?.get("access")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
                    ?.takeIf { it.isNotBlank() }
                if (access == null) ApiResult.Err(SourceError.NotAPlaylist) else ApiResult.Ok(access)
            }
        }
        return when (answer) {
            is ApiResult.Ok -> answer.value.also { tokens[key] = it }
            is ApiResult.Err -> {
                if (isTransient(answer.error)) {
                    unreachableUntil[key] = now() + RETRY_AFTER_MILLIS
                } else {
                    notDispatcharr += key
                }
                null
            }
        }
    }

    private suspend fun streams(base: String, token: String, channelId: String): StreamsAnswer {
        val answer = runCatchingApi {
            val response = client.get("$base/api/channels/channels/$channelId/streams/") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            when {
                response.status == HttpStatusCode.Unauthorized -> ApiResult.Ok(StreamsAnswer.TokenRefused)
                !response.status.isSuccess() -> ApiResult.Ok(StreamsAnswer.Failed)
                else -> ApiResult.Ok(
                    (parse(response) as? JsonArray)?.let { StreamsAnswer.Ok(variantsOf(base, it)) }
                        ?: StreamsAnswer.Failed,
                )
            }
        }
        return (answer as? ApiResult.Ok)?.value ?: StreamsAnswer.Failed
    }

    private suspend fun parse(response: HttpResponse) = Json.parseToJsonElement(response.bodyAsText())

    private sealed interface StreamsAnswer {
        data class Ok(val variants: List<LiveVariant>) : StreamsAnswer
        data object TokenRefused : StreamsAnswer
        data object Failed : StreamsAnswer
    }

    companion object {
        const val TOKEN_PATH = "/api/accounts/token/"

        /** How long a server that could not be reached is left alone. */
        const val RETRY_AFTER_MILLIS = 60_000L

        private val HASH = Regex("[0-9a-fA-F]{8,128}")

        /**
         * The playable streams in [array], in its order, labelled.
         *
         * An entry without an id or a well-formed hash is skipped rather than failing the list: the
         * hash goes into a URL, and only one made of hex digits is put there.
         */
        internal fun variantsOf(base: String, array: JsonArray): List<LiveVariant> {
            val usable = array.mapNotNull { element ->
                val entry = element as? JsonObject ?: return@mapNotNull null
                val id = entry.scalar("id")?.toLongOrNull() ?: return@mapNotNull null
                val hash = entry.scalar("stream_hash")?.takeIf(HASH::matches) ?: return@mapNotNull null
                Triple(id, entry.scalar("name").orEmpty(), hash)
            }
            val labels = LiveVariantLabel.distinct(usable.map { it.second })
            return usable.mapIndexed { index, (id, name, hash) ->
                val quality = LiveVariantLabel.quality(name)
                LiveVariant(
                    id = id,
                    label = labels[index],
                    url = "$base/proxy/ts/stream/$hash",
                    resolution = quality.resolution,
                    isHevc = quality.isHevc,
                )
            }
        }

        private fun JsonObject.scalar(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull

        /** Failures worth trying again later, as opposed to a server that is simply not Dispatcharr. */
        private fun isTransient(error: SourceError): Boolean = when (error) {
            SourceError.Timeout, SourceError.UnreachableHost, SourceError.NoNetwork, is SourceError.Unknown -> true
            is SourceError.HttpStatus -> error.code >= HTTP_SERVER_ERROR || error.code in RETRYABLE_CLIENT_STATUSES
            else -> false
        }

        private const val HTTP_SERVER_ERROR = 500
        private val RETRYABLE_CLIENT_STATUSES = setOf(408, 429)
    }
}
