package com.nightshift.tracker.ui.capture

/**
 * Turns one vomited line into a structured job.
 *
 * The way this actually gets used is not "fill in a form" — it is one box, at
 * speed, in the order the words come out:
 *
 *   "b56 MB 122484 chase potassium"      -> bed 56, MB, MRN 122484, the task
 *   "b1w9b JS 9981234 review at 0400"    -> bed 1W9B, JS, MRN, alarm at 04:00
 *   "b12 chase potassium !1 30m"         -> bed 12, urgent, 30-minute timer
 *   "review bloods later"                -> no bed, routine, no timer
 *
 * Identity is read as a *leading run*: bed, initials and MRN are only taken
 * from the front of the line, and the first token that is none of those ends
 * the run — everything after it is the task, untouched. That is what stops
 * "b12 do bloods" reading "do" as somebody's initials, and it is why the task
 * text never has to be quoted or delimited.
 *
 * Parsing is always *shown* before it commits (the chips under the bar), so it
 * never silently guesses wrong — the user can see it and correct it.
 */
data class ParsedCapture(
    val text: String,
    val bed: String,
    /** Patient initials or name, when the line led with them. */
    val patient: String = "",
    val mrn: String = "",
    val priority: Int = 2,
    val timerMinutes: Int? = null,
    /** Absolute deadline in epoch millis, from a clock time like "at 0400". */
    val dueAt: Long? = null,
) {
    val isEmpty: Boolean get() = text.isBlank() && bed.isBlank()
}

/**
 * Clock times, written however they come out at 3 am: 0400, 04:00, 4am,
 * 4.30pm, midnight, midday. A time already past today means tomorrow, which
 * is almost always what a night shift means by "6 o'clock".
 */
private val AMPM_TIME =
    Regex("""\b(?:at\s+|by\s+|due\s+|@)?(1[0-2]|0?[1-9])(?:[:.]([0-5]\d))?\s*(am|pm)\b""", RegexOption.IGNORE_CASE)
private val COLON_TIME =
    Regex("""\b(?:at\s+|by\s+|due\s+|@)?([01]?\d|2[0-3]):([0-5]\d)\b""")
private val FOUR_DIGIT_TIME =
    Regex("""\b(?:at\s+|by\s+|due\s+|@)?([01]\d|2[0-3])([0-5]\d)\b""")
private val MIDNIGHT = Regex("""\b(?:at\s+|by\s+|due\s+)?midnight\b""", RegexOption.IGNORE_CASE)
private val MIDDAY = Regex("""\b(?:at\s+|by\s+|due\s+)?(?:midday|noon)\b""", RegexOption.IGNORE_CASE)

/** The next time the clock reads [hour]:[minute] — today if still ahead. */
private fun nextOccurrence(hour: Int, minute: Int, now: Long): Long {
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = now
    cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
    cal.set(java.util.Calendar.MINUTE, minute)
    cal.set(java.util.Calendar.SECOND, 0)
    cal.set(java.util.Calendar.MILLISECOND, 0)
    if (cal.timeInMillis <= now) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
    return cal.timeInMillis
}

/**
 * Finds the first clock time in [text] and reports both the absolute deadline
 * it means and the span it occupied, so the caller can cut it out of the words.
 */
private fun findClock(text: String, now: Long): Pair<Long, IntRange>? {
    AMPM_TIME.find(text)?.let { m ->
        val rawHour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val isPm = m.groupValues[3].lowercase() == "pm"
        val hour =
            when {
                isPm && rawHour != 12 -> rawHour + 12
                !isPm && rawHour == 12 -> 0
                else -> rawHour
            }
        return nextOccurrence(hour, minute, now) to m.range
    }
    COLON_TIME.find(text)?.let { m ->
        return nextOccurrence(m.groupValues[1].toInt(), m.groupValues[2].toInt(), now) to m.range
    }
    FOUR_DIGIT_TIME.find(text)?.let { m ->
        return nextOccurrence(m.groupValues[1].toInt(), m.groupValues[2].toInt(), now) to m.range
    }
    MIDNIGHT.find(text)?.let { return nextOccurrence(0, 0, now) to it.range }
    MIDDAY.find(text)?.let { return nextOccurrence(12, 0, now) to it.range }
    return null
}

