package com.kam.keyboard.ext.ai

import android.content.Context
import com.kam.keyboard.ext.security.SecureKeyStorePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * BYOK AI Configuration & Multi-Provider HTTPS Client:
 * Supports Google Gemini API and OpenAI-Compatible APIs (OpenRouter, Groq, OpenAI).
 * Zero hardcoded keys; completely inactive when no key is configured or in Incognito mode.
 */
object AiConfig {
    private const val KEY_PROVIDER = "kam_ai_provider"        // "gemini" | "openai"
    private const val KEY_API_KEY = "kam_ai_api_key_secret"
    private const val KEY_BASE_URL = "kam_ai_openai_base_url"
    private const val KEY_MODEL = "kam_ai_model_name"

    const val PROVIDER_GEMINI = "gemini"
    const val PROVIDER_OPENAI = "openai"

    fun getProvider(context: Context): String =
        SecureKeyStorePrefs.getPlainString(context, KEY_PROVIDER, PROVIDER_GEMINI)

    fun setProvider(context: Context, provider: String) {
        val p = if (provider == PROVIDER_OPENAI) PROVIDER_OPENAI else PROVIDER_GEMINI
        SecureKeyStorePrefs.putPlainString(context, KEY_PROVIDER, p)
    }

    fun getApiKey(context: Context): String =
        SecureKeyStorePrefs.getSecretString(context, KEY_API_KEY, "").trim()

    fun setApiKey(context: Context, apiKey: String) {
        SecureKeyStorePrefs.putSecretString(context, KEY_API_KEY, apiKey.trim())
    }

    fun getOpenAiBaseUrl(context: Context): String =
        SecureKeyStorePrefs.getPlainString(context, KEY_BASE_URL, "https://api.openai.com/v1").trim()

    fun setOpenAiBaseUrl(context: Context, url: String) {
        SecureKeyStorePrefs.putPlainString(context, KEY_BASE_URL, url.trim().trimEnd('/'))
    }

    fun getModel(context: Context): String {
        val saved = SecureKeyStorePrefs.getPlainString(context, KEY_MODEL, "").trim()
        if (saved.isNotEmpty()) return saved
        return if (getProvider(context) == PROVIDER_OPENAI) "gpt-4o-mini" else "gemini-2.5-flash"
    }

    fun setModel(context: Context, model: String) {
        SecureKeyStorePrefs.putPlainString(context, KEY_MODEL, model.trim())
    }

    fun isConfigured(context: Context): Boolean = getApiKey(context).isNotBlank()
}

object AiProviderClient {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun runPrompt(
        context: Context,
        systemInstruction: String,
        userText: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = AiConfig.getApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("API key is not configured"))
        }
        val provider = AiConfig.getProvider(context)
        val model = AiConfig.getModel(context)

        runCatching {
            if (provider == AiConfig.PROVIDER_OPENAI) {
                callOpenAiCompatible(
                    baseUrl = AiConfig.getOpenAiBaseUrl(context),
                    apiKey = apiKey,
                    model = model,
                    systemInstruction = systemInstruction,
                    userText = userText
                )
            } else {
                callGemini(
                    apiKey = apiKey,
                    model = model,
                    systemInstruction = systemInstruction,
                    userText = userText
                )
            }
        }
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemInstruction: String,
        userText: String
    ): String {
        val cleanModel = model.ifBlank { "gemini-2.5-flash" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent"

        val payload = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", JsonPrimitive(systemInstruction)) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", JsonPrimitive(userText)) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", JsonPrimitive(0.3))
            })
        }

        val req = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini HTTP ${resp.code}")
            }
            val root = json.parseToJsonElement(raw).jsonObject
            val text = root["candidates"]
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")
                ?.jsonObject?.get("parts")
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")
                ?.jsonPrimitive?.contentOrNull
                ?.trim()
            if (text.isNullOrEmpty()) throw IllegalStateException("Empty AI response")
            return text
        }
    }

    private fun callOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemInstruction: String,
        userText: String
    ): String {
        val cleanBase = baseUrl.ifBlank { "https://api.openai.com/v1" }.trimEnd('/')
        if (!cleanBase.startsWith("https://")) {
            throw IllegalStateException("OpenAI-compatible endpoint must use HTTPS")
        }
        val url = "$cleanBase/chat/completions"

        val payload: JsonObject = buildJsonObject {
            put("model", JsonPrimitive(model.ifBlank { "gpt-4o-mini" }))
            put("temperature", JsonPrimitive(0.3))
            put("messages", JsonArray(listOf(
                buildJsonObject {
                    put("role", JsonPrimitive("system"))
                    put("content", JsonPrimitive(systemInstruction))
                },
                buildJsonObject {
                    put("role", JsonPrimitive("user"))
                    put("content", JsonPrimitive(userText))
                }
            )))
        }

        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("AI HTTP ${resp.code}")
            }
            val root = json.parseToJsonElement(raw).jsonObject
            val text = root["choices"]
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")
                ?.jsonObject?.get("content")
                ?.jsonPrimitive?.contentOrNull
                ?.trim()
            if (text.isNullOrEmpty()) throw IllegalStateException("Empty AI response")
            return text
        }
    }
}
