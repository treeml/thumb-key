package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Every name, number and place here is made up. */
class GemmaScrubTest {
    private val identity = LocalIdentity(mrn = "1234567", initials = "JC", nameParts = listOf("Jane", "Citizen"))

    @Test
    fun readsAPlainJsonArray() {
        val found = parseFound("""[{"t":"Sue Brown","k":"name"},{"t":"Kambah","k":"addr"}]""")
        assertEquals(listOf(Found("Sue Brown", "name"), Found("Kambah", "addr")), found)
    }

    @Test
    fun readsAnArrayWrappedInProseOrFences() {
        val reply = "Here you go:\n```json\n[{\"t\":\"Erindale College\",\"k\":\"other\"}]\n```"
        assertEquals(listOf(Found("Erindale College", "other")), parseFound(reply))
    }

    @Test
    fun acceptsLongKeysAndBareStrings() {
        assertEquals(listOf(Found("Kambah", "addr")), parseFound("""[{"text":"Kambah","kind":"addr"}]"""))
        assertEquals(listOf(Found("Okafor", "other")), parseFound("""["Okafor"]"""))
    }

    @Test
    fun anEmptyArrayMeansNothingLeft() {
        assertEquals(emptyList<Found>(), parseFound("[]"))
    }

    @Test
    fun garbageIsAFailureNotAnEmptyList() {
        assertNull(parseFound("I can't help with that"))
        assertNull(parseFound("[{not json"))
    }

    @Test
    fun replacesEachFindWithANumberedPlaceholder() {
        val text = "[PT] 82F. Daughter rang, Sue Brown, worried. Lives in Kambah."
        val pass = applyFound(text, emptyMap(), identity, listOf(Found("Sue Brown", "name"), Found("Kambah", "addr")))
        assertEquals("[PT] 82F. Daughter rang, [NAME_1], worried. Lives in [ADDR_1].", pass.text)
        assertEquals(mapOf("[NAME_1]" to "Sue Brown", "[ADDR_1]" to "Kambah"), pass.added)
        assertEquals(listOf("Sue Brown", "Kambah"), pass.removed)
    }

    @Test
    fun numberingCarriesOnFromTheRulesScrub() {
        val text = "RN [NAME_1] and [NAME_2] rang. Friend Mo visited."
        val existing = mapOf("[NAME_1]" to "Kelly", "[NAME_2]" to "Sam")
        val pass = applyFound(text, existing, identity, listOf(Found("Mo", "name")))
        assertEquals("RN [NAME_1] and [NAME_2] rang. Friend [NAME_3] visited.", pass.text)
    }

    @Test
    fun cannotAddWordsThatAreNotInTheText() {
        val text = "Na 128, K 3.4. Plan: repeat UEC."
        val pass = applyFound(text, emptyMap(), identity, listOf(Found("Bob Smith", "name")))
        assertEquals(text, pass.text)
        assertTrue(pass.removed.isEmpty())
    }

    @Test
    fun neverTouchesAPlaceholderOrPartOfAWord() {
        val text = "[NAME_1] seen. Ann reviewed; Annual bloods due."
        val pass =
            applyFound(text, mapOf("[NAME_1]" to "x"), identity, listOf(Found("NAME", "name"), Found("Ann", "name"), Found("[PT]", "name")))
        assertEquals("[NAME_1] seen. [NAME_2] reviewed; Annual bloods due.", pass.text)
    }

    @Test
    fun longerFindsGoFirst() {
        val text = "Sue Brown and Sue rang."
        val pass = applyFound(text, emptyMap(), identity, listOf(Found("Sue", "name"), Found("Sue Brown", "name")))
        assertEquals("[NAME_1] and [NAME_2] rang.", pass.text)
        assertEquals("Sue Brown", pass.added["[NAME_1]"])
    }

    @Test
    fun thePatientsOwnNameBecomesPT() {
        val pass = applyFound("Called Jane about results.", emptyMap(), identity, listOf(Found("Jane", "name")))
        assertEquals("Called [PT] about results.", pass.text)
        assertTrue(pass.added.isEmpty())
    }

    @Test
    fun matchingIgnoresCaseAndStrayPunctuation() {
        val pass = applyFound("from KAMBAH nursing home", emptyMap(), identity, listOf(Found(" Kambah, ", "addr")))
        assertEquals("from [ADDR_1] nursing home", pass.text)
    }

    @Test
    fun tooShortFindsAreIgnored() {
        val text = "K 3.4, Hb 102"
        assertEquals(text, applyFound(text, emptyMap(), identity, listOf(Found("K", "other"))).text)
    }

    @Test
    fun theLeakCheckBlocksAGemmaFindThatCameBack() {
        val leaks = leakCheck("Seen with Sue Brown", identity, listOf("Sue Brown"))
        assertEquals(listOf("Flagged by Gemma: Sue Brown"), leaks)
        assertTrue(leakCheck("Seen with [NAME_1]", identity, listOf("Sue Brown")).isEmpty())
    }

