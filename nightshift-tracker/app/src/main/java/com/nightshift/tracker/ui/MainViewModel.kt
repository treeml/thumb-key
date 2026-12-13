package com.nightshift.tracker.ui

import android.app.Application
import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nightshift.tracker.NightshiftApp
import com.nightshift.tracker.ai.AiFactory
import com.nightshift.tracker.ai.AiPrefs
import com.nightshift.tracker.ai.deidentify
import com.nightshift.tracker.ai.GemmaModel
import com.nightshift.tracker.ai.GemmaScrubber
import com.nightshift.tracker.ai.ImportClient
import com.nightshift.tracker.ai.refineWithGemma
import com.nightshift.tracker.ai.dueAt
import com.nightshift.tracker.ai.importBedLabel
import com.nightshift.tracker.ai.ImportPrefs
import com.nightshift.tracker.ai.ImportResult
import com.nightshift.tracker.ai.LocalFields
import com.nightshift.tracker.ai.LocalIdentity
import com.nightshift.tracker.ai.PLACEHOLDER
import com.nightshift.tracker.ai.Scrubbed
import com.nightshift.tracker.ai.blankWordAt
import com.nightshift.tracker.ai.TidyJob
import com.nightshift.tracker.ai.prepareTidy
import com.nightshift.tracker.ai.restoreLine
import com.nightshift.tracker.ai.tidiedText
import com.nightshift.tracker.ai.tidyUserMessage
import com.nightshift.tracker.alarm.Nudges
import com.nightshift.tracker.ai.TapField
import com.nightshift.tracker.ai.tapValue
import com.nightshift.tracker.ai.wordRangeAt
import com.nightshift.tracker.ai.importUserMessage
import com.nightshift.tracker.ai.inventedPlaceholders
import com.nightshift.tracker.ai.leakCheck
import com.nightshift.tracker.ai.parseIdentity
import com.nightshift.tracker.ai.importConfident
import com.nightshift.tracker.ai.reidentified
import com.nightshift.tracker.ai.reidentify
import com.nightshift.tracker.ai.scrubForImport
import com.nightshift.tracker.data.PhotoStore
import com.nightshift.tracker.ui.capture.scanToTaskText
import com.nightshift.tracker.data.Bed
import com.nightshift.tracker.data.Job
import com.nightshift.tracker.data.LearningItem
import com.nightshift.tracker.data.Photo
import com.nightshift.tracker.data.Pod
import com.nightshift.tracker.data.ProcedureLog
import com.nightshift.tracker.data.Review
import com.nightshift.tracker.data.Shift
import com.nightshift.tracker.data.ShiftSnapshot
import com.nightshift.tracker.data.WardRound
import com.nightshift.tracker.ui.capture.parseCapture
import com.nightshift.tracker.ui.capture.BedUndo
import com.nightshift.tracker.ui.capture.CaptureReceipt
import com.nightshift.tracker.ui.capture.bedLabel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.nightshift.tracker.ui.capture.buildPadButtons
import com.nightshift.tracker.ui.capture.PAD_JOIN
import com.nightshift.tracker.ui.capture.PadStep
import com.nightshift.tracker.ui.capture.padBedLabel
import com.nightshift.tracker.ui.settings.AppSettings
import com.nightshift.tracker.ui.handover.buildHandover
import com.nightshift.tracker.ui.reviews.ReviewTemplate
import com.nightshift.tracker.ui.shift.buildPatientExport
import com.nightshift.tracker.ui.shift.buildShiftExport
import com.nightshift.tracker.ui.rounds.buildRoundNote
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ArchiveSearchHit(
    val shift: Shift,
    val snippet: String,
)

sealed interface Screen {
    data object Home : Screen

    data object ActiveShift : Screen

    data class ArchiveDetail(val shiftId: String) : Screen

    /** Review / tidy / email the notes for the selected beds. */
    data object BatchNotes : Screen

    /** Generated written handover for the oncoming team. */
    data object Handover : Screen

    /** End-of-shift safety net before archiving. */
    data object EndShift : Screen

    /** Procedure logbook + learning questions; lives across shifts. */
    data object Logbook : Screen

    /** Handedness, readability, note tidying. */
    data object Settings : Screen

    /**
     * One job, full screen. Editing used to happen by expanding the card in
     * place, which meant the form was always half under the keyboard and
     * always required scrolling — and scrolling a list you are typing into is
     * how you tap the wrong row.
     */
    data class JobDetail(val jobId: String) : Screen

    /** One review, full screen — a form has no business inside a list. */
    data class ReviewDetail(val reviewId: String) : Screen

    /** Pick a presentation (or type your own) to start a review from. */
    data object NewReview : Screen
}

sealed interface AiState {
    data object Idle : AiState

    data object Running : AiState

    data object Done : AiState

    data class Error(val message: String) : AiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private val repo = (app as NightshiftApp).repository

    val snackbarHostState = SnackbarHostState()

    // Navigation is deliberately shallow: home -> shift, home -> archived detail.
    val screen = MutableStateFlow<Screen>(Screen.Home)

    // Bumped after import/restore so text fields re-seed from the database.
    val dataGeneration = MutableStateFlow(0)

    val activeShift: StateFlow<Shift?> =
        repo.shiftDao.activeShift()
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val archivedShifts: StateFlow<List<Shift>> =
        repo.shiftDao.archivedShifts()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val jobs: StateFlow<List<Job>> =
        activeShift
            .flatMapLatest { shift ->
                if (shift == null) flowOf(emptyList()) else repo.jobDao.forShift(shift.id)
            }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val reviews: StateFlow<List<Review>> =
        activeShift
            .flatMapLatest { shift ->
                if (shift == null) flowOf(emptyList()) else repo.reviewDao.forShift(shift.id)
            }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val beds: StateFlow<List<Bed>> =
        activeShift
            .flatMapLatest { shift ->
                if (shift == null) flowOf(emptyList()) else repo.bedDao.forShift(shift.id)
            }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val rounds: StateFlow<List<WardRound>> =
        activeShift
            .flatMapLatest { shift ->
                if (shift == null) flowOf(emptyList()) else repo.wardRoundDao.forShift(shift.id)
            }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun startShift(label: String, pod: Pod? = null) =
        viewModelScope.launch {
            focusedBed.value = null
            repo.startShift(label, pod)
            AppSettings.setLastPod(getApplication(), pod?.name.orEmpty())
            screen.value = Screen.ActiveShift
        }

    /** Set or change the pod of the shift under way. */
    fun setShiftPod(pod: Pod?) =
        viewModelScope.launch {
            activeShift.value?.let { repo.setShiftPod(it.id, pod) }
            AppSettings.setLastPod(getApplication(), pod?.name.orEmpty())
        }

    fun setJobTeam(jobId: String, team: String) = viewModelScope.launch { repo.setJobTeam(jobId, team) }

    fun setReviewTeam(review: Review, team: String) =
        viewModelScope.launch { repo.setReviewTeam(review.shiftId, review.id, team) }

    /**
     * A new job on a bed takes that bed's team.
     *
     * A patient is under one team, so once anything on the bed has been given
     * a team, the next job written for that bed should not need telling again.
     */
    private suspend fun withTeam(job: Job): Job =
        if (job.team.isNotBlank() || job.bed.isBlank()) {
            job
        } else {
            job.copy(team = repo.teamForBed(job.shiftId, job.bed))
        }

    fun archiveActiveShift() =
        viewModelScope.launch {
            focusedBed.value = null
            activeShift.value?.let { repo.archiveShift(it) }
            // The handover draft belongs to the shift that is now over. It is
            // stamped with that shift's id so it could not have surfaced in the
            // next one anyway, but nothing is served by keeping it on disk.
            AppSettings.clearDraft(getApplication(), DRAFT_HANDOVER)
            handoverText.value = ""
            handoverBuiltFor = null
            preTidyText.value = null
            UndoStore.clear(getApplication())
            undoShiftId = null
            undoSteps.clear()
            beforeTidy.clear()
            undoLabel.value = null
            canRestoreTidy.value = false
            screen.value = Screen.Home
        }

    fun addJob() = viewModelScope.launch { activeShift.value?.let { repo.addJob(it.id) } }

    fun updateJob(job: Job) = viewModelScope.launch { repo.updateJob(job) }

    /**
     * Text read off a photograph, appended to a task.
     *
     * The generation bump is what makes it appear: the job's text field seeds
     * its editing buffer from a key that includes the generation, so without it
     * the new text would be in the database and invisible on screen.
     */
    fun appendScannedText(jobId: String, addition: String) =
        viewModelScope.launch {
            if (addition.isBlank()) return@launch
            repo.appendJobText(jobId, addition)
            bumpGeneration()
        }

    /**
     * Done, with a way back.
     *
     * Swiping is now the only way to finish something, which makes a stray
     * swipe more costly than a stray tap used to be — and the Completed drawer
     * is a recovery, not an undo. restoreJob puts the row back exactly as it
     * was, timer and alarm included.
     */
    fun completeJob(job: Job) =
        viewModelScope.launch {
            rememberForUndo("Job done", listOf(job))
            repo.completeJob(job)
            undoSnackbar("Job done") { repo.restoreJob(job) }
        }

    fun reopenJob(job: Job) = viewModelScope.launch { repo.updateJob(job.copy(status = 1)) }

    fun completeReview(review: Review) =
        viewModelScope.launch {
            repo.completeReview(review)
            undoSnackbar("Review done") { repo.restoreReview(review) }
        }

    fun reopenReview(review: Review) = viewModelScope.launch { repo.updateReview(review.copy(done = false)) }

    fun setJobTimer(job: Job, endAt: Long?) =
        viewModelScope.launch {
            rememberForUndo("Time changed", listOf(job))
            repo.setJobTimer(job, endAt)
        }

    fun deleteJobWithUndo(job: Job) =
        viewModelScope.launch {
            rememberForUndo("Job deleted", listOf(job))
            repo.deleteJob(job)
            undoSnackbar("Job deleted") { repo.restoreJob(job) }
        }

    fun addReview() =
        viewModelScope.launch {
            val shift = activeShift.value ?: return@launch
            screen.value = Screen.ReviewDetail(repo.addReview(shift.id).id)
        }

    fun openReview(review: Review) {
        screen.value = Screen.ReviewDetail(review.id)
    }

