package com.muzrc.alkimiamy.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

sealed class AiCraftResponse {
    data class Success(
        val rawName: String,
        val rawEmoji: String,
        val rawCategory: String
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
 * Sends API key via x-goog-api-key header rather than query parameters.
 */
class GeminiCraftClient {

    suspend fun craft(
        elementA: String,
        elementB: String,
        existingHints: List<String>,
        apiKey: String,
        modelName: String
    ): AiCraftResponse = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val encodedModel = URLEncoder.encode(modelName.trim(), "UTF-8")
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

            val requestBody = buildCraftPayload(elementA, elementB, existingHints)
            OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(requestBody.toString())
                writer.flush()
            }

            val code = connection.responseCode
            val bodyText = readStream(if (code in 200..299) connection.inputStream else connection.errorStream)

            if (code !in 200..299) {
                return@withContext AiCraftResponse.ServerRejected(
                    httpCode = code,
                    reason = describeHttpError(code, bodyText)
                )
            }

            parseCraftResponse(bodyText)
        } catch (_: SocketTimeoutException) {
            AiCraftResponse.ServerRejected(0, "AI request timed out. Switched to Offline mode.")
        } catch (e: Exception) {
            AiCraftResponse.ServerRejected(
                0,
                "Network error (${e.javaClass.simpleName}). Switched to Offline mode."
            )
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Verifies both the user's BYOK key and chosen model via a zero-token metadata GET request.
     */
    suspend fun testApiKey(apiKey: String, modelName: String): TestKeyResult = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext TestKeyResult(false, 0, "Please enter your Gemini API key first.")
        }
        var connection: HttpURLConnection? = null
        try {
            val encodedModel = URLEncoder.encode(modelName.trim(), "UTF-8")
            val url = URL("$BASE_URL/$encodedModel")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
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

    private fun buildCraftPayload(
        elementA: String,
        elementB: String,
        existingHints: List<String>
    ): JSONObject {
        val systemText = buildString {
            append("You are the crafting alchemy engine for ALKimiaMY. ")
            append("Given two elements, invent one logical, creative, family-friendly resulting concept. ")
            append("Rules: ")
            append("1) Respond strictly in US English. ")
            append("2) 'name' must be 1 to 3 concise words (never a sentence, never lazy concatenation). ")
            append("3) 'emoji' must be exactly ONE classic pre-2017 Unicode emoji (no skin tones, no ZWJ combos). ")
            append("4) 'category' must be strictly one of: water, fire, earth, wind, life, human, tech, cosmic, misc. ")
            append("5) If the ideal result matches a concept in the Existing list, reuse that exact name. ")
            append("6) Output ONLY a JSON object: {\"name\":\"...\",\"emoji\":\"...\",\"category\":\"...\"}.")
        }

        val userText = buildString {
            append("Combine: \"$elementA\" + \"$elementB\"")
            if (existingHints.isNotEmpty()) {
                append("\nExisting nearby concepts: ")
                append(existingHints.take(24).joinToString(", "))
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
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.45)
                    put("maxOutputTokens", 120)
                    put("responseMimeType", "application/json")
                }
            )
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
                val partText = parts.getJSONObject(i).optString("text", "")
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
        private const val READ_TIMEOUT_MS = 18_000
    }
}
