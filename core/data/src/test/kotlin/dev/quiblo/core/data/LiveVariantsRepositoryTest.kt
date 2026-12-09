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

package dev.quiblo.core.data

import dev.quiblo.core.database.dao.SourceDao
import dev.quiblo.core.database.entity.SourceEntity
import dev.quiblo.core.model.Channel
import dev.quiblo.core.model.MediaKind
import dev.quiblo.core.model.SourceKind
import dev.quiblo.source.api.LiveVariant
import dev.quiblo.source.api.LiveVariantSource
import dev.quiblo.source.api.MediaSource
import dev.quiblo.source.api.SourceError
import dev.quiblo.source.api.SourceRequest
import dev.quiblo.source.api.SourceResult
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A live channel's variants, asked of the source that can say, and remembered a while (Ludeen). */
class LiveVariantsRepositoryTest {

    private val sourceDao: SourceDao = mockk(relaxed = true)
    private var answer: List<LiveVariant> = VARIANTS
    private val asked = mutableListOf<String>()
    private var clock = 1_000_000L

    private val panel = object : MediaSource, LiveVariantSource {
        override val kind = SourceKind.XTREAM
        override suspend fun load(request: SourceRequest): SourceResult = SourceResult.Failure(SourceError.NotFound)
        override suspend fun liveVariants(request: SourceRequest, streamId: String): List<LiveVariant> {
            asked += "${request.location} $streamId"
            return answer
        }
    }

    private val playlist = object : MediaSource {
        override val kind = SourceKind.M3U
        override suspend fun load(request: SourceRequest): SourceResult = SourceResult.Failure(SourceError.NotFound)
    }

    private val repository = ChannelRepository(
        channelDao = mockk(relaxed = true),
        favoriteDao = mockk(relaxed = true),
        profiles = fakeProfiles(),
        sourceDao = sourceDao,
        mediaSources = listOf(panel, playlist).associateBy { it.kind },
        now = { clock },
    )

    private fun givenSource(kind: SourceKind) {
        coEvery { sourceDao.findById(1L) } returns SourceEntity(
            id = 1L,
            name = "A source",
            kind = kind.name,
            url = "http://dispatcharr.example.invalid:9191",
            createdAtEpochMillis = 0L,
        )
    }

    @Test
    fun `a live channel of a source that can say is asked by its stream id`() = runTest {
        givenSource(SourceKind.XTREAM)

        assertEquals(VARIANTS, repository.liveVariants(LIVE))
        assertEquals(listOf("http://dispatcharr.example.invalid:9191 101"), asked)
    }

    @Test
    fun `the answer is remembered for a few minutes, then asked again`() = runTest {
        givenSource(SourceKind.XTREAM)
        repository.liveVariants(LIVE)
        repository.liveVariants(LIVE)
        assertEquals(1, asked.size)

        clock += 3L * 60L * 1000L
        repository.liveVariants(LIVE)
        assertEquals(2, asked.size)
    }

    @Test
    fun `one variant is no choice`() = runTest {
        givenSource(SourceKind.XTREAM)
        answer = VARIANTS.take(1)

        assertTrue(repository.liveVariants(LIVE).isEmpty())
    }

    @Test
    fun `films, channels without an id and playlists are never asked`() = runTest {
        givenSource(SourceKind.XTREAM)
        assertTrue(repository.liveVariants(LIVE.copy(kind = MediaKind.VOD)).isEmpty())
        assertTrue(repository.liveVariants(LIVE.copy(providerStreamId = null)).isEmpty())

        givenSource(SourceKind.M3U)
        assertTrue(repository.liveVariants(LIVE.copy(tvgId = "other")).isEmpty())

        assertTrue(asked.isEmpty())
    }

    private companion object {
        val LIVE = Channel(
            id = 1L,
            sourceId = 1L,
            name = "News",
            streamUrl = "xtream:live/101",
            kind = MediaKind.LIVE,
            tvgId = "news",
            providerStreamId = "101",
        )
        val VARIANTS = listOf(
            LiveVariant(11, "FHD", "http://dispatcharr.example.invalid:9191/proxy/ts/stream/aa"),
            LiveVariant(12, "HD", "http://dispatcharr.example.invalid:9191/proxy/ts/stream/bb"),
        )
    }
}
