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

package dev.quiblo.source.tmdb

import dev.quiblo.core.model.AuthorLabel
import dev.quiblo.core.model.TitleMetadata
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer

/**
 * Posters, plots and credits for Arabic films and series, from elCinema (Ludeen).
 *
 * **Why a second service.** TMDB knows a fraction of the Arabic catalogue a Gulf or Egyptian
 * panel serves, and a title written only in Arabic script cleans down to nothing in
 * [titleIdentity], so it is never even asked about. elCinema is the reference site for Arabic
 * cinema and television and holds almost all of it.
 *
 * **No key and no API.** The site's own search box asks `ajaxable/search_simple`, which answers
 * a JSON list of HTML snippets (id, Arabic and English title, kind, year, a thumbnail). That one
 * request is the cheap half. The full half reads the title's page for the plot, genres,
 * director, cast and score. robots.txt allows both.
 *
 * **Politely.** One request at a time, at least [MIN_GAP_MILLIS] apart, for the whole process:
 * this is somebody else's website, not an API with a budget.
 *
 * **Only an exact name.** A candidate is accepted when its Arabic title, normalised (diacritics,
 * alef and ya forms, ta marbuta), equals the query's, and it is the right kind (film or series).
 * A known year then picks between remakes; a year more than one off rejects the candidate. A
 * wrong poster is worse than none.
 */
