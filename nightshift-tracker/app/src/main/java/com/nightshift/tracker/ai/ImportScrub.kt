package com.nightshift.tracker.ai

import java.time.LocalDate
import java.time.Period

/**
 * Who the photo is about, read on the phone.
 *
 * Only [mrn], [initials], [ward], [room], [bed], [building] and [age] are ever stored. [nameParts]
 * and [dob] exist so the scrub and the leak check know what to look for, and
 * live only in memory for as long as the review screen is open.
 */
data class LocalIdentity(
    val mrn: String = "",
    val initials: String = "",
    val ward: String = "",
    val bed: String = "",
    val age: String = "",
    val room: String = "",
    val building: String = "",
    val nameParts: List<String> = emptyList(),
    val dob: String = "",
)

/**
 * True when an import can be saved and sent without the check screen: the
 * patient's initials, MRN, ward and bed were all read, the on-phone Gemma pass
 * finished, nothing identifying is left in the text, and there is a job in it.
 * Anything less stops on the check screen as before.
 */
fun importConfident(
    identity: LocalIdentity,
    gemmaDone: Boolean,
    leaks: List<String>,
    text: String,
): Boolean {
    if (!gemmaDone || leaks.isNotEmpty()) return false
    if (identity.initials.count { it.isLetter() } < 2) return false
    if (identity.mrn.isBlank() || identity.ward.isBlank() || identity.bed.isBlank()) return false
    val words = text.replace(Regex("""\[[A-Z_0-9]+\]"""), " ").split(Regex("""\s+""")).count { w -> w.any { it.isLetter() } }
    return words >= 2
}

/**
 * The text that may leave the phone, and what was taken out of it.
 *
 * [placeholders] maps each placeholder back to what it replaced. It is held in
 * memory only, for the review screen, and is never written anywhere.
 */
data class Scrubbed(
    val text: String,
    val identity: LocalIdentity,
    val placeholders: Map<String, String>,
) {
    /** How many identifiers were replaced. */
    val removed: Int get() = placeholders.size
}

val PLACEHOLDER = Regex("""\[(?:PT|MRN|DOB|LOC|X|(?:NAME|PHONE|ADDR|ID|DATE)_\d+)]""")

private val TITLES = setOf("mr", "mrs", "ms", "miss", "dr", "prof", "mx", "master", "sir")

private val LABELLED_MRN =
    Regex(
        """\b(?:MRN|M\.R\.N\.?|URN|UR|U\.R\.?|UR\s*No\.?|MRN\s*No\.?|Hosp(?:ital)?\s*(?:No|Number|ID)\.?|""" +
            """Medical\s+Record\s+(?:No|Number)\.?|Med\s*Rec\s*No\.?|Patient\s+(?:ID|No|Number)|PID)""" +
            """\s*[:#.\-]?\s*(?:No\.?\s*)?[:#]?\s*([0-9OoIl|]{4,12})(?![0-9A-Za-z])""",
        RegexOption.IGNORE_CASE,
    )
private val DIGIT_RUN = Regex("""(?<!\d)(\d+)(?!\d)""")
private val LABELLED_NAME =
    Regex(
        """\b(?:Patient\s+name|Pt\s+name|Name|Patient|Pt)\s*[:\-]\s*([A-Za-z][A-Za-z'\- ,.]{1,60})""",
        RegexOption.IGNORE_CASE,
    )
private val SURNAME_LABEL =
    Regex("""\b(?:Surname|Family\s+name|Last\s+name)\s*[:\-]\s*([A-Za-z][A-Za-z'\-]{1,40})""", RegexOption.IGNORE_CASE)
private val GIVEN_LABEL =
    Regex(
        """\b(?:Given\s+names?|First\s+names?|Forenames?)\s*[:\-]\s*([A-Za-z][A-Za-z'\- ]{1,40})""",
        RegexOption.IGNORE_CASE,
    )

/** "SMITH, John" printed at the start of a label line, surname in capitals. */
private val CAPS_NAME_LINE = Regex("""^\s*([A-Z][A-Z'\-]{1,})\s*,\s*([A-Z][A-Za-z'\-]+)""")

