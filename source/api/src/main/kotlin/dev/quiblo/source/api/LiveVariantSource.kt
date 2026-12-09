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

package dev.quiblo.source.api

/**
 * A source that can offer more than one stream for one live channel (Ludeen).
 *
 * A Dispatcharr server behind an Xtream source merges a channel's quality variants — "News FHD",
 * "News HD", "News SD" — into one channel, and its Xtream API lists that channel once. Played the
 * usual way, the server picks the first variant and fails over to the next. This is how a player
 * asks for the variants themselves, so a viewer can pin one.
 *
 * Separate from [MediaSource] for the reason [VodSource] is: most sources cannot answer it, and
 * the ones that can answer it for one channel at a time, when it is playing.
 */
interface LiveVariantSource {

    /**
     * The variants of one live channel, best first, or an empty list.
     *
     * Empty covers every way of not knowing — a server that is not Dispatcharr, a channel it does
     * not know, a network that failed, a timeout — because the answer to all of them is the same:
     * offer no choice and play the channel as usual. Must never throw, and must be bounded in time.
     *
     * @param request the source the channel belongs to.
     * @param streamId the provider's id of the channel, which Ludeen stores as `providerStreamId`.
     */
    suspend fun liveVariants(request: SourceRequest, streamId: String): List<LiveVariant>
}

/**
 * One stream of a live channel, ready to play.
 *
 * @property id the provider's id of this stream, stable while the channel is playing.
 * @property label what the viewer is shown — "FHD", "HD 2", "4K HEVC".
 * @property url where to play it. Carries no credential, so it may sit in memory beside the
 *   item it replaces; like every playback URL it is still never stored, logged or shown.
 * @property resolution what [label] says, as a rank: 0 SD, 1 HD, 2 FHD, 3 4K, 4 8K.
 * @property isHevc whether the name says HEVC — harder to decode, so the lesser of two equals.
 */
data class LiveVariant(
    val id: Long,
    val label: String,
    val url: String,
    val resolution: Int = RESOLUTION_HD,
    val isHevc: Boolean = false,
) {
    override fun toString(): String = "LiveVariant(id=$id, label=$label)"

    companion object {
        const val RESOLUTION_SD = 0
        const val RESOLUTION_HD = 1
        const val RESOLUTION_FHD = 2
        const val RESOLUTION_4K = 3
        const val RESOLUTION_8K = 4
    }
}
