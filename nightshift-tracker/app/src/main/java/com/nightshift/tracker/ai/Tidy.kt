package com.nightshift.tracker.ai

/** One open job going into an AI tidy: its words, and who it is about (kept on the phone). */
data class TidyJob(
    val jobId: String,
    val text: String,
    val initials: String = "",
    val mrn: String = "",
    val nameParts: List<String> = emptyList(),
)

/**
 * What a tidy sends: one line per job as "J1: scrubbed words", the map back
 * from J1 to the job, and the jobs left out because something identifying
 * could not be taken out of their words (those are never sent).
 */
data class TidyBatch(
    val lines: List<Pair<String, String>>,
    val ids: Map<String, TidyJob>,
    val skipped: List<String>,
)

/**
 * Scrubs every job the same way a photo is scrubbed, on the phone, then runs
 * the same leak check. Initials on their own become [PT] too. A job that
 * still leaks after that is left out of the tidy, not sent.
 */
fun prepareTidy(jobs: List<TidyJob>): TidyBatch {
    val lines = mutableListOf<Pair<String, String>>()
    val ids = linkedMapOf<String, TidyJob>()
    val skipped = mutableListOf<String>()
    jobs.forEach { job ->
        if (job.text.isBlank()) return@forEach
        val identity = LocalIdentity(mrn = job.mrn, initials = job.initials, nameParts = job.nameParts)
        var text = scrubForImport(job.text, identity).text
        if (job.initials.length >= 2) {
            text = text.replace(Regex("""(?<![\p{L}\p{N}\[])${Regex.escape(job.initials)}(?![\p{L}\p{N}\]])"""), "[PT]")
        }
        if (leakCheck(text, identity).isNotEmpty()) {
            skipped += job.jobId
            return@forEach
        }
        val id = "J${lines.size + 1}"
        lines += id to text
        ids[id] = job
    }
    return TidyBatch(lines, ids, skipped)
}

/** One tidy line after the on-phone Gemma check, and how to put its placeholders back on the phone. */
data class CheckedLine(
    val id: String,
    val text: String,
    /** Placeholder -> what the board shows instead: a name as its initials, anything else as written. */
    val restore: Map<String, String>,
    /** Initials of the first name Gemma found in the line, for a typed job that had none. */
    val nameInitials: String,
)

/** "Mary miller" is MM, "Mary" is M. */
fun initialsOf(name: String): String {
    val words = name.split(Regex("""[\s,.]+""")).filter { w -> w.any(Char::isLetter) }
    if (words.isEmpty()) return ""
    val first = words.first().first { it.isLetter() }
    val last = if (words.size > 1) words.last().first { it.isLetter() }.toString() else ""
    return (first + last).uppercase()
}

/**
 * Takes out of each line everything Gemma flagged (names typed into a job, phone
 * numbers, addresses), the same way an import does. A line where something
 * Gemma flagged is still there afterwards is dropped, never sent.
 */
fun checkLines(
    lines: List<Pair<String, String>>,
    found: List<Found>,
): List<CheckedLine> =
    lines.mapNotNull { (id, text) ->
        val pass = applyFound(text, emptyMap(), LocalIdentity(), found)
        val restore =
            pass.added.mapValues { (placeholder, original) ->
                if (placeholder.startsWith("[NAME_")) initialsOf(original) else original
            }
        val firstName = pass.added.entries.firstOrNull { it.key.startsWith("[NAME_") }?.value.orEmpty()
        val still = pass.removed.any { bounded(it).containsMatchIn(stripPlaceholders(pass.text)) }
        if (still) null else CheckedLine(id, pass.text, restore, initialsOf(firstName))
    }

fun restoreLine(
    text: String,
    restore: Map<String, String>,
): String = restore.entries.fold(text) { acc, (k, v) -> acc.replace(k, v) }
