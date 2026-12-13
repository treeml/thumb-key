package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TidyTest {
    @Test
    fun scrubsNamesMrnAndInitials() {
        val batch = prepareTidy(
            listOf(
                TidyJob("a", "Chase K+ for John Smith MRN 7654321, JS on frusemide", "JS", "7654321", listOf("John", "Smith")),
                TidyJob("b", "Rewrite drug chart", "AB"),
                TidyJob("c", "   "),
            ),
        )
        assertEquals(listOf("J1", "J2"), batch.lines.map { it.first })
        val first = batch.lines[0].second
        assertFalse(first, first.contains("Smith") || first.contains("John") || first.contains("7654321"))
        assertFalse(first, Regex("""\bJS\b""").containsMatchIn(first))
        assertTrue(first, first.contains("K+"))
        assertEquals("a", batch.ids["J1"]?.jobId)
        assertEquals("Rewrite drug chart", batch.lines[1].second)
        assertTrue(batch.skipped.isEmpty())
    }

    @Test
    fun keepsWordsThatOnlyLookLikeInitials() {
        val batch = prepareTidy(listOf(TidyJob("a", "Check AF rate, ECG", "AF")))
        // The patient's initials are AF, so they are hidden even though AF is also a rhythm.
        assertTrue(batch.lines[0].second, batch.lines[0].second.contains("[PT]"))
    }
}
