package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every name and number here is made up. */
class ImportLocationTest {
    @Test
    fun theNewBuildingIsNotTheMainOne() {
        assertEquals(Where(building = "", ward = "5A", bed = "6"), parseLocation("SMITH, John 5A B6 82M"))
        assertEquals(Where(building = "B05", ward = "7A", bed = "6"), parseLocation("SMITH, John B05 7A B6 82M"))
        assertEquals(Where(building = "B05", ward = "7A", bed = "6"), parseLocation("TCHB05 7A B6"))
        assertEquals(Where(building = "B05", ward = "7A", bed = "6"), parseLocation("TCH B05-7A-B6"))
    }

    @Test
    fun aB0AfterTheWardIsTheBed() {
        assertEquals(Where(ward = "7A", bed = "6"), parseLocation("7A B06"))
    }

    @Test
    fun wardRoomAndBedCodes() {
        assertEquals(Where(ward = "12B", room = "3", bed = "2"), parseLocation("Loc 12B-R03-B02 chest pain"))
        assertEquals(Where(ward = "12B", room = "3", bed = "2"), parseLocation("12B Rm 3 Bed 2"))
        assertEquals(Where(ward = "12B", room = "3", bed = "2"), parseLocation("Location: 12B/03/02"))
        assertEquals(Where(building = "B05", ward = "7A", room = "4", bed = "1"), parseLocation("Current location: TCHB05 7A R04 B01"))
        assertEquals(Where(ward = "ICU", bed = "4"), parseLocation("Location: ICU 04"))
    }

    @Test
    fun labelledFieldsAnywhere() {
        assertEquals(Where(ward = "9B", bed = "12"), parseLocation("Ward 9B Bed 12"))
        assertEquals(Where(ward = "9B", room = "3", bed = "2"), parseLocation("Bed 02 Room 3\nWard: 9B"))
        assertEquals(Where(ward = "ICU", bed = "4"), parseLocation("Wd ICU Bed 4"))
        assertEquals(Where(ward = "7A", bed = "22"), parseLocation("Wd 7A Bd 22"))
    }

    @Test
    fun drugChartWordsAreNotBeds() {
        assertEquals(Where(), parseLocation("metoprolol 25mg BD 2 days, vit B12 1000mcg, SOB"))
    }

    @Test
    fun locationsNeverLeaveThePhone() {
        val raw = "TCHB05 7A R03 B06\nLocation: 12B-R03-B02\nWard 9B Bed 12. SOB, sats 89% RA"
        val t = scrubForImport(raw, LocalIdentity()).text
        listOf("B05", "7A", "R03", "B06", "12B", "B02", "9B", "Bed 12").forEach {
            assertFalse("still has $it:\n$t", t.contains(it))
        }
        assertTrue(t.contains("SOB, sats 89% RA"))
    }

    @Test
    fun identityHasBuildingRoomAndBed() {
        val id = parseIdentity("CITIZEN, Jane  MRN 1234567  TCHB05 7A R03 B06  80F")
        assertEquals("B05", id.building)
        assertEquals("7A", id.ward)
        assertEquals("3", id.room)
        assertEquals("6", id.bed)
        assertEquals("1234567", id.mrn)
    }

    @Test
    fun mrnMisreadsAndLabels() {
        assertEquals("1234507", parseIdentity("MRN: 12345O7").mrn)
        assertEquals("1234517", parseIdentity("MRN: 12345l7").mrn)
        assertEquals("7654321", parseIdentity("Medical Record Number 7654321").mrn)
        assertEquals("7654321", parseIdentity("Patient ID: 7654321").mrn)
        assertEquals("", parseIdentity("MRN: Ollie").mrn)
        val s = parseIdentity("MRN: 12345O7 febrile").let { scrubForImport("MRN: 12345O7 febrile", it) }
        assertFalse(s.text, s.text.contains("12345O7"))
    }

    @Test
    fun bedLabelsCarryRoomAndBuilding() {
        assertEquals("6W7A R3 B05", importBedLabel("6", "7A", "3", "B05"))
        assertEquals("6W7A", importBedLabel("6", "7A"))
        assertEquals("Bed 6 · Rm 3 · Wd 7A · B05", com.nightshift.tracker.ui.capture.bedLabel("6W7A R3 B05"))
        assertEquals("Bed 6 · Wd 7A · B05", com.nightshift.tracker.ui.capture.bedLabel("6W7A B05"))
    }

    @Test
    fun tapToSetReadsTheWord() {
        assertEquals("6", tapValue("B06", TapField.Bed))
        assertEquals("6", tapValue("Bed 6", TapField.Bed))
        assertEquals("3", tapValue("R03", TapField.Room))
        assertEquals("B05", tapValue("TCHB05", TapField.Building))
        assertEquals("7A", tapValue("7A,", TapField.Ward))
        assertEquals("1234567", tapValue("1234567", TapField.Mrn))
        assertEquals("Citizen", tapValue("Citizen,", TapField.Name))
    }
}

class DhrWardLineTest {
    @org.junit.Test fun tchIsNotTheWard() {
        val w = parseLocation("Ward:TCH 10A Room:05 Bed:16")
        org.junit.Assert.assertEquals("10A", w.ward)
        org.junit.Assert.assertEquals("5", w.room)
        org.junit.Assert.assertEquals("16", w.bed)
        org.junit.Assert.assertEquals("", w.building)
    }

    @org.junit.Test fun tchBuildingBeforeWard() {
        val w = parseLocation("Ward:TCHB05 7A Room:2 Bed:06")
        org.junit.Assert.assertEquals("7A", w.ward)
        org.junit.Assert.assertEquals("B05", w.building)
        org.junit.Assert.assertEquals("6", w.bed)
    }

    @org.junit.Test fun wholeWardIsScrubbed() {
        val raw = "Ward:TCH 10A Room:05 Bed:16\nneeds fluids"
        val s = scrubForImport(raw, parseIdentity(raw))
        org.junit.Assert.assertFalse(s.text, s.text.contains("10A"))
        org.junit.Assert.assertFalse(s.text, s.text.contains("TCH"))
    }
}
