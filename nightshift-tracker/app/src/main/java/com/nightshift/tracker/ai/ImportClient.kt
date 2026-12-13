package com.nightshift.tracker.ai

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * The one network call photo import makes.
 *
 * A small hand-rolled client, like the UroDay tidier: the anthropic-java SDK
 * targets server JVMs and is not supported on Android. The host is fixed here
 * and checked again before connecting, so this class cannot be pointed
 * anywhere but the Claude API. Only text that has been through the scrub,
 * the leak check and the review screen is ever passed in.
 */
object ImportClient {
    private const val HOST = "api.anthropic.com"
    private const val ENDPOINT = "https://$HOST/v1/messages"

    suspend fun import(
        apiKey: String,
        model: String,
        userMessage: String,
    ): Result<ImportResult> = post(apiKey) { buildImportRequest(model, userMessage).toString() to ::parseImportResponse }

    /** The AI tidy: the whole board, already scrubbed, re-sorted in one call. */
    suspend fun tidy(
        apiKey: String,
        model: String,
        userMessage: String,
    ): Result<List<TidyItem>> = post(apiKey) { buildTidyRequest(model, userMessage).toString() to ::parseTidyResponse }

    /** A DHR note from your scrubbed review jottings: plain text back. */
    suspend fun note(
        apiKey: String,
        model: String,
        userMessage: String,
    ): Result<String> = post(apiKey) { buildNoteRequest(model, userMessage).toString() to ::parseNoteResponse }

    private suspend fun <T> post(
        apiKey: String,
        build: () -> Pair<String, (String) -> Result<T>>,
    ): Result<T> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (apiKey.isBlank()) error("No API key. Add one in Settings.")
                val url = URL(ENDPOINT)
                check(url.protocol == "https" && url.host == HOST)
                val (body, parse) = build()
                val conn = url.openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.connectTimeout = 20_000
                    conn.readTimeout = 120_000
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("content-type", "application/json")
                    conn.setRequestProperty("x-api-key", apiKey)
                    conn.setRequestProperty("anthropic-version", "2023-06-01")
                    conn.setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val text =
                        (if (code in 200..299) conn.inputStream else conn.errorStream)
                            ?.bufferedReader()
                            ?.use { it.readText() }
                            .orEmpty()
                    if (code !in 200..299) error(friendlyError(code, text))
                    parse(text).getOrThrow()
                } finally {
                    conn.disconnect()
                }
            }.recoverCatching { e ->
                // Never let an exception message carry anything but our own words.
                throw IllegalStateException(
                    when (e) {
                        is java.net.UnknownHostException, is java.net.ConnectException -> "No connection."
                        is java.net.SocketTimeoutException -> "Timed out."
                        is IllegalStateException -> e.message ?: "Import failed."
                        else -> "Import failed."
                    },
                )
            }
        }

    private fun friendlyError(code: Int, body: String): String {
        val apiMessage =
            runCatching {
                JsonParser.parseString(body).asJsonObject.getAsJsonObject("error").get("message").asString
            }.getOrNull()
        return when (code) {
            401 -> "API key rejected. Check it in Settings."
            403 -> "Access denied. Check the key's permissions."
            429 -> "Rate limited. Try again in a moment."
            529, in 500..599 -> "Anthropic API busy ($code). Try again shortly."
            else -> apiMessage?.take(160) ?: "Request failed ($code)."
        }
    }
}
