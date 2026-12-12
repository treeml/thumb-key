package com.nightshift.tracker.ai

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Call A of the build plan: a photographed job in, a sorted job out.
 *
 * Pure JVM on purpose (no Android types), so the request body and the reply
 * validation are covered by plain unit tests. The HTTP itself is in
 * [ImportClient].
 */
const val IMPORT_SYSTEM_PROMPT = """You help a first-year medical intern on night shift at an Australian tertiary hospital (Canberra) sort ward jobs.
You receive text from a photo of a handover sheet, pager message, EMR screen or referral. Identifiers have been replaced on the intern's phone with placeholders such as [PT], [MRN], [NAME_1], [DATE_1]. Use placeholders as-is if you need them. Never guess what they stand for and never invent names, numbers or dates.
Return the job as JSON matching the schema. Be brief: the intern reads this on a phone in a corridor at 3am.
Rules:
- summary: the task itself, max 8 words, telegraphic, AU abbreviations (Hx, Ix, Mx, IDC, TWOC, NBM, K+). No patient details, no explanation.
- priority: urgent = needs eyes now (deteriorating obs, MET criteria, chest pain, new neuro, active bleeding, hypoglycaemia); soon = within the hour; routine = can wait to the next round or handover.
- due_by: the clock time the text says the job is due, as HH:MM in 24 hours (for example "04:00"). Empty string if the text gives no time. Never guess one.
- checks: 2 to 5 things to check or not miss for this job, most important first. Max 8 words each, no reasons, no doses unless the text gives them. Include a red flag only if the text supports it.
- escalate_now: true if the text alone meets criteria to call the registrar or MET before seeing the patient.
If the text isn't a clinical job, set job_type to "other" and say why in summary."""

const val IMPORT_SCHEMA = """{
  "type": "object",
  "additionalProperties": false,
  "required": ["job_type", "summary", "priority", "due_by", "escalate_now", "checks", "confidence"],
  "properties": {
    "job_type": {"type": "string", "enum": ["clinical_review", "deterioration", "pain", "fall", "chest_pain", "fever", "low_bsl", "low_urine_output", "fluids", "med_chart", "cannula", "bloods", "ecg", "results_review", "family_contact", "admission", "paperwork", "other"]},
    "summary": {"type": "string"},
    "priority": {"type": "string", "enum": ["urgent", "soon", "routine"]},
    "due_by": {"type": "string"},
    "escalate_now": {"type": "boolean"},
    "checks": {"type": "array", "items": {"type": "string"}},
    "confidence": {"type": "string", "enum": ["high", "medium", "low"]}
  }
}"""

val IMPORT_MODELS = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5")
const val DEFAULT_IMPORT_MODEL = "claude-opus-5-5"

/** Every field nullable: Gson fills what is there and nothing else. */
data class ImportPatient(
    val age: String? = null,
    val sex: String? = null,
    val team: String? = null,
    val background: List<String>? = null,
    val issue: String? = null,
    val obs: String? = null,
    val results: List<String>? = null,
    val relevant_meds: List<String>? = null,
)

data class WorkupStep(
    val step: String? = null,
    val why: String? = null,
    val `when`: String? = null,
)

/**
 * Who the job is about, as read on the phone. Stored with the job, never sent.
 * Initials and MRN are what [reidentify] puts back into Claude's reply.
 */
data class LocalFields(
    val initials: String? = null,
    val mrn: String? = null,
    val ward: String? = null,
    val bed: String? = null,
    val age: String? = null,
)

/**
 * What Claude sent back, plus [done]: which workup steps are ticked off.
 *
 * Stored as JSON in the job's aiJson column, after [reidentify] has put the
 * initials and MRN back in, so it is the app's own record from then on.
 */
data class ImportResult(
    val job_type: String? = null,
    val summary: String? = null,
    val priority: String? = null,
    val priority_reason: String? = null,
    val escalate_now: Boolean? = null,
    val patient: ImportPatient? = null,
    val red_flags: List<String>? = null,
    val workup: List<WorkupStep>? = null,
    val questions_to_ask: List<String>? = null,
    val missing_info: List<String>? = null,
    val confidence: String? = null,
    /** "HH:MM" when the text gave a due time, else blank. */
    val due_by: String? = null,
    /** The short "check, don't miss" list. Older imports have [workup] instead. */
    val checks: List<String>? = null,
    val done: List<Int>? = null,
    val model: String? = null,
    /** Set on the phone, not by the model. Never part of a request. */
    val local: LocalFields? = null,
) {
    /** True once Claude's reply is in; a pending import holds only [local]. */
    val sorted: Boolean get() = !summary.isNullOrBlank()

    /** What to tick off: [checks], or an older import's workup steps. Ticks in [done] index this. */
    val checkList: List<String>
        get() = checks ?: workup.orEmpty().map { it.step.orEmpty() }

    /** The app's own 1 urgent / 2 soon / 3 routine. */
    val priorityLevel: Int
        get() =
            when (priority) {
                "urgent" -> 1
                "routine" -> 3
                else -> 2
            }

    fun toJson(): String = gson.toJson(this)

    companion object {
        private val gson = Gson()

        fun fromJson(json: String?): ImportResult? =
            json?.takeIf { it.isNotBlank() }?.let { runCatching { gson.fromJson(it, ImportResult::class.java) }.getOrNull() }
    }
}

