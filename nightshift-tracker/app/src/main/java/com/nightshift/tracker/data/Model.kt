package com.nightshift.tracker.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Priority: 1 = URGENT (red), 2 = SOON (yellow), 3 = ROUTINE (green)
// Status:   0 = not started, 1 = in progress, 2 = done

@Entity(tableName = "shifts")
data class Shift(
    @PrimaryKey val id: String,
    val label: String,
    val startedAt: Long,
    val archived: Boolean = false,
    val archivedAt: Long? = null,
    /** Last time the user tapped "had a break" — drives the wellbeing chip. */
    val lastBreakAt: Long? = null,
    /** Free-text "watch out for" carried into the handover. */
    val handoverNote: String = "",
    /** The pod this shift covers, e.g. "Surg pod 1". Blank when none was picked. */
    val pod: String = "",
    /**
     * The pod's teams, one per line, copied onto the shift when it starts.
     *
     * Copied rather than looked up, so a shift keeps the teams it was worked
     * under even if the pod is edited or removed afterwards, and so they travel
     * in the backup with everything else.
     */
    val teams: String = "",
)

/** The teams this shift covers, in the order the pod lists them. */
fun Shift.teamList(): List<String> = teams.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

/** A named group of teams covered together on a shift. */
data class Pod(
    val name: String,
    val teams: List<String>,
)

/**
 * A bed on this shift. Beds are created explicitly — you add them one by one
 * at the start, then open one and put jobs under it — so a bed exists even
 * before it has any jobs, which a bed-as-text-label model cannot represent.
 */
@Entity(
    tableName = "beds",
    indices = [Index("shiftId")],
)
data class Bed(
    @PrimaryKey val id: String,
    val shiftId: String,
    val label: String,
    /** Initials or a name — whatever came out of the capture bar. */
    val patientName: String = "",
    val mrn: String = "",
    /**
     * The patient you keep thinking about.
     *
     * Not a priority — priority is about a single task. This is about a person:
     * the one whose obs you want to look at again before you sit down, who you
     * would mention first if someone asked how the shift was going.
     */
    val watch: Boolean = false,
    val createdAt: Long,
)

@Entity(
    tableName = "jobs",
    indices = [Index("shiftId")],
)
data class Job(
    @PrimaryKey val id: String,
    val shiftId: String,
    val text: String = "",
    /** Owning bed, when the job belongs to one. Null = unassigned. */
    val bedId: String? = null,
    /** Bed label copied for notes, handover and backups. */
    val bed: String = "",
    val priority: Int = 2,
    val status: Int = 0,
    val createdAt: Long,
    // Absolute epoch-millis deadline; null = no timer. Stored, not in-memory,
    // so timers survive process death and are re-armed after reboot.
    val timerEndAt: Long? = null,
    /**
     * Retired: handwriting capture was removed in 3.2.1 — it went unused.
     *
     * The column stays. Dropping one in SQLite before 3.35 (which minSdk 26
     * predates) means rebuilding the whole jobs table, and risking every job
     * on the device to delete a field nobody reads is a bad trade. Any ink
     * already captured also survives in the backups this way.
     */
    val inkJson: String? = null,
    /**
     * Must be said out loud at handover.
     *
     * Separate from priority and from done-ness: a job can be finished and
     * still be the thing the morning team needs to hear about, and an urgent
     * job may be entirely yours to close out. This is the only flag that
     * answers "does the next person need to know".
     */
    val handover: Boolean = false,
    /** Which of the shift's teams this belongs to. Blank = not assigned. */
    val team: String = "",
    /**
     * Photo import: what Claude made of the job (summary, red flags, workup,
     * ticks), as ImportResult JSON with initials and MRN already put back.
     * Null for every job not imported from a photo.
     */
    val aiJson: String? = null,
    /** Photo import that has not been sorted yet: no key, no signal, or a bad reply. */
    val aiPending: Boolean = false,
    /** The scrubbed text that was approved on the review screen, kept so Retry can resend it. */
    val aiSource: String? = null,
)

@Entity(
    tableName = "reviews",
    indices = [Index("shiftId")],
)
data class Review(
    @PrimaryKey val id: String,
    val shiftId: String,
    val bed: String = "",
    val patientName: String = "",
    val mrn: String = "",
    val reason: String = "",
    val priority: Int = 2,
    val a: String = "",
    val b: String = "",
    val c: String = "",
    val d: String = "",
    val e: String = "",
    val investigations: String = "",
    val impression: String = "",
    val plan: String = "",
    val registrarNotified: Boolean = false,
    // Time-stamped escalation: who, and when. Protects the documentation trail.
    val escalatedTo: String = "",
    val escalatedAt: Long? = null,
    // Done = hidden from the active list, parked in the Completed drawer.
    val done: Boolean = false,
    /** Optional alarm for this patient, e.g. recheck at 04:00. */
    val remindAt: Long? = null,
    /**
     * Must be said out loud at handover.
     *
     * Separate from priority and from done-ness: a job can be finished and
     * still be the thing the morning team needs to hear about, and an urgent
     * job may be entirely yours to close out. This is the only flag that
     * answers "does the next person need to know".
     */
    val handover: Boolean = false,
    /**
     * Which presentation this review was started from, so the card can show
     * that template's differential and workup prompts. The label, not the text:
     * the guidance is app content, not the user's words, and improving it later
     * should improve every review already started from it.
     */
    val templateKey: String = "",
    /** Which of the shift's teams this belongs to. Blank = not assigned. */
    val team: String = "",
    val createdAt: Long,
)

