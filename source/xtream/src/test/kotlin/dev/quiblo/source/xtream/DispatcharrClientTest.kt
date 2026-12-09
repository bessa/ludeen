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

import dev.quiblo.source.api.CredentialStore
import dev.quiblo.source.api.Credentials
import dev.quiblo.source.api.LiveVariant
import dev.quiblo.source.api.PanelBlockStore
import dev.quiblo.source.api.SourceRequest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * The live variants a Dispatcharr server merged into one channel (Ludeen).
 *
 * Synthetic server throughout (AC-LEGAL-04).
 */
class DispatcharrClientTest {

    private val credentials = Credentials("someone", "s3cret")
    private val calls = mutableListOf<String>()
    private var clock = 1_000L

    /** What the fake server answers; the default is a Dispatcharr server with one channel. */
    private var server: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { request ->
        dispatcharr(request, validToken = "token-1")
    }

    private val client = DispatcharrClient(
        HttpClient(
            MockEngine { request ->
                calls += "${request.method.value} ${request.url.encodedPath}"
                server(request)
            },
        ),
        now = { clock },
    )

    private suspend fun variants(channelId: String = "42") = client.variants(BASE, credentials, channelId)

    private var issued = 0

    private suspend fun MockRequestHandleScope.dispatcharr(
        request: HttpRequestData,
        validToken: String,
    ): HttpResponseData =
        when (request.url.encodedPath) {
            DispatcharrClient.TOKEN_PATH -> {
                val body = String(request.body.toByteArray())
                if ("\"someone\"" in body && "\"s3cret\"" in body && request.method == HttpMethod.Post) {
                    issued++
                    json("""{"access":"token-$issued","refresh":"r"}""")
                } else {
                    respond("""{"detail":"No active account"}""", HttpStatusCode.Unauthorized)
                }
            }
            "/api/channels/channels/42/streams/" ->
                if (request.headers[HttpHeaders.Authorization] == "Bearer $validToken") {
                    json(STREAMS)
                } else {
                    respond("""{"detail":"Given token not valid"}""", HttpStatusCode.Unauthorized)
                }
            else -> respond("Not found", HttpStatusCode.NotFound)
        }

