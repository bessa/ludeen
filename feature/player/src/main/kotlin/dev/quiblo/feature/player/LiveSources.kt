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

package dev.quiblo.feature.player

import dev.quiblo.core.model.LiveQuality
import dev.quiblo.source.api.LiveVariant

/**
 * The streams a live channel can be played from, and which one is playing (Ludeen).
 *
 * A Dispatcharr server merges a channel's qualities into one channel and plays the best one with
 * failover — "Auto", which is what [selectedId] null means. Pinning a variant plays that stream
 * and nothing else.
 *
 * @property variants best first; empty, or at least two — one is no choice.
 * @property selectedId the pinned variant's id, or null for Auto.
 */
data class LiveSources(
    val variants: List<LiveVariant> = emptyList(),
    val selectedId: Long? = null,
) {
    /** The pinned variant, or null while the server chooses. */
    val selected: LiveVariant? get() = variants.firstOrNull { it.id == selectedId }

    companion object {
        val NONE = LiveSources()
    }
}

/**
 * The variant a live channel starts on for the viewer's [quality] setting, or null for Auto (Ludeen).
 *
 * [LiveQuality.HIGHEST] takes the highest resolution there is. A named resolution takes that one,
 * else the nearest below it, else the lowest above it — a viewer who asked for HD on a slow
 * network is better served by SD than by FHD. Among streams of the chosen resolution, one that is
 * not HEVC wins (it decodes on more televisions), then the server's own order.
 *
 * Null when there is no choice to make, and always for [LiveQuality.AUTO].
 */
fun preferredVariant(variants: List<LiveVariant>, quality: LiveQuality): LiveVariant? {
    if (variants.size < 2 || quality == LiveQuality.AUTO) return null
    val resolutions = variants.map { it.resolution }
    val target = when (quality) {
        LiveQuality.FHD -> LiveVariant.RESOLUTION_FHD
        LiveQuality.HD -> LiveVariant.RESOLUTION_HD
        LiveQuality.SD -> LiveVariant.RESOLUTION_SD
        LiveQuality.HIGHEST, LiveQuality.AUTO -> resolutions.max()
    }
    val chosen = resolutions.filter { it <= target }.maxOrNull() ?: resolutions.min()
    // The first of the lowest key, so equals keep the server's order.
    return variants.filter { it.resolution == chosen }.minBy { if (it.isHevc) 1 else 0 }
}

/**
 * The Source section's rows: Auto, then every variant by its label, the playing one ticked.
 *
 * Empty when there is nothing to choose, so the menu leaves the section out. [autoLabel] is passed
 * in for the reason `trackMenu`'s labels are: this layer has no composition to read words from.
 */
fun liveSourceEntries(sources: LiveSources, autoLabel: String): List<TrackMenuEntry> {
    if (sources.variants.size < 2) return emptyList()
    val auto = TrackMenuEntry(trackId = null, label = autoLabel, isSelected = sources.selected == null)
    return listOf(auto) + sources.variants.map { variant ->
        TrackMenuEntry(
            trackId = variant.id.toString(),
            label = variant.label,
            isSelected = variant.id == sources.selectedId,
        )
    }
}
