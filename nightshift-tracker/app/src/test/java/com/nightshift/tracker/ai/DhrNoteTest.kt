package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DhrNoteTest {
    private val review = JobReview(s = "JS c/o abdo pain since 2200", oe = "HR 98 BP 130/80 abdo soft ttp RIF MRN 409534", impression = "?appendicitis", plan = "bloods, NBM, reg aware")

    @Test fun readyNeedsFindingsAndImpression() {
        assertTrue(review.ready)
        assertFalse(review.copy(impression = "").ready)
        assertFalse(review.copy(s = "", oe = "").ready)
    }

    @Test fun noteMessageIsScrubbed() {
        val msg = noteUserMessage("Review: abdo pain", review)
        val line = prepareTidy(listOf(TidyJob("j", msg, "JS", "409534"))).lines.single().second
        assertFalse(line, line.contains("JS"))
        assertFalse(line, line.contains("409534"))
        assertTrue(line, line.contains("130/80"))
        assertTrue(line, line.contains("?appendicitis"))
    }

    @Test fun noteIsPutBack() =
        assertEquals("On review:\nS: JS abdo pain", reidentify("On review:\nS: [PT] abdo pain", "JS", "409534"))

    @Test fun parsesPlainNote() {
        val body = """{"stop_reason":"end_turn","content":[{"type":"text","text":"On review:\nS: **pain**\nO/E: soft"}]}"""
        assertEquals("On review:\nS: pain\nO/E: soft", parseNoteResponse(body).getOrThrow())
    }

    @Test fun rejectsWrongShape() =
        assertTrue(parseNoteResponse("""{"content":[{"type":"text","text":"Sure! Here is"}]}""").isFailure)

    @Test fun mergesPhotos() {
        val m = mergeReads(listOf(OcrRead("smith, John   MRN: 409534", ""), OcrRead("Bed: 16\nfluids due", "Ward: 10A")))
        assertEquals("smith, John   MRN: 409534\n\nBed: 16\nfluids due", m.text)
        val id = parseIdentity(m.text + "\n" + m.pairs)
        assertEquals("JS", id.initials)
        assertEquals("16", id.bed)
        assertEquals("10A", id.ward)
    }
}
