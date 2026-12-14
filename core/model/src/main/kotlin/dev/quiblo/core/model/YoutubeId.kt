package dev.quiblo.core.model

/**
 * The 11-character YouTube video id in [raw] — a bare id, or a watch, share, embed or shorts
 * link — or null when there is none (Ludeen).
 *
 * Panels fill `youtube_trailer` every way there is: the id alone, a whole URL, or junk such as
 * "0" and "null".
 */
fun youtubeIdFrom(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    if (BARE_ID.matches(text)) return text
    return IN_URL.find(text)?.groupValues?.get(1)
}

private val BARE_ID = Regex("^[A-Za-z0-9_-]{11}$")
private val IN_URL = Regex("""(?:[?&]v=|youtu\.be/|/embed/|/shorts/|/v/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""")

/**
 * What to search YouTube for when no trailer id is known: the film's name without the panel's
 * decoration, its year, and "trailer" — or "اعلان" for a title in Arabic (Ludeen).
 *
 * `EN - Inception (2010) [4K]` becomes `Inception 2010 trailer`.
 */
fun trailerSearchQuery(title: String, year: Int? = null): String {
    var name = title.trim()
    name = LEADING_TAG.replace(name, "")
    val titleYear = YEAR.find(name)?.value?.toIntOrNull()
    name = BRACKETED.replace(name, " ")
    name = YEAR.replace(name, " ")
    name = QUALITY.replace(name, " ")
    name = name.replace(Regex("""[|_]+"""), " ").replace(Regex("""\s+"""), " ").trim(' ', '-', ':', '.')
    if (name.isEmpty()) name = title.trim()
    val arabic = name.any { it in '؀'..'ۿ' }
    val shownYear = titleYear ?: year
    return listOfNotNull(name, shownYear?.toString(), if (arabic) "اعلان" else "trailer").joinToString(" ")
}

/** `EN - `, `|AR| `, `[FR] `, `AR: ` and the like at the start of a panel's name. */
private val LEADING_TAG = Regex("""^\s*(?:[\[(|]\s*[A-Z]{2,4}\s*[\])|]|[A-Z]{2,3}\s*[|:]|[A-Z]{2,3}\s+-)\s*""")
private val BRACKETED = Regex("""[\[(][^\])]*[\])]""")
private val YEAR = Regex("""\b(?:19|20)\d{2}\b""")
private val QUALITY = Regex("""(?i)\b(?:4k|uhd|fhd|hd|sd|1080p|720p|2160p|hevc|x265|multi|vostfr|vf|subbed|dubbed)\b""")
