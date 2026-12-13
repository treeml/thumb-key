package com.nightshift.tracker.ui

import android.content.Context
import com.google.gson.Gson
import com.nightshift.tracker.data.Job
import java.io.File

/**
 * Undo for the whole shift, kept on disk so it survives leaving the screen,
 * the phone killing the app, and restarts. One small file per shift in the
 * app's no-backup folder: private to the app, never in a cloud backup. It is
 * deleted at End shift. Not in the database, so no schema change and nothing
 * an update can touch.
 */
internal object UndoStore {
    data class Step(
        val label: String = "",
        val jobs: List<Job> = emptyList(),
        val created: List<String> = emptyList(),
    )

    data class Saved(
        val steps: List<Step> = emptyList(),
        /** Each job as it was before the first Tidy of the shift. */
        val beforeTidy: Map<String, Job> = emptyMap(),
    )

    // What is read back: Gson leaves anything missing null, so everything here may be.
    private data class RawStep(val label: String?, val jobs: List<Job>?, val created: List<String>?)

    private data class Raw(val steps: List<RawStep>?, val beforeTidy: Map<String, Job>?)

    private val gson = Gson()

    private fun dir(context: Context) = File(context.noBackupFilesDir, "undo")

    private fun file(context: Context, shiftId: String) = File(dir(context), "$shiftId.json")

    fun load(context: Context, shiftId: String): Saved {
        // Anything left from an earlier shift is not wanted.
        dir(context).listFiles()?.filter { it.name != "$shiftId.json" }?.forEach { it.delete() }
        val f = file(context, shiftId)
        if (!f.exists()) return Saved()
        val raw = runCatching { gson.fromJson(f.readText(), Raw::class.java) }.getOrNull() ?: return Saved()
        return Saved(
            steps = raw.steps.orEmpty().map { s -> Step(s.label.orEmpty(), s.jobs.orEmpty(), s.created.orEmpty()) },
            beforeTidy = raw.beforeTidy.orEmpty(),
        )
    }

    fun save(context: Context, shiftId: String, saved: Saved) {
        runCatching {
            dir(context).mkdirs()
            val f = file(context, shiftId)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(gson.toJson(saved))
            tmp.renameTo(f)
        }
    }

    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }
}
