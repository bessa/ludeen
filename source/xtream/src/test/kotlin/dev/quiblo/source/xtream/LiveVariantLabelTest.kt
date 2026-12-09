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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** A live variant's label, read from its stream name (Ludeen). */
class LiveVariantLabelTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "News: Al Jazeera FHD | FHD",
            "News: Al Jazeera HD | HD",
            "News: Al Jazeera SD | SD",
            "Al Jazeera | HD",
            "Al Jazeera 1080p | FHD",
            "Al Jazeera 1080 | FHD",
            "Al Jazeera 720P | HD",
            "Al Jazeera HQ | HD",
            "Al Jazeera LQ | SD",
            "Al Jazeera (LOW) | SD",
            "Al Jazeera HD LOW | HD",
            "beIN 1 4K HEVC | 4K HEVC",
            "beIN 1 UHD | 4K",
            "beIN 1 2160p | 4K",
            "beIN 1 3840P | 4K",
            "Demo 8K | 8K",
            "Demo 4K HDR10 H.265 | 4K HDR HEVC",
            "Demo [UHD/DV] | 4K HDR",
            "Demo FHD H265 | FHD HEVC",
            "Demo FHD 265 | FHD HEVC",
            "Demo HDR | HD HDR",
            "Canal+ (SD) [FHD] | FHD",
            "fhd lower case | FHD",
        ],
    )
    fun `the label comes from the words in the name`(name: String, label: String) {
        assertEquals(label, LiveVariantLabel.of(name))
    }

    @Test
    fun `words inside other words do not count`() {
        assertEquals("HD", LiveVariantLabel.of("SDTV HDMI 4KIDS"))
    }

    @Test
    fun `two variants of one quality are told apart by number`() {
        assertEquals(
            listOf("FHD", "HD", "HD 2", "SD", "HD 3"),
            LiveVariantLabel.distinct(listOf("A FHD", "A HD", "A 720p", "A SD", "A")),
        )
    }
}