/**
 * A clock time typed on its own, into a picker rather than into a sentence.
 * Here a bare number is unambiguous — nobody types "400" into a field labelled
 * "at" and means a dose — so "7" is 07:00 and "400" is 04:00. parseCapture
 * deliberately does not accept those: in a whole line they'd eat real numbers.
 */
fun parseClock(raw: String, now: Long = System.currentTimeMillis()): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    findClock(trimmed, now)?.let { return it.first }
    if (!trimmed.all { it.isDigit() }) return null
    val (hour, minute) =
        when (trimmed.length) {
            1, 2 -> trimmed.toInt() to 0
            3 -> trimmed.substring(0, 1).toInt() to trimmed.substring(1).toInt()
            4 -> trimmed.substring(0, 2).toInt() to trimmed.substring(2).toInt()
            else -> return null
        }
    if (hour !in 0..23 || minute !in 0..59) return null
    return nextOccurrence(hour, minute, now)
}

// ---- the leading identity run: bed, initials, MRN ----

/** "b56", "r34", "w9b", and chained forms like "b1w9b" (bed 1, ward 9B). */
private val LOC_SHORT = Regex("""^(?:[brw]\d{1,3}[a-z]?)+$""", RegexOption.IGNORE_CASE)
private val LOC_WORD = Regex("""^(?:bed|room|rm|ward)$""", RegexOption.IGNORE_CASE)
private val LOC_NUMBER = Regex("""^\d{1,3}[a-z]?$""", RegexOption.IGNORE_CASE)
private val MRN_TOKEN = Regex("""^\d{5,9}$""")
private val INITIALS_TOKEN = Regex("""^[A-Za-z]{2,3}$""")

/**
 * Two- and three-letter things that are never somebody's initials. Without
 * this, "b12 CT chest" files the patient as "CT" — and the ones that matter
 * are exactly the ones a tired person types most.
 */
/** Words that introduce a record number rather than being one. */
private val MRN_WORD = Regex("""^(?:mrn|urn|ur|nhi|hrn)$""", RegexOption.IGNORE_CASE)

private val NOT_INITIALS =
    setOf(
        "ct", "mri", "us", "cxr", "abg", "vbg", "ecg", "egc", "fbc", "uec", "lft", "crp",
        "inr", "tft", "bsl", "iv", "im", "ng", "po", "pr", "sc", "id", "idc", "tov", "spc",
        "cbi", "ivc", "pca", "nbm", "dvt", "pe", "af", "met", "icu", "ed", "ot", "gcs",
        "cvc", "tta", "obs", "uo", "hb", "wcc", "egf", "mg", "ml", "mcg", "iu", "bd", "tds",
        "qid", "prn", "hrs", "min", "am", "pm", "kg", "cm", "mm",
        // record-number labels: these introduce an identifier, they are not one
        "mrn", "urn", "ur", "nhi", "hrn", "pt", "pts", "dob",
        // ordinary words that are the right length to be mistaken for initials
        "do", "go", "get", "see", "add", "ask", "put", "for", "and", "the", "new", "not",
        "but", "out", "off", "per", "via", "day", "why", "how", "who", "re", "up", "at",
        "in", "on", "if", "is", "to", "as", "by", "an", "or", "no", "ok", "let", "ask",
        "chg", "chk", "nil", "low", "big", "red", "hot", "all", "one", "two", "six", "ten",
    )

private fun normaliseBed(token: String): String {
    // "b56" is bed 56, not bed B56 — but "r34" and "w9b" keep their letter,
    // because there the letter is the location, not a marker.
    val stripped = if (Regex("""^b\d""", RegexOption.IGNORE_CASE).containsMatchIn(token)) token.drop(1) else token
    return stripped.uppercase()
}

private class Identity(val bed: String, val patient: String, val mrn: String, val rest: String)

