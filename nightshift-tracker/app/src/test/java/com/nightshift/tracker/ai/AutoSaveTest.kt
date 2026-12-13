package com.nightshift.tracker.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSaveTest {
    private val full = LocalIdentity(mrn = "1234567", initials = "JS", ward = "9B", bed = "12")
    private val text = "[PT] needs cannula re-sited, fluids running out"

    @Test fun confidentWhenAllFourAndGemmaDone() =
        assertTrue(importConfident(full, gemmaDone = true, leaks = emptyList(), text = text))

    @Test fun stopsWithoutGemma() =
        assertFalse(importConfident(full, gemmaDone = false, leaks = emptyList(), text = text))

    @Test fun stopsOnLeak() =
        assertFalse(importConfident(full, gemmaDone = true, leaks = listOf("Smith"), text = text))

    @Test fun stopsWhenAnyFieldMissing() {
        assertFalse(importConfident(full.copy(mrn = ""), true, emptyList(), text))
        assertFalse(importConfident(full.copy(ward = ""), true, emptyList(), text))
        assertFalse(importConfident(full.copy(bed = " "), true, emptyList(), text))
        assertFalse(importConfident(full.copy(initials = "J"), true, emptyList(), text))
    }

    @Test fun stopsWhenNoJobText() =
        assertFalse(importConfident(full, true, emptyList(), "[PT] [MRN]"))
}
