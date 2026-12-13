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