/**
 * DHR's banner: "SMITH, John Anthony" or "smith, John Anthony", surname in any
 * case, then capitalised given names, then the end of the line, a gap, a
 * bracket or a number. Clinical words before a comma ("Plan, Review") are not names.
 */
private val BANNER_NAME =
    Regex("""^\s*([A-Za-z][A-Za-z'\-]{1,30})\s*,\s*([A-Z][A-Za-z'\-]+(?:\s[A-Z][A-Za-z'\-]+){0,3})(?=\s{2,}|\s*\(|\s*$|\s+\d)""")
private val NOT_SURNAMES =
    setOf(
        "plan", "note", "notes", "review", "impression", "imp", "issues", "issue", "hx", "pmhx", "dx", "obs",
        "bloods", "meds", "assessment", "ok", "yes", "no", "pt", "patient", "ward", "bed", "room", "team",
        "unit", "doctor", "dr", "nurse", "consultant", "reg", "intern", "and", "or", "the", "nil", "for",
    )
private val DATE = Regex("""\b\d{1,2}[/.\-]\d{1,2}[/.\-](?:\d{4}|\d{2})\b""")
private val WORD_DATE =
    Regex(
        """\b\d{1,2}(?:st|nd|rd|th)?\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\.?,?\s+\d{4}\b""",
        RegexOption.IGNORE_CASE,
    )
private val LABELLED_DOB =
    Regex(
        """\b(?:DOB|D\.O\.B\.?|Date\s+of\s+birth|Born)\s*[:.\-]?\s*(\d{1,2}[/.\-]\d{1,2}[/.\-](?:\d{4}|\d{2}))""",
        RegexOption.IGNORE_CASE,
    )
private val AGE_LABEL = Regex("""\b(?:Age|Aged)\s*[:.]?\s*(\d{1,3})\b""", RegexOption.IGNORE_CASE)
private val AGE_SUFFIX = Regex("""\b(\d{1,3})\s*(?:yo|y/o|y\.o\.|yrs?|years?\s+old)\b""", RegexOption.IGNORE_CASE)
private val AGE_SEX = Regex("""\b(\d{1,3})\s?([MF])\b""")

