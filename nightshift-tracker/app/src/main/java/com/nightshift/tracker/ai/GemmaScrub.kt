package com.nightshift.tracker.ai

import com.google.gson.JsonParser

/**
 * Phase 2 of the import scrub: a second pass by Gemma, run on the phone.
 *
 * The rules scrub ([scrubForImport]) runs first and stays as the backstop.
 * Gemma then reads what is left and lists anything else that could identify
 * someone (a relative's name with no title, a suburb, a workplace). It never
 * edits the text itself: it returns a list, and this code swaps each listed
 * string for a placeholder, so a confused model can only ever remove more,
 * never put anything back.
 *
 * Everything in this file is plain Kotlin so it can be unit tested on the JVM.
 * The model call lives behind [LocalLlm].
 */

/** One thing Gemma says could identify someone, copied as it appears. */
data class Found(
    val text: String,
    val kind: String,
)

/** The model, as the scrub sees it. Implemented per flavor (LiteRT-LM in Nightshift). */
interface LocalLlm {
    /** One fresh, history-free turn. Blocking; call off the main thread. */
    fun generate(prompt: String): String

    fun close()
}

/** What Gemma changed in one draft. */
data class GemmaPass(
    val text: String,
    /** New placeholder -> what it hides. Memory only, like the rules scrub's map. */
    val added: Map<String, String>,
    /** Every string Gemma had removed, for the leak check. */
    val removed: List<String>,
)

fun gemmaPrompt(text: String): String =
    """
    You are a privacy filter running offline on a doctor's phone. The text below was read from a photo of
    a hospital patient label, handover sheet or job list. Some identifiers may already be replaced by
    square-bracket placeholders such as [PT], [MRN] or [NAME_1]; ignore those.

    Do two things.

    1. Read who the page is about (the one main patient): given name, family name, MRN (the hospital
       record number, also called URN or UR, usually 6 to 10 digits next to the label MRN), building,
       ward, room, bed, age in years and date of birth. Copy each exactly as written. Leave a field
       empty ("") if it is not on the page. Do not guess.
       How this hospital writes a location: "B05" or "TCHB05" before the ward is building 5 (put "B05" in
       building); the ward is a code like "7A", "12B" or "ICU"; "R03" or "Rm 3" is the room; "B6",
       "B06" or "Bed 6" after the ward is the bed. So "TCHB05 7A B6" is building B05, ward 7A, bed 6,
       and "12B-R03-B02" is ward 12B, room 03, bed 02. Copy only the code: "7A", not "Ward 7A".

    2. List every piece of text that could identify a real person:
    - names of anyone (patient, relatives, carers, staff, GP), including first names alone and nicknames
    - ID, Medicare, MRN, URN or account numbers, phone numbers, emails
    - street addresses, suburbs, towns, postcodes, nursing homes, workplaces, schools
    - dates of birth and exact calendar dates
    - rare personal details (job title with employer, unusual event) that point to one person
    Do NOT list: medical terms, diagnoses, drugs, doses, observations, test names or results, times,
    ages, sex, ward or bed numbers, hospital department names, or ordinary words.

    Reply with only one JSON object and nothing else, like
    {"patient":{"given":"John","family":"Smith","mrn":"1234567","building":"","ward":"9B","room":"","bed":"12","age":"81","dob":"02/03/1945"},
     "identifiers":[{"t":"Sue Brown","k":"name"},{"t":"Kambah","k":"addr"}]}
    k is one of: name, id, phone, addr, date, other.

    TEXT:
    <<<
    $text
    >>>
    """.trimIndent()

/**
 * Reads Gemma's reply. Null means the reply could not be read at all, which the
 * app reports as a failed Gemma pass (the rules scrub still stands).
 */