    @Test
    fun rulesThenGemmaOnALabel() {
        val raw =
            """
            MRN: 1234567
            Name: Jane Citizen
            Lives with partner Robyn in Kambah, retired from Erindale College.
            Na 128, sats 94% RA.
            """.trimIndent()
        val id = parseIdentity(raw, 6..10, LocalDate.of(2026, 12, 11))
        val rules = scrubForImport(raw, id)
        val pass =
            applyFound(
                rules.text,
                rules.placeholders,
                id,
                listOf(Found("Robyn", "name"), Found("Kambah", "addr"), Found("Erindale College", "other")),
            )
        listOf("1234567", "Jane", "Citizen", "Robyn", "Kambah", "Erindale").forEach {
            assertFalse("$it left in: ${pass.text}", pass.text.contains(it))
        }
        assertTrue(pass.text.contains("Na 128, sats 94% RA"))
        assertTrue(leakCheck(pass.text, id, pass.removed).isEmpty())
    }

    @Test
    fun thePromptCarriesTheTextAndAsksForJsonOnly() {
        val p = gemmaPrompt("[PT] seen by RN Kelly")
        assertTrue(p.contains("[PT] seen by RN Kelly"))
        assertTrue(p.contains("only one JSON object"))
    }

    private val page =
        "SMITH, John  MRN 7654321  Ward 9B Bed 12  82M\n" +
            "Daughter Sue Brown rang. Post-op day 2 hemicolectomy, febrile 38.6, HR 112. Na 128."

    private val reply =
        GemmaReply(
            PatientGuess(given = "John", family = "SMITH", mrn = "7654321", ward = "Ward 9B", bed = "12", age = "82", dob = ""),
            listOf(Found("Sue Brown", "name"), Found("Smith", "name")),
        )

    @Test
    fun readsTheObjectReply() {
        val r =
            parseGemmaReply(
                """Sure: {"patient":{"given":"John","family":"Smith","mrn":"7654321","ward":"9B","bed":"12",""" +
                    """"age":"82","dob":""},"identifiers":[{"t":"Sue Brown","k":"name"}]}""",
            )!!
        assertEquals("John", r.patient!!.given)
        assertEquals("9B", r.patient!!.ward)
        assertEquals(listOf(Found("Sue Brown", "name")), r.found)
    }

    @Test
    fun fallsBackToABareArrayAndRejectsGarbage() {
        val r = parseGemmaReply("""[{"t":"Kambah","k":"addr"}]""")!!
        assertNull(r.patient)
        assertEquals(listOf(Found("Kambah", "addr")), r.found)
        assertNull(parseGemmaReply("I could not read this page."))
    }

    @Test
    fun fillsBlankFieldsFromThePage() {
        val m = mergeIdentity(LocalIdentity(), reply.patient, page)
        assertEquals("JS", m.identity.initials)
        assertEquals("7654321", m.identity.mrn)
        assertEquals("9B", m.identity.ward)
        assertEquals("12", m.identity.bed)
        assertEquals("82", m.identity.age)
        assertTrue(m.identity.nameParts.containsAll(listOf("John", "SMITH")))
        assertEquals(listOf("initials", "MRN", "ward", "bed", "age"), m.filled)
    }

    @Test
    fun keepsWhatIsAlreadyThere() {
        val typed = LocalIdentity(initials = "JQ", mrn = "1111111", ward = "7A", bed = "3", age = "80")
        val m = mergeIdentity(typed, reply.patient, page)
        assertEquals("JQ", m.identity.initials)
        assertEquals("1111111", m.identity.mrn)
        assertEquals("7A", m.identity.ward)
        assertEquals("3", m.identity.bed)
        assertEquals("80", m.identity.age)
        assertTrue(m.filled.isEmpty())
    }

    @Test
    fun dropsValuesThatAreNotOnThePageOrMakeNoSense() {
        val made =
            PatientGuess(given = "Peter", family = "Jones", mrn = "999888777", ward = "Ward 4C", bed = "22", age = "140", dob = "1/1/1940")
        val m = mergeIdentity(LocalIdentity(), made, page)
        assertEquals(LocalIdentity(), m.identity)
        assertTrue(m.filled.isEmpty())
        val tooShort = mergeIdentity(LocalIdentity(), made.copy(mrn = "12"), "MRN 12")
        assertEquals("", tooShort.identity.mrn)
    }

    @Test
    fun theWholePassFillsFieldsAndClaudeSeesNoIdentifiers() {
        val start = parseIdentity(page, today = LocalDate.of(2026, 12, 12))
        val scrubbed = scrubForImport(page, start)
        val r = refineWithGemma(page, page, scrubbed, scrubbed.text, reply)
        val id = r.scrubbed.identity
        assertEquals("JS", id.initials)
        assertEquals("7654321", id.mrn)
        assertEquals("9B", id.ward)
        assertEquals("12", id.bed)
        listOf("SMITH", "Smith", "John", "7654321", "Sue", "Brown", "9B").forEach {
            assertFalse("$it left in: ${r.text}", r.text.contains(it))
        }
        assertTrue(r.text.contains("hemicolectomy"))
        assertTrue(r.text.contains("Na 128"))
        assertTrue(leakCheck(r.text, id, r.pass.removed).isEmpty())
        // Initials and MRN come back on the phone only.
        assertTrue(reidentify("[PT] [MRN] review", id.initials, id.mrn).contains("JS"))
    }

    @Test
    fun aGemmaFailureLeavesTheRulesScrubAsItWas() {
        val start = parseIdentity(page, today = LocalDate.of(2026, 12, 12))
        val scrubbed = scrubForImport(page, start)
        val r = refineWithGemma(page, page, scrubbed, scrubbed.text, GemmaReply(null, emptyList()))
        assertEquals(scrubbed.text, r.text)
        assertEquals(start, r.scrubbed.identity)
    }
}
