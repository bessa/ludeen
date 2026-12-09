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

import dev.quiblo.core.media.PlaybackState
import dev.quiblo.core.media.TrackOption
import dev.quiblo.core.model.LiveQuality
import dev.quiblo.source.api.LiveVariant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The Source section of the track menu (Ludeen). */
class LiveSourcesTest {

    private val variants = listOf(
        LiveVariant(11, "FHD", "http://d.example.invalid/proxy/ts/stream/aa"),
        LiveVariant(12, "HD", "http://d.example.invalid/proxy/ts/stream/bb"),
    )

    @Test
    fun `auto comes first and is ticked until a variant is pinned`() {
        val entries = liveSourceEntries(LiveSources(variants), AUTO)

        assertEquals(listOf(AUTO, "FHD", "HD"), entries.map { it.label })
        assertEquals(listOf(null, "11", "12"), entries.map { it.trackId })
        assertEquals(listOf(true, false, false), entries.map { it.isSelected })
    }

    @Test
    fun `a pinned variant is the one ticked`() {
        val entries = liveSourceEntries(LiveSources(variants, selectedId = 12), AUTO)

        assertEquals(listOf(false, false, true), entries.map { it.isSelected })
    }

    @Test
    fun `one variant or none is no choice`() {
        assertTrue(liveSourceEntries(LiveSources.NONE, AUTO).isEmpty())
        assertTrue(liveSourceEntries(LiveSources(variants.take(1)), AUTO).isEmpty())
    }

    @Test
    fun `the menu puts the source first, before audio`() {
        val state = PlaybackState(
            audioTracks = listOf(
                TrackOption("a", "English", "en", isSelected = true),
                TrackOption("b", "Arabic", "ar", isSelected = false),
            ),
        )

        val menu = trackMenu(state, offLabel = "Off", sources = liveSourceEntries(LiveSources(variants), AUTO))

        assertEquals(listOf(TrackMenuKind.SOURCE, TrackMenuKind.AUDIO), menu.sections.map { it.kind })
    }

    @Test
    fun `without sources the menu is what it was`() {
        assertTrue(trackMenu(PlaybackState(), offLabel = "Off").isEmpty)
    }

    @Test
    fun `highest takes the highest resolution, whatever the server's order`() {
        val list = listOf(v(1, HD), v(2, FHD), v(3, SD), v(4, UHD))

        assertEquals(4L, preferredVariant(list, LiveQuality.HIGHEST)?.id)
    }

    @Test
    fun `among equals, not HEVC wins, then the server's order`() {
        val list = listOf(v(1, UHD, hevc = true), v(2, FHD), v(3, UHD), v(4, UHD))

        assertEquals(3L, preferredVariant(list, LiveQuality.HIGHEST)?.id)
        assertEquals(1L, preferredVariant(listOf(v(1, FHD, hevc = true), v(2, FHD, hevc = true)), LiveQuality.FHD)?.id)
    }

    @Test
    fun `a named resolution is taken when it is there`() {
        val list = listOf(v(1, UHD), v(2, FHD), v(3, HD), v(4, SD))

        assertEquals(2L, preferredVariant(list, LiveQuality.FHD)?.id)
        assertEquals(3L, preferredVariant(list, LiveQuality.HD)?.id)
        assertEquals(4L, preferredVariant(list, LiveQuality.SD)?.id)
    }

    @Test
    fun `otherwise the nearest below it, else the lowest above it`() {
        assertEquals(2L, preferredVariant(listOf(v(1, UHD), v(2, HD), v(3, SD)), LiveQuality.FHD)?.id)
        assertEquals(3L, preferredVariant(listOf(v(1, UHD), v(2, FHD), v(3, SD)), LiveQuality.HD)?.id)
        assertEquals(2L, preferredVariant(listOf(v(1, UHD), v(2, HD), v(3, FHD)), LiveQuality.SD)?.id)
    }

    @Test
    fun `auto, and a single stream, pick nothing`() {
        assertNull(preferredVariant(listOf(v(1, UHD), v(2, SD)), LiveQuality.AUTO))
        assertNull(preferredVariant(listOf(v(1, UHD)), LiveQuality.HIGHEST))
        assertNull(preferredVariant(emptyList(), LiveQuality.HIGHEST))
    }

    private fun v(id: Long, resolution: Int, hevc: Boolean = false) =
        LiveVariant(id, "v$id", "http://d.example.invalid/proxy/ts/stream/$id", resolution, hevc)

    private companion object {
        const val SD = LiveVariant.RESOLUTION_SD
        const val HD = LiveVariant.RESOLUTION_HD
        const val FHD = LiveVariant.RESOLUTION_FHD
        const val UHD = LiveVariant.RESOLUTION_4K
        const val AUTO = "Auto"
    }
}
