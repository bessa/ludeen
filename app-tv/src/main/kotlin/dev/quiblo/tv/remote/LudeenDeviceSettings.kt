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

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/**
 * What this television keeps for itself (Ludeen): the remote debugging switch and its token.
 *
 * Shared preferences rather than the profile-scoped store, on purpose. A debugging port belongs to
 * the box, not to whoever is watching, and none of it is worth a schema or a backup entry.
 */
class LudeenDeviceSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _debugEnabled = MutableStateFlow(prefs.getBoolean(KEY_DEBUG, false))

    /** Whether the debugging server is meant to be listening. Off until switched on in Settings. */
    val debugEnabled: StateFlow<Boolean> = _debugEnabled.asStateFlow()

    /**
     * The secret a debugging client sends with every request.
     *
     * Made the first time it is asked for and kept, so a script written against this box keeps
     * working across restarts. Switching debugging off and on again does not change it.
     */
    val debugToken: String
        get() = prefs.getString(KEY_TOKEN, null) ?: newToken().also {
            prefs.edit().putString(KEY_TOKEN, it).apply()
        }

    fun setDebugEnabled(enabled: Boolean) {
        _debugEnabled.value = enabled
        prefs.edit().putBoolean(KEY_DEBUG, enabled).apply()
    }

    private fun newToken(): String {
        val random = SecureRandom()
        return (1..TOKEN_LENGTH).map { TOKEN_ALPHABET[random.nextInt(TOKEN_ALPHABET.length)] }.joinToString("")
    }

    private companion object {
        const val FILE = "ludeen_device"
        const val KEY_DEBUG = "debug_server"
        const val KEY_TOKEN = "debug_token"
        const val TOKEN_LENGTH = 10

        // No 0/O or 1/l/I: it is read off a television and typed on a laptop.
        const val TOKEN_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
    }
}
