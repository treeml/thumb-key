package com.nightshift.tracker.ai

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs the Gemma pass. Holds the loaded model between imports, and lets it go
 * a few minutes after the last one so it isn't sitting in memory all shift.
 *
 * Nothing here touches the network: the model file is already on the phone and
 * LiteRT-LM runs it on the phone's GPU (or CPU if the GPU won't load it).
 */
object GemmaScrubber {
    private const val IDLE_MS = 5 * 60_000L
    private const val TIMEOUT_MS = 120_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private var llm: LocalLlm? = null
    private var idle: Job? = null

    /** False in builds without an on-phone model runtime (UroDay). */
    val available: Boolean get() = LocalLlmFactory.AVAILABLE

    /** Which hardware the loaded model is on, for Settings ("GPU" / "CPU"), or null. */
    @Volatile var backend: String? = null
        private set

    sealed interface Outcome {
        data class Ok(val reply: GemmaReply, val millis: Long) : Outcome

        data class Failed(val reason: String) : Outcome
    }

    /**
     * Asks Gemma who [text] is about and what in it could identify someone. Never throws.
     * The work runs in this object's own scope, so a slow first load is not
     * thrown away if the review screen is closed meanwhile.
     */
    suspend fun find(context: Context, text: String): Outcome {
        val app = context.applicationContext
        if (!available) return Outcome.Failed("Not in this build.")
        val file = GemmaModel.file(app)
        if (file == null || !GemmaModel.isReady(app)) return Outcome.Failed("Model not downloaded.")
        val work =
            scope.async {
                lock.withLock {
                    idle?.cancel()
                    val started = System.currentTimeMillis()
                    val outcome =
                        runCatching {
                            val model = llm ?: LocalLlmFactory.create(app, file).also {
                                llm = it.llm
                                backend = it.backend
                            }.llm
                            val reply = model.generate(gemmaPrompt(text))
                            parseGemmaReply(reply)
                                ?.let { Outcome.Ok(it, System.currentTimeMillis() - started) }
                                ?: Outcome.Failed("Gemma's answer couldn't be read.")
                        }.getOrElse { e ->
                            // A model that failed once may be in a bad state: drop it.
                            runCatching { llm?.close() }
                            llm = null
                            backend = null
                            Outcome.Failed(e.message?.take(120) ?: e.javaClass.simpleName)
                        }
                    scheduleRelease()
                    outcome
                }
            }
        return withTimeoutOrNull(TIMEOUT_MS) { work.await() } ?: Outcome.Failed("Gemma took longer than 2 minutes.")
    }

    private fun scheduleRelease() {
        idle?.cancel()
        idle =
            scope.launch {
                delay(IDLE_MS)
                release()
            }
    }

    /** Frees the model now (Delete in Settings, or idle). */
    fun release() {
        scope.launch {
            lock.withLock {
                runCatching { llm?.close() }
                llm = null
                backend = null
            }
        }
    }
}

/** A loaded model and the hardware it ended up on. */
data class LoadedLlm(
    val llm: LocalLlm,
    val backend: String,
)