class ElcinemaClient(
    private val httpClient: HttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val gate = Mutex()
    private var lastRequestAt = 0L

    /**
     * Looks [title] up. [full] reads the title's page as well (plot, credits); without it the
     * answer is the search hit alone (poster, year) and is marked partial.
     *
     * [TmdbAnswer.NoMatch] when the title has no Arabic to search for, or nothing matched.
     */
    suspend fun lookup(title: String, kind: TmdbKind, year: Int?, full: Boolean): TmdbAnswer {
        val query = title.elcinemaQuery() ?: return TmdbAnswer.NoMatch
        val wanted = year ?: title.yearInTitle()

        var hit = when (val found = search(query.text, kind, wanted)) {
            is Search.Refused -> return found.answer
            is Search.Hit -> found.hit
            Search.None -> null
        }
        // "النجدين 2" is often filed as "النجدين" with seasons, so drop a trailing number once.
        if (hit == null && query.withoutNumber != null) {
            hit = when (val found = search(query.withoutNumber, kind, wanted)) {
                is Search.Refused -> return found.answer
                is Search.Hit -> found.hit
                Search.None -> null
            }
        }
        hit ?: return TmdbAnswer.NoMatch

        val summary = TitleMetadata(
            posterUrl = hit.posterUrl,
            releaseYear = hit.year,
            originalLanguage = "ar",
            authorLabel = if (kind == TmdbKind.SERIES) AuthorLabel.CREATOR else AuthorLabel.DIRECTOR,
            isPartial = true,
        )
        if (!full) return TmdbAnswer.Found(summary)

        val page = when (val reply = fetch("$BASE_URL/en/work/${hit.id}/")) {
            is Reply.Body -> reply.text
            is Reply.Refused -> return TmdbAnswer.Found(summary)
        }
        return TmdbAnswer.Found(parseWorkPage(page, summary).copy(isPartial = false))
    }

    private suspend fun search(query: String, kind: TmdbKind, year: Int?): Search {
        val body = when (val reply = fetch("$BASE_URL/en/ajaxable/search_simple") { parameter("q", query) }) {
            is Reply.Body -> reply.text
            is Reply.Refused -> return Search.Refused(reply.answer)
        }
        val snippets = try {
            (json.parseToJsonElement(body) as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            emptyList()
        }
        val wantedName = query.normalisedArabic()
        val candidates = snippets.mapNotNull(::parseSnippet)
            .filter { it.kind in kind.elcinemaKinds() }
            .filter { it.arabicName.normalisedArabic() == wantedName }
            .filter { year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1 }
        val best = candidates.firstOrNull { year != null && it.year == year } ?: candidates.firstOrNull()
        return best?.let(Search::Hit) ?: Search.None
    }

    private suspend fun fetch(
        url: String,
        block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {},
    ): Reply = gate.withLock {
        val wait = lastRequestAt + MIN_GAP_MILLIS - now()
        if (wait > 0) delay(wait)
        lastRequestAt = now()
        try {
            val response = httpClient.get(url) {
                header("User-Agent", USER_AGENT)
                header("Accept-Language", "en")
                block()
            }
            when (response.status) {
                HttpStatusCode.OK -> Reply.Body(response.bodyAsText())
                HttpStatusCode.TooManyRequests -> Reply.Refused(TmdbAnswer.Refused(TmdbRefusal.RATE_LIMITED))
                else -> Reply.Refused(TmdbAnswer.Refused(TmdbRefusal.UNAVAILABLE))
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            Reply.Refused(TmdbAnswer.Refused(TmdbRefusal.UNAVAILABLE))
        }
    }

    private sealed interface Search {
        data class Hit(val hit: ElcinemaHit) : Search
        data object None : Search
        data class Refused(val answer: TmdbAnswer.Refused) : Search
    }

    private sealed interface Reply {
        data class Body(val text: String) : Reply
        data class Refused(val answer: TmdbAnswer.Refused) : Reply
    }

    companion object {
        const val BASE_URL = "https://elcinema.com"

        /** One request a second and a half at most, for the whole app. */
        const val MIN_GAP_MILLIS = 1_500L

        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; TV) Ludeen"

        /** The Arabic this client would search for in [title], or null if there is none. */
        fun queryFor(title: String): String? = title.elcinemaQuery()?.text

        /** True for an artwork URL this client produced, so a screen can prefer it. */
        fun isElcinemaUrl(url: String?): Boolean = url?.contains("elcinema.com/") == true
    }
}

/** One search result. Internal so the parser can be tested on a captured snippet. */
internal data class ElcinemaHit(
    val id: Long,
    val arabicName: String,
    val englishName: String?,
    val kind: String,
    val year: Int?,
    val posterUrl: String?,
)

internal fun parseSnippet(html: String): ElcinemaHit? {
    if (!html.contains("data-entity=\"Work\"")) return null
    val id = Regex("data-id=\"(\\d+)\"").find(html)?.groupValues?.get(1)?.toLongOrNull() ?: return null
    val arabic = Regex("dir=\"rtl\">([^<]*)<").find(html)?.groupValues?.get(1)?.htmlDecoded()?.trim()
        ?.takeIf { it.isNotBlank() } ?: return null
    val english = Regex("dir=\"ltr\">([^<]*)<").find(html)?.groupValues?.get(1)?.htmlDecoded()?.trim()
    val facts = Regex("<li>([^<]*)</li>").findAll(html).map { it.groupValues[1].trim() }.toList()
    val year = facts.firstNotNullOfOrNull { fact -> fact.takeIf { YEAR.matches(it) }?.toInt() }
    val thumb = Regex("<img[^>]*src=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
    val poster = thumb?.takeIf { "/uploads/_" in it }?.replace(Regex("/uploads/_[0-9x]+_"), "/uploads/$POSTER_SIZE")
    return ElcinemaHit(id, arabic, english, facts.firstOrNull().orEmpty(), year, poster)
}

/** The plot, genres, director, cast and score from a title's page, over [base]. */
internal fun parseWorkPage(page: String, base: TitleMetadata): TitleMetadata {
    val plot = Regex("<p>([^<]*)<a href='#' id='read-more'>[^<]*</a><span class='hide'>([^<]*)</span></p>")
        .find(page)?.let { (it.groupValues[1] + it.groupValues[2]).htmlDecoded().trim() }
        ?: Regex("<hr/>\\s*(?:<!--[^>]*-->\\s*)?(?:<div[^>]*></div>\\s*)?<p>([^<]{40,})</p>")
            .find(page)?.groupValues?.get(1)?.htmlDecoded()?.trim()
    val genres = Regex("<a href=\"/en/index/work/genre/\\d+\">([^<]+)</a>").findAll(page)
        .map { it.groupValues[1].trim() }.distinct().toList()
    val director = Regex("<li>(?:Director|Creator):</li>\\s*<li>\\s*<a href=\"/en/person/\\d+/\">([^<]+)</a>")
        .find(page)?.groupValues?.get(1)?.htmlDecoded()?.trim()
    val castBlock = page.substringAfter("/cast\">Cast</a>", missingDelimiterValue = "")
    val cast = Regex("<li><a href=\"/en/person/\\d+/\">([^<]+)</a>").findAll(castBlock)
        .map { it.groupValues[1].htmlDecoded().trim() }.distinct().take(TOP_CAST).toList()
    val rating = Regex("class=\"stars-rating-lg\" title=\"[^\"]*?([0-9]+(?:\\.[0-9])?)\"").find(page)
        ?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > 0 }
    return base.copy(
        overview = plot?.takeIf { it.isNotBlank() } ?: base.overview,
        genres = genres.ifEmpty { base.genres },
        author = director ?: base.author,
        topCast = cast.ifEmpty { base.topCast },
        rating = rating ?: base.rating,
    )
}

/** The Arabic to search for, cleaned of the panel's decoration, or null if there is none. */
internal data class ElcinemaQuery(val text: String, val withoutNumber: String?)

internal fun String.elcinemaQuery(): ElcinemaQuery? {
    var s = Normalizer.normalize(this, Normalizer.Form.NFKC)
    s = s.replace(Regex("\\[[^]]*]"), " ") // [HD], [MOD-EG]
        .replace(Regex("\\(\\s*(19|20)\\d{2}\\s*\\)"), " ") // (1957)
        .replace(Regex("^\\s*\\|?[A-Z]{2}\\|?\\s*[-:|]\\s*"), " ") // "AR - ", "|AR| "
    // Keep the Arabic run (and digits inside it): "Yellow Bus (باص 22 )" searches "باص 22".
    val arabic = Regex("[\\u0600-\\u06FF][\\u0600-\\u06FF0-9\\s:]*").findAll(s)
        .map { it.value.trim() }.maxByOrNull { it.length } ?: return null
    var text = arabic.replace(Regex("\\s+"), " ").trim().trimEnd(':', '-', ' ')
    for (prefix in LEADING_WORDS) {
        if (text.startsWith("$prefix ")) text = text.removePrefix("$prefix ").trim()
    }
    if (text.count { it in 'ء'..'ي' } < 2) return null
    val withoutNumber = text.replace(Regex("\\s+\\d{1,2}$"), "").takeIf { it != text && it.isNotBlank() }
    return ElcinemaQuery(text, withoutNumber)
}

internal fun String.normalisedArabic(): String = Normalizer.normalize(this, Normalizer.Form.NFKC)
    .replace(Regex("[\\u064B-\\u0652\\u0640\\u0670]"), "")
    .replace(Regex("[أإآٱ]"), "ا")
    .replace('ة', 'ه')
    .replace('ى', 'ي')
    .replace('ؤ', 'و')
    .replace('ئ', 'ي')
    .replace(Regex("[^\\u0621-\\u064A0-9 ]"), " ")
    .replace(Regex("\\s+"), " ")
    .trim()

private fun String.yearInTitle(): Int? = Regex("\\((19|20)\\d{2}\\)").find(this)?.value?.trim('(', ')')?.toIntOrNull()

private fun String.htmlDecoded(): String = replace("&amp;", "&").replace("&quot;", "\"")
    .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")

private fun TmdbKind.elcinemaKinds(): Set<String> = when (this) {
    TmdbKind.MOVIE -> setOf("Movie")
    TmdbKind.SERIES -> setOf("Series", "TV", "Program")
}

/** Words a panel puts before the name: film, series, documentary, "the Moroccan film". */
private val LEADING_WORDS = listOf(
    "الفيلم المغربي", "الفيلم المصري", "الفيلم السوري", "الفيلم", "فيلم", "مسلسل", "برنامج", "وثائقي", "مسرحية",
)
private val YEAR = Regex("(19|20)\\d{2}")
private const val POSTER_SIZE = "_640x_"
private const val TOP_CAST = 5
