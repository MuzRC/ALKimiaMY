package com.muzrc.alkimiamy.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

sealed class AiCraftResponse {
    data class Success(
        val rawName: String,
        val rawEmoji: String,
        val rawCategory: String
    ) : AiCraftResponse()

    data class TimedOut(
        val reason: String
    ) : AiCraftResponse()

    data class ServerRejected(
        val httpCode: Int,
        val reason: String
    ) : AiCraftResponse()

    data class ParseFailure(
        val reason: String
    ) : AiCraftResponse()
}

data class TestKeyResult(
    val ok: Boolean,
    val httpCode: Int,
    val message: String
)

/**
 * Lightweight zero-dependency REST client for Google Gemini API (BYOK mode).
 * Fixes frequent timeouts on thinking models by disabling thinkingBudget where
 * supported (e.g., gemini-2.5-flash), raising maxOutputTokens to 512, retrying
 * once on transient timeout/IO errors, and distinguishing timeouts from hard rejections.
 */
class GeminiCraftClient {

    suspend fun craft(
        elementA: String,
        elementB: String,
        existingHints: List<String>,
        apiKey: String,
        modelName: String
    ): AiCraftResponse = craftMany(listOf(elementA, elementB), existingHints, apiKey, modelName)

    suspend fun craftMany(
        elements: List<String>,
        existingHints: List<String>,
        apiKey: String,
        modelName: String
    ): AiCraftResponse = withContext(Dispatchers.IO) {
        val cleanModel = modelName.trim().removePrefix("models/")
        var includeThinkingDisable = shouldDisableThinking(cleanModel)

        var attempt = 0
        var lastTimeoutMsg = "AI request timed out."

        while (attempt <= MAX_TRANSIENT_RETRIES) {
            val result = executeCraftRequest(
                elements = elements,
                existingHints = existingHints,
                apiKey = apiKey,
                modelName = cleanModel,
                disableThinking = includeThinkingDisable
            )

            // Fallback cleanly if a custom model rejects thinkingConfig with HTTP 400
            if (result is AiCraftResponse.ServerRejected &&
                result.httpCode == 400 &&
                includeThinkingDisable &&
                result.reason.lowercase(Locale.US).contains("thinking")
            ) {
                includeThinkingDisable = false
                continue
            }

            if (result is AiCraftResponse.TimedOut && attempt < MAX_TRANSIENT_RETRIES) {
                lastTimeoutMsg = result.reason
                attempt++
                delay(RETRY_DELAY_MS)
                continue
            }

            return@withContext result
        }

        AiCraftResponse.TimedOut(lastTimeoutMsg)
    }

    private fun executeCraftRequest(
        elements: List<String>,
        existingHints: List<String>,
        apiKey: String,
        modelName: String,
        disableThinking: Boolean
    ): AiCraftResponse {
        var connection: HttpURLConnection? = null
        var phase = "connect"
        return try {
            val encodedModel = URLEncoder.encode(modelName, "UTF-8")
            val url = URL("$BASE_URL/$encodedModel:generateContent")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            // Explicit connect phase so DNS/TLS timeout is clearly distinguished from model read timeout
            connection.connect()
            phase = "send"

            val requestBody = buildCraftPayload(elements, existingHints, disableThinking)
            OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(requestBody.toString())
                writer.flush()
            }

            phase = "read"
            val code = connection.responseCode
            val bodyText = readStream(if (code in 200..299) connection.inputStream else connection.errorStream)

            if (code !in 200..299) {
                return AiCraftResponse.ServerRejected(
                    httpCode = code,
                    reason = describeHttpError(code, bodyText)
                )
            }

            parseCraftResponse(bodyText)
        } catch (_: SocketTimeoutException) {
            when (phase) {
                "connect" -> AiCraftResponse.TimedOut("Connection timeout (slow internet/DNS). Check line & retry.")
                "send" -> AiCraftResponse.TimedOut("Upload timeout on slow connection. Check line & retry.")
                else -> AiCraftResponse.TimedOut("AI read timeout (>25s). Try gemini-2.5-flash-lite in Settings.")
            }
        } catch (e: IOException) {
            AiCraftResponse.TimedOut("Network interrupted during $phase (${e.javaClass.simpleName}). Retry.")
        } catch (e: Exception) {
            AiCraftResponse.ServerRejected(
                0,
                "Network error (${e.javaClass.simpleName}). Switched to Offline mode."
            )
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun testApiKey(apiKey: String, modelName: String): TestKeyResult = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext TestKeyResult(false, 0, "Please enter your Gemini API key first.")
        }
        var connection: HttpURLConnection? = null
        try {
            val encodedModel = URLEncoder.encode(modelName.trim().removePrefix("models/"), "UTF-8")
            val url = URL("$BASE_URL/$encodedModel")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = TEST_READ_TIMEOUT_MS
                setRequestProperty("x-goog-api-key", trimmedKey)
            }

