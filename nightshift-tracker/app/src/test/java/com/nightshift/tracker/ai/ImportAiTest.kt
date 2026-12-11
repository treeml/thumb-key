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
        {"job_type":"deterioration","summary":"[PT] SOB, sats 88% RA, ?pneumonia","priority":"urgent",
         "priority_reason":"Hypoxic","escalate_now":true,
         "patient":{"age":"78","sex":"F","team":"Gen Med","background":["COPD"],"issue":"SOB","obs":"RR 28 sats 88%",
                    "results":[],"relevant_meds":[]},
         "red_flags":["Sats 88% on RA"],
         "workup":[{"step":"Review [PT] now","why":"Hypoxia","when":"now"}],
         "questions_to_ask":["Current O2?"],"missing_info":["BP"],"confidence":"high"}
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
        assertTrue(parseImportResponse(envelope(good.replace("\"now\"", "\"later\""))).isFailure)
        assertTrue(parseImportResponse(envelope("not json")).isFailure)
    }

    @Test
    fun initialsAndMrnGoBackIn() {
        val r = parseImportResponse(envelope(good)).getOrThrow().reidentified("JC", "1234567")
        assertEquals("JC SOB, sats 88% RA, ?pneumonia", r.summary)
        assertEquals("Review JC now", r.workup!!.first().step)
    }

    @Test
    fun flagsInventedPlaceholders() {
        val r = parseImportResponse(envelope(good.replace("Current O2?", "Call [NAME_3]?"))).getOrThrow()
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
}
