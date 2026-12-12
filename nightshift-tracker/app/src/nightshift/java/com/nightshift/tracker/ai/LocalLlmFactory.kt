package com.nightshift.tracker.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ConversationConfig
import java.io.File

/**
 * Gemma on the phone through Google's LiteRT-LM runtime.
 *
 * GPU first (about 0.8 s to first token on an S26 Ultra), CPU if the GPU
 * delegate won't load. Every call opens a fresh conversation, so nothing from
 * one patient's page is in the model's context for the next.
 */
object LocalLlmFactory {
    const val AVAILABLE = true

    fun create(context: Context, model: File): LoadedLlm {
        val errors = mutableListOf<String>()
        for ((name, backend) in listOf("GPU" to { Backend.GPU() }, "CPU" to { Backend.CPU() })) {
            val engine =
                runCatching {
                    Engine(
                        EngineConfig(
                            modelPath = model.absolutePath,
                            backend = backend(),
                            cacheDir = context.cacheDir.path,
                        ),
                    ).also { it.initialize() }
                }.getOrElse {
                    errors += "$name: ${it.message ?: it.javaClass.simpleName}"
                    null
                } ?: continue
            return LoadedLlm(LiteRtLlm(engine), name)
        }
        error("Gemma wouldn't load. " + errors.joinToString("; "))
    }
}

private class LiteRtLlm(
    private val engine: Engine,
) : LocalLlm {
    override fun generate(prompt: String): String {
        // Greedy decoding: the same page should give the same list every time.
        val config = ConversationConfig(samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0))
        return engine.createConversation(config).use { it.sendMessage(prompt).toString() }
    }

    override fun close() = engine.close()
}