            val code = connection.responseCode
            val body = readStream(if (code in 200..299) connection.inputStream else connection.errorStream)
            if (code in 200..299) {
                val displayName = try {
                    JSONObject(body).optString("displayName", modelName)
                } catch (_: Exception) {
                    modelName
                }
                TestKeyResult(true, code, "Connected! Ready with $displayName.")
            } else {
                TestKeyResult(false, code, describeHttpError(code, body))
            }
        } catch (_: SocketTimeoutException) {
            TestKeyResult(false, 0, "Connection timed out. Check your internet.")
        } catch (e: Exception) {
            TestKeyResult(false, 0, "Could not connect: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            connection?.disconnect()
        }
    }

    private fun shouldDisableThinking(modelName: String): Boolean {
        val lower = modelName.lowercase(Locale.US)
        return lower.startsWith("gemini-2.5-flash")
    }

    private fun buildCraftPayload(
        elements: List<String>,
        existingHints: List<String>,
        disableThinking: Boolean
    ): JSONObject {
        val systemText = buildString {
            append("You are the alchemy synthesis engine for ALKimiaMY. ")
            append("Given 2 to 6 input elements, synthesize ONE logical, creative, family-friendly resulting concept. ")
            append("Rules: ")
            append("1) Respond strictly in US English. ")
            append("2) 'name' must be 1 to 3 concise words (never a sentence, never concatenating all ingredient names). ")
            append("3) For 3 to 6 elements, distill their shared essence into a single iconic noun or concept. ")
            append("4) 'emoji' must be exactly ONE classic pre-2017 Unicode emoji (no skin tones, no ZWJ combos). ")
            append("5) 'category' must be strictly one of: water, fire, earth, wind, life, human, tech, cosmic, misc. ")
            append("6) If the ideal result matches a concept in the Existing list, reuse that exact name. ")
            append("7) Output ONLY a JSON object: {\"name\":\"...\",\"emoji\":\"...\",\"category\":\"...\"}.")
        }

        val combinedFormula = elements.joinToString(" + ") { "\"$it\"" }
        val userText = buildString {
            append("Combine (${elements.size} elements): $combinedFormula")
            if (existingHints.isNotEmpty()) {
                append("\nExisting nearby concepts: ")
                append(existingHints.take(24).joinToString(", "))
            }
        }

        val genConfig = JSONObject().apply {
            put("temperature", 0.4)
            put("maxOutputTokens", MAX_OUTPUT_TOKENS)
            put("responseMimeType", "application/json")
            if (disableThinking) {
                put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            }
        }

        return JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemText))
                )
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userText)))
                )
            )
            put("generationConfig", genConfig)
        }
    }

    private fun parseCraftResponse(rawBody: String): AiCraftResponse {
        return try {
            val root = JSONObject(rawBody)
            val candidates = root.optJSONArray("candidates")
                ?: return AiCraftResponse.ParseFailure("AI returned no candidates.")
            if (candidates.length() == 0) {
                return AiCraftResponse.ParseFailure("AI returned an empty result.")
            }

            val parts = candidates.getJSONObject(0)
                .optJSONObject("content")
                ?.optJSONArray("parts")
                ?: return AiCraftResponse.ParseFailure("AI response missing text content.")

            val textBuilder = StringBuilder()
            for (i in 0 until parts.length()) {
                val partObj = parts.getJSONObject(i)
                if (partObj.optBoolean("thought", false)) continue
                val partText = partObj.optString("text", "")
                if (partText.isNotBlank()) textBuilder.append(partText)
            }

            val jsonObject = extractJsonObject(textBuilder.toString())
                ?: return AiCraftResponse.ParseFailure("Could not parse JSON from AI response.")

            val name = jsonObject.optString("name", "").trim()
            val emoji = jsonObject.optString("emoji", "").trim()
            val category = jsonObject.optString("category", "misc").trim()

            if (name.isEmpty()) {
                AiCraftResponse.ParseFailure("AI returned an empty element name.")
            } else {
                AiCraftResponse.Success(name, emoji, category)
            }
        } catch (e: Exception) {
            AiCraftResponse.ParseFailure("Invalid AI payload: ${e.message ?: "parse error"}")
        }
    }

    private fun extractJsonObject(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            JSONObject(cleaned)
        } catch (_: Exception) {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                try {
                    JSONObject(cleaned.substring(start, end + 1))
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        }
    }

    private fun describeHttpError(code: Int, body: String): String {
        val apiMessage = try {
            JSONObject(body).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when (code) {
            400 -> "Invalid request (${apiMessage.ifEmpty { "HTTP 400" }})."
            401, 403 -> "API key rejected (HTTP $code). Check your key in Settings."
            404 -> "Model not found (HTTP 404). Update Model Name in Settings."
            429 -> "API quota or rate limit reached (HTTP 429). Switched to Offline mode."
            in 500..599 -> "Gemini server unavailable (HTTP $code). Switched to Offline mode."
            else -> apiMessage.ifEmpty { "Server rejected request (HTTP $code)." }
        }
    }

    private fun readStream(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
            reader.readText()
        }
    }

    companion object {
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 25_000
        private const val TEST_READ_TIMEOUT_MS = 15_000
        private const val MAX_OUTPUT_TOKENS = 512
        private const val MAX_TRANSIENT_RETRIES = 1
        private const val RETRY_DELAY_MS = 700L
    }
}
