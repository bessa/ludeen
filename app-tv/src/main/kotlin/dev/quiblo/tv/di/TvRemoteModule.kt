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

package dev.quiblo.tv.di

import dev.quiblo.tv.remote.LudeenDebugBridge
import dev.quiblo.tv.remote.LudeenDebugServer
import dev.quiblo.tv.remote.LudeenDeviceSettings
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

/** The remote debugging server and what it needs (Ludeen). One of each per process. */
val tvRemoteModule: Module = module {
    single { LudeenDeviceSettings(androidContext()) }
    single { LudeenDebugBridge() }
    single {
        LudeenDebugServer(
            context = androidContext(),
            settings = get(),
            bridge = get(),
            channels = get(),
            sources = get(),
            playbackLog = get(),
        )
    }
}