private fun peelIdentity(raw: String): Identity {
    // Tokens with their positions, so what is left over can be sliced out of
    // the original string rather than rebuilt from the words. Rebuilding
    // flattened every line break in a pasted block into one run-on line.
    val matches = Regex("""\S+""").findAll(raw).toList()
    val tokens = matches.map { it.value }
    val bedParts = mutableListOf<String>()
    var patient = ""
    var mrn = ""
    var i = 0
    // An all-caps line carries no signal from capitalisation, so initials there
    // must earn their place by being followed by an MRN.
    val shouty = raw == raw.uppercase()

    while (i < tokens.size) {
        val token = tokens[i].trim('.', ',', ':', ';', '-')
        if (token.isEmpty()) break

        if (LOC_WORD.matches(token) && i + 1 < tokens.size && LOC_NUMBER.matches(tokens[i + 1])) {
            bedParts += tokens[i + 1].uppercase()
            i += 2
            continue
        }
        if (LOC_SHORT.matches(token) && token.any { it.isDigit() }) {
            bedParts += normaliseBed(token)
            i += 1
            continue
        }
        // "mrn 122345" — the label in front of the number.
        //
        // Without this, "mrn" was three letters followed by an MRN, which is
        // exactly the shape of initials followed by an MRN, so the patient's
        // name was set to the word "MRN" and the label was eaten as a name.
        if (MRN_WORD.matches(token) &&
            mrn.isEmpty() &&
            MRN_TOKEN.matches(tokens.getOrNull(i + 1)?.trim('.', ',', ':', ';', '-').orEmpty())
        ) {
            mrn = tokens[i + 1].trim('.', ',', ':', ';', '-')
            i += 2
            continue
        }
        if (mrn.isEmpty() && MRN_TOKEN.matches(token)) {
            mrn = token
            i += 1
            continue
        }
        if (patient.isEmpty() && INITIALS_TOKEN.matches(token) && token.lowercase() !in NOT_INITIALS) {
            val next = tokens.getOrNull(i + 1)?.trim('.', ',', ':', ';', '-').orEmpty()
            if ((token == token.uppercase() && !shouty) || MRN_TOKEN.matches(next)) {
                patient = token.uppercase()
                i += 1
                continue
            }
        }
        break
    }
    val rest =
        if (i == 0) {
            raw
        } else {
            raw.substring(matches[i - 1].range.last + 1)
        }
    return Identity(bedParts.joinToString(" "), patient, mrn, rest.trim())
}

// ---- the rest of the line ----

private val BED_WORD = Regex("""\bbed\s*(\d{1,3}[a-dA-D]?)\b""", RegexOption.IGNORE_CASE)
private val BANG_PRIORITY = Regex("""(?:^|\s)!([123])\b""")

/**
 * A duration is only a timer if it points forwards.
 *
 * "review in 30 mins" is a countdown. "seen 2 hours ago" is a fact about the
 * past — and it used to be read as a timer, which deleted the words out of the
 * task AND set an alarm for two hours' time. Both halves were wrong. A trailing
 * "ago" is the one reliable marker that a duration is looking backwards, so it
 * disqualifies the match and the words stay in the note where they were typed.
 */
private const val NOT_AGO = """(?!\s+ago\b)"""

private val MINUTES =
    Regex("""\b(\d{1,3})\s*(?:m|min|mins|minute|minutes)\b$NOT_AGO""", RegexOption.IGNORE_CASE)

private val HOURS =
    Regex(
        """\b(\d{1,2})(?:\.(\d))?\s*(?:h|hr|hrs|hour|hours)\b$NOT_AGO""",
        RegexOption.IGNORE_CASE,
    )
private val URGENT_WORDS = Regex("""\b(urgent|urgently|asap|now|stat)\b""", RegexOption.IGNORE_CASE)
private val ROUTINE_WORDS = Regex("""\b(routine|later|whenever|non[- ]urgent)\b""", RegexOption.IGNORE_CASE)
private val FILLER = Regex("""\b(in|at|for)\s*$""", RegexOption.IGNORE_CASE)