fun parseFound(reply: String): List<Found>? {
    val start = reply.indexOf('[')
    val end = reply.lastIndexOf(']')
    if (start < 0 || end <= start) return null
    val array =
        runCatching { JsonParser.parseString(reply.substring(start, end + 1)).asJsonArray }.getOrNull()
            ?: return null
    return array.mapNotNull { el ->
        when {
            el.isJsonObject -> {
                val o = el.asJsonObject
                val t = o.get("t")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: o.get("text")?.takeIf { it.isJsonPrimitive }?.asString
                val k = o.get("k")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: o.get("kind")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: "other"
                t?.let { Found(it, k) }
            }
            el.isJsonPrimitive -> Found(el.asString, "other")
            else -> null
        }
    }
}

/** Who Gemma says the page is about, exactly as it copied it. Checked by [mergeIdentity] before use. */
data class PatientGuess(
    val given: String = "",
    val family: String = "",
    val mrn: String = "",
    val ward: String = "",
    val bed: String = "",
    val age: String = "",
    val dob: String = "",
    val room: String = "",
    val building: String = "",
)

data class GemmaReply(
    val patient: PatientGuess?,
    val found: List<Found>,
)

/**
 * Reads Gemma's reply: the object form, or a bare identifier array. Null means
 * it could not be read at all, which the app reports as a failed Gemma pass.
 */
fun parseGemmaReply(reply: String): GemmaReply? {
    val start = reply.indexOf('{')
    val end = reply.lastIndexOf('}')
    if (start >= 0 && end > start) {
        val obj = runCatching { JsonParser.parseString(reply.substring(start, end + 1)).asJsonObject }.getOrNull()
        if (obj != null && (obj.has("patient") || obj.has("identifiers"))) {
            fun str(o: com.google.gson.JsonObject, k: String) =
                o.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val p = obj.get("patient")?.takeIf { it.isJsonObject }?.asJsonObject
            val patient =
                p?.let {
                    PatientGuess(
                        given = str(it, "given"),
                        family = str(it, "family"),
                        mrn = str(it, "mrn"),
                        ward = str(it, "ward"),
                        bed = str(it, "bed"),
                        age = str(it, "age"),
                        dob = str(it, "dob"),
                        room = str(it, "room"),
                        building = str(it, "building"),
                    )
                }
            val ids = obj.get("identifiers")?.takeIf { it.isJsonArray }?.toString()?.let(::parseFound).orEmpty()
            return GemmaReply(patient, ids)
        }
    }
    return parseFound(reply)?.let { GemmaReply(null, it) }
}

/** What [mergeIdentity] changed: the new identity and the names of the fields it filled. */
data class Merged(
    val identity: LocalIdentity,
    val filled: List<String>,
)

/**
 * Fills the on-phone fields from Gemma, but only fields that are still blank
 * (what the pattern matching found, or what you typed, wins), and only with
 * values that really appear on the page, so a made-up name or number is dropped.
 * Gemma's name parts are always added to the scrub list, whatever fills initials.
 */