private val EMAIL = Regex("""\b[\w.+\-]+@[\w\-]+(?:\.[\w\-]+)+\b""")
private val URL = Regex("""\b(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
private val IHI = Regex("""\b\d{4}[ \-]?\d{4}[ \-]?\d{4}[ \-]?\d{4}\b""")
private val MEDICARE = Regex("""\b\d{4}[ \-]?\d{5}[ \-]?\d(?:[ \-/]?\d)?\b""")
private val PHONES =
    listOf(
        Regex("""(?:\+?61[ \-]?|\b0)4\d{2}[ \-]?\d{3}[ \-]?\d{3}\b"""),
        Regex("""(?:\+?61[ \-]?|\b0)[2378][ \-]?\d{4}[ \-]?\d{4}\b"""),
        Regex("""\(0[2378]\)[ \-]?\d{4}[ \-]?\d{4}\b"""),
        Regex("""\b1[38]00[ \-]?\d{3}[ \-]?\d{3}\b"""),
        Regex("""\b13[ \-]?\d{2}[ \-]?\d{2}\b"""),
    )
private val STREET =
    Regex(
        """\b(?:(?:Unit|U)\s*\d+[A-Za-z]?\s*/\s*)?\d{1,5}[A-Za-z]?(?:\s*/\s*\d{1,5}[A-Za-z]?)?\s+""" +
            """(?:[A-Z][a-z'\-]+\s+){1,3}""" +
            """(?:St|Street|Rd|Road|Ave|Avenue|Pl|Place|Cres|Crescent|Ct|Court|Dr|Drive|Way|Cct|Circuit|""" +
            """Tce|Terrace|Cl|Close|Pde|Parade|Blvd|Boulevard|Hwy|Highway|Ln|Lane|Gr|Grove)\b\.?""",
    )
private val SUBURB_POSTCODE =
    Regex("""\b(?:[A-Z][A-Za-z'\-]+\s+){0,3}(?:ACT|NSW|VIC|QLD|SA|WA|TAS|NT)\s+\d{4}\b""")
private val TITLE_NAME =
    Regex("""\b(?:Mr|Mrs|Ms|Miss|Dr|Prof|Mx)\.?\s+([A-Z][A-Za-z'\-]+(?:\s+[A-Z][A-Za-z'\-]+)?)""")
private val NOK_LABEL =
    Regex(
        """\b(?:NOK|Next\s+of\s+kin|Contact|GP|Emergency\s+contact)\s*[:\-]\s*([A-Z][A-Za-z'\-]+(?:\s+[A-Z][A-Za-z'\-]+){0,2})""",
        RegexOption.IGNORE_CASE,
    )

/** A person named by their role: "RN Kelly", "daughter Sue", "Reg Nguyen". */
private val ROLE_NAME =
    Regex(
        """\b(?:RN|EN|CN|CNC|NUM|MO|Reg|Registrar|Consultant|Intern|Resident|Daughter|Son|Wife|Husband|Partner|""" +
            """Mother|Mum|Father|Dad|Sister|Brother|Niece|Nephew|Grandson|Granddaughter|Friend|Carer|Neighbour)""" +
            """\s*:?\s+([A-Z][a-z'\-]+(?:\s+[A-Z][a-z'\-]+)?)""",
        RegexOption.IGNORE_CASE,
    )

/** A day and month with no year, only where the words around it say it is a date. */
private val SHORT_DATE =
    Regex("""\b(?:on|from|since|until|till|dated|adm(?:itted)?|d/c|discharged)\s+(\d{1,2}/\d{1,2})\b""", RegexOption.IGNORE_CASE)


/** Things that look like a phone number written in groups, e.g. "62 44 21 11". */
private val SPACED_DIGITS = Regex("""\b\d{2,4}(?:[ \-]\d{2,4}){2,}\b""")
private val LONG_DIGITS = Regex("""\d{6,}""")

/**
 * Reads who the page is about. Nothing here leaves the phone.
 *
 * MRN: a labelled one wins; otherwise the first bare digit run in [mrnDigits]
 * that is not a 10-digit number starting with 0 (a phone).
 */
fun parseIdentity(
    raw: String,
    mrnDigits: IntRange = 6..10,
    today: LocalDate = LocalDate.now(),
): LocalIdentity {
    val lines = raw.lines().map { it.trim() }.filter { it.isNotBlank() }

    val mrn =
        LABELLED_MRN.findAll(raw).mapNotNull { mrnValue(it.groupValues[1]) }.firstOrNull { it.length in mrnDigits }
            ?: DIGIT_RUN.findAll(raw)
                .map { it.groupValues[1] }
                .firstOrNull { it.length in mrnDigits && !(it.length == 10 && it.startsWith("0")) && !isPartOfDate(raw, it) }
            ?: ""

    var given = ""
    var surname = ""
    val labelled = LABELLED_NAME.find(raw)?.groupValues?.get(1)?.lineSequence()?.first()?.trim()
    if (!labelled.isNullOrBlank()) {
        if (labelled.contains(',')) {
            surname = labelled.substringBefore(',').trim()
            given = labelled.substringAfter(',').trim()
        } else {
            val words = nameWords(labelled)
            given = words.firstOrNull().orEmpty()
            surname = if (words.size > 1) words.last() else ""
        }
    }
    SURNAME_LABEL.find(raw)?.let { surname = it.groupValues[1].trim() }
    GIVEN_LABEL.find(raw)?.let { given = it.groupValues[1].trim() }
    if (given.isBlank() && surname.isBlank()) {
        (
            lines.take(6).firstNotNullOfOrNull { CAPS_NAME_LINE.find(it) }
                ?: lines.take(12).firstNotNullOfOrNull { l ->
                    BANNER_NAME.find(l)?.takeIf { it.groupValues[1].lowercase() !in NOT_SURNAMES }
                }
        )?.let {
            surname = it.groupValues[1]
            given = it.groupValues[2]
        }
    }
    val nameParts =
        (nameWords(given) + nameWords(surname))
            .distinctBy { it.lowercase() }
    val g = nameWords(given).firstOrNull()
    val s = nameWords(surname).firstOrNull()
    val initials =
        when {
            g != null && s != null -> "${g.first()}${s.first()}"
            g != null -> "${g.first()}"
            s != null -> "${s.first()}"
            else -> ""
        }.uppercase()

    val dob = LABELLED_DOB.find(raw)?.groupValues?.get(1).orEmpty()
    val age =
        AGE_LABEL.find(raw)?.groupValues?.get(1)
            ?: AGE_SUFFIX.find(raw)?.groupValues?.get(1)
            ?: ageFromDob(dob, today)
            ?: AGE_SEX.find(raw)?.groupValues?.get(1)?.takeIf { (it.toIntOrNull() ?: 0) in 1..119 }
            ?: ""

    val where = parseLocation(raw)
    return LocalIdentity(
        mrn = mrn,
        initials = initials,
        ward = where.ward,
        bed = where.bed,
        room = where.room,
        building = where.building,
        age = age,
        nameParts = nameParts,
        dob = dob,
    )
}

/**
 * An MRN as the camera read it, with the usual misreads put right: O for 0, I, l or | for 1.
 * Null when it is mostly letters, so "MRN: Ollie" is not taken for a number.
 */
internal fun mrnValue(written: String): String? {
    if (written.count(Char::isDigit) * 2 < written.length) return null
    val digits = written.map { c -> when (c) { 'O', 'o' -> '0'; 'I', 'l', '|' -> '1'; else -> c } }.joinToString("")
    return digits.takeIf { d -> d.all(Char::isDigit) && d.length >= 4 }
}

private fun nameWords(s: String): List<String> =
    s.split(Regex("""[\s,.]+"""))
        .map { it.trim('\'', '-') }
        .filter { it.length >= 2 && it.first().isLetter() && it.lowercase() !in TITLES }

private fun isPartOfDate(raw: String, digits: String): Boolean =
    DATE.findAll(raw).any { it.value.contains(digits) }

private fun ageFromDob(dob: String, today: LocalDate): String? {
    val parts = dob.split('/', '.', '-').mapNotNull { it.toIntOrNull() }
    if (parts.size != 3) return null
    val year = if (parts[2] < 100) (if (parts[2] > today.year % 100) 1900 else 2000) + parts[2] else parts[2]
    return runCatching { Period.between(LocalDate.of(year, parts[1], parts[0]), today).years }
        .getOrNull()
        ?.takeIf { it in 0..119 }
        ?.toString()
}

/**
 * Replaces every identifier the rules can find with a placeholder.
 *
 * Order matters: the most specific patterns go first so that, for example, a
 * phone number is not half-eaten by the date rule.
 */
fun scrubForImport(
    raw: String,
    identity: LocalIdentity,
): Scrubbed {
    val map = linkedMapOf<String, String>() // placeholder -> original
    val counters = mutableMapOf<String, Int>()
    var text = raw

    fun numbered(kind: String, original: String): String {
        map.entries.firstOrNull { it.value == original && it.key.startsWith("[$kind") }?.let { return it.key }
        val n = (counters[kind] ?: 0) + 1
        counters[kind] = n
        return "[${kind}_$n]".also { map[it] = original }
    }

    fun fixed(tag: String, original: String): String {
        map.putIfAbsent(tag, original)
        return tag
    }

    fun replaceAll(regex: Regex, make: (MatchResult) -> String) {
        text = regex.replace(text) { m -> if (PLACEHOLDER.matches(m.value)) m.value else make(m) }
    }

    replaceAll(EMAIL) { numbered("ID", it.value) }
    replaceAll(URL) { numbered("ID", it.value) }
    replaceAll(IHI) { numbered("ID", it.value) }

    // The MRN, labelled or bare, wherever it appears.
    replaceAll(LABELLED_MRN) { m ->
        val written = m.groupValues[1]
        val digits = mrnValue(written) ?: return@replaceAll m.value
        m.value.replace(written, if (digits == identity.mrn) fixed("[MRN]", written) else numbered("ID", written))
    }
    if (identity.mrn.isNotBlank()) {
        replaceAll(Regex("""(?<!\d)${Regex.escape(identity.mrn)}(?!\d)""")) { fixed("[MRN]", it.value) }
    }

    PHONES.forEach { re -> replaceAll(re) { numbered("PHONE", it.value) } }
    replaceAll(MEDICARE) { numbered("ID", it.value) }

    replaceAll(LABELLED_DOB) { m -> m.value.replace(m.groupValues[1], fixed("[DOB]", m.groupValues[1])) }
    if (identity.dob.isNotBlank()) {
        replaceAll(Regex(Regex.escape(identity.dob))) { fixed("[DOB]", it.value) }
    }
    replaceAll(DATE) { numbered("DATE", it.value) }
    replaceAll(WORD_DATE) { numbered("DATE", it.value) }
    replaceAll(SHORT_DATE) { m -> m.value.replace(m.groupValues[1], numbered("DATE", m.groupValues[1])) }

    replaceAll(STREET) { numbered("ADDR", it.value) }
    replaceAll(SUBURB_POSTCODE) { numbered("ADDR", it.value) }

    // The patient's own name, every part of it, anywhere on the page.
    identity.nameParts.forEach { part ->
        replaceAll(Regex("""\b${Regex.escape(part)}\b""", RegexOption.IGNORE_CASE)) { fixed("[PT]", it.value) }
    }
    // A run of [PT]s left by "SMITH, John" or "John Smith" reads as one patient.
    text = text.replace(Regex("""\[PT](?:\s*,?\s*\[PT])+"""), "[PT]")

    replaceAll(NOK_LABEL) { m -> m.value.replace(m.groupValues[1], numbered("NAME", m.groupValues[1])) }
    replaceAll(TITLE_NAME) { m -> m.value.replace(m.groupValues[1], numbered("NAME", m.groupValues[1])) }
    replaceAll(ROLE_NAME) { m -> m.value.replace(m.groupValues[1], numbered("NAME", m.groupValues[1])) }
    // Building, ward, room and bed stay on the phone too, however they are written.
    replaceAll(LOCATION_LABEL) { m -> m.value.replace(m.groupValues[1], fixed("[LOC]", m.groupValues[1])) }
    replaceAll(LOCATION_CODE) { fixed("[LOC]", it.value) }
    replaceAll(LOCATION_WORDS) { fixed("[LOC]", it.value) }
    replaceAll(BUILDING) { fixed("[LOC]", it.value) }
    text = text.replace(Regex("""\[LOC](?:[\s\-/.,|]*\[LOC])+"""), "[LOC]")

    // Anything still six digits or longer is some kind of number nobody needs.
    replaceAll(LONG_DIGITS) { numbered("ID", it.value) }

    return Scrubbed(text = text, identity = identity, placeholders = map)
}

/**
 * The last check before anything is sent: fail closed.
 *
 * Returns why the text must not go, or an empty list if it may. Anything that
 * still looks like a long number, or still holds any part of the patient's
 * name, their date of birth or their MRN, or anything Gemma flagged, blocks
 * the send.
 */
fun leakCheck(
    text: String,
    identity: LocalIdentity,
    gemmaRemoved: List<String> = emptyList(),
): List<String> {
    val stripped = PLACEHOLDER.replace(text, " ")
    return buildList {
        addAll(gemmaLeaks(text, gemmaRemoved))
        LONG_DIGITS.find(stripped)?.let { add("A number of 6 or more digits: ${it.value}") }
        SPACED_DIGITS.find(stripped)?.let { add("Digits that look like a phone or ID: ${it.value}") }
        identity.nameParts.forEach { part ->
            if (Regex("""\b${Regex.escape(part)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(stripped)) {
                add("Part of the patient's name: $part")
            }
        }
        if (identity.mrn.isNotBlank() && stripped.contains(identity.mrn)) add("The MRN")
        if (identity.dob.isNotBlank() && stripped.contains(identity.dob)) add("The date of birth")
    }
}

/** The word under [offset], or null on a space or a placeholder. */
fun wordRangeAt(
    text: String,
    offset: Int,
): IntRange? {
    if (offset !in text.indices) return null
    if (text[offset].isWhitespace()) return null
    if (PLACEHOLDER.findAll(text).any { offset in it.range }) return null
    var start = offset
    var end = offset
    while (start > 0 && !text[start - 1].isWhitespace()) start--
    while (end < text.length && !text[end].isWhitespace()) end++
    return start until end
}

/** The word under [offset] replaced with [X], for the tap-to-blank review. */
fun blankWordAt(
    text: String,
    offset: Int,
): String {
    val r = wordRangeAt(text, offset) ?: return text
    return text.replaceRange(r, "[X]")
}

/** What a tapped word on the review screen can be set as. */
enum class TapField(val label: String) {
    Bed("Bed"),
    Room("Room"),
    Ward("Ward"),
    Building("Building"),
    Mrn("MRN"),
    Name("Name"),
    Blank("Blank it"),
}

/** The tapped word as the field wants it: "B06" as a bed is "6", "TCHB05" as a building is "B05". */
fun tapValue(
    word: String,
    field: TapField,
): String? {
    val w = word.trim().trim(',', '.', ':', ';', '(', ')', '[', ']', '"', '\'')
    if (w.isBlank()) return null
    val where = parseLocation(w)
    val lastCode = Regex("""\d{1,3}[A-Za-z]?""").findAll(w).lastOrNull()?.value
    return when (field) {
        TapField.Bed -> where.bed.ifBlank { lastCode?.let(::dropZeros) }
        TapField.Room -> where.room.ifBlank { lastCode?.let(::dropZeros) }
        TapField.Ward ->
            where.ward.ifBlank {
                w.uppercase().removePrefix("WARD").removePrefix("WD").trim(' ', ':', '.')
                    .takeIf { Regex("""[0-9A-Z]{1,6}""").matches(it) }?.let(::dropZeros)
            }
        TapField.Building -> where.building.ifBlank { w.filter(Char::isDigit).takeIf { it.isNotEmpty() }?.let(::buildingCode) }
        TapField.Mrn -> mrnValue(w.filter { it.isLetterOrDigit() || it == '|' })
        TapField.Name -> w.takeIf { it.length >= 2 && it.first().isLetter() }
        TapField.Blank -> w
    }?.takeIf { it.isNotBlank() }
}

/**
 * Puts the patient back into what the model wrote, on the phone.
 *
 * Only what the app stores goes back in: initials for the patient and the MRN.
 * Every other placeholder stays a placeholder.
 */
fun reidentify(
    text: String,
    initials: String,
    mrn: String,
): String {
    var out = text
    if (initials.isNotBlank()) {
        out = out.replace("[PT]", initials)
    }
    if (mrn.isNotBlank()) out = out.replace("[MRN]", mrn)
    return out
}

private val SHORT_LOC = Regex("""\d{1,3}[A-Z]?""")

/**
 * The bed label for an imported job: "12W9B" for bed 12 on ward 9B, as typing
 * "b12w9b" gives, so a bed typed earlier is matched. A bed or ward that doesn't
 * fit that shape keeps its own words ("12 ICU"). A room and a building go on
 * the end ("6W7A R3 B05"), because bed 6 on 7A in building 5 is not bed 6 on 7A
 * in the main building. No bed means no label: a job is never filed under a
 * ward alone.
 */
fun importBedLabel(
    bed: String,
    ward: String,
    room: String = "",
    building: String = "",
): String {
    val b = bed.trim().uppercase().removePrefix("BED").trim()
    val w = ward.trim().uppercase().removePrefix("WARD").trim()
    if (b.isBlank()) return ""
    val base =
        when {
            w.isBlank() -> b
            SHORT_LOC.matches(b) && SHORT_LOC.matches(w) -> "${b}W$w"
            else -> "$b $w"
        }
    val r = room.trim().uppercase().removePrefix("ROOM").removePrefix("RM").trim()
    val bld = building.trim().uppercase()
    return listOfNotNull(base, r.takeIf { it.isNotBlank() }?.let { "R$it" }, bld.takeIf { it.isNotBlank() }).joinToString(" ")
}
