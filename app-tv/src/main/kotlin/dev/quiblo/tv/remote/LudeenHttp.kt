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

import java.net.URLDecoder
import java.security.MessageDigest

/**
 * The few pieces of HTTP the debugging server needs, with no socket in sight so they can be tested.
 */
internal object LudeenHttp {

    data class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
    ) {
        /** The token from the header, or from `?token=` for a browser address bar. */
        val token: String? get() = headers[TOKEN_HEADER] ?: query["token"]
    }

    const val TOKEN_HEADER = "x-ludeen-token"

    /** Parses `GET /path?a=1 HTTP/1.1` and the header lines after it. Null when it is not HTTP. */
    fun parse(requestLine: String, headerLines: List<String>): Request? {
        val parts = requestLine.trim().split(' ')
        if (parts.size != REQUEST_LINE_PARTS || !parts[2].startsWith("HTTP/")) return null
        val target = parts[1]
        val cut = target.indexOf('?')
        val path = if (cut < 0) target else target.substring(0, cut)
        val query = if (cut < 0) emptyMap() else parseQuery(target.substring(cut + 1))
        val headers = headerLines.mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) null else line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
        }.toMap()
        return Request(method = parts[0].uppercase(), path = path, query = query, headers = headers)
    }

    fun parseQuery(raw: String): Map<String, String> =
        raw.split('&').filter { it.isNotEmpty() }.associate { pair ->
            val eq = pair.indexOf('=')
            val key = if (eq < 0) pair else pair.substring(0, eq)
            val value = if (eq < 0) "" else pair.substring(eq + 1)
            decode(key) to decode(value)
        }

    /** Compares in time that does not depend on where the first wrong character is. */
    fun tokenMatches(given: String?, expected: String): Boolean =
        given != null && MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())

    /**
     * Hides the account in anything that leaves the box: the username and password an Xtream
     * address carries in its path, and the ones a playlist address carries in its query.
     *
     * In `http://host:8080/live/alice/secret/123.ts` the two segments after `live` become
     * asterisks; the host and the stream id stay, which is what a broken channel is diagnosed by.
     */
    fun redact(text: String): String = text
        .replace(XTREAM_PATH, "$1/***/***/")
        .replace(CREDENTIAL_PARAM, "$1=***")

    /** A short JSON string literal, quotes and all. */
    fun jsonString(value: String?): String {
        if (value == null) return "null"
        val out = StringBuilder(value.length + 2).append('"')
        value.forEach { char ->
            when {
                char == '"' -> out.append("\\\"")
                char == '\\' -> out.append("\\\\")
                char == '\n' -> out.append("\\n")
                char == '\r' -> out.append("\\r")
                char == '\t' -> out.append("\\t")
                char < ' ' -> out.append("\\u%04x".format(char.code))
                else -> out.append(char)
            }
        }
        return out.append('"').toString()
    }

    /** A JSON object from already-encoded values. See [jsonString] for strings. */
    fun jsonObject(vararg fields: Pair<String, String>): String =
        fields.joinToString(prefix = "{", postfix = "}", separator = ",") { (key, value) ->
            "${jsonString(key)}:$value"
        }

    fun jsonArray(items: List<String>): String = items.joinToString(prefix = "[", postfix = "]", separator = ",")

    private fun decode(value: String): String = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private const val REQUEST_LINE_PARTS = 3
    private val XTREAM_PATH = Regex("""(/(?:live|movie|series|timeshift))/[^/\s]+/[^/\s]+/""")
    private val CREDENTIAL_PARAM = Regex("""(?i)\b(username|password|user|pass|token)=[^&\s"]+""")
}
