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
    /** Line id -> placeholder -> what it stood for in that job's words. Stays on the phone. */
    val restore: Map<String, Map<String, String>> = emptyMap(),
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
    val restore = linkedMapOf<String, Map<String, String>>()
    jobs.forEach { job ->
        if (job.text.isBlank()) return@forEach
        val identity = LocalIdentity(mrn = job.mrn, initials = job.initials, nameParts = job.nameParts)
        val scrubbed = scrubForImport(job.text, identity)
        val back = LinkedHashMap(scrubbed.placeholders)
        var text = scrubbed.text
        if (job.initials.length >= 2) {
            val re = Regex("""(?<![\p{L}\p{N}\[])${Regex.escape(job.initials)}(?![\p{L}\p{N}\]])""")
            if (re.containsMatchIn(text)) back.putIfAbsent("[PT]", job.initials)
            text = text.replace(re, "[PT]")
        }
        if (job.initials.isNotBlank()) back.putIfAbsent("[PT]", job.initials)
        if (job.mrn.isNotBlank()) back.putIfAbsent("[MRN]", job.mrn)
        if (leakCheck(text, identity).isNotEmpty()) {
            skipped += job.jobId
            return@forEach
        }
        val id = "J${lines.size + 1}"
        lines += id to text
        ids[id] = job
        restore[id] = back
    }
    return TidyBatch(lines, ids, skipped, restore)
}

/** One tidy line after the on-phone Gemma check, and how to put its placeholders back on the phone. */
data class CheckedLine(
    val id: String,
    val text: String,
    /** Placeholder -> what it stood for, exactly as written in the job (names as typed, never shortened). */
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
    base: Map<String, Map<String, String>> = emptyMap(),
): List<CheckedLine> =
    lines.mapNotNull { (id, text) ->
        val before = base[id].orEmpty()
        val pass = applyFound(text, before, LocalIdentity(), found)
        val restore = before + pass.added
        val firstName = pass.added.entries.firstOrNull { it.key.startsWith("[NAME_") }?.value.orEmpty()
        val still = pass.removed.any { bounded(it).containsMatchIn(stripPlaceholders(pass.text)) }
        if (still) null else CheckedLine(id, pass.text, restore, initialsOf(firstName))
    }

fun restoreLine(
    text: String,
    restore: Map<String, String>,
): String = restore.entries.fold(text) { acc, (k, v) -> acc.replace(k, v) }

private val ANY_PLACEHOLDER = Regex("""\[[A-Z]+(?:_\d+)?]""")

/** Name, then MRN, then where: the order identifiers go back on the front of a tidied line. */
private fun identifierRank(placeholder: String): Int? =
    when {
        placeholder == "[PT]" || placeholder.startsWith("[NAME_") -> 0
        placeholder == "[MRN]" || placeholder.startsWith("[ID_") -> 1
        placeholder == "[LOC]" -> 2
        else -> null
    }

/**
 * The board line after a tidy. Claude may reword the job, but every name,
 * initials, MRN and ward or bed that was in [original] is still on the line
 * afterwards, exactly as written there: anything Claude's [headline] left out
 * goes back on the front. Returns null, so the job is left as it was, when a
 * placeholder could not be put back or an identifier would still be missing.
 */
fun tidiedText(
    original: String,
    headline: String,
    restore: Map<String, String>,
): String? {
    val back = restoreLine(headline, restore).trim()
    if (back.isBlank() || ANY_PLACEHOLDER.containsMatchIn(back)) return null
    val keep =
        restore.entries
            .mapNotNull { (k, v) -> identifierRank(k)?.let { it to v.trim() } }
            .filter { (_, v) -> v.isNotBlank() && original.contains(v, ignoreCase = true) }
            .distinctBy { it.second.lowercase() }
            .sortedWith(compareBy({ it.first }, { original.indexOf(it.second, ignoreCase = true) }))
            .map { it.second }
    val missing =
        keep.filter { v -> !back.contains(v, ignoreCase = true) }
            // "Mary miller" going back on already brings "Mary" with it.
            .let { m -> m.filter { v -> m.none { o -> o != v && o.contains(v, ignoreCase = true) } } }
    val out = if (missing.isEmpty()) back else missing.joinToString(" ") + " · " + back
    return out.takeIf { r -> keep.all { r.contains(it, ignoreCase = true) } }
}