private val JOB_TYPES =
    setOf(
        "clinical_review", "deterioration", "pain", "fall", "chest_pain", "fever", "low_bsl", "low_urine_output",
        "fluids", "med_chart", "cannula", "bloods", "ecg", "results_review", "family_contact", "admission",
        "paperwork", "other",
    )

/** The first line the app adds, e.g. "Time 02:40. Covering: Surg Pod 2." No ward or bed. */
fun importUserMessage(
    time: String,
    covering: String,
    scrubbed: String,
): String {
    val context = if (covering.isBlank()) "Time $time." else "Time $time. Covering: $covering."
    return "$context\n\n$scrubbed"
}

fun buildImportRequest(
    model: String,
    userMessage: String,
): JsonObject =
    JsonObject().apply {
        addProperty("model", model)
        addProperty("max_tokens", 2000)
        addProperty("system", IMPORT_SYSTEM_PROMPT)
        add(
            "output_config",
            JsonObject().apply {
                addProperty("effort", "low")
                add(
                    "format",
                    JsonObject().apply {
                        addProperty("type", "json_schema")
                        add("schema", JsonParser.parseString(IMPORT_SCHEMA))
                    },
                )
            },
        )
        // A rare safety decline reruns on another model instead of failing.
        addProperty("fallbacks", "default")
        add(
            "messages",
            JsonArray().apply {
                add(
                    JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", userMessage)
                    },
                )
            },
        )
    }

/**
 * Reads a Messages API reply. Checks stop_reason before the content, then
 * checks the JSON against the schema in code: anything wrong is an error, and
 * the job falls back to "AI pending".
 */
fun parseImportResponse(body: String): Result<ImportResult> =
    runCatching {
        val json = JsonParser.parseString(body).asJsonObject
        when (json.get("stop_reason")?.takeIf { !it.isJsonNull }?.asString) {
            "refusal" -> error("The model declined this one.")
            "max_tokens" -> error("The reply was cut off.")
        }
        val text =
            json.getAsJsonArray("content")
                .mapNotNull { block ->
                    block.asJsonObject.takeIf { it.get("type")?.asString == "text" }?.get("text")?.asString
                }.joinToString("")
                .trim()
        if (text.isBlank()) error("Empty reply.")
        val result = ImportResult.fromJson(text) ?: error("The reply wasn't valid JSON.")
        validateImport(result)?.let { error(it) }
        result.copy(model = json.get("model")?.takeIf { !it.isJsonNull }?.asString, done = emptyList())
    }

/** Null when the result matches the schema, otherwise what is wrong. */
fun validateImport(r: ImportResult): String? =
    when {
        r.job_type !in JOB_TYPES -> "Unknown job type."
        r.summary.isNullOrBlank() -> "No summary."
        r.priority !in setOf("urgent", "soon", "routine") -> "Unknown priority."
        r.escalate_now == null -> "No escalate flag."
        r.checks == null -> "No checks."
        r.checks.any { it.isBlank() } -> "A check is blank."
        r.due_by == null || !(r.due_by.isBlank() || DUE_BY.matches(r.due_by.trim())) -> "Bad due time."
        r.confidence !in setOf("high", "medium", "low") -> "Unknown confidence."
        else -> null
    }

private val DUE_BY = Regex("""([01]\d|2[0-3]):[0-5]\d""")

/** The due time as a deadline: the next time the clock reads it, or null. */
fun ImportResult.dueAt(now: Long): Long? {
    val m = DUE_BY.matchEntire(due_by?.trim().orEmpty()) ?: return null
    val (h, min) = m.value.split(':').map { it.toInt() }
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = now
    cal.set(java.util.Calendar.HOUR_OF_DAY, h)
    cal.set(java.util.Calendar.MINUTE, min)
    cal.set(java.util.Calendar.SECOND, 0)
    cal.set(java.util.Calendar.MILLISECOND, 0)
    // The reading of the clock nearest a night shift's sense of it: up to 6
    // hours back counts as overdue now, anything else is the next one coming.
    val hour = 60 * 60 * 1000L
    while (cal.timeInMillis > now + 18 * hour) cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
    while (cal.timeInMillis <= now - 6 * hour) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
    return cal.timeInMillis
}

/** Initials and MRN back into every string the model wrote; nothing else. */
fun ImportResult.reidentified(
    initials: String,
    mrn: String,
): ImportResult {
    fun s(v: String?) = v?.let { reidentify(it, initials, mrn) }

    fun l(v: List<String>?) = v?.map { reidentify(it, initials, mrn) }
    return copy(
        summary = s(summary),
        priority_reason = s(priority_reason),
        patient =
            patient?.copy(
                background = l(patient.background),
                issue = s(patient.issue),
                obs = s(patient.obs),
                results = l(patient.results),
                relevant_meds = l(patient.relevant_meds),
            ),
        red_flags = l(red_flags),
        workup = workup?.map { it.copy(step = s(it.step), why = s(it.why)) },
        questions_to_ask = l(questions_to_ask),
        missing_info = l(missing_info),
        checks = l(checks),
    )
}

/** Placeholders in the reply that were never in what was sent: a made-up identifier. */
fun inventedPlaceholders(
    sent: String,
    result: ImportResult,
): Set<String> {
    val allowed = PLACEHOLDER.findAll(sent).map { it.value }.toSet()
    val all = Gson().toJson(result)
    return PLACEHOLDER.findAll(all).map { it.value }.filter { it !in allowed }.toSet()
}
