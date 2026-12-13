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

class TypedNameTest {
    @org.junit.Test fun typedNameIsHiddenAndShownAsInitials() {
        val batch = prepareTidy(listOf(TidyJob("j", "Chase CTPA 053550 Mary miller", "", "", emptyList())))
        val checked = checkLines(batch.lines, listOf(Found("Mary miller", "name")))
        val line = checked.single()
        org.junit.Assert.assertFalse(line.text, line.text.contains("Mary"))
        org.junit.Assert.assertFalse(line.text, line.text.contains("miller"))
        org.junit.Assert.assertFalse(line.text, line.text.contains("053550"))
        org.junit.Assert.assertEquals("MM", line.nameInitials)
        org.junit.Assert.assertEquals("Chase CTPA result MM", restoreLine("Chase CTPA result [NAME_1]", line.restore))
    }

    @org.junit.Test fun initials() {
        org.junit.Assert.assertEquals("MM", initialsOf("Mary miller"))
        org.junit.Assert.assertEquals("JS", initialsOf("smith, John".split(", ").reversed().joinToString(" ")))
        org.junit.Assert.assertEquals("M", initialsOf("Mary"))
    }
}
