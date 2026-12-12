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
    You are a privacy filter running offline on a doctor's phone. The text below is from a hospital
    handover or patient label and has already been partly de-identified. Square-bracket tokens such as
    [PT], [MRN], [DOB], [LOC], [NAME_1] or [PHONE_2] are placeholders; ignore them.

    List every remaining piece of text that could identify a real person:
    - names of anyone (patient, relatives, carers, staff, GP), including first names alone and nicknames
    - ID, Medicare, MRN, URN or account numbers, phone numbers, emails
    - street addresses, suburbs, towns, postcodes, nursing homes, workplaces, schools
    - dates of birth and exact calendar dates
    - rare personal details (job title with employer, unusual event) that point to one person

    Do NOT list: medical terms, diagnoses, drugs, doses, observations, test names or results, times,
    ages, sex, ward or bed numbers, hospital department names, or ordinary words.

    Copy each item exactly as written in the text. Reply with only a JSON array and nothing else, like
    [{"t":"Sue Brown","k":"name"},{"t":"Kambah","k":"addr"}]
    k is one of: name, id, phone, addr, date, other. Reply [] if nothing is left.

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

private fun placeholderKind(kind: String): String =
    when (kind.lowercase().trim()) {
        "name" -> "NAME"
        "phone" -> "PHONE"
        "addr", "address", "place", "location" -> "ADDR"
        "date", "dob" -> "DATE"
        else -> "ID"
    }

/** Letters or digits either side mean we are inside a longer word or number. */
private fun bounded(s: String) = Regex("""(?<![\p{L}\p{N}])${Regex.escape(s)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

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

private fun stripPlaceholders(text: String) = PLACEHOLDER.replace(text, " ")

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
    "[PT] 82F bed [LOC]. Daughter rang, Sue Brown, worried about confusion. Lives alone in Kambah, " +
        "was a teacher at Erindale College. GP Dr Okafor. Na 128, K 3.4, Hb 102. Plan: repeat UEC mane."
