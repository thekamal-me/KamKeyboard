package com.kam.keyboard.ext.sync

import android.content.Context
import com.kam.keyboard.ext.clipboard.KamClipboardPolicy
import com.kam.keyboard.ext.security.KamOpSecGuard
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Dispatches Clipboard items (text or WebP-compressed image) directly to
 * the user's configured Custom Webhook URL (empty by default).
 */
object WebhookDispatcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun sendEntry(context: Context, entry: ClipboardHistoryEntry) {
        val ctx = context.applicationContext
        val webhookUrl = KamSyncConfig.getWebhookUrl(ctx)
        if (webhookUrl.isBlank()) {
            showToast("Set a Custom Webhook URL in KamSync Settings first")
            return
        }

        val isImage = entry.filename != null
        val text = if (isImage) "" else entry.text.orEmpty()
        if (!isImage && KamOpSecGuard.shouldBlock(ctx, text)) {
            showToast(ctx.getString(R.string.kam_opsec_blocked))
            return
        }

        scope.launch {
            val bodyStr = buildPayload(webhookUrl, entry, isImage, text)
            if (bodyStr == null) {
                showToast("Could not prepare Webhook payload")
                return@launch
            }
            runCatching {
                val req = Request.Builder()
                    .url(webhookUrl)
                    .addHeader("Content-Type", "application/json")
                    .post(bodyStr.toRequestBody(JSON_MEDIA))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        showToast("Sent to Webhook ✓")
                    } else {
                        showToast("Webhook HTTP ${resp.code}")
                    }
                }
            }.onFailure { err ->
                showToast("Webhook error: ${err.message?.take(40) ?: "failed"}")
            }
        }
    }

    private fun buildPayload(
        url: String,
        entry: ClipboardHistoryEntry,
        isImage: Boolean,
        text: String
    ): String? {
        val lower = url.lowercase()
        if (lower.contains("discord.com/api/webhooks/") || lower.contains("discordapp.com/api/webhooks/")) {
            return buildJsonObject {
                put("username", JsonPrimitive("Kam Keyboard"))
                put("content", JsonPrimitive(if (isImage) "[Image from Kam Keyboard]" else text.take(2000)))
            }.toString()
        }
        if (lower.contains("hooks.slack.com/")) {
            return buildJsonObject {
                put("text", JsonPrimitive(if (isImage) "[Image from Kam Keyboard]" else text))
            }.toString()
        }

        val imgB64 = if (isImage) {
            val f = KamClipboardPolicy.resolveClipboardFile(entry) ?: return null
            KamSyncManager.encodeImageFileToWebpBase64(f) ?: return null
        } else ""

        return buildJsonObject {
            put("app", JsonPrimitive("KamKeyboard"))
            put("id", JsonPrimitive(UUID.randomUUID().toString()))
            put("contentType", JsonPrimitive(if (isImage) "image" else "text"))
            put("text", JsonPrimitive(text))
            put("content", JsonPrimitive(text))
            if (isImage) put("imageBase64", JsonPrimitive(imgB64))
            put("timestamp", JsonPrimitive(System.currentTimeMillis()))
        }.toString()
    }

    private fun showToast(msg: String) {
        scope.launch(Dispatchers.Main) {
            runCatching { KeyboardSwitcher.getInstance().showToast(msg, true) }
        }
    }
}