fun parseCapture(raw: String, now: Long = System.currentTimeMillis()): ParsedCapture {
    val identity = peelIdentity(raw)
    var text = identity.rest
    var bed = identity.bed
    var priority = 2
    var minutes: Int? = null
    var dueAt: Long? = null

    fun consume(regex: Regex, onMatch: (MatchResult) -> Unit) {
        val match = regex.find(text) ?: return
        onMatch(match)
        text = text.removeRange(match.range)
    }

    // Clock times first: "0400" must not be mistaken for anything else.
    findClock(text, now)?.let { (at, range) ->
        dueAt = at
        text = text.removeRange(range)
    }

    // Timer: hours first so "1h30" style input doesn't lose the hour.
    consume(HOURS) { m ->
        val whole = m.groupValues[1].toIntOrNull() ?: 0
        val tenths = m.groupValues[2].toIntOrNull() ?: 0
        minutes = whole * 60 + tenths * 6
    }
    consume(MINUTES) { m ->
        val mins = m.groupValues[1].toIntOrNull()
        if (mins != null) minutes = (minutes ?: 0) + mins
    }

    // A bed named mid-sentence ("chase the gas, bed 12") still counts, but it
    // has to say "bed" or "room".
    //
    // A bare bNN used to count here too, and that is not safe in the middle of
    // a sentence on a ward: "give B12" became bed 12, and the B12 was deleted
    // out of the task on its way. A leading bNN is still read as a bed by
    // peelIdentity, which is where that habit actually lives — "b56 MB 122484
    // chase potassium". Mid-sentence it is far more likely to be a vitamin
    // than a bed, and guessing wrong costs a word out of a clinical note.
    if (bed.isBlank()) consume(BED_WORD) { m -> bed = m.groupValues[1].uppercase() }

    consume(BANG_PRIORITY) { m -> priority = m.groupValues[1].toInt() }
    if (priority == 2) {
        consume(URGENT_WORDS) { priority = 1 }
    }
    if (priority == 2) {
        consume(ROUTINE_WORDS) { priority = 3 }
    }
    // "soon" is deliberately NOT consumed. Normal priority is already 2, so
    // matching it changed nothing and the word was simply deleted out of the
    // task — the user typed it, the app swallowed it, and nothing anywhere
    // recorded it. A word that buys no behaviour stays in the text.

    // Tidy the leftovers: collapse runs of spaces, drop dangling "in"/"at"/"for".
    //
    // Line breaks survive. A pasted block is one job, and a job whose text came
    // from somewhere else should still read the way it did there — flattening
    // it into a single paragraph loses whatever structure made it worth
    // pasting.
    text = text.replace(Regex("""[ \t]+"""), " ")
    text = text.replace(Regex("""[ \t]*\n[ \t]*"""), "\n")
    text = text.replace(Regex("""\n{3,}"""), "\n\n").trim()
    text = FILLER.replace(text, "").trim()
    text = text.trim(' ', ',', '-', ':')
    if (text.isNotEmpty()) text = text.replaceFirstChar { it.uppercase() }

    return ParsedCapture(
        text = text,
        bed = bed,
        patient = identity.patient,
        mrn = identity.mrn,
        priority = priority,
        timerMinutes = minutes,
        dueAt = dueAt,
    )
}

/** Human-readable summary of what the parser understood, for the chips. */
fun ParsedCapture.chips(): List<String> =
    buildList {
        if (bed.isNotBlank()) add(bedLabel(bed))
        if (patient.isNotBlank()) add(patient)
        if (mrn.isNotBlank()) add("MRN $mrn")
        add(
            when (priority) {
                1 -> "URGENT"
                3 -> "ROUTINE"
                else -> "SOON"
            },
        )
        timerMinutes?.let { m ->
            add(if (m >= 60 && m % 60 == 0) "timer ${m / 60}h" else "timer ${m}m")
        }
        dueAt?.let { due ->
            val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            val mins = ((due - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
            val within =
                if (mins >= 60) "in ${mins / 60}h ${mins % 60}m" else "in ${mins}m"
            add("due ${fmt.format(java.util.Date(due))} · $within")
        }
    }

/**
 * How a bed reads on screen. A purely numeric label gets "Bed" in front of it;
 * anything carrying its own letters ("R34", "1W9B") is already a location and
 * "Bed R34" would just be noise.
 */
fun bedLabel(label: String): String {
    if (label.isNotBlank() && label.all { it.isDigit() }) return "Bed $label"
    // "12W9B" is bed 12 on ward 9B: say so, rather than leave a code to decode at 3am.
    BED_ON_WARD.matchEntire(label.trim())?.let { m ->
        val g = m.groupValues
        return listOfNotNull(
            "Bed ${g[1]}",
            g[3].takeIf { it.isNotBlank() }?.let { "Rm $it" },
            "Wd ${g[2]}",
            g[4].takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
    return label
}

/** "12W9B", or with a room and building from an import: "6W7A R3 B05". */
private val BED_ON_WARD = Regex("""(\d{1,3}[A-Za-z]?)[Ww](\d{1,3}[A-Za-z]?)(?:\s+[Rr](\d{1,3}[A-Za-z]?))?(?:\s+([Bb]\d{2}))?""")