/**
 * Ward round entry (UroDay flavor's Rounds tab; table exists in both flavors
 * so backups stay interchangeable).
 */
@Entity(
    tableName = "ward_rounds",
    indices = [Index("shiftId")],
)
data class WardRound(
    @PrimaryKey val id: String,
    val shiftId: String,
    val bed: String = "",
    val patientName: String = "",
    val mrn: String = "",
    // Diagnosis / operation and post-op day, e.g. "TURP (POD 1)".
    val dxOp: String = "",
    val overnight: String = "",
    val exam: String = "",
    val results: String = "",
    val plan: String = "",
    val priority: Int = 3,
    // Seen on today's round = parked in the Seen drawer.
    val seen: Boolean = false,
    val createdAt: Long,
)

/**
 * Procedure logbook entry. Deliberately NOT tied to a shift's lifetime —
 * these accumulate across the whole term for the user's portfolio/CPD.
 */
@Entity(tableName = "procedures")
data class ProcedureLog(
    @PrimaryKey val id: String,
    val name: String,
    val supervision: String = SUPERVISION_LEVELS[3],
    val outcome: String = OUTCOMES[0],
    val notes: String = "",
    val shiftId: String? = null,
    val performedAt: Long,
)

val SUPERVISION_LEVELS = listOf("Observed", "Assisted", "Supervised", "Independent", "Taught someone")
val OUTCOMES = listOf("Success", "Difficult", "Failed", "Complication")

/** Common procedures offered as one-tap chips. Free text is always allowed. */
val COMMON_PROCEDURES =
    listOf(
        "IDC insertion (male)",
        "IDC insertion (female)",
        "Bladder washout",
        "3-way catheter",
        "Cannula (IV)",
        "Venepuncture",
        "ABG / VBG",
        "Blood cultures",
        "NG tube",
        "Catheter removal / TOV",
        "Suturing",
        "Wound review / dressing",
        "Lumbar puncture",
        "Ascitic tap",
        "Death certification",
        "Family discussion",
    )

/**
 * A question the user hit on shift and wants to close the loop on later.
 * Answered items become their own flashcards.
 */
@Entity(tableName = "learning_items")
data class LearningItem(
    @PrimaryKey val id: String,
    val question: String,
    val answer: String = "",
    val context: String = "",
    val shiftId: String? = null,
    val createdAt: Long,
    val answeredAt: Long? = null,
    val starred: Boolean = false,
)

/**
 * A photo attached to a ward round entry or a review — a wound, a stoma, a
 * catheter bag, a rash.
 *
 * Only the file NAME is stored. The image itself lives in the app's private
 * storage, never in the phone's gallery, so it is not picked up by Google
 * Photos, does not appear in the camera roll, and goes when the app goes.
 */
@Entity(
    tableName = "photos",
    indices = [Index("ownerId")],
)
data class Photo(
    @PrimaryKey val id: String,
    /** The round or review this belongs to. */
    val ownerId: String,
    val fileName: String,
    val caption: String = "",
    val createdAt: Long,
)

/** Query projection: one job phrase and how often it has been written. */
data class PhraseUse(
    val text: String,
    val uses: Int,
)

/** Whole-database snapshot used for JSON auto-backup, export and import. */
data class BackupPayload(
    val app: String = "nightshift-tracker",
    val schemaVersion: Int = 3,
    val exportedAt: Long,
    val shifts: List<Shift>,
    val jobs: List<Job>,
    val reviews: List<Review>,
    val rounds: List<WardRound> = emptyList(),
    val beds: List<Bed> = emptyList(),
    val procedures: List<ProcedureLog> = emptyList(),
    val learning: List<LearningItem> = emptyList(),
    /**
     * Photo records travel in the backup so captions and attachments survive a
     * restore, but the image FILES do not — they would bloat a rotating JSON
     * backup past any sane size. A restore onto a device that still has the
     * files relinks them; anywhere else the attachment shows as missing rather
     * than silently disappearing.
     */
    val photos: List<Photo> = emptyList(),
)

/** Full contents of one shift, used for cascade delete/undo and archive view. */
data class ShiftSnapshot(
    val shift: Shift,
    val jobs: List<Job>,
    val reviews: List<Review>,
    val rounds: List<WardRound>,
    val beds: List<Bed> = emptyList(),
    val photos: List<Photo> = emptyList(),
)
