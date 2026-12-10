package com.nightshift.tracker.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.design.rememberNow
import com.nightshift.tracker.ui.settings.AppSettings
import com.nightshift.tracker.ui.theme.DangerRed
import com.nightshift.tracker.ui.theme.SoonYellow
import com.nightshift.tracker.ui.theme.TextSecondary

/** "just now", "12 min ago", "5 h ago", "3 days ago" — or "never". */
internal fun agoText(at: Long?, now: Long): String {
    if (at == null || at <= 0L) return "never"
    val minutes = (now - at).coerceAtLeast(0L) / 60_000L
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}

/** A copy outside the app older than this is worth a nudge. */
private const val STALE_OUTSIDE_COPY_MS = 3L * 24 * 60 * 60 * 1000

/**
 * Whether the backups are actually happening, in two lines.
 *
 * The automatic backup runs after every change, but it runs silently and it
 * writes into the app's own folders, which Android removes with the app. So
 * there are two different questions — "is the automatic one working" and "is
 * there a copy that would survive the app being uninstalled" — and until now
 * the screen answered neither. A failed automatic backup is said in red, not
 * left to be discovered on the day it is needed.
 */
@Composable
fun BackupStatusLine(
    vm: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val auto by vm.lastAutoBackupAt.collectAsStateWithLifecycle()
    val failed by vm.autoBackupFailed.collectAsStateWithLifecycle()
    val outside by AppSettings.lastExportAt.collectAsStateWithLifecycle()
    val now = rememberNow(30_000L)
    val outsideStale = outside <= 0L || now - outside > STALE_OUTSIDE_COPY_MS

    Column(modifier) {
        Text(
            if (failed) {
                "Automatic backup FAILED — save a copy outside the app now"
            } else {
                "Automatic backup: ${agoText(auto, now)}"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) DangerRed else TextSecondary,
        )
        Text(
            "Copy outside the app: ${agoText(outside, now)}",
            style = MaterialTheme.typography.labelSmall,
            color = if (outsideStale) SoonYellow else TextSecondary,
        )
    }
}
