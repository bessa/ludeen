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
