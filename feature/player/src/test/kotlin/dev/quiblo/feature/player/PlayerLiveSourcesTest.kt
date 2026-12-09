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

import app.cash.turbine.test
import dev.quiblo.core.data.ApplicationScope
import dev.quiblo.core.data.ChannelRepository
import dev.quiblo.core.data.PlayerSettingsRepository
import dev.quiblo.core.data.SubtitleRepository
import dev.quiblo.core.data.WatchEventRepository
import dev.quiblo.core.media.PlayableItem
import dev.quiblo.core.media.PlaybackState
import dev.quiblo.core.media.PlaybackStatus
import dev.quiblo.core.media.PlayerController
import dev.quiblo.core.model.Channel
import dev.quiblo.core.model.LiveQuality
import dev.quiblo.core.model.MediaKind
import dev.quiblo.core.model.PlayerSettings
import dev.quiblo.source.api.LiveVariant
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Choosing which of a live channel's streams plays (Ludeen).
 *
 * The channel always starts the usual way, on Auto; the variants are asked for beside it, and a
 * pinned one is the same item played from another URL.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLiveSourcesTest {

    private val controller: PlayerController = mockk(relaxed = true)
    private val channelRepository: ChannelRepository = mockk(relaxed = true)
    private val settingsRepository: PlayerSettingsRepository = mockk(relaxed = true)
    private val subtitleRepository: SubtitleRepository = mockk(relaxed = true)
    private val prepared = mutableListOf<PlayableItem>()
    private val playbackState = MutableStateFlow(PlaybackState())

    /** The viewer's "Default live quality". Auto unless a test is about the setting. */
    private var quality = LiveQuality.AUTO

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        every { controller.state } returns playbackState
        every { controller.prepare(capture(prepared)) } returns Unit
        every { settingsRepository.settings } answers { flowOf(PlayerSettings(liveQuality = quality)) }
        coEvery { subtitleRepository.forTitle(any()) } returns emptyList()
        listOf(NEWS, SPORT, FILM).forEach { channel ->
            coEvery { channelRepository.findById(channel.id) } returns channel
            coEvery { channelRepository.playbackUrl(channel.sourceId, channel.streamUrl) } returns AUTO_URL + channel.id
        }
        coEvery { channelRepository.liveVariants(NEWS) } returns VARIANTS
        coEvery { channelRepository.liveVariants(SPORT) } returns emptyList()
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = PlayerViewModel(
        controller = controller,
        channelRepository = channelRepository,
        historyRepository = mockk(relaxed = true),
        subtitleRepository = subtitleRepository,
        settingsRepository = settingsRepository,
        applicationScope = ApplicationScope(CoroutineScope(UnconfinedTestDispatcher())),
        watchEvents = mockk<WatchEventRepository>(relaxed = true),
        diagnoser = mockk(relaxed = true),
    )

    @Test
    fun `the channel starts on auto and its variants arrive beside it`() = runTest {
        val viewModel = viewModel()

        viewModel.liveSources.test {
            assertEquals(LiveSources.NONE, awaitItem())
            viewModel.load(NEWS.id)
            advanceUntilIdle()

            assertEquals(LiveSources(VARIANTS), awaitItem())
        }
        assertEquals(listOf(AUTO_URL + NEWS.id), prepared.map { it.url })
    }

    @Test
    fun `a pinned variant replays the same channel from its url, and auto goes back`() = runTest {
        val viewModel = viewModel()
        viewModel.load(NEWS.id)
        advanceUntilIdle()

        viewModel.selectTrack(TrackMenuKind.SOURCE, "12")
        assertEquals(12L, viewModel.liveSources.value.selectedId)

        viewModel.selectTrack(TrackMenuKind.SOURCE, null)
        assertEquals(null, viewModel.liveSources.value.selectedId)

        assertEquals(listOf(AUTO_URL + NEWS.id, VARIANTS[1].url, AUTO_URL + NEWS.id), prepared.map { it.url })
        assertEquals(1, prepared.map { it.id }.distinct().size, "one channel, one identity")
        assertEquals(true, prepared.all { it.isLive })
    }

    @Test
    fun `choosing what is already playing, or something unknown, does nothing`() = runTest {
        val viewModel = viewModel()
        viewModel.load(NEWS.id)
        advanceUntilIdle()

        viewModel.selectTrack(TrackMenuKind.SOURCE, null)
        viewModel.selectTrack(TrackMenuKind.SOURCE, "99")
        viewModel.selectTrack(TrackMenuKind.SOURCE, "11")
        viewModel.selectTrack(TrackMenuKind.SOURCE, "11")

        verify(exactly = 2) { controller.prepare(any()) }
    }

    @Test
    fun `zapping to another channel resets to auto`() = runTest {
        val viewModel = viewModel()
        viewModel.load(NEWS.id)
        advanceUntilIdle()
        viewModel.selectTrack(TrackMenuKind.SOURCE, "11")

        viewModel.load(SPORT.id)
        assertEquals(LiveSources.NONE, viewModel.liveSources.value)
        advanceUntilIdle()

        assertEquals(LiveSources.NONE, viewModel.liveSources.value)
        assertEquals(AUTO_URL + SPORT.id, prepared.last().url)
    }

    @Test
    fun `an answer that arrives after the viewer zapped on is dropped`() = runTest {
        val late = CompletableDeferred<List<LiveVariant>>()
        coEvery { channelRepository.liveVariants(NEWS) } coAnswers { late.await() }
        val viewModel = viewModel()
        viewModel.load(NEWS.id)
        advanceUntilIdle()

        viewModel.load(SPORT.id)
        advanceUntilIdle()
        late.complete(VARIANTS)
        advanceUntilIdle()

        assertEquals(LiveSources.NONE, viewModel.liveSources.value)
    }

    @Test
    fun `a film never asks`() = runTest {
        val viewModel = viewModel()
        viewModel.load(FILM.id)
        advanceUntilIdle()

        coVerify(exactly = 0) { channelRepository.liveVariants(any()) }
        viewModel.selectTrack(TrackMenuKind.SOURCE, null)
        verify(exactly = 1) { controller.prepare(any()) }
    }

    @Test
    fun `the default setting is the highest quality`() {
        assertEquals(LiveQuality.HIGHEST, PlayerSettings().liveQuality)
    }

    @Test
    fun `with a quality set, the channel starts on the variant it picks`() = runTest {
        quality = LiveQuality.HIGHEST
        val viewModel = viewModel()

        viewModel.load(NEWS.id)
        advanceUntilIdle()

        assertEquals(listOf(VARIANTS[0].url), prepared.map { it.url })
        assertEquals(LiveSources(VARIANTS, selectedId = 11), viewModel.liveSources.value)
    }

    @Test
    fun `the setting applies again on every channel zapped to`() = runTest {
        quality = LiveQuality.SD
        coEvery { channelRepository.liveVariants(SPORT) } returns SPORT_VARIANTS
        val viewModel = viewModel()
        viewModel.load(NEWS.id)
        advanceUntilIdle()
        viewModel.selectTrack(TrackMenuKind.SOURCE, null)

        viewModel.load(SPORT.id)
        advanceUntilIdle()

        assertEquals(SPORT_VARIANTS[1].url, prepared.last().url)
        assertEquals(22L, viewModel.liveSources.value.selectedId)
    }

    @Test
    fun `a server too slow to answer gets the channel the usual way, and the menu later`() = runTest {
        quality = LiveQuality.HIGHEST
        val late = CompletableDeferred<List<LiveVariant>>()
        coEvery { channelRepository.liveVariants(NEWS) } coAnswers { late.await() }
        val viewModel = viewModel()

        viewModel.load(NEWS.id)
        advanceUntilIdle()
        assertEquals(listOf(AUTO_URL + NEWS.id), prepared.map { it.url })

        late.complete(VARIANTS)
        advanceUntilIdle()
        assertEquals(LiveSources(VARIANTS), viewModel.liveSources.value)
    }

    @Test
    fun `a variant the setting chose falls back to auto once, then fails as usual`() = runTest {
        quality = LiveQuality.HIGHEST
        val viewModel = viewModel()
        viewModel.load(NEWS.id)
        advanceUntilIdle()

        playbackState.value = PlaybackState(status = PlaybackStatus.ERROR)
        advanceUntilIdle()
        assertEquals(listOf(VARIANTS[0].url, AUTO_URL + NEWS.id), prepared.map { it.url })
        assertEquals(null, viewModel.liveSources.value.selectedId)

        playbackState.value = PlaybackState(status = PlaybackStatus.BUFFERING)
        advanceUntilIdle()
        playbackState.value = PlaybackState(status = PlaybackStatus.ERROR)
        advanceUntilIdle()
        assertEquals(2, prepared.size, "Auto failing is shown, not retried")
    }

    @Test
    fun `a variant the viewer chose is not taken away when it fails`() = runTest {
        val viewModel = viewModel()
        viewModel.load(NEWS.id)
        advanceUntilIdle()
        viewModel.selectTrack(TrackMenuKind.SOURCE, "12")

        playbackState.value = PlaybackState(status = PlaybackStatus.ERROR)
        advanceUntilIdle()

        assertEquals(VARIANTS[1].url, prepared.last().url)
        assertEquals(12L, viewModel.liveSources.value.selectedId)
    }

    private companion object {
        const val AUTO_URL = "http://panel.example.invalid/live/u/p/"

        val NEWS = Channel(
            id = 1L,
            sourceId = 1L,
            name = "News",
            streamUrl = "xtream:live/1",
            kind = MediaKind.LIVE,
            providerStreamId = "1",
        )
        val SPORT = NEWS.copy(id = 2L, name = "Sport", streamUrl = "xtream:live/2", providerStreamId = "2")
        val FILM = Channel(
            id = 3L,
            sourceId = 1L,
            name = "A Film",
            streamUrl = "xtream:movie/3.mp4",
            kind = MediaKind.VOD,
        )

        val VARIANTS = listOf(
            LiveVariant(11, "FHD", "http://d.example.invalid:9191/proxy/ts/stream/aa", resolution = 2),
            LiveVariant(12, "HD", "http://d.example.invalid:9191/proxy/ts/stream/bb", resolution = 1),
        )
        val SPORT_VARIANTS = listOf(
            LiveVariant(21, "HD", "http://d.example.invalid:9191/proxy/ts/stream/cc", resolution = 1),
            LiveVariant(22, "SD", "http://d.example.invalid:9191/proxy/ts/stream/dd", resolution = 0),
        )
    }
}