fun mergeIdentity(
    identity: LocalIdentity,
    guess: PatientGuess?,
    page: String,
    mrnDigits: IntRange = 6..10,
): Merged {
    if (guess == null) return Merged(identity, emptyList())
    val filled = mutableListOf<String>()
    fun onPage(v: String) = v.isNotBlank() && bounded(v).containsMatchIn(page)

    val given = guess.given.split(Regex("""\s+""")).map { it.trim(',', '.', '\'', '-') }.filter { it.length >= 2 && onPage(it) }
    val family = guess.family.split(Regex("""\s+""")).map { it.trim(',', '.', '\'', '-') }.filter { it.length >= 2 && onPage(it) }
    val nameParts = (identity.nameParts + given + family).distinctBy { it.lowercase() }

    var initials = identity.initials
    if (initials.isBlank() && (given.isNotEmpty() || family.isNotEmpty())) {
        initials = (given.firstOrNull()?.take(1).orEmpty() + family.firstOrNull()?.take(1).orEmpty()).uppercase()
        filled += "initials"
    }
    var mrn = identity.mrn
    val gMrn = guess.mrn.filter(Char::isDigit)
    if (mrn.isBlank() && gMrn.length in mrnDigits && Regex("""(?<!\d)$gMrn(?!\d)""").containsMatchIn(page)) {
        mrn = gMrn
        filled += "MRN"
    }
    fun shortCode(v: String) = v.trim().uppercase().takeIf { Regex("""[0-9A-Z]{1,6}""").matches(it) && onPage(v.trim()) }
    fun strip(v: String, vararg words: String) =
        words.fold(v.trim()) { acc, w -> if (acc.startsWith(w, ignoreCase = true)) acc.drop(w.length).trim(' ', ':', '.') else acc }
    // Gemma copies "06" or "R03" as written; the board shows them as "6" and "3".
    fun bedCode(v: String) = shortCode(v)?.let(::dropZeros)
    var ward = identity.ward
    if (ward.isBlank()) shortCode(strip(guess.ward, "Ward", "Wd"))?.let { ward = dropZeros(it); filled += "ward" }
    var room = identity.room
    if (room.isBlank()) {
        val r = strip(guess.room, "Room", "Rm")
        (bedCode(r) ?: r.takeIf { Regex("""[Rr]\d{1,3}""").matches(it) }?.let { if (onPage(it)) dropZeros(it.drop(1)) else null })
            ?.let { room = it; filled += "room" }
    }
    var bed = identity.bed
    if (bed.isBlank()) {
        val b = strip(guess.bed, "Bed")
        (bedCode(b) ?: b.takeIf { Regex("""[Bb]\d{1,3}[A-Za-z]?""").matches(it) }?.let { if (onPage(it)) dropZeros(it.drop(1)) else null })
            ?.let { bed = it; filled += "bed" }
    }
    var building = identity.building
    if (building.isBlank() && guess.building.isNotBlank()) {
        val g = guess.building.trim()
        if (Regex("""(?i)(?:TCH\s?)?B0\d""").matches(g) && page.contains(g.takeLast(3), ignoreCase = true)) {
            building = buildingCode(g)
            filled += "building"
        }
    }
    var age = identity.age
    if (age.isBlank()) {
        // Ages sit next to letters ("82M", "82yo"), so only digits count as the edge here.
        guess.age.filter(Char::isDigit).takeIf {
            (it.toIntOrNull() ?: 0) in 1..119 && Regex("""(?<!\d)$it(?!\d)""").containsMatchIn(page)
        }?.let { age = it; filled += "age" }
    }
    var dob = identity.dob
    if (dob.isBlank() && guess.dob.isNotBlank() && page.contains(guess.dob.trim())) dob = guess.dob.trim()

    return Merged(identity.copy(initials = initials, mrn = mrn, ward = ward, room = room, bed = bed, building = building, age = age, dob = dob, nameParts = nameParts), filled)
}

private fun placeholderKind(kind: String): String =
    when (kind.lowercase().trim()) {
        "name" -> "NAME"
        "phone" -> "PHONE"
        "addr", "address", "place", "location" -> "ADDR"
        "date", "dob" -> "DATE"
        else -> "ID"
    }

