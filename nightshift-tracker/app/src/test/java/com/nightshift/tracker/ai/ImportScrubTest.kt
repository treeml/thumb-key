package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Every name, number and address here is made up. */
class ImportScrubTest {
    private val today = LocalDate.of(2026, 12, 11)

    private val label =
        """
        CANBERRA HEALTH SERVICES
        MRN: 1234567
        Name: Jane Citizen
        DOB: 02/03/1948
        Ward 9B Bed 12
        Address: 14 Wattle Cres Kambah ACT 2902
        Ph 0412 345 678  Home (02) 6123 4567
        Medicare 2123 45670 1
        NOK: Bob Citizen (son)
        Dr Patel paged re: Jane SOB, sats 88% RA, RR 28
        Seen 10/12/2026, CXR pending. Email jane.c@example.com
        """.trimIndent()

    private fun scrub(raw: String = label) = parseIdentity(raw, 6..10, today).let { scrubForImport(raw, it) }

    @Test
    fun parsesIdentityFromALabel() {
        val id = parseIdentity(label, 6..10, today)
        assertEquals("1234567", id.mrn)
        assertEquals("JC", id.initials)
        assertEquals("9B", id.ward)
        assertEquals("12", id.bed)
        assertEquals("78", id.age)
        assertEquals("02/03/1948", id.dob)
        assertEquals(listOf("Jane", "Citizen"), id.nameParts)
    }

    @Test
    fun capsSurnameLabelLine() {
        val id = parseIdentity("CITIZEN, Jane\n7654321\nfever 38.9", 6..10, today)
        assertEquals("JC", id.initials)
        assertEquals("7654321", id.mrn)
    }

    @Test
    fun ageFromSuffixOrSex() {
        assertEquals("84", parseIdentity("84yo M fall", 6..10, today).age)
        assertEquals("67", parseIdentity("67F chest pain", 6..10, today).age)
    }

    @Test
    fun scrubRemovesEveryIdentifier() {
        val s = scrub()
        val t = s.text
        listOf(
            "1234567", "Jane", "Citizen", "02/03/1948", "Wattle", "Kambah", "2902",
            "0412", "6123", "2123", "Bob", "Patel", "10/12/2026", "example.com",
        ).forEach { assertFalse("still contains $it:\n$t", t.contains(it, ignoreCase = true)) }
        assertTrue(t.contains("[MRN]"))
        assertTrue(t.contains("[PT]"))
        assertTrue(t.contains("[DOB]"))
        assertTrue(t.contains("[ADDR_1]"))
        assertTrue(t.contains("[PHONE_1]"))
        assertTrue(t.contains("[NAME_1]"))
        assertTrue(t.contains("[DATE_1]"))
        assertTrue(s.removed >= 10)
    }

    @Test
    fun clinicalContentSurvives() {
        val t = scrub().text
        listOf("SOB", "sats 88% RA", "RR 28", "CXR pending").forEach {
            assertTrue("lost $it:\n$t", t.contains(it))
        }
    }

    @Test
    fun wardBedAndPeopleByRoleStayOnThePhone() {
        val raw = "Wd 7A Bd 22\nPager from RN Kelly: daughter Sue wants a call. Hb 84 (was 102 on 9/12). BP 92/50"
        val t = scrubForImport(raw, LocalIdentity()).text
        listOf("7A", "22", "Kelly", "Sue", "9/12").forEach { assertFalse("still has $it:\n$t", t.contains(it)) }
        assertTrue(t.contains("BP 92/50"))
        assertTrue(t.contains("Hb 84"))
    }

    @Test
    fun scrubbedLabelPassesLeakCheck() {
        val s = scrub()
        assertEquals(emptyList<String>(), leakCheck(s.text, s.identity))
    }

    @Test
    fun leakCheckBlocksLongNumbers() {
        val id = LocalIdentity()
        assertTrue(leakCheck("lab no 88812345 pending", id).isNotEmpty())
        assertTrue(leakCheck("call 62 44 21 11", id).isNotEmpty())
        assertTrue(leakCheck("K 3.1, Hb 92, BP 100/60", id).isEmpty())
    }

    @Test
    fun leakCheckBlocksAnyNamePart() {
        val id = LocalIdentity(nameParts = listOf("Jane", "Citizen"))
        assertTrue(leakCheck("citizen is drowsy", id).isNotEmpty())
        assertTrue(leakCheck("[PT] is drowsy", id).isEmpty())
    }

    @Test
    fun repeatedValuesShareOnePlaceholder() {
        val raw = "Ph 0412 345 678\nrecall 0412 345 678\nalt 0498 765 432"
        val t = scrubForImport(raw, LocalIdentity()).text
        assertEquals(2, Regex("""\[PHONE_1]""").findAll(t).count())
        assertTrue(t.contains("[PHONE_2]"))
    }

    @Test
    fun tapToBlank() {
        assertEquals("pt [X] drowsy", blankWordAt("pt Jones drowsy", 4))
        assertEquals("[PT] drowsy", blankWordAt("[PT] drowsy", 1))
        assertEquals("a b", blankWordAt("a b", 1))
    }

    @Test
    fun reidentifyPutsBackOnlyInitialsAndMrn() {
        assertEquals("JC (1234567) SOB, [PHONE_1]", reidentify("[PT] ([MRN]) SOB, [PHONE_1]", "JC", "1234567"))
    }

    @Test
    fun mrnLengthSettingIsRespected() {
        assertEquals("", parseIdentity("ref 12345", 6..10, today).mrn)
        assertEquals("12345", parseIdentity("ref 12345", 5..10, today).mrn)
        // A mobile number is never taken as the MRN.
        assertEquals("", parseIdentity("0412345678", 6..10, today).mrn)
    }
}
