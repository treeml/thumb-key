package com.nightshift.tracker.data

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.InstanceCreator
import androidx.room.withTransaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes a full-database JSON snapshot after every committed save.
 *
 * Bursts of writes (typing) coalesce into one snapshot ~1.5 s after the last
 * write — the Room commit itself is still immediate and per-keystroke; only
 * the redundant re-serialisation is coalesced. Snapshots are written
 * atomically (temp file + rename) to both filesDir/backups and the
 * app-specific external dir, with the latest plus 10 rotating copies.
 * Neither location is subject to cache eviction.
 */
class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val scope: CoroutineScope,
) {
    /**
     * Every record type is built through its real constructor before the JSON
     * is poured into it.
     *
     * Left to itself Gson allocates these without running a constructor, so a
     * field the file does not mention is not given its default — it is left
     * null, in a column that does not allow null, and the restore fails. Every
     * backup written before a column existed lacks that column, so each new
     * field would otherwise have made all earlier backups unrestorable.
     * Starting from a constructed instance means a missing field simply keeps
     * its default.
     */
    private val gson: Gson =
        GsonBuilder()
            .setPrettyPrinting()
            .registerTypeAdapter(Shift::class.java, InstanceCreator<Shift> { Shift(id = "", label = "", startedAt = 0L) })
            .registerTypeAdapter(Bed::class.java, InstanceCreator<Bed> { Bed(id = "", shiftId = "", label = "", createdAt = 0L) })
            .registerTypeAdapter(Job::class.java, InstanceCreator<Job> { Job(id = "", shiftId = "", createdAt = 0L) })
            .registerTypeAdapter(Review::class.java, InstanceCreator<Review> { Review(id = "", shiftId = "", createdAt = 0L) })
            .registerTypeAdapter(
                WardRound::class.java,
                InstanceCreator<WardRound> { WardRound(id = "", shiftId = "", createdAt = 0L) },
            ).registerTypeAdapter(
                ProcedureLog::class.java,
                InstanceCreator<ProcedureLog> { ProcedureLog(id = "", name = "", performedAt = 0L) },
            ).registerTypeAdapter(
                LearningItem::class.java,
                InstanceCreator<LearningItem> { LearningItem(id = "", question = "", createdAt = 0L) },
            ).registerTypeAdapter(
                Photo::class.java,
                InstanceCreator<Photo> { Photo(id = "", ownerId = "", fileName = "", createdAt = 0L) },
            ).create()
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    /** When the automatic backup last wrote successfully; null if it never has. */
    val lastSnapshotAt = MutableStateFlow<Long?>(null)

    /**
     * True when the most recent attempt to write the automatic backup failed.
     *
     * A failure here used to be swallowed without a trace, which is the worst
     * property a backup can have: it would only have been found on the day it
     * was needed.
     */
    val lastSnapshotFailed = MutableStateFlow(false)

    init {
        scope.launch(Dispatchers.IO) {
            // What is already on disk from earlier sessions.
            lastSnapshotAt.value =
                runCatching {
                    backupDirs()
                        .map { File(it, "nightshift-backup-latest.json") }
                        .filter { it.exists() }
                        .maxOfOrNull { it.lastModified() }
                }.getOrNull()
            for (unused in kick) {
                delay(1500) // coalesce bursts; CONFLATED channel merges kicks
                runCatching { writeSnapshot() }
                    .onSuccess {
                        lastSnapshotAt.value = System.currentTimeMillis()
                        lastSnapshotFailed.value = false
                    }.onFailure { lastSnapshotFailed.value = true }
            }
        }
    }

    /** Call after every successful mutation. Never blocks the caller. */
    fun scheduleBackup() {
        kick.trySend(Unit)
    }

    suspend fun currentJson(): String {
        val payload =
            BackupPayload(
                exportedAt = System.currentTimeMillis(),
                shifts = db.shiftDao().allOnce(),
                jobs = db.jobDao().allOnce(),
                reviews = db.reviewDao().allOnce(),
                rounds = db.wardRoundDao().allOnce(),
                beds = db.bedDao().allOnce(),
                procedures = db.procedureDao().allOnce(),
                learning = db.learningDao().allOnce(),
                photos = db.photoDao().allOnce(),
            )
        return gson.toJson(payload)
    }

    private suspend fun writeSnapshot() {
        val json = currentJson()
        for (dir in backupDirs()) {
            atomicWrite(File(dir, "nightshift-backup-latest.json"), json)
            atomicWrite(File(dir, "nightshift-backup-${stamp.format(Date())}.json"), json)
            rotate(dir)
        }
    }

    private fun backupDirs(): List<File> =
        buildList {
            add(File(context.filesDir, "backups").apply { mkdirs() })
            context.getExternalFilesDir(null)?.let {
                add(File(it, "backups").apply { mkdirs() })
            }
        }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            // Rename across a stale target can fail on some filesystems.
            target.delete()
            tmp.renameTo(target)
        }
    }

    /**
     * Thin out old snapshots without losing the ability to go back a day.
     *
     * This used to keep the ten most recent files, full stop. Snapshots are
     * stamped to the second and written 1.5 s after any edit, so ten of them
     * covered about ten edits — minutes of a shift. A mistake noticed the next
     * morning had nothing left to recover from, which makes the whole backup
     * a formality.
     *
     * Now: the last ten saves, plus the newest in each of the last 24 hours,
     * plus the newest on each of the last 14 days. Still small (these are
     * text files), but it can actually answer "put it back to before my
     * shift".
     */
    private fun rotate(dir: File) {
        val dated =
            dir
                .listFiles { f -> f.name.startsWith("nightshift-backup-2") && f.extension == "json" }
                ?.sortedByDescending { it.name }
                .orEmpty()
        if (dated.isEmpty()) return

        // Names are nightshift-backup-yyyyMMdd-HHmmss.json, so a prefix of the
        // stamp is the hour or the day.
        fun stampOf(file: File) = file.name.removePrefix("nightshift-backup-")
        val keep = LinkedHashSet<File>()
        keep += dated.take(10)
        dated.groupBy { stampOf(it).take(11) }.values.take(24).forEach { keep += it.first() }
        dated.groupBy { stampOf(it).take(8) }.values.take(14).forEach { keep += it.first() }
        dated.filterNot { it in keep }.forEach { it.delete() }
    }

    /** Manual export to a user-chosen SAF location (Downloads, Drive folder, SD). */
    suspend fun exportTo(uri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = currentJson()
                context.contentResolver.openOutputStream(uri, "wt")?.use {
                    it.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Could not open destination")
            }
        }

    /**
     * Import a backup file, replacing current data. A safety snapshot of the
     * pre-import state is written first, so a bad import is itself undoable
     * from the backups folder.
     */
    suspend fun importFrom(uri: Uri): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val text =
                    context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: error("Could not read file")
                val payload = gson.fromJson(text, BackupPayload::class.java)
                require(payload != null && payload.app == "nightshift-tracker") {
                    "Not a Nightshift Tracker backup file"
                }
                // Gson can leave declared-non-null lists null on malformed input.
                @Suppress("USELESS_ELVIS")
                val shifts: List<Shift> = payload.shifts ?: emptyList()

                @Suppress("USELESS_ELVIS")
                val jobs: List<Job> = payload.jobs ?: emptyList()

                @Suppress("USELESS_ELVIS")
                val reviews: List<Review> = payload.reviews ?: emptyList()

                @Suppress("USELESS_ELVIS")
                val rounds: List<WardRound> = payload.rounds ?: emptyList()

                @Suppress("USELESS_ELVIS")
                val beds: List<Bed> = payload.beds ?: emptyList()

                @Suppress("USELESS_ELVIS")
                val procedures: List<ProcedureLog> = payload.procedures ?: emptyList()

                @Suppress("USELESS_ELVIS")
                val learning: List<LearningItem> = payload.learning ?: emptyList()

                // Records only. The image files are not in the JSON — a rotating
                // backup carrying base64 photos would be enormous — so a restore
                // onto this device relinks whatever files are still there, and
                // anywhere else the attachment reads as missing rather than
                // vanishing without trace.
                @Suppress("USELESS_ELVIS")
                val photos: List<Photo> = payload.photos ?: emptyList()

                // Refuse a file that could only make things worse, before
                // anything is touched. An empty backup restores to an empty
                // app, and a record without an id is a damaged file.
                require(
                    shifts.isNotEmpty() || jobs.isNotEmpty() || reviews.isNotEmpty() ||
                        rounds.isNotEmpty() || beds.isNotEmpty() || procedures.isNotEmpty() ||
                        learning.isNotEmpty() || photos.isNotEmpty(),
                ) { "This backup file has nothing in it" }
                require(
                    shifts.all { it.id.isNotBlank() } && jobs.all { it.id.isNotBlank() } &&
                        reviews.all { it.id.isNotBlank() } && rounds.all { it.id.isNotBlank() } &&
                        beds.all { it.id.isNotBlank() } && procedures.all { it.id.isNotBlank() } &&
                        learning.all { it.id.isNotBlank() } && photos.all { it.id.isNotBlank() },
                ) { "This backup file is damaged (a record has no id)" }

                // Safety net before we touch anything.
                for (dir in backupDirs()) {
                    atomicWrite(
                        File(dir, "nightshift-preimport-${stamp.format(Date())}.json"),
                        currentJson(),
                    )
                }

                // All or nothing.
                //
                // The clear-out used to be one transaction and the refill a
                // run of separate writes after it. A restore that failed part
                // way — one bad record was enough — therefore left the app
                // emptied and partly refilled, with the safety copy above as
                // the only way back. Both halves are one transaction now: if
                // anything in it throws, the database is exactly as it was
                // before the restore was started.
                db.withTransaction {
                    val raw = db.openHelper.writableDatabase
                    raw.execSQL("DELETE FROM photos")
                    raw.execSQL("DELETE FROM learning_items")
                    raw.execSQL("DELETE FROM procedures")
                    raw.execSQL("DELETE FROM beds")
                    raw.execSQL("DELETE FROM ward_rounds")
                    raw.execSQL("DELETE FROM reviews")
                    raw.execSQL("DELETE FROM jobs")
                    raw.execSQL("DELETE FROM shifts")
                    shifts.forEach { db.shiftDao().upsert(it) }
                    jobs.forEach { db.jobDao().upsert(it) }
                    reviews.forEach { db.reviewDao().upsert(it) }
                    beds.forEach { db.bedDao().upsert(it) }
                    rounds.forEach { db.wardRoundDao().upsert(it) }
                    procedures.forEach { db.procedureDao().upsert(it) }
                    learning.forEach { db.learningDao().upsert(it) }
                    photos.forEach { db.photoDao().upsert(it) }
                }
                scheduleBackup()
                "Restored ${shifts.size} shifts, ${jobs.size} jobs, ${reviews.size} reviews, " +
                    "${rounds.size} rounds, ${procedures.size} procedures, ${learning.size} questions"
            }
        }
}
