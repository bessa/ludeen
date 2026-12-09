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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The debugging server's HTTP pieces (Ludeen), and that the account never leaves the box. */
class LudeenHttpTest {

    @Test
    fun `parses the request line, query and headers`() {
        val request = LudeenHttp.parse(
            "post /zap?by=-1&q=Al%20Jazeera HTTP/1.1",
            listOf("Host: tv:8686", "X-Ludeen-Token: abc"),
        )!!
        assertEquals("POST", request.method)
        assertEquals("/zap", request.path)
        assertEquals("-1", request.query["by"])
        assertEquals("Al Jazeera", request.query["q"])
        assertEquals("abc", request.token)
    }

    @Test
    fun `the token can come from the address bar`() {
        val request = LudeenHttp.parse("GET /status?token=xyz HTTP/1.1", emptyList())!!
        assertEquals("xyz", request.token)
    }

    @Test
    fun `anything that is not HTTP is refused`() {
        assertNull(LudeenHttp.parse("hello", emptyList()))
        assertNull(LudeenHttp.parse("GET / SSH-2.0", emptyList()))
    }

    @Test
    fun `the token must match exactly`() {
        assertTrue(LudeenHttp.tokenMatches("abc", "abc"))
        assertFalse(LudeenHttp.tokenMatches("abd", "abc"))
        assertFalse(LudeenHttp.tokenMatches(null, "abc"))
    }

    @Test
    fun `an Xtream address keeps its host and stream and loses the account`() {
        assertEquals(
            "http://host:8080/live/***/***/123.ts",
            LudeenHttp.redact("http://host:8080/live/alice/s3cret/123.ts"),
        )
        assertEquals(
            "http://host/movie/***/***/9.mkv",
            LudeenHttp.redact("http://host/movie/alice/s3cret/9.mkv"),
        )
    }

    @Test
    fun `a playlist address loses its username and password parameters`() {
        assertEquals(
            "http://host/get.php?username=***&password=***&type=m3u",
            LudeenHttp.redact("http://host/get.php?username=alice&password=s3cret&type=m3u"),
        )
    }

    @Test
    fun `json strings are escaped`() {
        assertEquals("\"a\\\"b\\\\c\\nd\"", LudeenHttp.jsonString("a\"b\\c\nd"))
        assertEquals("null", LudeenHttp.jsonString(null))
        assertEquals("{\"n\":1,\"s\":\"x\"}", LudeenHttp.jsonObject("n" to "1", "s" to LudeenHttp.jsonString("x")))
    }
}
