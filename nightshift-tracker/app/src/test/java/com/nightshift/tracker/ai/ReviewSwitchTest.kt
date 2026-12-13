package com.nightshift.tracker.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewSwitchTest {
    @Test fun quickAddSwitchedToReviewKeepsWords() {
        val r = ImportResult(original = "Chase CTPA 053550 Mary miller").copy(as_review = true)
        val back = ImportResult.fromJson(r.toJson())!!
        assertTrue(back.isReview)
        assertEquals("Chase CTPA 053550 Mary miller", back.original)
    }

    @Test fun claudeTypeDecidesUntilYouSwitch() {
        assertTrue(ImportResult(job_type = "fall").isReview)
        assertFalse(ImportResult(job_type = "fall", as_review = false).isReview)
        assertFalse(ImportResult(job_type = "chase_result").isReview)
        assertTrue(ImportResult(job_type = "chase_result", review = JobReview(s = "SOB")).isReview)
    }

    @Test fun oldSavedJobsStillRead() {
        // Jobs saved before this build have no as_review field.
        val r = ImportResult.fromJson("""{"summary":"Chart fluids","original":"10A b12 chart fluids"}""")!!
        assertFalse(r.isReview)
        assertEquals("10A b12 chart fluids", r.original)
    }
}
