package dev.quiblo.tv.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import dev.quiblo.tv.R

/**
 * Plays a YouTube trailer in SmartTube (Ludeen). SmartTube only: the televisions this is for have
 * no YouTube app, and anything else that takes the link is a browser.
 *
 * Tried package by package rather than looked up first: a lookup needs a `<queries>` entry per
 * package on Android 11+, while starting an intent addressed to a package does not.
 */
fun Context.playTrailer(youtubeId: String) =
    openInSmartTube(Uri.parse("https://www.youtube.com/watch?v=$youtubeId"))

/** Opens SmartTube's search on [query], for a film nobody named a trailer for (Ludeen). */
fun Context.searchTrailer(query: String) =
    openInSmartTube(Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query)))

private fun Context.openInSmartTube(uri: Uri) {
    for (pkg in SMARTTUBE_PACKAGES) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
