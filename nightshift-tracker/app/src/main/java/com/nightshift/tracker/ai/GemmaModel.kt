package com.nightshift.tracker.ai

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File

/**
 * The Gemma model file: where it lives, and getting it onto the phone.
 *
 * At about 3.7 GB it is far too big for the APK, so Settings offers a one-off
 * download. Android's own DownloadManager does the work: it shows progress in
 * the notification shade, keeps going if the app is closed, resumes after a
 * dropped connection and (by default) waits for Wi-Fi. The download runs in
 * the system's download service, not in this app, so this app's network rules
 * (HTTPS to api.anthropic.com only) are unchanged.
 *
 * The file is model weights only, no patient data. It sits in this app's own
 * external files folder, which Android deletes when the app is uninstalled.
 * The model is Apache-2.0 and the repository is public (no sign-in).
 */
object GemmaModel {
    const val NAME = "Gemma 4 E4B"
    const val FILE = "gemma-4-E4B-it.litertlm"
    const val URL = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/$FILE"

    /** The published file is 3.66 GB; anything much smaller is a broken download. */
    const val MIN_BYTES = 3_000_000_000L
    const val APPROX_GB = "3.7 GB"

    private const val PREFS = "gemma_model"
    private const val KEY_ID = "download_id"

    sealed interface Status {
        data object Missing : Status

        data class Downloading(val done: Long, val total: Long, val waiting: String?) : Status

        data class Ready(val bytes: Long) : Status

        data class Failed(val reason: String) : Status
    }

    private fun dir(context: Context): File? = context.getExternalFilesDir("models")

    fun file(context: Context): File? = dir(context)?.let { File(it, FILE) }

    private fun part(context: Context): File? = dir(context)?.let { File(it, "$FILE.part") }

    fun isReady(context: Context): Boolean = file(context)?.let { it.isFile && it.length() >= MIN_BYTES } == true

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun dm(context: Context) = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun start(context: Context, wifiOnly: Boolean): Status {
        val target = part(context) ?: return Status.Failed("Phone storage isn't available right now.")
        cancel(context)
        target.delete()
        val free = target.parentFile?.usableSpace ?: 0L
        if (free < MIN_BYTES + 500_000_000L) {
            return Status.Failed("Needs about 4.2 GB free; the phone has ${"%.1f".format(free / 1e9)} GB.")
        }
        val request =
            DownloadManager
                .Request(Uri.parse(URL))
                .setTitle("$NAME for Nightshift")
                .setDescription("On-phone privacy scrub model ($APPROX_GB)")
                .setDestinationUri(Uri.fromFile(target))
                .setAllowedOverMetered(!wifiOnly)
                .setAllowedOverRoaming(false)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val id = dm(context).enqueue(request)
        prefs(context).edit().putLong(KEY_ID, id).apply()
        return Status.Downloading(0, -1, null)
    }

    fun cancel(context: Context) {
        val id = prefs(context).getLong(KEY_ID, -1)
        if (id >= 0) runCatching { dm(context).remove(id) }
        prefs(context).edit().remove(KEY_ID).apply()
        part(context)?.delete()
    }

    fun delete(context: Context) {
        cancel(context)
        GemmaScrubber.release()
        file(context)?.delete()
    }

    /**
     * Where things stand. Polled by Settings; also finishes a completed download
     * by renaming the .part file once it is the right size.
     */
    fun status(context: Context): Status {
        val id = prefs(context).getLong(KEY_ID, -1)
        if (id < 0) {
            val f = file(context)
            return if (f != null && f.isFile && f.length() >= MIN_BYTES) Status.Ready(f.length()) else Status.Missing
        }
        val cursor = runCatching { dm(context).query(DownloadManager.Query().setFilterById(id)) }.getOrNull()
        cursor.use { c ->
            if (c == null || !c.moveToFirst()) {
                prefs(context).edit().remove(KEY_ID).apply()
                return Status.Failed("The download was cancelled.")
            }
            val state = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            return when (state) {
                DownloadManager.STATUS_SUCCESSFUL -> finish(context)
                DownloadManager.STATUS_FAILED -> {
                    cancel(context)
                    Status.Failed(failText(reason))
                }
                DownloadManager.STATUS_PAUSED -> Status.Downloading(done, total, pausedText(reason))
                DownloadManager.STATUS_PENDING -> Status.Downloading(done, total, "Waiting to start")
                else -> Status.Downloading(done, total, null)
            }
        }
    }

    private fun finish(context: Context): Status {
        prefs(context).edit().remove(KEY_ID).apply()
        val p = part(context)
        val f = file(context)
        if (p == null || f == null || !p.isFile) return Status.Failed("The downloaded file is missing.")
        if (p.length() < MIN_BYTES) {
            p.delete()
            return Status.Failed("The download was incomplete (${p.length() / 1_000_000} MB).")
        }
        f.delete()
        if (!p.renameTo(f)) return Status.Failed("Couldn't move the downloaded file into place.")
        return Status.Ready(f.length())
    }

    private fun pausedText(reason: Int) =
        when (reason) {
            DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Paused until Wi-Fi"
            DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Paused: no connection"
            DownloadManager.PAUSED_WAITING_TO_RETRY -> "Paused: retrying"
            else -> "Paused"
        }

    private fun failText(reason: Int) =
        when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough free space on the phone."
            DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_UNHANDLED_HTTP_CODE ->
                "The model server didn't send the file (code $reason)."
            DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "The model server redirected too many times."
            DownloadManager.ERROR_CANNOT_RESUME -> "The download couldn't resume. Try again."
            else -> "The download failed (code $reason). Try again."
        }
}
