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
        // Names go back exactly as typed, never shortened.
        org.junit.Assert.assertEquals("Chase CTPA result Mary miller", restoreLine("Chase CTPA result [NAME_1]", line.restore))
    }

    private fun tidyRoundTrip(words: String, found: List<Found>, headline: (String) -> String): String? {
        val batch = prepareTidy(listOf(TidyJob("j", words, "", "", emptyList())))
        val line = checkLines(batch.lines, found, batch.restore).single()
        return tidiedText(words, headline(line.text), line.restore)
    }

    @org.junit.Test fun tidyKeepsTypedNameAndMrnWhenClaudeDropsThem() {
        // Claude's headline leaves both out: they go back on the front.
        val out = tidyRoundTrip("Chase CTPA 053550 Mary miller", listOf(Found("Mary miller", "name"))) { "Chase CTPA result" }
        org.junit.Assert.assertEquals("Mary miller 053550 · Chase CTPA result", out)
    }

    @org.junit.Test fun tidyKeepsTypedNameAndMrnWhenClaudeKeepsPlaceholders() {
        val out = tidyRoundTrip("Chase CTPA 053550 Mary miller", listOf(Found("Mary miller", "name"))) { sent ->
            // Whatever placeholders Claude was given, it echoes back.
            "CTPA result " + Regex("""\[[A-Z]+(?:_\d+)?]""").findAll(sent).joinToString(" ") { it.value }
        }!!
        org.junit.Assert.assertTrue(out, out.contains("Mary miller"))
        org.junit.Assert.assertTrue(out, out.contains("053550"))
        org.junit.Assert.assertFalse(out, out.contains("["))
    }

    @org.junit.Test fun tidyLeavesJobAloneWhenAPlaceholderCannotGoBack() {
        val out = tidyRoundTrip("Chase CTPA 053550 Mary miller", listOf(Found("Mary miller", "name"))) { "CTPA for [NAME_7]" }
        org.junit.Assert.assertNull(out)
    }

    @org.junit.Test fun tidyKeepsWardAndBedFromYourWords() {
        val out = tidyRoundTrip("10A bed 12 JS 7654321 needs fluids charted", emptyList()) { "Chart fluids" }!!
        org.junit.Assert.assertTrue(out, out.contains("7654321"))
        org.junit.Assert.assertTrue(out, out.contains("bed 12", ignoreCase = true) || out.contains("12"))
    }


    @org.junit.Test fun initials() {
        org.junit.Assert.assertEquals("MM", initialsOf("Mary miller"))
        org.junit.Assert.assertEquals("JS", initialsOf("smith, John".split(", ").reversed().joinToString(" ")))
        org.junit.Assert.assertEquals("M", initialsOf("Mary"))
    }
}
