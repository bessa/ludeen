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

package dev.quiblo.tv.remote

import dev.quiblo.core.media.PlayerController
import dev.quiblo.core.model.Channel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Where the debugging server meets the screens (Ludeen).
 *
 * The server runs on its own thread and knows nothing about Compose; the screens know nothing
 * about sockets. The player says what it is playing here while it is on screen, and the shell
 * listens here for channels the server was asked to open.
 */
class LudeenDebugBridge {

    /** The player on screen, or null when nothing is. */
    @Volatile
    var session: PlayerSession? = null
        private set

    private val _openChannel = MutableSharedFlow<Channel>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Channels the server was asked to play. The shell opens each one as if it were chosen. */
    val openChannel: SharedFlow<Channel> = _openChannel.asSharedFlow()

    fun attach(session: PlayerSession) {
        this.session = session
    }

    /** Only lets go of [session] if it is still the one on screen: the next player may be up already. */
    fun detach(session: PlayerSession) {
        if (this.session === session) this.session = null
    }

    fun requestOpen(channel: Channel): Boolean = _openChannel.tryEmit(channel)
}

/**
 * The player on screen, as the server sees it.
 *
 * @property kind `live`, `movie` or `episode`.
 * @property channel the live channel, when [kind] is live.
 * @property zap moves along the live list; does nothing for a film.
 * @property queueSize how many channels Up and Down walk through.
 */
class PlayerSession(
    val controller: PlayerController,
    val kind: String,
    val title: String,
    val channel: Channel?,
    val queueSize: Int,
    val zap: (Int) -> Unit,
)
