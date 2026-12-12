package com.nightshift.tracker.ai

import android.content.Context
import java.io.File

/** UroDay has no on-phone model runtime; its note tidy uses the rules de-identifier only. */
object LocalLlmFactory {
    const val AVAILABLE = false

    fun create(context: Context, model: File): LoadedLlm = error("No on-phone model in UroDay")
}
