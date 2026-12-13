package com.nightshift.tracker.data

import android.content.Context
import com.nightshift.tracker.alarm.Nudges
import com.nightshift.tracker.alarm.TimerAlarms
import kotlinx.coroutines.CoroutineScope
import java.util.UUID

/**
 * Single write path for the whole app. Every method commits to Room
 * immediately and then schedules the JSON auto-backup — there is no other
 * way to mutate state, so nothing ever exists only in memory.
 */
class Repository(
    private val context: Context,
    val db: AppDatabase,
    scope: CoroutineScope,
) {
    val backup = BackupManager(context, db, scope)

    val shiftDao get() = db.shiftDao()
    val jobDao get() = db.jobDao()
    val reviewDao get() = db.reviewDao()
    val wardRoundDao get() = db.wardRoundDao()
    val bedDao get() = db.bedDao()
    val procedureDao get() = db.procedureDao()
    val learningDao get() = db.learningDao()
    val photoDao get() = db.photoDao()

    private suspend fun <T> commit(block: suspend () -> T): T {
        val result = block()
        backup.scheduleBackup()
        return result
    }

    suspend fun startShift(label: String, pod: Pod? = null): Shift =
        commit {
            val shift =
                Shift(
                    id = UUID.randomUUID().toString(),
                    label = label,
                    startedAt = System.currentTimeMillis(),
                    pod = pod?.name.orEmpty(),
                    teams = pod?.teams.orEmpty().joinToString("\n"),
                )
            shiftDao.upsert(shift)
            shift
        }

    suspend fun archiveShift(shift: Shift) =
        commit {
            // Kill any live alarms on this shift before it leaves the board —
            // nothing is worse than a finished shift waking you at 0400.
            jobDao.forShiftOnce(shift.id).forEach { job ->
                Nudges.cancelAll(context, job.id)
                if (job.timerEndAt != null) {
                    TimerAlarms.cancel(context, job.id)
                    jobDao.update(job.copy(timerEndAt = null))
                }
            }
            reviewDao.forShiftOnce(shift.id).forEach { review ->
                if (review.remindAt != null) {
                    TimerAlarms.cancel(context, review.id)
                    reviewDao.upsert(review.copy(remindAt = null))
                }
            }
            // Review and round photos do not outlive the shift they were taken on.
            // Job photos (imports) go to the Photos archive instead, on this phone
            // only, because Grae asked to be able to look back at them; he can
            // delete them from the archive at any time.
            val owners =
                (
                    reviewDao.forShiftOnce(shift.id).map { it.id } +
                        wardRoundDao.forShiftOnce(shift.id).map { it.id }
                ).toSet()
            photoDao.allOnce().filter { it.ownerId in owners }.forEach { photo ->
                PhotoStore.delete(context, photo.fileName)
                photoDao.delete(photo.id)
            }
            shiftDao.upsert(shift.copy(archived = true, archivedAt = System.currentTimeMillis()))
        }

    suspend fun deleteShiftCascade(shift: Shift): ShiftSnapshot =
        commit {
            val reviews = reviewDao.forShiftOnce(shift.id)
            val rounds = wardRoundDao.forShiftOnce(shift.id)
            val jobs = jobDao.forShiftOnce(shift.id)
            // Archived job photos go with their shift, and come back on Undo.
            val owners = (reviews.map { it.id } + rounds.map { it.id } + jobs.map { it.id }).toSet()
            val snapshot =
                ShiftSnapshot(
                    shift = shift,
                    jobs = jobs,
                    reviews = reviews,
                    rounds = rounds,
                    beds = bedDao.forShiftOnce(shift.id),
                    photos = photoDao.allOnce().filter { it.ownerId in owners },
                )
            snapshot.jobs.forEach {
                if (it.timerEndAt != null) TimerAlarms.cancel(context, it.id)
                jobDao.delete(it.id)
            }
            snapshot.reviews.forEach {
                if (it.remindAt != null) TimerAlarms.cancel(context, it.id)
                reviewDao.delete(it.id)
            }
            snapshot.rounds.forEach { wardRoundDao.delete(it.id) }
            snapshot.beds.forEach { bedDao.delete(it.id) }
            snapshot.photos.forEach { photoDao.delete(it.id) }
            shiftDao.delete(shift.id)
            snapshot
        }

    suspend fun restoreShiftCascade(data: ShiftSnapshot) =
        commit {
            shiftDao.upsert(data.shift)
            data.beds.forEach { bedDao.upsert(it) }
            val now = System.currentTimeMillis()
            data.jobs.forEach { job ->
                jobDao.upsert(job)
                job.timerEndAt?.let { if (it > now) TimerAlarms.schedule(context, job.id, job.text, it) }
            }
            data.reviews.forEach { review ->
                reviewDao.upsert(review)
                review.remindAt?.let {
                    if (it > now) {
                        val who = review.patientName.ifBlank { "Bed " + review.bed }
                        TimerAlarms.schedule(context, review.id, "Review: " + who, it)
                    }
                }
            }
            data.rounds.forEach { wardRoundDao.upsert(it) }
            data.photos.forEach { photoDao.upsert(it) }
        }

    // ---- Beds ----

    /**
     * The bed named by a captured line, created if this is the first time it
     * has been mentioned. Beds are no longer something you sit down and enter —
     * they appear as a side effect of writing the job, which is the only way
     * anyone was ever going to keep them accurate.
     *
     * Matching is case-insensitive so "b12" and "B12" are one bed. Details only
     * ever fill blanks: a later line that omits the MRN must not erase it.
     */
    suspend fun ensureBed(
        shiftId: String,
        label: String,
        patient: String = "",
        mrn: String = "",
    ): Bed =
        commit {
            val wanted = label.trim()
            val existing =
                bedDao.forShiftOnce(shiftId).firstOrNull { it.label.equals(wanted, ignoreCase = true) }
            val bed =
                existing?.copy(
                    patientName = existing.patientName.ifBlank { patient.trim() },
                    mrn = existing.mrn.ifBlank { mrn.trim() },
                ) ?: Bed(
                    id = UUID.randomUUID().toString(),
                    shiftId = shiftId,
                    label = wanted,
                    patientName = patient.trim(),
                    mrn = mrn.trim(),
                    createdAt = System.currentTimeMillis(),
                )
            bedDao.upsert(bed)
            bed
        }

    /**
     * Change one thing about a bed, against the row as it is RIGHT NOW.
     *
     * The previous API took a whole Bed and wrote it. Every caller therefore
     * had to hold a copy of the bed, and a screen that held a stale copy wrote
     * its stale fields back over newer ones — which is exactly how editing a
     * bed label silently erased the MRN typed into the same dialog a moment
     * earlier. Taking a transform instead means a write can only ever carry
     * the field it meant to change; nothing else can ride along behind it.
     */
    suspend fun editBed(bedId: String, change: (Bed) -> Bed) =
        commit {
            val current = bedDao.byId(bedId)
            if (current != null) {
                val updated = change(current)
                bedDao.upsert(updated)
                // Renaming rewrites the label on its jobs, so notes stay truthful.
                if (updated.label != current.label) {
                    jobDao.forBedOnce(bedId).forEach { job ->
                        if (job.bed != updated.label) jobDao.update(job.copy(bed = updated.label))
                    }
                }
            }
        }

    /**
     * Deleting a bed keeps its jobs — they fall back to unassigned rather than
     * disappearing with the container. Losing work to a mis-tap is the one
     * thing this app must never do.
     */
    suspend fun deleteBed(bed: Bed): List<Job> =
        commit {
            val orphaned = jobDao.forBedOnce(bed.id)
            orphaned.forEach { jobDao.update(it.copy(bedId = null)) }
            bedDao.delete(bed.id)
            orphaned
        }

    suspend fun restoreBed(bed: Bed, jobs: List<Job>) =
        commit {
            bedDao.upsert(bed)
            jobs.forEach { jobDao.update(it.copy(bedId = bed.id, bed = bed.label)) }
        }

    suspend fun addJob(shiftId: String): Job =
        commit {
            val job = Job(id = UUID.randomUUID().toString(), shiftId = shiftId, createdAt = System.currentTimeMillis())
            jobDao.upsert(job)
            job
        }

    suspend fun updateJob(job: Job) = commit { jobDao.update(job) }

    // ---- Pods and teams ----

    /** Set or change the pod of a shift already under way, against the live row. */
    suspend fun setShiftPod(shiftId: String, pod: Pod?) =
        commit {
            val current = shiftDao.byId(shiftId)
            if (current != null) {
                shiftDao.upsert(
                    current.copy(
                        pod = pod?.name.orEmpty(),
                        teams = pod?.teams.orEmpty().joinToString("\n"),
                    ),
                )
            }
        }

    /** "b56", "Bed 56" and "56" are the same bed when matching by label. */
    private fun bedKey(label: String): String {
        val trimmed = label.trim().lowercase().removePrefix("bed").trim()
        return if (trimmed.length > 1 && trimmed[0] == 'b' && trimmed[1].isDigit()) trimmed.drop(1) else trimmed
    }

    /**
     * The team a bed's patient is under, if anything on that bed says so.
     *
     * A patient belongs to one team, so the newest job or review on the bed
     * that names a team answers for the bed.
     */
    suspend fun teamForBed(shiftId: String, bed: String): String {
        val key = bedKey(bed)
        if (key.isEmpty()) return ""
        val fromJobs =
            jobDao.forShiftOnce(shiftId)
                .filter { it.team.isNotBlank() && bedKey(it.bed) == key }
                .map { it.createdAt to it.team }
        val fromReviews =
            reviewDao.forShiftOnce(shiftId)
                .filter { it.team.isNotBlank() && bedKey(it.bed) == key }
                .map { it.createdAt to it.team }
        return (fromJobs + fromReviews).maxByOrNull { it.first }?.second.orEmpty()
    }

    /**
     * Everything else on the same bed that has no team yet takes this one.
     *
     * Blanks only. A team somebody chose is never overwritten by a team chosen
     * for a different item, and clearing a team clears that one item alone.
     */
    private suspend fun fillTeam(shiftId: String, bed: String, team: String) {
        val key = bedKey(bed)
        if (key.isEmpty() || team.isBlank()) return
        jobDao.forShiftOnce(shiftId)
            .filter { it.team.isBlank() && bedKey(it.bed) == key }
            .forEach { jobDao.update(it.copy(team = team)) }
        reviewDao.forShiftOnce(shiftId)
            .filter { it.team.isBlank() && bedKey(it.bed) == key }
            .forEach { reviewDao.upsert(it.copy(team = team)) }
    }

    suspend fun setJobTeam(jobId: String, team: String) =
        commit {
            val current = jobDao.byId(jobId)
            if (current != null) {
                jobDao.update(current.copy(team = team))
                fillTeam(current.shiftId, current.bed, team)
            }
        }

    suspend fun setReviewTeam(shiftId: String, reviewId: String, team: String) =
        commit {
            val current = reviewDao.forShiftOnce(shiftId).firstOrNull { it.id == reviewId }
            if (current != null) {
                reviewDao.upsert(current.copy(team = team))
                fillTeam(shiftId, current.bed, team)
            }
        }

    /**
     * Add text to the end of a task, against the row as it is right now.
     *
     * Scanning a chart takes seconds with the camera in front of the app, and
     * whatever copy of the job the screen was holding when the shutter opened
     * is not to be trusted by the time the text comes back. So this re-reads
     * the row and appends, rather than writing a remembered one back.
     */
    suspend fun appendJobText(jobId: String, addition: String) =
        commit {
            val current = jobDao.byId(jobId)
            if (current != null && addition.isNotBlank()) {
                val merged =
                    if (current.text.isBlank()) {
                        addition
                    } else {
                        current.text.trimEnd() + "\n" + addition
                    }
                jobDao.update(current.copy(text = merged))
            }
        }

    /** Done: hide from the active list; kill any running timer with it. */
    suspend fun completeJob(job: Job) =
        commit {
            Nudges.cancelAll(context, job.id)
            if (job.timerEndAt != null) TimerAlarms.cancel(context, job.id)
            jobDao.update(job.copy(status = 2, timerEndAt = null))
        }

    suspend fun deleteJob(job: Job) =
        commit {
            Nudges.cancelAll(context, job.id)
            if (job.timerEndAt != null) TimerAlarms.cancel(context, job.id)
            jobDao.delete(job.id)
        }

    /** Undo restore: same id + createdAt puts it back in its original sort position. */
    suspend fun restoreJob(job: Job) =
        commit {
            jobDao.upsert(job)
            // The alarm follows the restored row: on if it had a future time, off if not.
            val end = job.timerEndAt
            if (end != null && end > System.currentTimeMillis() && job.status != 2) {
                TimerAlarms.schedule(context, job.id, job.text, end)
                Nudges.scheduleDue(context, job.id, end)
            } else {
                TimerAlarms.cancel(context, job.id)
                Nudges.cancelDue(context, job.id)
            }
        }

    /** Undo for several jobs at once, such as a tidy. */
    suspend fun restoreJobs(jobs: List<Job>) = jobs.forEach { restoreJob(it) }

    suspend fun setJobTimer(job: Job, endAt: Long?) =
        commit {
            if (endAt == null) {
                TimerAlarms.cancel(context, job.id)
                Nudges.cancelDue(context, job.id)
            } else {
                TimerAlarms.schedule(context, job.id, job.text, endAt)
                Nudges.scheduleDue(context, job.id, endAt)
            }
            jobDao.update(job.copy(timerEndAt = endAt))
        }

    suspend fun addReview(shiftId: String): Review =
        commit {
            val review = Review(id = UUID.randomUUID().toString(), shiftId = shiftId, createdAt = System.currentTimeMillis())
            reviewDao.upsert(review)
            review
        }

    suspend fun updateReview(review: Review) = commit { reviewDao.upsert(review) }

    /** Done: park it in the Completed drawer, and stop it alarming. */
    suspend fun completeReview(review: Review) =
        commit {
            if (review.remindAt != null) TimerAlarms.cancel(context, review.id)
            reviewDao.upsert(review.copy(done = true, remindAt = null))
        }

    suspend fun setReviewReminder(review: Review, at: Long?) =
        commit {
            if (at == null) {
                TimerAlarms.cancel(context, review.id)
            } else {
                val who = review.patientName.ifBlank { "Bed ${review.bed}" }
                TimerAlarms.schedule(context, review.id, "Review: $who", at)
            }
            reviewDao.upsert(review.copy(remindAt = at))
        }

    suspend fun deleteReview(review: Review) =
        commit {
            if (review.remindAt != null) TimerAlarms.cancel(context, review.id)
            photoDao.forOwnerOnce(review.id).forEach { photoDao.delete(it.id) }
            reviewDao.delete(review.id)
        }

    suspend fun restoreReview(review: Review) =
        commit {
            reviewDao.upsert(review)
            review.remindAt?.let { at ->
                if (at > System.currentTimeMillis()) {
                    val who = review.patientName.ifBlank { "Bed " + review.bed }
                    TimerAlarms.schedule(context, review.id, "Review: " + who, at)
                }
            }
        }

    suspend fun addRound(shiftId: String): WardRound =
        commit {
            val round =
                WardRound(id = UUID.randomUUID().toString(), shiftId = shiftId, createdAt = System.currentTimeMillis())
            wardRoundDao.upsert(round)
            round
        }

    suspend fun updateRound(round: WardRound) = commit { wardRoundDao.upsert(round) }

    suspend fun deleteRound(round: WardRound) =
        commit {
            photoDao.forOwnerOnce(round.id).forEach { photoDao.delete(it.id) }
            wardRoundDao.delete(round.id)
        }

    suspend fun restoreRound(round: WardRound) = commit { wardRoundDao.upsert(round) }

    suspend fun updateShift(shift: Shift) = commit { shiftDao.upsert(shift) }

    suspend fun recordBreak(shift: Shift) =
        commit { shiftDao.upsert(shift.copy(lastBreakAt = System.currentTimeMillis())) }

    // ---- Procedure logbook (survives shift archiving and deletion) ----

    suspend fun logProcedure(
        name: String,
        supervision: String,
        outcome: String,
        notes: String,
        shiftId: String?,
    ): ProcedureLog =
        commit {
            val entry =
                ProcedureLog(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    supervision = supervision,
                    outcome = outcome,
                    notes = notes,
                    shiftId = shiftId,
                    performedAt = System.currentTimeMillis(),
                )
            procedureDao.upsert(entry)
            entry
        }

    suspend fun updateProcedure(entry: ProcedureLog) = commit { procedureDao.upsert(entry) }

    suspend fun deleteProcedure(entry: ProcedureLog) = commit { procedureDao.delete(entry.id) }

    suspend fun restoreProcedure(entry: ProcedureLog) = commit { procedureDao.upsert(entry) }

    // ---- Learning questions ----

    suspend fun addLearning(
        question: String,
        context: String,
        shiftId: String?,
    ): LearningItem =
        commit {
            val item =
                LearningItem(
                    id = UUID.randomUUID().toString(),
                    question = question,
                    context = context,
                    shiftId = shiftId,
                    createdAt = System.currentTimeMillis(),
                )
            learningDao.upsert(item)
            item
        }

    suspend fun updateLearning(item: LearningItem) = commit { learningDao.upsert(item) }

    suspend fun deleteLearning(item: LearningItem) = commit { learningDao.delete(item.id) }

    suspend fun restoreLearning(item: LearningItem) = commit { learningDao.upsert(item) }

    // ---- Photos ----

    /**
     * Record a photo the camera has already written into app-private storage.
     * The file is shrunk here rather than at capture time so the camera app
     * hands control back immediately.
     */
    suspend fun addPhoto(ownerId: String, fileName: String): Photo =
        commit {
            PhotoStore.compress(context, fileName)
            val photo =
                Photo(
                    id = UUID.randomUUID().toString(),
                    ownerId = ownerId,
                    fileName = fileName,
                    createdAt = System.currentTimeMillis(),
                )
            photoDao.upsert(photo)
            photo
        }

    suspend fun updatePhoto(photo: Photo) = commit { photoDao.upsert(photo) }

    /**
     * Drop the row now, leave the file for the sweeper.
     *
     * Undo has to be able to put the picture back, and it cannot do that if the
     * bytes went with the row. PhotoStore.sweepOrphans clears anything still
     * unreferenced a day later.
     */
    suspend fun deletePhoto(photo: Photo) = commit { photoDao.delete(photo.id) }

    suspend fun restorePhoto(photo: Photo) = commit { photoDao.upsert(photo) }

    /** Deletes the photos, files and all, for good. Used by "Delete archive". */
    suspend fun deletePhotosForGood(photos: List<Photo>) =
        commit {
            photos.forEach {
                PhotoStore.delete(context, it.fileName)
                photoDao.delete(it.id)
            }
        }
}