    private fun MockRequestHandleScope.json(body: String) =
        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))

    @Test
    fun `the streams are read in their order, labelled, and played from the proxy by hash`() = runTest {
        assertEquals(
            listOf(
                LiveVariant(11, "FHD", "$BASE/proxy/ts/stream/${"a".repeat(64)}", resolution = 2),
                LiveVariant(12, "HD", "$BASE/proxy/ts/stream/${"b".repeat(64)}"),
                LiveVariant(13, "SD", "$BASE/proxy/ts/stream/${"c".repeat(64)}", resolution = 0),
                LiveVariant(14, "4K HEVC", "$BASE/proxy/ts/stream/${"d".repeat(64)}", resolution = 3, isHevc = true),
            ),
            variants(),
        )
        assertEquals(listOf("POST ${DispatcharrClient.TOKEN_PATH}", "GET /api/channels/channels/42/streams/"), calls)
    }

    @Test
    fun `nothing the provider put in a stream reaches what is returned`() = runTest {
        variants().forEach { variant ->
            assertFalse("provider.example.invalid" in variant.url, variant.url)
            assertFalse("someone" in variant.url || "s3cret" in variant.url, variant.url)
            assertFalse("provider.example.invalid" in variant.toString())
        }
    }

    @Test
    fun `the token is kept, and a second channel costs one request`() = runTest {
        variants()
        calls.clear()

        variants()

        assertEquals(listOf("GET /api/channels/channels/42/streams/"), calls)
    }

    @Test
    fun `an expired token is replaced by logging in again, once`() = runTest {
        variants()
        server = { request -> dispatcharr(request, validToken = "token-2") }
        calls.clear()

        assertEquals(4, variants().size)
        assertEquals(
            listOf(
                "GET /api/channels/channels/42/streams/",
                "POST ${DispatcharrClient.TOKEN_PATH}",
                "GET /api/channels/channels/42/streams/",
            ),
            calls,
        )
    }

    @Test
    fun `a token refused twice gives up rather than looping`() = runTest {
        variants()
        server = { request -> dispatcharr(request, validToken = "never") }
        calls.clear()

        assertTrue(variants().isEmpty())
        assertEquals(3, calls.size)
    }

    @Test
    fun `a server that is not Dispatcharr is asked once and then left alone`() = runTest {
        server = { respond("Not found", HttpStatusCode.NotFound) }

        assertTrue(variants().isEmpty())
        assertTrue(variants("43").isEmpty())

        assertEquals(listOf("POST ${DispatcharrClient.TOKEN_PATH}"), calls)
    }

    @Test
    fun `a page served as 200 is not Dispatcharr either`() = runTest {
        server = { respond("<html><body>Panel</body></html>", HttpStatusCode.OK) }

        assertTrue(variants().isEmpty())
        assertTrue(variants().isEmpty())

        assertEquals(1, calls.size)
    }

    @Test
    fun `credentials it refuses turn the feature off for the session`() = runTest {
        server = { request ->
            if (request.url.encodedPath == DispatcharrClient.TOKEN_PATH) {
                respond("""{"detail":"No active account"}""", HttpStatusCode.Unauthorized)
            } else {
                json(STREAMS)
            }
        }

        assertTrue(variants().isEmpty())
        assertTrue(variants().isEmpty())

        assertEquals(1, calls.size)
    }

    @Test
    fun `a server that cannot be reached is tried again only after a while`() = runTest {
        server = { throw IOException("refused") }

        assertTrue(variants().isEmpty())
        assertTrue(variants().isEmpty())
        assertEquals(1, calls.size)

        clock += DispatcharrClient.RETRY_AFTER_MILLIS
        server = { request -> dispatcharr(request, validToken = "token-1") }

        assertEquals(4, variants().size)
    }

    @Test
    fun `a channel it does not know is no choice, and the server stays in use`() = runTest {
        assertTrue(variants("999").isEmpty())
        assertEquals(4, variants().size)
    }

    @Test
    fun `an id that is not a number is never put in a url`() = runTest {
        assertTrue(variants("../accounts").isEmpty())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `entries without an id or a sound hash are skipped, and unknown keys ignored`() {
        val array = kotlinx.serialization.json.Json.parseToJsonElement(
            """
            [
              {"id": 1, "name": "X HD", "stream_hash": "${"e".repeat(64)}", "extra": {"a": [1]}},
              {"id": "2", "name": "X SD", "stream_hash": "${"f".repeat(64)}"},
              {"name": "no id", "stream_hash": "${"0".repeat(64)}"},
              {"id": 4, "name": "bad hash", "stream_hash": "../../etc"},
              {"id": 5, "name": "no hash"},
              "not an object"
            ]
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonArray

        assertEquals(
            listOf(1L to "HD", 2L to "SD"),
            DispatcharrClient.variantsOf(BASE, array).map { it.id to it.label },
        )
    }

    @Test
    fun `an xtream source asks only when it has credentials, and never throws`() = runTest {
        val store = object : CredentialStore {
            var value: Credentials? = credentials
            override suspend fun credentials(sourceId: Long) = value
            override suspend fun put(sourceId: Long, credentials: Credentials) = Unit
            override suspend fun clear(sourceId: Long) = Unit
        }
        val noBlock = object : PanelBlockStore {
            override suspend fun blockedUntil(): Long = 0L
            override suspend fun setBlockedUntil(epochMillis: Long) = Unit
        }
        val source = createXtreamSource(
            HttpClient(MockEngine { request -> dispatcharr(request, validToken = "token-1") }),
            store,
            noBlock,
        )
        val request = SourceRequest(sourceId = 1L, location = "$BASE/")

        assertEquals(listOf("FHD", "HD", "SD", "4K HEVC"), source.liveVariants(request, "42").map { it.label })

        store.value = null
        assertTrue(source.liveVariants(request, "42").isEmpty())
    }

    private companion object {
        const val BASE = "http://dispatcharr.example.invalid:9191"

        val STREAMS = """
            [
              {"id": 11, "name": "News: Al Jazeera FHD", "stream_hash": "${"a".repeat(64)}",
               "url": "http://provider.example.invalid/live/u/p/1.ts", "m3u_account": 1, "is_stale": false},
              {"id": 12, "name": "News: Al Jazeera HD", "stream_hash": "${"b".repeat(64)}",
               "url": "http://provider.example.invalid/live/u/p/2.ts", "current_viewers": 0},
              {"id": 13, "name": "News: Al Jazeera SD", "stream_hash": "${"c".repeat(64)}", "logo_url": null},
              {"id": 14, "name": "News: Al Jazeera 4K HEVC", "stream_hash": "${"d".repeat(64)}", "tvg_id": "aj"}
            ]
        """.trimIndent()
    }
}