    fun openNewReview() {
        screen.value = Screen.NewReview
    }

    /**
     * Starts a review from a presentation template: it fills the reason, the
     * priority and a workup PROMPT list. It never fills findings — a template
     * that pre-writes clinical findings is a lie waiting to be signed.
     */
    fun addReviewFromTemplate(template: ReviewTemplate) =
        viewModelScope.launch {
            val shift = activeShift.value ?: return@launch
            val review = repo.addReview(shift.id)
            repo.updateReview(
                review.copy(
                    reason = template.reason,
                    priority = template.priority,
                    investigations = template.workupPrompt,
                    templateKey = template.label,
                ),
            )
            screen.value = Screen.ReviewDetail(review.id)
        }

    /** Start a review from typed words when no template fits — nothing is lost. */
    fun addReviewWithReason(reason: String) =
        viewModelScope.launch {
            val shift = activeShift.value ?: return@launch
            val review = repo.addReview(shift.id)
            repo.updateReview(review.copy(reason = reason.trim()))
            screen.value = Screen.ReviewDetail(review.id)
        }

    /** Flag for handover, from the board or from the item's own screen. */
    fun toggleHandover(job: Job) = viewModelScope.launch { repo.updateJob(job.copy(handover = !job.handover)) }

    fun toggleHandover(review: Review) =
        viewModelScope.launch { repo.updateReview(review.copy(handover = !review.handover)) }

    /** Push a live or expired timer out by [minutes] without retyping anything. */
    fun snoozeJob(job: Job, minutes: Int) =
        viewModelScope.launch {
            val base = maxOf(System.currentTimeMillis(), job.timerEndAt ?: 0L)
            rememberForUndo("Snoozed", listOf(job))
            repo.setJobTimer(job, base + minutes * 60_000L)
        }

    fun updateReview(review: Review) = viewModelScope.launch { repo.updateReview(review) }

    fun deleteReviewWithUndo(review: Review) =
        viewModelScope.launch {
            repo.deleteReview(review)
            undoSnackbar("Review deleted") { repo.restoreReview(review) }
        }

    // ---- Multi-bed selection and the batch notes screen ----

    val selectedRoundIds = MutableStateFlow<Set<String>>(emptySet())

    /** The working text on the note screen: raw at first, tidied if asked. */
    val batchText = MutableStateFlow("")

    /** What the note screen is showing, used for its title and email subject. */
    val batchSubject = MutableStateFlow("Notes")
    val aiState = MutableStateFlow<AiState>(AiState.Idle)

    /** Set when text came back from the model; cleared once the user ticks it off. */
    val batchNeedsReview = MutableStateFlow(false)

    /**
     * The text as it was before the last thing that replaced all of it — an AI
     * tidy, or a handover rebuild.
     *
     * Tidying used to overwrite the user's own wording with the model's and
     * leave no way back, which meant one tap could cost a note they had
     * written by hand. Null when there is nothing to go back to.
     */
    val preTidyText = MutableStateFlow<String?>(null)

    fun undoBatchTidy() {
        preTidyText.value?.let {
            batchText.value = it
            preTidyText.value = null
            batchNeedsReview.value = false
            aiState.value = AiState.Idle
        }
    }

    fun undoHandoverTidy() {
        preTidyText.value?.let {
            editHandoverText(it)
            preTidyText.value = null
            batchNeedsReview.value = false
            aiState.value = AiState.Idle
        }
    }

    fun toggleRoundSelected(id: String) {
        selectedRoundIds.value =
            selectedRoundIds.value.let { if (id in it) it - id else it + id }
    }

    fun selectAllVisibleRounds() {
        selectedRoundIds.value = rounds.value.filter { !it.seen }.map { it.id }.toSet()
    }

    fun clearRoundSelection() {
        selectedRoundIds.value = emptySet()
    }

    private fun selectedRoundsInOrder(): List<WardRound> =
        rounds.value.filter { it.id in selectedRoundIds.value }

    fun openBatchNotes() {
        val selected = selectedRoundsInOrder()
        if (selected.isEmpty()) return
        openNoteReview(
            text = selected.joinToString("\n\n———\n\n") { buildRoundNote(it).trim() },
            subject = "Ward round notes",
        )
    }

    /** Opens any generated note on the review/tidy/send screen. */
    fun openNoteReview(text: String, subject: String) {
        batchText.value = text
        batchSubject.value = subject
        aiState.value = AiState.Idle
        batchNeedsReview.value = false
        preTidyText.value = null
        screen.value = Screen.BatchNotes
    }

    /**
     * The note screen is regenerated from the selected rounds every time it is
     * opened, so unlike the handover there is nothing here that only exists as
     * typed text — which is why this one is not written to disk.
     */
    fun editBatchText(text: String) {
        batchText.value = text
    }

    fun markBatchReviewed() {
        batchNeedsReview.value = false
    }

    fun hasApiKey(): Boolean = AiPrefs.hasKey(getApplication())

    fun setApiKey(value: String) = AiPrefs.setApiKey(getApplication(), value)

    /**
     * Sends de-identified text to Claude and restores identifiers locally.
     * Names, MRNs and bed numbers never leave the device.
     */
    private suspend fun runTidy(text: String): Result<String> {
        val tidier = AiFactory.create(getApplication())
        if (tidier == null) {
            return Result.failure(
                IllegalStateException(
                    if (AiFactory.AVAILABLE) {
                        "Add your Anthropic API key in Settings first."
                    } else {
                        "Note tidying is not available in this build."
                    },
                ),
            )
        }
        val (payload, deidentifier) = deidentify(text, reviews.value, rounds.value)
        return tidier.tidy(payload).map { deidentifier.reidentify(it) }
    }

    fun tidyCurrentNote() =
        viewModelScope.launch {
            if (batchText.value.isBlank()) return@launch
            aiState.value = AiState.Running
            val before = batchText.value
            runTidy(batchText.value).fold(
                onSuccess = {
                    preTidyText.value = before
                    batchText.value = it
                    batchNeedsReview.value = true
                    aiState.value = AiState.Done
                },
                onFailure = { aiState.value = AiState.Error(it.message ?: "Request failed.") },
            )
        }

    fun tidyHandover() =
        viewModelScope.launch {
            if (handoverText.value.isBlank()) return@launch
            aiState.value = AiState.Running
            val before = handoverText.value
            runTidy(handoverText.value).fold(
                onSuccess = {
                    preTidyText.value = before
                    editHandoverText(it)
                    batchNeedsReview.value = true
                    aiState.value = AiState.Done
                },
                onFailure = { aiState.value = AiState.Error(it.message ?: "Request failed.") },
            )
        }

    // ---- Archive detail & search ----

    data class ArchiveDetail(
        val shift: Shift?,
        val jobs: List<Job>,
        val reviews: List<Review>,
        val rounds: List<WardRound>,
    )

    suspend fun archivedShiftDetail(shiftId: String): ArchiveDetail =
        ArchiveDetail(
            shift = repo.shiftDao.byId(shiftId),
            jobs = repo.jobDao.forShiftOnce(shiftId),
            reviews = repo.reviewDao.forShiftOnce(shiftId),
            rounds = repo.wardRoundDao.forShiftOnce(shiftId),
        )

