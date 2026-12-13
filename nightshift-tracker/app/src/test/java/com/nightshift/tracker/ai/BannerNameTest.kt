package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BannerNameTest {
    private val page = "smith, John Anthony   MRN: 409534\nWard:TCH 10A Room:05 Bed:16\nAcute Surgical Unit Team\nneeds fluids"

    @Test fun lowercaseSurnameGivesInitials() {
        val id = parseIdentity(page)
        assertEquals("JS", id.initials)
        assertEquals("409534", id.mrn)
        assertEquals("10A", id.ward)
        assertEquals("16", id.bed)
    }

    @Test fun capsSurnameStillWorks() = assertEquals("JS", parseIdentity("SMITH, John Anthony\nneeds fluids").initials)

    @Test fun wholeNameIsScrubbed() {
        val s = scrubForImport(page, parseIdentity(page))
        listOf("smith", "Smith", "John", "Anthony", "409534", "10A").forEach { assertFalse(s.text, s.text.contains(it)) }
    }

    @Test fun clinicalCommaIsNotAName() = assertEquals("", parseIdentity("Plan, Review in AM\nfluids").initials)

    @Test fun autoSavesWhenAllFound() {
        val id = parseIdentity(page)
        val s = scrubForImport(page, id)
        assert(importConfident(id, true, leakCheck(s.text, id, emptyList()), s.text))
    }
}