/** Letters or digits either side mean we are inside a longer word or number. */
internal fun bounded(s: String) = Regex("""(?<![\p{L}\p{N}])${Regex.escape(s)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

/**
 * Swaps every string Gemma listed for a placeholder, in the text the review
 * screen currently shows.
 *
 * Guards: an item must actually be in the text (Gemma cannot add words), must
 * not be or touch a placeholder, and must be at least two characters. Longer
 * items go first so "Sue Brown" is not half-eaten by "Sue". A listed piece of
 * the patient's own name becomes [PT], like the rules scrub. Numbering carries
 * on from the placeholders already in [existing].
 */
fun applyFound(
    text: String,
    existing: Map<String, String>,
    identity: LocalIdentity,
    found: List<Found>,
): GemmaPass {
    val counters = mutableMapOf<String, Int>()
    (existing.keys + PLACEHOLDER.findAll(text).map { it.value }).forEach { key ->
        Regex("""\[([A-Z]+)_(\d+)]""").matchEntire(key)?.let { m ->
            val n = m.groupValues[2].toInt()
            if (n > (counters[m.groupValues[1]] ?: 0)) counters[m.groupValues[1]] = n
        }
    }
    val patient = identity.nameParts.map { it.lowercase() }.toSet()
    val added = linkedMapOf<String, String>()
    val removed = mutableListOf<String>()
    var out = text

    found
        .map { it.copy(text = it.text.trim().trim(',', '.', ';', ':', '(', ')', '"')) }
        .filter { it.text.length >= 2 && '[' !in it.text && ']' !in it.text && it.text.any(Char::isLetterOrDigit) }
        .distinctBy { it.text.lowercase() }
        .sortedByDescending { it.text.length }
        .forEach { item ->
            val re = bounded(item.text)
            if (!re.containsMatchIn(stripPlaceholders(out))) return@forEach
            val tag =
                if (item.text.lowercase() in patient) {
                    "[PT]"
                } else {
                    val kind = placeholderKind(item.kind)
                    val n = (counters[kind] ?: 0) + 1
                    counters[kind] = n
                    "[${kind}_$n]".also { added[it] = item.text }
                }
            out = replaceOutsidePlaceholders(out, re, tag)
            removed += item.text
        }
    return GemmaPass(out, added, removed)
}

internal fun stripPlaceholders(text: String) = PLACEHOLDER.replace(text, " ")

/** Replaces matches only in the text between placeholders, never inside one. */
private fun replaceOutsidePlaceholders(
    text: String,
    re: Regex,
    tag: String,
): String {
    val sb = StringBuilder()
    var last = 0
    PLACEHOLDER.findAll(text).forEach { ph ->
        sb.append(re.replace(text.substring(last, ph.range.first), Regex.escapeReplacement(tag)))
        sb.append(ph.value)
        last = ph.range.last + 1
    }
    sb.append(re.replace(text.substring(last), Regex.escapeReplacement(tag)))
    return sb.toString()
}

/** Gemma's finds, checked again just before Send: none may be back in the text. */
fun gemmaLeaks(
    text: String,
    removed: List<String>,
): List<String> {
    val stripped = stripPlaceholders(text)
    return removed.filter { bounded(it).containsMatchIn(stripped) }.map { "Flagged by Gemma: $it" }
}

/** A made-up page for the Settings test button. Nothing here is a real person. */
const val GEMMA_TEST_TEXT =
    "SMITH, John  MRN 7654321  TCHB05 7A R03 B06  82F. Daughter rang, Sue Brown, worried about confusion. Lives alone in Kambah, " +
        "was a teacher at Erindale College. GP Dr Okafor. Na 128, K 3.4, Hb 102. Plan: repeat UEC mane."

/** The draft after Gemma's reply is folded in. */
data class Refined(
    val text: String,
    val scrubbed: Scrubbed,
    val pass: GemmaPass,
    val filled: List<String>,
)

/**
 * Folds one Gemma reply into a draft, all on the phone: blank fields are filled
 * from [page] (see [mergeIdentity]); if that adds a name, MRN or DOB the rules
 * scrub runs again on [body] so they come out everywhere; then Gemma's other
 * finds become placeholders. [currentText] is kept when nothing new needs the
 * rules scrub, so manual blanks made before Gemma finished stay.
 */
fun refineWithGemma(
    body: String,
    page: String,
    scrubbed: Scrubbed,
    currentText: String,
    reply: GemmaReply,
    mrnDigits: IntRange = 6..10,
): Refined {
    val before = scrubbed.identity
    val merged = mergeIdentity(before, reply.patient, page, mrnDigits)
    val id = merged.identity
    val rescrub = body.isNotBlank() && (id.nameParts != before.nameParts || id.mrn != before.mrn || id.dob != before.dob)
    val base = if (rescrub) scrubForImport(body, id) else scrubbed.copy(identity = id)
    val pass = applyFound(if (rescrub) base.text else currentText, base.placeholders, id, reply.found)
    return Refined(pass.text, base.copy(text = pass.text, placeholders = base.placeholders + pass.added), pass, merged.filled)
}
