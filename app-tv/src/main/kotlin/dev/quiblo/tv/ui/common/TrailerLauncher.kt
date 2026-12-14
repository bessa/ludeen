package dev.quiblo.tv.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import dev.quiblo.tv.R

/**
 * Plays a YouTube trailer in SmartTube, or in whatever else on the television opens YouTube
 * links when SmartTube is not there (Ludeen).
 *
 * Tried package by package rather than looked up first: a lookup needs a `<queries>` entry per
 * package on Android 11+, while starting an intent addressed to a package does not.
 */
fun Context.playTrailer(youtubeId: String) {
    val uri = Uri.parse("https://www.youtube.com/watch?v=$youtubeId")
    val targets = SMARTTUBE_PACKAGES.map { Intent(Intent.ACTION_VIEW, uri).setPackage(it) } +
        Intent(Intent.ACTION_VIEW, uri)
    for (intent in targets) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
            // Not installed; the next one.
        } catch (_: SecurityException) {
            // Installed but not willing to be started from here; the next one.
        }
    }
    Toast.makeText(this, R.string.tv_detail_trailer_no_app, Toast.LENGTH_LONG).show()
}

/** SmartTube's builds, stable first, as they have been published over the years. */
private val SMARTTUBE_PACKAGES = listOf(
    "org.smarttube.stable",
    "org.smarttube.beta",
    "com.teamsmart.videomanager.tv",
    "com.liskovsoft.smarttubetv.beta",
    "com.liskovsoft.smarttubetv",
)