    /** Free-text search across every archived shift's jobs and reviews. */
    suspend fun searchArchived(query: String): List<ArchiveSearchHit> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val shifts = archivedShifts.value
        val allJobs = repo.jobDao.allOnce().groupBy { it.shiftId }
        val allReviews = repo.reviewDao.allOnce().groupBy { it.shiftId }
        val allRounds = repo.wardRoundDao.allOnce().groupBy { it.shiftId }
        return shifts.mapNotNull { shift ->
            val hits = mutableListOf<String>()
            if (shift.label.lowercase().contains(q)) hits += shift.label
            allJobs[shift.id].orEmpty().forEach { job ->
                listOf(job.text, job.bed).forEach { f ->
                    if (f.lowercase().contains(q)) hits += "Job: $f"
                }
            }
            allReviews[shift.id].orEmpty().forEach { r ->
                listOf(
                    r.bed, r.patientName, r.mrn, r.reason, r.a, r.b, r.c, r.d, r.e,
                    r.investigations, r.impression, r.plan,
                ).forEach { f ->
                    if (f.lowercase().contains(q)) {
                        hits += "Review ${r.patientName.ifBlank { r.bed }}: ${f.take(80)}"
                    }
                }
            }
            allRounds[shift.id].orEmpty().forEach { r ->
                listOf(
                    r.bed, r.patientName, r.mrn, r.dxOp, r.overnight, r.exam, r.results, r.plan,
                ).forEach { f ->
                    if (f.lowercase().contains(q)) {
                        hits += "Round ${r.patientName.ifBlank { r.bed }}: ${f.take(80)}"
                    }
                }
            }
            if (hits.isEmpty()) null else ArchiveSearchHit(shift, hits.first().take(100))
        }
    }

    // ---- Export / import ----

    /** When the automatic backup last wrote, and whether its latest attempt failed. */
    val lastAutoBackupAt: StateFlow<Long?> = repo.backup.lastSnapshotAt
    val autoBackupFailed: StateFlow<Boolean> = repo.backup.lastSnapshotFailed

    fun exportBackup(uri: Uri) =
        viewModelScope.launch {
            val result = repo.backup.exportTo(uri)
            if (result.isSuccess) AppSettings.setLastExportAt(getApplication(), System.currentTimeMillis())
            snackbarHostState.showSnackbar(
                result.fold({ "Backup copy saved" }, { "Export failed: ${it.message}" }),
                duration = SnackbarDuration.Short,
            )
        }

    fun importBackup(uri: Uri) =
        viewModelScope.launch {
            val result = repo.backup.importFrom(uri)
            bumpGeneration()
            snackbarHostState.showSnackbar(
                result.fold({ it }, { "Import failed: ${it.message}" }),
                duration = SnackbarDuration.Long,
            )
        }

    // ---- Quick capture ----

    /** Which tab the shift screen is showing (0 = Jobs). Held here so other
     *  surfaces — a ward round card, say — can send the user to it. */
    val activeTab = MutableStateFlow(0)

    /**
     * A single patient the board is narrowed to, set by typing their bed into
     * the capture bar.
     *
     * Narrowing beats scrolling: on a twenty-bed shift, finding bed 34 by eye
     * is the slowest thing in the app, and showing that bed alone is both
     * faster to reach and easier to read than landing you somewhere in a list.
     */
    val focusedBed = MutableStateFlow<String?>(null)

    /** From either capture bar: show me this patient, on the board. */
    fun focusBed(label: String?) {
        focusedBed.value = label
        if (label != null) activeTab.value = BOARD_TAB
    }

    /**
     * The five things this user writes most, offered as one-tap chips.
     *
     * Their own history, not a guessed vocabulary — and a phrase has to have
     * been written at least twice before it appears, so a one-off never takes
     * up a slot. This is the one thing in the app that gets faster the longer
     * it is used.
     *
     * A chip has to be SHORT to be worth a slot, and that is a correctness
     * rule, not a cosmetic one. A whole task body that happened to be entered
     * twice used to qualify, so a one-off sentence about one patient sat in
     * the chip row of every new shift, reading exactly like a task that had
     * followed the user from last night. Chips are for the fragments you
     * retype — "chase bloods", "review in am" — so anything long, multi-line,
     * or carrying a patient's own details is not a phrase and is not offered.
     */
    val quickPhrases: StateFlow<List<String>> =
        repo.jobDao
            .topPhrases(24)
            .map { rows ->
                rows
                    .filter { it.uses >= 2 }
                    .map { it.text.trim() }
                    .filter { isQuickPhrase(it) }
                    .take(5)
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---- Quick-add pad ----

    /** The pad's buttons: defaults plus the user's own phrases, most-used first. */
    val padButtons: StateFlow<List<String>> =
        repo.jobDao
            .topPhrases(500)
            .map { buildPadButtons(it) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, buildPadButtons(emptyList()))

    /** Null while the pad is closed; otherwise the bed it opened on ("" for none). */
    val padBed = MutableStateFlow<String?>(null)

    /** Every tap since the pad was opened, oldest first, so the last can be undone. */
    val padSteps = MutableStateFlow<List<PadStep>>(emptyList())

    fun openPad(bed: String?) {
        padSteps.value = emptyList()
        padBed.value = bed.orEmpty()
    }

    fun closePad() {
        padBed.value = null
    }

    /**
     * One tap on the pad: one more item on this bed's task.
     *
     * The first tap for a bed creates a task; every later tap for that bed,
     * until the pad is closed, joins the same one. Urgent applies to the whole
     * task, and of two deadlines the earlier one stands. A tap never touches a
     * task the pad did not start in this sitting, so nothing written earlier
     * can be changed by it.
     *
     * Nothing goes through the capture parser. The text is a known phrase and
     * the bed, priority and deadline arrive as values, so there is nothing to
     * interpret and nothing that can be peeled off and misfiled.
     */
    fun padAdd(bed: String, text: String, priority: Int, minutes: Int?) =
        viewModelScope.launch {
            val shift = activeShift.value ?: return@launch
            val label = padBedLabel(bed)
            val key = label.lowercase()
            val due = minutes?.let { System.currentTimeMillis() + it * 60_000L }

            // Read from the database, not from memory: the row is the truth.
            val current =
                padSteps.value
                    .lastOrNull { it.bedKey == key }
                    ?.let { repo.jobDao.byId(it.jobId) }
                    ?.takeIf { it.status != 2 }

            if (current == null) {
                val target = if (label.isBlank()) null else repo.ensureBed(shift.id, label)
                if (target != null) openBedId.value = target.id
                val job = repo.addJob(shift.id)
                val detailed =
                    withTeam(
                        job.copy(
                            text = text,
                            bedId = target?.id,
                            bed = target?.label.orEmpty(),
                            priority = priority,
                        ),
                    )
                repo.updateJob(detailed)
                if (due != null) repo.setJobTimer(detailed, due)
                padSteps.value = padSteps.value + PadStep(text, key, job.id, before = null)
            } else {
                val merged =
                    current.copy(
                        text = if (current.text.isBlank()) text else current.text.trimEnd() + PAD_JOIN + text,
                        priority = minOf(current.priority, priority),
                    )
                repo.updateJob(merged)
                // Re-armed even when the time has not moved, so the alarm
                // reads the task as it is now rather than as it was.
                val earliest = listOfNotNull(current.timerEndAt, due).minOrNull()
                if (earliest != null) repo.setJobTimer(merged, earliest)
                padSteps.value = padSteps.value + PadStep(text, key, current.id, before = current)
            }
        }

    /** Takes back the last tap: the task as it was before it, or no task at all. */
    fun padUndoLast() =
        viewModelScope.launch {
            val last = padSteps.value.lastOrNull() ?: return@launch
            padSteps.value = padSteps.value.dropLast(1)
            val before = last.before
            if (before == null) {
                repo.jobDao.byId(last.jobId)?.let { repo.deleteJob(it) }
            } else {
                // Writes the earlier row back and puts its alarm back with it,
                // or cancels one the undone tap had set.
                repo.setJobTimer(before, before.timerEndAt)
            }
        }

    /** This shift's job photos, newest first, each with its job: the Photos list on the board. */
    val shiftPhotos: StateFlow<List<Pair<Photo, Job>>> =
        combine(repo.photoDao.all(), jobs) { photos, js ->
            val byId = js.associateBy { it.id }
            photos.mapNotNull { p -> byId[p.ownerId]?.let { p to it } }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** A job photo from a finished shift: kept on the phone until you delete it. */
    data class ArchivedPhoto(val photo: Photo, val job: Job, val shift: Shift)

    /** Job photos from shifts you have ended, newest first: the Archive in Photos. */
    val archivedPhotos: StateFlow<List<ArchivedPhoto>> =
        combine(repo.photoDao.all(), repo.shiftDao.archivedShifts()) { photos, shifts ->
            val shiftById = shifts.associateBy { it.id }
            val jobById = repo.jobDao.allOnce().associateBy { it.id }
            photos.mapNotNull { p ->
                val job = jobById[p.ownerId] ?: return@mapNotNull null
                val shift = shiftById[job.shiftId] ?: return@mapNotNull null
                ArchivedPhoto(p, job, shift)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** "Delete archive": every archived job photo, for good. Asked first on screen. */
    fun deleteArchivedPhotos() =
        viewModelScope.launch {
            val all = archivedPhotos.value.map { it.photo }
            if (all.isEmpty()) return@launch
            repo.deletePhotosForGood(all)
            snackbarHostState.showSnackbar("Deleted ${all.size} archived photos.")
        }

    /** Rounds and reviews that have a photo attached — a marker on the board. */
    val photoOwners: StateFlow<Set<String>> =
        repo.photoDao
            .ownersWithPhotos()
            .map { it.toSet() }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Drop a phrase into the capture bar rather than sending it: you usually
     *  still need to say which bed, and a silent send would be a guess. */
    fun seedCapture(text: String) {
        captureSeed.value = text
    }

    /** Index of the board within the shift's tabs — Centre sits in front of it. */
    val BOARD_TAB = 1

    fun selectTab(index: Int) {
        activeTab.value = index
    }

    /** Text pushed into the capture bar; "" simply focuses it. */
    val captureSeed = MutableStateFlow<String?>(null)

    fun clearCaptureSeed() {
        captureSeed.value = null
    }

    /**
     * The bed currently open on the Jobs tab. Opening a bed IS the target for
     * the fast bar — there is no separate mode to set, because a mode you have
     * to remember is a mode you will get wrong at speed.
     */
    val openBedId = MutableStateFlow<String?>(null)

    /**
     * The bed the capture bar will actually write to.
     *
     * Derived, never stored, because a stored "current bed" drifts: finish the
     * last job on bed 67 and the bed leaves the board, but the bar carries on
     * promising to file things there. The rule is the one you can see — the bed
     * is the target while it still has work on it, or while it is brand new and
     * waiting for its first job (opened from a ward round card). A bed whose
     * jobs are all done is neither, so the bar goes back to "No bed yet".
     *
     * Deriving it also means the label on the bar and the bed captureJob picks
     * are the same value, so what it says and what it does cannot diverge.
     */
    val captureTarget: StateFlow<Bed?> =
        combine(beds, jobs, openBedId) { allBeds, allJobs, id ->
            val bed = allBeds.firstOrNull { it.id == id } ?: return@combine null
            val mine = allJobs.filter { it.bedId == bed.id }
            if (mine.isEmpty() || mine.any { it.status != 2 }) bed else null
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun openBed(bedId: String?) {
        openBedId.value = bedId
        if (bedId != null) captureSeed.value = ""
    }

    /** Edit one field of a bed without carrying a stale copy of the others. */
    fun editBed(bedId: String, change: (Bed) -> Bed) =
        viewModelScope.launch { repo.editBed(bedId, change) }

    /** One tap from the bed heading — the flag has to be cheaper than the worry. */
    fun toggleWatch(bed: Bed) = editBed(bed.id) { it.copy(watch = !it.watch) }

    fun deleteBedWithUndo(bed: Bed) =
        viewModelScope.launch {
            val orphaned = repo.deleteBed(bed)
            if (openBedId.value == bed.id) openBedId.value = null
            undoSnackbar("Bed deleted — its jobs kept") { repo.restoreBed(bed, orphaned) }
        }

    /** From a ward round card: open (creating if needed) that bed on Jobs. */
    fun startJobForBed(label: String) =
        viewModelScope.launch {
            val shift = activeShift.value ?: return@launch
            val trimmed = label.trim()
            openBedId.value = if (trimmed.isBlank()) null else repo.ensureBed(shift.id, trimmed).id
            activeTab.value = BOARD_TAB
            captureSeed.value = ""
        }

    /**
     * One line in, structured job out — or several, since writing up a round
     * comes in clumps. Newlines and semicolons split into separate jobs, so
     * "chase bloods; order CT; call family" is three jobs, not one.
     *
     * The bed is created by the act of writing the job. There is no separate
     * step for entering beds any more: the version that had one was never used,
     * because stopping to set up a bed before you can write the thing you are
     * trying not to forget is exactly backwards.
     *
     * A line with no bed of its own falls back to the last bed written to, so
     * a run of jobs for one patient only needs the bed on the first line.
     */
    fun captureJob(raw: String) =
        viewModelScope.launch {
            val shift = activeShift.value ?: return@launch
            var current = captureTarget.value
            // Semicolons split, line breaks do not.
            //
            // Splitting on newlines meant pasting anything — a handover, a set
            // of results, a paragraph from someone else's note — exploded into
            // one junk job per line. A semicolon is a character you have to go
            // out of your way to type, so it still means "and another one",
            // while pasted text arrives as the single thing it is.
            val lines = raw.split(';').map { it.trim() }.filter { it.isNotBlank() }
            val madeJobs = mutableListOf<String>()
            val bedChanges = mutableListOf<BedUndo>()
            val summaries = mutableListOf<String>()
            for (line in lines) {
                val parsed = parseCapture(line)
                if (parsed.isEmpty) continue
                val targeted = current
                // The bed this line writes details onto, if any: the one it
                // names, or — same patient, next job — the one already
                // targeted when the line carries a name or an MRN.
                val writesTo =
                    when {
                        parsed.bed.isNotBlank() -> parsed.bed
                        targeted != null && (parsed.patient.isNotBlank() || parsed.mrn.isNotBlank()) ->
                            targeted.label
                        else -> null
                    }
                // The bed as it stands before this line touches it, read from
                // the database, so the send can be taken back exactly.
                val bedBefore =
                    if (writesTo == null) {
                        null
                    } else {
                        repo.bedDao.forShiftOnce(shift.id)
                            .firstOrNull { it.label.equals(writesTo.trim(), ignoreCase = true) }
                    }
                val target =
                    if (writesTo != null) {
                        repo.ensureBed(shift.id, writesTo, parsed.patient, parsed.mrn)
                    } else {
                        targeted
                    }
                if (writesTo != null && target != null &&
                    (bedBefore == null || bedBefore.patientName != target.patientName || bedBefore.mrn != target.mrn)
                ) {
                    bedChanges += BedUndo(target.id, bedBefore)
                }
                if (target != null) {
                    current = target
                    openBedId.value = target.id
                }

                // Nothing the user typed is allowed to vanish.
                //
                // The parser peels initials and an MRN off the front of a line
                // so they can live on the bed instead of being retyped into
                // every task. That is only safe if there is a bed to put them
                // on. There was no bed when the line named no bed and none was
                // already targeted, and there was no room for them when the
                // bed already carried different details — and in both cases
                // the peeled-off identity was simply dropped, having already
                // been removed from the task text. Typing an MRN into the
                // capture bar with no bed open destroyed it.
                //
                // So anything that did not make it onto a bed goes back into
                // the task text, exactly where it was typed. Peeling is an
                // optimisation; losing the number is not an acceptable price
                // for it.
                val keptPatient =
                    parsed.patient.isBlank() ||
                        target?.patientName?.equals(parsed.patient.trim(), ignoreCase = true) == true
                val keptMrn =
                    parsed.mrn.isBlank() || target?.mrn?.trim() == parsed.mrn.trim()
                val stranded =
                    buildList {
                        if (!keptPatient) add(parsed.patient.trim())
                        if (!keptMrn) add(parsed.mrn.trim())
                    }.filter { it.isNotBlank() }
                val text =
                    if (stranded.isEmpty()) {
                        parsed.text
                    } else {
                        (stranded.joinToString(" ") + " " + parsed.text).trim()
                    }

                val job = repo.addJob(shift.id)
                val withDetail =
                    withTeam(
                        job.copy(
                            text = text,
                            bedId = target?.id,
                            bed = target?.label.orEmpty(),
                            priority = parsed.priority,
                        ),
                    )
                repo.updateJob(withDetail)
                // A clock time ("at 0400") and a countdown ("30m") are the same
                // thing underneath: an absolute deadline with an alarm on it.
                val due =
                    parsed.dueAt
                        ?: parsed.timerMinutes?.let { System.currentTimeMillis() + it * 60_000L }
                if (due != null) repo.setJobTimer(withDetail, due)

                // Where each piece of the line went, in the order it reads.
                madeJobs += job.id
                summaries +=
                    buildList {
                        add(if (target != null) bedLabel(target.label) else "No bed")
                        if (parsed.patient.isNotBlank() && keptPatient) add(parsed.patient.trim())
                        if (parsed.mrn.isNotBlank() && keptMrn) add("MRN " + parsed.mrn.trim())
                        if (withDetail.team.isNotBlank()) add(withDetail.team)
                        add(text.lineSequence().firstOrNull().orEmpty().take(60).ifBlank { "(no text)" })
                        if (due != null) add("due " + receiptTime.format(Date(due)))
                        if (parsed.priority == 1) add("URGENT")
                    }.joinToString(" · ")
            }

            if (madeJobs.isNotEmpty()) {
                val id = System.nanoTime()
                val more = if (summaries.size > 1) "  (+${summaries.size - 1} more)" else ""
                captureReceipt.value = CaptureReceipt(id, summaries.first() + more, raw, madeJobs, bedChanges)
                viewModelScope.launch {
                    kotlinx.coroutines.delay(RECEIPT_MS)
                    // Only clear the receipt this send put up, not a newer one.
                    if (captureReceipt.value?.id == id) captureReceipt.value = null
                }
            }
        }

    /** What the last send from the capture bar did, shown briefly with an undo. */
    val captureReceipt = MutableStateFlow<CaptureReceipt?>(null)

    /**
     * Takes back the last send, completely.
     *
     * The jobs it made are deleted, with their alarms. A bed it created is
     * removed if nothing else has been put on it since; a bed it only added a
     * name or an MRN to gets those two fields back as they were. Then the line
     * goes back into the capture bar exactly as it was typed, so the fix is an
     * edit and a resend rather than starting again.
     */
    fun undoCapture() =
        viewModelScope.launch {
            val receipt = captureReceipt.value ?: return@launch
            captureReceipt.value = null
            receipt.jobIds.forEach { id -> repo.jobDao.byId(id)?.let { repo.deleteJob(it) } }
            receipt.beds.forEach { change ->
                val before = change.before
                if (before == null) {
                    repo.bedDao.byId(change.bedId)?.let { bed ->
                        if (repo.jobDao.forBedOnce(bed.id).isEmpty()) repo.deleteBed(bed)
                    }
                } else {
                    repo.editBed(change.bedId) { it.copy(patientName = before.patientName, mrn = before.mrn) }
                }
            }
            captureSeed.value = receipt.raw
        }

    /**
     * A photograph turned into one task: identity filed, text kept whole.
     *
     * Only the short identity line goes through the capture parser. The body
     * is written verbatim, and that is the whole point — a drug chart is full
     * of things the parser would act on. "0800" in a dosing column would have
     * become an alarm and had the digits cut out of the note, "40mg" a
     * forty-minute timer. None of that is allowed to happen to text that came
     * off a photograph rather than out of the user's thumbs.
     */
    fun captureScan(identityLine: String, body: String) =
        viewModelScope.launch {
            val shift = activeShift.value ?: return@launch
            if (identityLine.isBlank() && body.isBlank()) return@launch
            val parsed = parseCapture(identityLine)
            val target =
                if (parsed.bed.isNotBlank()) {
                    repo.ensureBed(shift.id, parsed.bed, parsed.patient, parsed.mrn)
                } else {
                    captureTarget.value?.let {
                        if (parsed.patient.isNotBlank() || parsed.mrn.isNotBlank()) {
                            repo.ensureBed(shift.id, it.label, parsed.patient, parsed.mrn)
                        } else {
                            it
                        }
                    }
                }
            if (target != null) openBedId.value = target.id

            // Same rule as a typed line: an identity that could not be filed on
            // a bed goes into the text rather than nowhere.
            val keptPatient =
                parsed.patient.isBlank() ||
                    target?.patientName?.equals(parsed.patient.trim(), ignoreCase = true) == true
            val keptMrn = parsed.mrn.isBlank() || target?.mrn?.trim() == parsed.mrn.trim()
            val stranded =
                buildList {
                    if (!keptPatient) add(parsed.patient.trim())
                    if (!keptMrn) add(parsed.mrn.trim())
                }.filter { it.isNotBlank() }
            val text = (stranded.joinToString(" ") + "\n" + body).trim()

            val job = repo.addJob(shift.id)
            repo.updateJob(
                withTeam(
                    job.copy(
                        text = text,
                        bedId = target?.id,
                        bed = target?.label.orEmpty(),
                    ),
                ),
            )
            bumpGeneration()
        }

    // ---- Photo import (AI) ----
    //
    // Photo -> OCR -> local parse -> rules scrub -> leak check -> review screen
    // -> Claude -> job. Everything up to Send happens on the phone. The draft,
    // including the map of what each placeholder hides, lives only in this
    // StateFlow and is dropped the moment Send or Cancel is pressed.

    /** What the review screen shows. Memory only; never written anywhere. */
    data class ImportDraft(
        val scrubbed: Scrubbed,
        /** The exact text that will be sent, after any taps to blank words. */
        val text: String,
        /** Initials, MRN, ward, bed and age as read; editable before saving. */
        val identity: LocalIdentity,
        /** The camera file, kept only when the keep-photo setting is on. */
        val photoNames: List<String>,
        /** Where the on-phone Gemma pass is up to for this draft. */
        val gemma: GemmaState = GemmaState.Off,
        /** Strings Gemma had removed; the leak check makes sure they stay out. */
        val gemmaRemoved: List<String> = emptyList(),
        /** Tells drafts apart, so a late Gemma result never lands on a newer photo. */
        val serial: Long = 0,
        /** The photo's text and the part that is scrubbed: memory only, for the Gemma pass. */
        val ocr: String = "",
        val body: String = "",
    ) {
        val leaks: List<String> get() = leakCheck(text, identity, gemmaRemoved)
        val removed: Int get() = PLACEHOLDER.findAll(text).count()

        /** Send waits while Gemma is still reading, so nothing goes before its pass. */
        val canSend: Boolean get() = leaks.isEmpty() && gemma !is GemmaState.Running
    }

    sealed interface GemmaState {
        /** Switched off in Settings, or not in this build. */
        data object Off : GemmaState

        /** On, but the model isn't downloaded yet. */
        data object Missing : GemmaState

        data object Running : GemmaState

        data class Done(val removed: Int, val seconds: Double, val filled: List<String> = emptyList()) : GemmaState

        data class Failed(val reason: String) : GemmaState
    }

    private var importSerial = 0L

    val importDraft = MutableStateFlow<ImportDraft?>(null)

    /** Jobs whose Claude call is in flight right now, for the card's spinner. */
    val importing = MutableStateFlow<Set<String>>(emptySet())

    fun hasImportKey(): Boolean = ImportPrefs.hasKey(getApplication())

    fun setImportKey(value: String) = ImportPrefs.setApiKey(getApplication(), value)

    fun startImport(reads: List<com.nightshift.tracker.ai.OcrRead>, photoNames: List<String>) {
        val app = getApplication<Application>()
        // Several photos of one patient are read as one page and become one job.
        val read = com.nightshift.tracker.ai.mergeReads(reads)
        // Labels paired with the value printed under them help read who and where; they stay on the phone.
        val ocr = if (read.pairs.isBlank()) read.text else read.text + "\n" + read.pairs
        val identity = parseIdentity(ocr, ImportPrefs.mrnDigits(app))
        val body = scanToTaskText(read.text).ifBlank { read.text }
        val scrubbed = scrubForImport(body, identity)
        val serial = ++importSerial
        val gemma =
            when {
                !GemmaScrubber.available || !ImportPrefs.gemmaOn(app) -> GemmaState.Off
                !GemmaModel.isReady(app) -> GemmaState.Missing
                else -> GemmaState.Running
            }
        importDraft.value =
            ImportDraft(scrubbed, scrubbed.text, identity, photoNames, gemma = gemma, serial = serial, ocr = ocr, body = body)
        if (gemma == GemmaState.Running) runGemma(serial)
    }

    /**
     * Second pass, on the phone: Gemma lists what else could identify someone
     * and each item becomes a placeholder in the text the review screen shows.
     * The rules scrub above has already run and stays in force whatever happens
     * here. If Gemma fails, the screen says so and the rules scrub stands alone.
     */
    private fun runGemma(serial: Long) =
        viewModelScope.launch {
            val app = getApplication<Application>()
            val before = importDraft.value?.takeIf { it.serial == serial } ?: return@launch
            // Gemma reads the whole page (it never leaves the phone) so it can say who it is about.
            val outcome = GemmaScrubber.find(app, before.ocr.ifBlank { before.text })
            val draft = importDraft.value?.takeIf { it.serial == serial } ?: return@launch
            importDraft.value =
                when (outcome) {
                    is GemmaScrubber.Outcome.Failed -> draft.copy(gemma = GemmaState.Failed(outcome.reason))
                    is GemmaScrubber.Outcome.Ok -> {
                        // Blank fields only: what the pattern matching found, or what was typed, stays.
                        val r =
                            refineWithGemma(
                                draft.body,
                                draft.ocr,
                                draft.scrubbed.copy(identity = draft.identity),
                                draft.text,
                                outcome.reply,
                                ImportPrefs.mrnDigits(app),
                            )
                        draft.copy(
                            text = r.text,
                            identity = r.scrubbed.identity,
                            scrubbed = r.scrubbed,
                            gemma = GemmaState.Done(r.pass.removed.size, outcome.millis / 1000.0, r.filled),
                            gemmaRemoved = draft.gemmaRemoved + r.pass.removed,
                        )
                    }
                }
            // Confident: save and send without the check screen. Undo takes it back.
            val done = importDraft.value?.takeIf { it.serial == serial } ?: return@launch
            if (ImportPrefs.autoSave(app) && ImportPrefs.hasKey(app) && done.canSend &&
                importConfident(done.identity, done.gemma is GemmaState.Done, done.leaks, done.text)
            ) {
                sendImport(auto = true)
            }
        }

    /** Send without waiting for Gemma, after it failed or when the user chooses to skip it. */
    fun skipGemma() {
        importDraft.value = importDraft.value?.let {
            if (it.gemma is GemmaState.Running) it.copy(gemma = GemmaState.Failed("Skipped")) else it
        }
    }

    fun blankImportWord(offset: Int) {
        // While Gemma reads, the text may be rebuilt under you, so taps wait until it's done.
        importDraft.value = importDraft.value?.let {
            if (it.gemma is GemmaState.Running) it else it.copy(text = blankWordAt(it.text, offset))
        }
    }

    /**
     * Sets a field from a word you tapped on the review screen, and takes that word out
     * of what will be sent. A tapped placeholder sets the field from what it hides.
     */
    fun assignImportWord(
        offset: Int,
        field: TapField,
    ) {
        val d = importDraft.value ?: return
        if (d.gemma is GemmaState.Running) return
        val hit = PLACEHOLDER.findAll(d.text).firstOrNull { offset in it.range }
        val range = hit?.range ?: wordRangeAt(d.text, offset) ?: return
        val raw = if (hit != null) d.scrubbed.placeholders[hit.value] ?: return else d.text.substring(range)
        val value = tapValue(raw, field) ?: return
        val id = d.identity
        var text = if (hit != null) d.text else d.text.replaceRange(range, if (field == TapField.Name) "[PT]" else if (field == TapField.Mrn) "[MRN]" else if (field == TapField.Blank) "[X]" else "[LOC]")
        val next =
            when (field) {
                TapField.Bed -> id.copy(bed = value)
                TapField.Room -> id.copy(room = value)
                TapField.Ward -> id.copy(ward = value)
                TapField.Building -> id.copy(building = value)
                TapField.Mrn -> {
                    text = text.replace(Regex("""(?<!\d)${Regex.escape(value)}(?!\d)"""), "[MRN]")
                    id.copy(mrn = value)
                }
                TapField.Name -> {
                    text = text.replace(Regex("""\b${Regex.escape(value)}\b""", RegexOption.IGNORE_CASE), "[PT]")
                    val initials = if (id.initials.length < 2) (id.initials + value.first()).uppercase() else id.initials
                    id.copy(nameParts = (id.nameParts + value).distinctBy { it.lowercase() }, initials = initials)
                }
                TapField.Blank -> id
            }
        importDraft.value = d.copy(identity = next, text = text)
    }

    fun editImportIdentity(identity: LocalIdentity) {
        importDraft.value = importDraft.value?.copy(identity = identity)
    }

    fun cancelImport() {
        val draft = importDraft.value ?: return
        importDraft.value = null
        draft.photoNames.forEach { runCatching { PhotoStore.file(getApplication(), it).delete() } }
    }

    fun sendImport(auto: Boolean = false) =
        viewModelScope.launch {
            val draft = importDraft.value ?: return@launch
            // Fail closed: the button is disabled too, but check again here.
            if (!draft.canSend) return@launch
            val shift = activeShift.value ?: return@launch
            importDraft.value = null
            val app = getApplication<Application>()
            val id = draft.identity

            // File the patient on a bed. The label is read the way a typed "b12w9b" is,
            // so a bed you typed earlier is the same bed; the patient and MRN go in
            // as they are, not through the typing parser, which drops initials like
            // "AF" or "PE" and MRNs it thinks are too long.
            val label = importBedLabel(id.bed, id.ward, id.room, id.building)
            val target = if (label.isNotBlank()) repo.ensureBed(shift.id, label, id.initials, id.mrn) else null
            if (target != null) openBedId.value = target.id
            val local = LocalFields(id.initials, id.mrn, id.ward, id.bed, id.age, id.room, id.building)

            val job = repo.addJob(shift.id)
            repo.updateJob(
                withTeam(
                    job.copy(
                        text = pendingImportText(local, target, draft.text),
                        bedId = target?.id,
                        bed = target?.label.orEmpty(),
                        aiPending = true,
                        aiSource = draft.text,
                        aiJson = ImportResult(local = local).toJson(),
                    ),
                ),
            )
            if (ImportPrefs.keepPhoto(app)) {
                draft.photoNames.forEach { repo.addPhoto(job.id, it) }
            } else {
                draft.photoNames.forEach { runCatching { PhotoStore.file(app, it).delete() } }
            }
            bumpGeneration()
            if (auto) {
                rememberForUndo("Import", emptyList(), created = listOf(job.id))
                val who = listOf(id.initials, importBedLabel(id.bed, id.ward, id.room, id.building)).filter { it.isNotBlank() }.joinToString(" ")
                viewModelScope.launch {
                    val res = snackbarHostState.showSnackbar("Imported $who", actionLabel = "UNDO", duration = SnackbarDuration.Long)
                    if (res == SnackbarResult.ActionPerformed) undoLast()
                }
            }
            runImport(job.id)
        }

    fun retryImport(job: Job) = viewModelScope.launch { runImport(job.id) }

    // ---- Undo: step back through recent changes to jobs ----

    /** [jobs] are put back as they were; [created] are jobs the step added, which Undo removes. */
    private data class UndoStep(val label: String, val jobs: List<Job>, val created: List<String> = emptyList())

    private val undoSteps = ArrayDeque<UndoStep>()

    /** Each job as it was before the first Tidy this shift, for "Restore from before Tidy". */
    private val beforeTidy = linkedMapOf<String, Job>()

    /** Which shift [undoSteps] belong to. */
    private var undoShiftId: String? = null

    /** What Undo on the board would put back, or null when there is nothing to undo. */
    val undoLabel = MutableStateFlow<String?>(null)

    /** True once a Tidy has run this shift, so the board can be put back as it was. */
    val canRestoreTidy = MutableStateFlow(false)

    init {
        // Declared after everything loadUndo touches, so it is safe to run straight away.
        viewModelScope.launch { activeShift.collect { loadUndo(it?.id) } }
    }

    /** Undo is kept for the whole shift, on disk, so it outlasts the screen and the app. */
    private fun loadUndo(shiftId: String?) {
        if (shiftId == undoShiftId) return
        undoShiftId = shiftId
        undoSteps.clear()
        beforeTidy.clear()
        if (shiftId != null) {
            val saved = UndoStore.load(getApplication(), shiftId)
            saved.steps.forEach { undoSteps.addLast(UndoStep(it.label, it.jobs, it.created)) }
            beforeTidy.putAll(saved.beforeTidy)
        }
        undoLabel.value = undoSteps.lastOrNull()?.label
        canRestoreTidy.value = beforeTidy.isNotEmpty()
    }

    private fun saveUndo() {
        val shiftId = undoShiftId ?: return
        val saved =
            UndoStore.Saved(
                steps = undoSteps.map { UndoStore.Step(it.label, it.jobs, it.created) },
                beforeTidy = LinkedHashMap(beforeTidy),
            )
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { UndoStore.save(getApplication(), shiftId, saved) }
    }

    /** Keeps the jobs as they were before a change, so Undo can put them back. Last 60 changes this shift. */
    private fun rememberForUndo(
        label: String,
        before: List<Job>,
        created: List<String> = emptyList(),
    ) {
        if (before.isEmpty() && created.isEmpty()) return
        if (undoShiftId == null) loadUndo(activeShift.value?.id)
        undoSteps.addLast(UndoStep(label, before, created))
        while (undoSteps.size > 60) undoSteps.removeFirst()
        undoLabel.value = label
        if (label == "Tidy") {
            before.forEach { beforeTidy.putIfAbsent(it.id, it) }
            canRestoreTidy.value = beforeTidy.isNotEmpty()
        }
        saveUndo()
    }

    /** One step back: the last change to jobs is undone, then the one before it on the next tap. */
    fun undoLast() =
        viewModelScope.launch {
            val step = undoSteps.removeLastOrNull() ?: return@launch
            undoLabel.value = undoSteps.lastOrNull()?.label
            saveUndo()
            repo.restoreJobs(step.jobs)
            step.created.forEach { id ->
                val job = repo.jobDao.byId(id) ?: return@forEach
                repo.deletePhotosForGood(repo.photoDao.forOwnerOnce(id))
                repo.deleteJob(job)
            }
            bumpGeneration()
            snackbarHostState.showSnackbar("Undone: ${step.label.lowercase()}", duration = SnackbarDuration.Short)
        }

    /**
     * Puts every tidied job's wording, priority and AI summary back to how it
     * was before the first Tidy this shift. Done jobs, ticks, timers, photos and
     * your review are left as they are now. Can itself be undone.
     */
    fun restoreBeforeTidy() =
        viewModelScope.launch {
            if (beforeTidy.isEmpty()) return@launch
            val before = mutableListOf<Job>()
            beforeTidy.values.forEach { saved ->
                val current = repo.jobDao.byId(saved.id) ?: return@forEach
                val now = ImportResult.fromJson(current.aiJson)
                val then = ImportResult.fromJson(saved.aiJson)
                val ai =
                    when {
                        now == null -> saved.aiJson
                        else ->
                            now.copy(
                                summary = then?.summary,
                                priority = then?.priority,
                                due_by = then?.due_by,
                                consult = then?.consult,
                                original = now.original ?: then?.original,
                            ).toJson()
                    }
                val restored = current.copy(text = saved.text, priority = saved.priority, aiJson = ai)
                if (restored == current) return@forEach
                before += current
                repo.updateJob(restored)
            }
            rememberForUndo("Restore from before Tidy", before)
            bumpGeneration()
            snackbarHostState.showSnackbar(
                if (before.isEmpty()) "Board already matches how it was before Tidy." else "Put ${before.size} jobs back to how they were before Tidy.",
                duration = SnackbarDuration.Short,
            )
        }

    /** Swipe right on the board: urgent, and back again. */
    fun flipPriority(job: Job) =
        viewModelScope.launch {
            rememberForUndo(if (job.priority == 1) "Back to normal" else "Marked urgent", listOf(job))
            repo.updateJob(job.copy(priority = if (job.priority == 1) 2 else 1))
        }

    // ---- AI tidy: Claude re-sorts the whole board ----

    val tidying = MutableStateFlow(false)

    /**
     * Sends every open job, scrubbed on the phone, for Claude to give each a short
     * headline, a priority, a due time if one is written, and a consult if it's
     * beyond your level. Your own words are kept on the job. One Undo puts the
     * whole board back.
     */
    /**
     * Gemma reads the lines on the phone and everything it flags is taken out.
     * Null when Gemma can't run, so the caller sends nothing.
     */
    private suspend fun gemmaCheck(
        app: Application,
        lines: List<Pair<String, String>>,
        base: Map<String, Map<String, String>> = emptyMap(),
    ): List<com.nightshift.tracker.ai.CheckedLine>? {
        if (!GemmaScrubber.available || !ImportPrefs.gemmaOn(app) || !GemmaModel.isReady(app)) return null
        val outcome = GemmaScrubber.find(app, lines.joinToString("\n") { "${it.first}: ${it.second}" })
        return (outcome as? GemmaScrubber.Outcome.Ok)?.let { com.nightshift.tracker.ai.checkLines(lines, it.reply.found, base) }
    }

    /** Who a job is about, for scrubbing: initials, MRN, and the words of a full name on its bed. */
    private fun whoFor(
        job: Job,
        beds: Map<String, com.nightshift.tracker.data.Bed>,
    ): Triple<String, String, List<String>> {
        val bed = job.bedId?.let { beds[it] }
        val local = ImportResult.fromJson(job.aiJson)?.local
        val name = bed?.patientName.orEmpty()
        val initials = local?.initials?.takeIf { it.isNotBlank() } ?: name.takeIf { it.length in 2..3 && it.all(Char::isLetter) }.orEmpty()
        val mrn = local?.mrn?.takeIf { it.isNotBlank() } ?: bed?.mrn.orEmpty()
        // A full name on the bed is scrubbed word by word; bare initials are handled as initials.
        val parts = name.split(Regex("""[\s,.]+""")).filter { it.length >= 3 }
        return Triple(initials.uppercase(), mrn, parts)
    }

    // ---- Your review of a job, and the DHR note written from it ----

    /** Jobs whose note is being written now. */
    val noting = MutableStateFlow<Set<String>>(emptySet())

    /** Your words for a job, changed on the job screen. Stays on the phone. */
    fun saveOriginal(
        jobId: String,
        words: String,
    ) = viewModelScope.launch {
        val current = repo.jobDao.byId(jobId) ?: return@launch
        val r = ImportResult.fromJson(current.aiJson) ?: return@launch
        if (r.original == words) return@launch
        repo.updateJob(current.copy(aiJson = r.copy(original = words).toJson()))
    }

    /** Switches any job to a review (S, O/E, Impression, Plan, DHR note) or back. Typed jobs keep their words. */
    fun setReview(
        jobId: String,
        on: Boolean,
    ) = viewModelScope.launch {
        val current = repo.jobDao.byId(jobId) ?: return@launch
        val r = ImportResult.fromJson(current.aiJson) ?: ImportResult(original = current.text)
        repo.updateJob(current.copy(aiJson = r.copy(as_review = on).toJson()))
    }

    /** Puts your own words back as the job's line on the board. Undo puts Tidy's line back. */
    fun restoreOriginal(
        jobId: String,
        words: String,
    ) = viewModelScope.launch {
        if (words.isBlank()) return@launch
        val current = repo.jobDao.byId(jobId) ?: return@launch
        if (current.text == words) return@launch
        rememberForUndo("Words put back", listOf(current))
        repo.updateJob(current.copy(text = words))
        bumpGeneration()
    }

    fun saveJobReview(
        jobId: String,
        review: com.nightshift.tracker.ai.JobReview,
    ) = viewModelScope.launch {
        val current = repo.jobDao.byId(jobId) ?: return@launch
        val r = ImportResult.fromJson(current.aiJson) ?: return@launch
        if (r.review == review) return@launch
        repo.updateJob(current.copy(aiJson = r.copy(review = review).toJson()))
    }

    /**
     * Opus cleans up your rough review into an "On review / S / O/E / Impression /
     * Plan" note. It is scrubbed and leak-checked like any import; anything that
     * still identifies the patient stops it, and nothing is sent.
     */
    fun writeNote(
        jobId: String,
        review: com.nightshift.tracker.ai.JobReview,
    ) = viewModelScope.launch {
        if (jobId in noting.value) return@launch
        val app = getApplication<Application>()
        if (!ImportPrefs.hasKey(app)) {
            snackbarHostState.showSnackbar("Add an API key in Settings to write notes.")
            return@launch
        }
        val job = repo.jobDao.byId(jobId) ?: return@launch
        val r = ImportResult.fromJson(job.aiJson) ?: return@launch
        val beds = repo.bedDao.forShiftOnce(job.shiftId).associateBy { it.id }
        val (initials, mrn, parts) = whoFor(job, beds)
        val reason = r.summary?.takeIf { it.isNotBlank() } ?: r.original?.takeIf { it.isNotBlank() } ?: job.text
        val message = com.nightshift.tracker.ai.noteUserMessage(reason, review)
        val noteBatch = prepareTidy(listOf(TidyJob(job.id, message, initials, mrn, parts)))
        val scrubbed = noteBatch.lines
        if (scrubbed.isEmpty()) {
            snackbarHostState.showSnackbar("A name or number in your review can't be hidden. Take it out and try again.")
            return@launch
        }
        noting.value = noting.value + jobId
        val checked =
            try {
                gemmaCheck(app, scrubbed, noteBatch.restore)
            } catch (e: Exception) {
                noting.value = noting.value - jobId
                throw e
            }
        val line = checked?.firstOrNull()
        if (line == null) {
            noting.value = noting.value - jobId
            snackbarHostState.showSnackbar(
                if (checked == null) {
                    "The note needs the on-phone Gemma check (Settings, AI IMPORT) so names you typed are hidden. Nothing sent."
                } else {
                    "A name in your review couldn't be hidden. Take it out and try again."
                },
                duration = SnackbarDuration.Long,
            )
            return@launch
        }
        val result =
            try {
                ImportClient.note(ImportPrefs.apiKey(app), ImportPrefs.model(app), line.text)
            } finally {
                noting.value = noting.value - jobId
            }
        result
            .onSuccess { text ->
                val latest = repo.jobDao.byId(jobId) ?: return@onSuccess
                val lr = ImportResult.fromJson(latest.aiJson) ?: return@onSuccess
                val note = restoreLine(reidentify(text, initials, mrn), line.restore)
                repo.updateJob(latest.copy(aiJson = lr.copy(review = review.copy(note = note)).toJson()))
            }.onFailure { snackbarHostState.showSnackbar(it.message ?: "Note failed.") }
    }

    fun tidyBoard() =
        viewModelScope.launch {
            if (tidying.value) return@launch
            val app = getApplication<Application>()
            val shift = activeShift.value ?: return@launch
            if (!ImportPrefs.hasKey(app)) {
                snackbarHostState.showSnackbar("Add an API key in Settings to use Tidy.")
                return@launch
            }
            val open = repo.jobDao.forShiftOnce(shift.id).filter { it.status != 2 && it.id !in importing.value }
            if (open.isEmpty()) return@launch
            val beds = repo.bedDao.forShiftOnce(shift.id).associateBy { it.id }
            fun who(job: Job) = whoFor(job, beds)
            val batch =
                prepareTidy(
                    open.map { job ->
                        val (initials, mrn, parts) = who(job)
                        // Tidy works from your own words where it has them, not an earlier headline.
                        val words = ImportResult.fromJson(job.aiJson)?.original ?: job.text
                        TidyJob(job.id, words, initials, mrn, parts)
                    },
                )
            if (batch.lines.isEmpty()) {
                snackbarHostState.showSnackbar("Nothing to tidy that can leave the phone safely.")
                return@launch
            }
            tidying.value = true
            // Names typed into a job have no label to find them by, so Gemma reads every line first.
            val checked = try { gemmaCheck(app, batch.lines, batch.restore) } finally { tidying.value = false }
            if (checked == null) {
                snackbarHostState.showSnackbar(
                    "Tidy needs the on-phone Gemma check (Settings, AI IMPORT) so names you typed are hidden. Nothing sent.",
                    duration = SnackbarDuration.Long,
                )
                return@launch
            }
            if (checked.isEmpty()) {
                snackbarHostState.showSnackbar("Nothing to tidy that can leave the phone safely.")
                return@launch
            }
            val byLine = checked.associateBy { it.id }
            tidying.value = true
            val result =
                try {
                    ImportClient.tidy(
                        apiKey = ImportPrefs.apiKey(app),
                        model = ImportPrefs.model(app),
                        userMessage =
                            tidyUserMessage(
                                importClock.format(Date()),
                                shift.pod,
                                checked.map { it.id to it.text },
                                ImportPrefs.level(app),
                                ImportPrefs.shiftType(app),
                            ),
                    )
                } finally {
                    tidying.value = false
                }
            result
                .onSuccess { items ->
                    val before = mutableListOf<Job>()
                    var changed = 0
                    items.forEach { item ->
                        val line = byLine[item.id ?: return@forEach] ?: return@forEach
                        val typed = batch.ids[line.id] ?: return@forEach
                        // A typed job with a name in it shows that name as initials.
                        val target = typed.copy(initials = typed.initials.ifBlank { line.nameInitials })
                        val current = repo.jobDao.byId(target.jobId) ?: return@forEach
                        if (current.status == 2) return@forEach
                        val old = ImportResult.fromJson(current.aiJson)
                        val kept = old?.original ?: current.text
                        // Claude may reword the job; every name, MRN and ward/bed in your words stays on it.
                        val restore = line.restore + listOfNotNull(
                            target.initials.takeIf { it.isNotBlank() }?.let { "[PT]" to it },
                            target.mrn.takeIf { it.isNotBlank() }?.let { "[MRN]" to it },
                        ).filter { (k, _) -> k !in line.restore }
                        val text = tidiedText(kept, item.summary.orEmpty(), restore) ?: return@forEach
                        val headline = restoreLine(item.summary.orEmpty(), restore).trim()
                        val consult = item.consult?.takeIf { it.isNotBlank() }?.let { restoreLine(it, restore) }?.takeIf { !PLACEHOLDER.containsMatchIn(it) }
                        val next =
                            (old ?: ImportResult()).copy(
                                summary = headline,
                                priority = item.priority,
                                due_by = item.due_by?.takeIf { it.isNotBlank() } ?: old?.due_by,
                                consult = consult,
                                original = kept,
                                model = old?.model ?: ImportPrefs.model(app),
                            )
                        before += current
                        val updated = current.copy(text = text, priority = next.priorityLevel, aiJson = next.toJson())
                        repo.updateJob(updated)
                        val due = next.dueAt(System.currentTimeMillis())
                        if (due != null && current.timerEndAt == null) repo.setJobTimer(updated, due)
                        changed++
                    }
                    rememberForUndo("Tidy", before)
                    bumpGeneration()
                    val notSent = batch.skipped.size + (batch.lines.size - checked.size)
                    val left = if (notSent == 0) "" else " $notSent left as they were (couldn't be cleaned)."
                    val res = snackbarHostState.showSnackbar("Tidied $changed jobs.$left", actionLabel = "UNDO", duration = SnackbarDuration.Long)
                    if (res == SnackbarResult.ActionPerformed) undoLast()
                }.onFailure { e ->
                    snackbarHostState.showSnackbar("Tidy didn't run: ${e.message ?: "error"}. Nothing changed.", duration = SnackbarDuration.Long)
                }
        }

    fun toggleWorkupStep(job: Job, index: Int) =
        viewModelScope.launch {
            val current = repo.jobDao.byId(job.id) ?: return@launch
            val result = ImportResult.fromJson(current.aiJson) ?: return@launch
            val done = result.done.orEmpty().toMutableSet()
            if (!done.add(index)) done.remove(index)
            repo.updateJob(current.copy(aiJson = result.copy(done = done.sorted()).toJson()))
        }

    /** Usable without Claude: who it is, then the approved text with initials and MRN back in. */
    private fun pendingImportText(local: LocalFields, bed: Bed?, approved: String): String {
        val body = reidentify(approved, local.initials.orEmpty(), local.mrn.orEmpty())
        return (importWho(local, bed) + "\n" + body).trim()
    }

    /**
     * Who the job is about, for the front of its line. On a bed that already
     * shows this patient, nothing (the bed heading says it). Otherwise the
     * initials, MRN and, when there is no bed to file under, the ward and bed.
     */
    private fun importWho(local: LocalFields, bed: Bed?): String {
        val initials = local.initials.orEmpty()
        val bedShowsThem =
            bed != null && (initials.isBlank() || bed.patientName.trim().equals(initials, ignoreCase = true))
        if (bedShowsThem) return ""
        val where =
            if (bed == null) {
                listOfNotNull(
                    local.building?.takeIf { it.isNotBlank() },
                    local.ward?.takeIf { it.isNotBlank() }?.let { "Wd $it" },
                    local.room?.takeIf { it.isNotBlank() }?.let { "Rm $it" },
                    local.bed?.takeIf { it.isNotBlank() }?.let { "Bed $it" },
                )
            } else {
                emptyList()
            }
        return (where + listOfNotNull(local.initials, local.mrn).filter { it.isNotBlank() }).joinToString(" ")
    }

    private suspend fun runImport(jobId: String) {
        if (jobId in importing.value) return
        val app = getApplication<Application>()
        val job = repo.jobDao.byId(jobId) ?: return
        val source = job.aiSource ?: return
        val stored = ImportResult.fromJson(job.aiJson)
        val local = stored?.local ?: LocalFields()
        val pod = repo.shiftDao.byId(job.shiftId)?.pod.orEmpty()
        importing.value = importing.value + jobId
        val result =
            try {
                ImportClient.import(
                    apiKey = ImportPrefs.apiKey(app),
                    model = ImportPrefs.model(app),
                    userMessage = importUserMessage(importClock.format(Date()), pod, source, ImportPrefs.level(app), ImportPrefs.shiftType(app)),
                )
            } finally {
                importing.value = importing.value - jobId
            }
        // Read again: the job may have been edited, completed or deleted meanwhile.
        val current = repo.jobDao.byId(jobId) ?: return
        result
            .onSuccess { raw ->
                val invented = inventedPlaceholders(source, raw)
                val latest = ImportResult.fromJson(current.aiJson)
                val sorted =
                    raw.reidentified(local.initials.orEmpty(), local.mrn.orEmpty()).copy(
                        local = local,
                        // What was there before Claude's line: kept, never replaced. So are your review and switch.
                        original = latest?.original ?: stored?.original ?: current.text,
                        review = latest?.review ?: stored?.review,
                        as_review = latest?.as_review ?: stored?.as_review,
                    )
                val bed = current.bedId?.let { repo.bedDao.byId(it) }
                val text = (importWho(local, bed) + " " + sorted.summary.orEmpty()).trim()
                val updated =
                    current.copy(
                        text = text,
                        priority = sorted.priorityLevel,
                        aiJson = sorted.toJson(),
                        aiPending = false,
                    )
                // An auto-saved import is undone in one step, so Claude's reply doesn't add another.
                if (undoSteps.lastOrNull()?.created?.contains(jobId) != true) rememberForUndo("Claude sorted a job", listOf(current))
                repo.updateJob(updated)
                if (Nudges.isChase(sorted.job_type, text)) Nudges.scheduleChase(app, updated.id)
                // A time on the page becomes the job's alarm, as a typed "0400" does.
                // One you set yourself while it was sorting stays.
                val due = sorted.dueAt(System.currentTimeMillis())
                if (due != null && current.timerEndAt == null) repo.setJobTimer(updated, due)
                when {
                    invented.isNotEmpty() ->
                        snackbarHostState.showSnackbar(
                            "Check this job: the reply named ${invented.joinToString()} which wasn't in the photo.",
                            duration = SnackbarDuration.Long,
                        )
                    sorted.escalate_now == true ->
                        snackbarHostState.showSnackbar("Escalate now: $text", duration = SnackbarDuration.Long)
                }
            }.onFailure { e ->
                repo.updateJob(current.copy(aiPending = true))
                snackbarHostState.showSnackbar(
                    "Saved as AI pending. ${e.message ?: "Import failed."} Tap Retry on the job.",
                    duration = SnackbarDuration.Long,
                )
            }
    }

    private val importClock = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun openJob(job: Job) {
        screen.value = Screen.JobDetail(job.id)
    }

    /** Move a single job to another bed (or off the beds entirely). */
    fun moveJobToBed(job: Job, bed: Bed?) =
        viewModelScope.launch {
            repo.updateJob(job.copy(bedId = bed?.id, bed = bed?.label.orEmpty()))
        }

    // ---- Wellbeing ----

    fun recordBreak() =
        viewModelScope.launch {
            activeShift.value?.let {
                repo.recordBreak(it)
                snackbarHostState.showSnackbar("Break logged. Good.", duration = SnackbarDuration.Short)
            }
        }

    // ---- Handover ----

    val handoverText = MutableStateFlow("")

    /** The shift the handover was generated for, so reopening does not rebuild it. */
    private var handoverBuiltFor: String? = null

    /**
     * Everything on this shift as one shareable document. Organised by patient,
     * reviews as SOAP, so it can be handed to a scribe, an inbox or a file
     * without anyone having to reformat it.
     */
    fun openShiftExport() {
        val shift = activeShift.value ?: return
        openNoteReview(
            buildShiftExport(shift, beds.value, jobs.value, reviews.value, rounds.value),
            "Shift export",
        )
    }

    /** One patient's notes, same format, for handing to one person. */
    fun openPatientExport(label: String) {
        val shift = activeShift.value ?: return
        openNoteReview(
            buildPatientExport(shift, label, beds.value, jobs.value, reviews.value, rounds.value),
            "Notes — ${label.trim()}",
        )
    }

    /**
     * Built once per shift, then it is the user's document.
     *
     * This used to regenerate on every open, from all three entry points, so
     * editing the handover by hand and then coming back to it — which is the
     * normal way anyone uses a handover — silently replaced every edit with a
     * fresh generated copy. The Regenerate button is there for when a rebuild
     * is actually wanted.
     */
    fun openHandover() {
        val shift = activeShift.value ?: return
        if (handoverBuiltFor != shift.id || handoverText.value.isBlank()) {
            // A draft saved for THIS shift wins over a fresh build: it is the
            // user's words, and it is the only copy of them.
            handoverText.value =
                AppSettings.loadDraft(getApplication(), DRAFT_HANDOVER, shift.id)
                    ?: buildHandover(shift, jobs.value, reviews.value, rounds.value)
            handoverBuiltFor = shift.id
        }
        screen.value = Screen.Handover
    }

    fun editHandoverText(text: String) {
        handoverText.value = text
        activeShift.value?.let { AppSettings.saveDraft(getApplication(), DRAFT_HANDOVER, it.id, text) }
    }

    fun regenerateHandover() {
        val shift = activeShift.value ?: return
        preTidyText.value = handoverText.value.takeIf { it.isNotBlank() }
        handoverText.value = buildHandover(shift, jobs.value, reviews.value, rounds.value)
        handoverBuiltFor = shift.id
        AppSettings.saveDraft(getApplication(), DRAFT_HANDOVER, shift.id, handoverText.value)
    }

    fun setHandoverNote(note: String) =
        viewModelScope.launch {
            activeShift.value?.let { repo.updateShift(it.copy(handoverNote = note)) }
        }

    fun openEndShift() {
        screen.value = Screen.EndShift
    }

    // ---- Escalation (time-stamped, for the documentation trail) ----

    /** An alarm on a review — "chase the gas at 04:00" is the common case. */
    fun setReviewReminder(review: Review, at: Long?) =
        viewModelScope.launch { repo.setReviewReminder(review, at) }

    fun recordEscalation(review: Review, to: String) =
        viewModelScope.launch {
            repo.updateReview(
                review.copy(
                    escalatedTo = to,
                    escalatedAt = System.currentTimeMillis(),
                    registrarNotified = true,
                ),
            )
        }

    fun clearEscalation(review: Review) =
        viewModelScope.launch {
            repo.updateReview(review.copy(escalatedTo = "", escalatedAt = null, registrarNotified = false))
        }

    // ---- Procedure logbook ----

    val procedures: StateFlow<List<ProcedureLog>> =
        repo.procedureDao.all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun logProcedure(
        name: String,
        supervision: String,
        outcome: String,
        notes: String,
    ) = viewModelScope.launch {
        repo.logProcedure(name, supervision, outcome, notes, activeShift.value?.id)
        snackbarHostState.showSnackbar("Logged: $name", duration = SnackbarDuration.Short)
    }

    fun deleteProcedureWithUndo(entry: ProcedureLog) =
        viewModelScope.launch {
            repo.deleteProcedure(entry)
            undoSnackbar("Logbook entry deleted") { repo.restoreProcedure(entry) }
        }

    // ---- Learning questions ----

    val learning: StateFlow<List<LearningItem>> =
        repo.learningDao.all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * A half-typed "look up later" question.
     *
     * It used to live inside the dialog, so tapping outside the dialog — or
     * pressing back, at 4am, with the question half written — discarded it
     * with no warning and no way back. Held out here it survives the dialog
     * closing, and reopening picks up where it left off.
     */
    val questionDraft = MutableStateFlow("")

    fun setQuestionDraft(text: String) {
        questionDraft.value = text
    }

    fun addQuestion(question: String, context: String = "") =
        viewModelScope.launch {
            if (question.isBlank()) return@launch
            questionDraft.value = ""
            repo.addLearning(question.trim(), context, activeShift.value?.id)
            snackbarHostState.showSnackbar("Saved to look up later", duration = SnackbarDuration.Short)
        }

    fun answerQuestion(item: LearningItem, answer: String) =
        viewModelScope.launch {
            repo.updateLearning(
                item.copy(
                    answer = answer,
                    answeredAt = if (answer.isBlank()) null else (item.answeredAt ?: System.currentTimeMillis()),
                ),
            )
        }

    fun toggleQuestionStar(item: LearningItem) =
        viewModelScope.launch { repo.updateLearning(item.copy(starred = !item.starred)) }

    fun deleteQuestionWithUndo(item: LearningItem) =
        viewModelScope.launch {
            repo.deleteLearning(item)
            undoSnackbar("Question deleted") { repo.restoreLearning(item) }
        }

    // ---- Photos (UroDay) ----

    /**
     * The photos on one round or review. Per-owner rather than a single shared
     * list because a card only ever wants its own, and a photo is expensive
     * enough to decode that handing every card the whole set would be wasteful.
     */
    fun photosFor(ownerId: String): Flow<List<Photo>> = repo.photoDao.forOwner(ownerId)

    fun attachPhoto(ownerId: String, fileName: String) =
        viewModelScope.launch { repo.addPhoto(ownerId, fileName) }

    fun setPhotoCaption(photo: Photo, caption: String) =
        viewModelScope.launch { repo.updatePhoto(photo.copy(caption = caption)) }

    fun deletePhotoWithUndo(photo: Photo) =
        viewModelScope.launch {
            repo.deletePhoto(photo)
            undoSnackbar("Photo deleted") { repo.restorePhoto(photo) }
        }

    fun deleteArchivedShiftWithUndo(shift: Shift) =
        viewModelScope.launch {
            val snapshot = repo.deleteShiftCascade(shift)
            if (screen.value is Screen.ArchiveDetail) screen.value = Screen.Home
            undoSnackbar("Shift deleted") { repo.restoreShiftCascade(snapshot) }
        }

    // ---- Ward rounds ----

    fun addRound() = viewModelScope.launch { activeShift.value?.let { repo.addRound(it.id) } }

    fun updateRound(round: WardRound) = viewModelScope.launch { repo.updateRound(round) }

    fun markRoundSeen(round: WardRound) = viewModelScope.launch { repo.updateRound(round.copy(seen = true)) }

    fun reopenRound(round: WardRound) = viewModelScope.launch { repo.updateRound(round.copy(seen = false)) }

    fun deleteRoundWithUndo(round: WardRound) =
        viewModelScope.launch {
            repo.deleteRound(round)
            undoSnackbar("Round entry deleted") { repo.restoreRound(round) }
        }

    // ---- Shared feedback ----

    fun noteCopied() =
        viewModelScope.launch {
            snackbarHostState.showSnackbar(
                "Note copied — paste into the record",
                duration = SnackbarDuration.Short,
            )
        }

    fun bumpGeneration() {
        dataGeneration.value += 1
    }

    /**
     * 6-second undo window. Compose's SnackbarHost places the snackbar in the
     * normal composition with real hit-testing, so the action is reliably
     * tappable — the bug that made undo useless in the old web app.
     */
    private fun undoSnackbar(
        message: String,
        restore: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            val showJob =
                launch {
                    val result =
                        snackbarHostState.showSnackbar(
                            message = message,
                            actionLabel = "UNDO",
                            withDismissAction = true,
                            duration = SnackbarDuration.Indefinite,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        restore()
                        bumpGeneration()
                    }
                }
            launch {
                kotlinx.coroutines.delay(6000)
                // Dismiss at exactly 6 s — but never interrupt a restore that
                // is already running from an UNDO tap.
                if (showJob.isActive) {
                    snackbarHostState.currentSnackbarData?.dismiss()
                }
            }
        }
    }
}

/** How long the capture receipt stays up before it clears itself. */
private const val RECEIPT_MS = 8_000L

private val receiptTime = SimpleDateFormat("HH:mm", Locale.getDefault())

/** Key for the hand-written handover draft kept on disk, stamped with its shift. */
private const val DRAFT_HANDOVER = "handover"

/** How long a line can be and still read as a reusable phrase, not a task. */
private const val QUICK_PHRASE_MAX_CHARS = 34

/** How many words a phrase can hold before it is really a sentence. */
private const val QUICK_PHRASE_MAX_WORDS = 5

/** A run of 5+ digits: an MRN, a pager number, a result — never a phrase. */
private val LONG_NUMBER = Regex("""\d{5,}""")

/**
 * Is this line a phrase worth a one-tap chip, or just a task that happens to
 * have been typed twice?
 *
 * The chip row sits above the capture bar on every screen, in every shift, so
 * whatever lands in it is permanent furniture. That is fine for "chase bloods"
 * and wrong for a sentence about one patient on one night: it reads as a task
 * that survived the shift, and tapping it quietly replaces whatever is in the
 * capture bar. So the bar is deliberately high — short, one line, few words,
 * and no patient-identifying numbers.
 */
internal fun isQuickPhrase(text: String): Boolean {
    val line = text.trim()
    if (line.isEmpty()) return false
    if (line.length > QUICK_PHRASE_MAX_CHARS) return false
    if (line.contains('\n')) return false
    if (line.count { it == ' ' } + 1 > QUICK_PHRASE_MAX_WORDS) return false
    // An MRN in a chip is a patient's identity on display on every screen for
    // the rest of the phone's life. It is also proof this was about one person.
    if (LONG_NUMBER.containsMatchIn(line)) return false
    return true
}
