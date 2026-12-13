package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrLayoutTest {
    @Test fun sideBySideBlocksJoinIntoOneRow() {
        val read =
            layoutOcr(
                listOf(
                    OcrLine("Bed 12", 400, 10, 480, 30),
                    OcrLine("MRN 1234567", 0, 12, 150, 32),
                    OcrLine("Ward 9B", 0, 50, 90, 70),
                ),
            )
        assertEquals("MRN 1234567   Bed 12\nWard 9B", read.text)
        val id = parseIdentity(read.text)
        assertEquals("1234567", id.mrn)
        assertEquals("12", id.bed)
        assertEquals("9B", id.ward)
    }

    @Test fun headerOverValueIsPaired() {
        val read =
            layoutOcr(
                listOf(
                    OcrLine("MRN", 0, 0, 50, 20),
                    OcrLine("Ward", 200, 0, 260, 20),
                    OcrLine("Bed", 400, 0, 440, 20),
                    OcrLine("1234567", 0, 30, 90, 50),
                    OcrLine("7A", 200, 30, 230, 50),
                    OcrLine("6", 400, 30, 415, 50),
                ),
            )
        assertEquals("MRN: 1234567\nWard: 7A\nBed: 6", read.pairs)
        val id = parseIdentity(read.text + "\n" + read.pairs)
        assertEquals("1234567", id.mrn)
        assertEquals("7A", id.ward)
        assertEquals("6", id.bed)
    }

    @Test fun labelWithNothingBelowGivesNoPair() {
        val read = layoutOcr(listOf(OcrLine("Bed", 0, 0, 40, 20), OcrLine("Bed", 0, 30, 40, 50)))
        assertEquals("", read.pairs)
    }
}
