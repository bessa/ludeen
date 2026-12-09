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

import dev.quiblo.source.api.LiveVariant

/**
 * The short quality label a viewer picks a live variant by — "FHD", "HD", "SD", "4K HEVC" (Ludeen).
 *
 * Read from the stream's name, because that is where providers put it ("News: Al Jazeera FHD",
 * "beIN 1 4K HEVC", "Canal+ HD (LQ)"). The same rules the Dispatcharr side uses to order the
 * variants, so the labels agree with the order they arrive in.
 *
 * - The name is upper-cased and split on spaces and `/ ( ) [ ]`.
 * - Resolution words, the highest present winning: SD and LQ, then HD, 720P and HQ, then FHD,
 *   1080P and 1080, then UHD, 4K, 2160P and 3840P, then 8K. A name with none is taken as HD,
 *   unless it says LOW, which makes it SD.
 * - HDR, HDR10 and DV add " HDR"; HEVC, H265, H.265 and 265 add " HEVC".
 */
internal object LiveVariantLabel {

    private val SEPARATORS = Regex("""[\s/()\[\]]+""")

    private val RESOLUTION_WORDS: Map<String, Int> = mapOf(
        "SD" to SD, "LQ" to SD,
        "HD" to HD, "720P" to HD, "HQ" to HD,
        "FHD" to FHD, "1080P" to FHD, "1080" to FHD,
        "UHD" to UHD, "4K" to UHD, "2160P" to UHD, "3840P" to UHD,
        "8K" to EIGHT_K,
    )

    private val LOW_WORDS = setOf("LQ", "SD", "LOW")
    private val HEVC_WORDS = setOf("HEVC", "H265", "H.265", "265")
    private val HDR_WORDS = setOf("HDR", "HDR10", "DV")

    private val RESOLUTION_LABELS = listOf("SD", "HD", "FHD", "4K", "8K")

    /** What one stream [name] says about itself. */
    data class Quality(val resolution: Int, val isHdr: Boolean, val isHevc: Boolean) {
        val label: String
            get() = buildString {
                append(RESOLUTION_LABELS[resolution])
                if (isHdr) append(" HDR")
                if (isHevc) append(" HEVC")
            }
    }

    fun quality(name: String): Quality {
        val words = name.uppercase().split(SEPARATORS).filter { it.isNotEmpty() }
        val resolution = words.mapNotNull { RESOLUTION_WORDS[it] }.maxOrNull()
            ?: if (words.any { it in LOW_WORDS }) SD else HD
        return Quality(
            resolution = resolution,
            isHdr = words.any { it in HDR_WORDS },
            isHevc = words.any { it in HEVC_WORDS },
        )
    }

    /** The label for one stream [name]. */
    fun of(name: String): String = quality(name).label

    /**
     * Labels for a channel's streams, in the order given, each one different.
     *
     * Two streams of the same quality are common — two providers both carrying the HD feed — and
     * two rows reading "HD" are two rows a viewer cannot tell apart, so the second becomes "HD 2".
     */
    fun distinct(names: List<String>): List<String> {
        val seen = mutableMapOf<String, Int>()
        return names.map { name ->
            val label = of(name)
            val count = (seen[label] ?: 0) + 1
            seen[label] = count
            if (count == 1) label else "$label $count"
        }
    }
}

private const val SD = LiveVariant.RESOLUTION_SD
private const val HD = LiveVariant.RESOLUTION_HD
private const val FHD = LiveVariant.RESOLUTION_FHD
private const val UHD = LiveVariant.RESOLUTION_4K
private const val EIGHT_K = LiveVariant.RESOLUTION_8K
