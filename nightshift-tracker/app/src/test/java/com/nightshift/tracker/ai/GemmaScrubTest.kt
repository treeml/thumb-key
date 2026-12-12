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
        assertTrue(p.contains("only a JSON array"))
    }
}
