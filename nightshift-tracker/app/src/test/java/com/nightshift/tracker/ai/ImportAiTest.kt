package com.nightshift.tracker.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up replies only. */
class ImportAiTest {
    private val good =
        """
        {"job_type":"deterioration","summary":"[PT] SOB, sats 88% RA","priority":"urgent",
         "due_by":"","escalate_now":true,
         "checks":["Review [PT] now","ABG and CXR","Check O2 prescription"],"confidence":"high"}
        """.trimIndent()

    /** What older builds stored: must still open. */
    private val old =
        """
        {"job_type":"fever","summary":"Febrile post-op","priority":"soon","escalate_now":false,
         "workup":[{"step":"Cultures","why":"Fever","when":"now"}],"red_flags":[],"done":[0]}
        """.trimIndent()

    private fun envelope(text: String, stop: String = "end_turn"): String =
        JsonObject().apply {
            addProperty("model", "claude-opus-5-5")
            addProperty("stop_reason", stop)
            add(
                "content",
                JsonParser.parseString("""[{"type":"thinking","thinking":""},{"type":"text","text":${com.google.gson.Gson().toJson(text)}}]"""),
            )
        }.toString()

    @Test
    fun parsesAValidReply() {
        val r = parseImportResponse(envelope(good)).getOrThrow()
        assertEquals(1, r.priorityLevel)
        assertEquals(true, r.escalate_now)
        assertEquals("claude-opus-5-5", r.model)
        assertEquals(emptyList<Int>(), r.done)
    }

    @Test
    fun refusalAndCutOffAreErrors() {
        assertTrue(parseImportResponse(envelope(good, "refusal")).isFailure)
        assertTrue(parseImportResponse(envelope(good, "max_tokens")).isFailure)
    }

    @Test
    fun schemaIsCheckedInCode() {
        assertTrue(parseImportResponse(envelope(good.replace("\"urgent\"", "\"asap\""))).isFailure)
        assertTrue(parseImportResponse(envelope(good.replace("\"due_by\":\"\"", "\"due_by\":\"4am\""))).isFailure)
        assertTrue(parseImportResponse(envelope(good.replace("\"checks\":", "\"x\":"))).isFailure)
        assertTrue(parseImportResponse(envelope("not json")).isFailure)
    }

    @Test
    fun initialsAndMrnGoBackIn() {
        val r = parseImportResponse(envelope(good)).getOrThrow().reidentified("JC", "1234567")
        assertEquals("JC SOB, sats 88% RA", r.summary)
        assertEquals("Review JC now", r.checks!!.first())
    }

    @Test
    fun flagsInventedPlaceholders() {
        val r = parseImportResponse(envelope(good.replace("ABG and CXR", "Call [NAME_3]"))).getOrThrow()
        assertEquals(setOf("[NAME_3]"), inventedPlaceholders("[PT] SOB", r))
        assertTrue(inventedPlaceholders("[PT] SOB [NAME_3]", r).isEmpty())
    }

    @Test
    fun requestShape() {
        val req = buildImportRequest("claude-opus-5-5", importUserMessage("02:40", "Surg Pod 2", "[PT] SOB"))
        assertEquals("low", req.getAsJsonObject("output_config").get("effort").asString)
        assertEquals("json_schema", req.getAsJsonObject("output_config").getAsJsonObject("format").get("type").asString)
        assertEquals("default", req.get("fallbacks").asString)
        assertFalse(req.has("thinking"))
        assertFalse(req.has("tool_choice"))
        assertEquals("Time 02:40. Covering: Surg Pod 2.\n\n[PT] SOB",
            req.getAsJsonArray("messages")[0].asJsonObject.get("content").asString)
    }

    @Test
    fun storedJsonRoundTrips() {
        val r = parseImportResponse(envelope(good)).getOrThrow().copy(done = listOf(0))
        assertEquals(r, ImportResult.fromJson(r.toJson()))
    }

    @Test
    fun theReplyIsShort() {
        val schema = JsonParser.parseString(IMPORT_SCHEMA).asJsonObject
        val fields = schema.getAsJsonObject("properties").keySet()
        assertEquals(setOf("job_type", "summary", "priority", "due_by", "escalate_now", "checks", "confidence"), fields)
        assertTrue(IMPORT_SYSTEM_PROMPT.contains("max 8 words"))
    }

    @Test
    fun olderImportsStillOpenWithTheirSteps() {
        val r = ImportResult.fromJson(old)!!
        assertEquals(listOf("Cultures"), r.checkList)
        assertEquals(listOf("Review [PT] now", "ABG and CXR", "Check O2 prescription"),
            parseImportResponse(envelope(good)).getOrThrow().checkList)
    }

    private fun at(h: Int, m: Int): Long =
        java.util.Calendar.getInstance().apply {
            set(2026, 11, 12, h, m, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun aDueTimeBecomesTheNearestDeadline() {
        val hour = 3_600_000L
        val now = at(2, 0)
        assertEquals(now + 2 * hour, ImportResult(due_by = "04:00").dueAt(now))
        // 22:00 seen at 02:00 was last night: overdue, not tomorrow night.
        assertEquals(now - 4 * hour, ImportResult(due_by = "22:00").dueAt(now))
        // 23:00 seen at 22:00 is in an hour.
        assertEquals(at(23, 0), ImportResult(due_by = "23:00").dueAt(at(22, 0)))
        // 06:00 seen at 23:00 is tomorrow morning.
        assertEquals(at(23, 0) + 7 * hour, ImportResult(due_by = "06:00").dueAt(at(23, 0)))
        assertEquals(null, ImportResult(due_by = "").dueAt(now))
    }

    @Test
    fun importBedLabelsMatchTypedOnes() {
        assertEquals("12W9B", importBedLabel("12", "9b"))
        assertEquals("12", importBedLabel("Bed 12", ""))
        assertEquals("12 ICU", importBedLabel("12", "ICU"))
        assertEquals("", importBedLabel("", "9B"))
        assertEquals("Bed 12 · Wd 9B", com.nightshift.tracker.ui.capture.bedLabel("12W9B"))
        assertEquals("12W9B", com.nightshift.tracker.ui.capture.parseCapture("b12w9b JS 1234567 x").bed)
    }
}
