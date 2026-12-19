package com.example.ai

import android.util.Log
import com.example.data.AppLanguage
import com.example.data.AssistantMode
import com.example.data.UiMessage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.HarmBlockThreshold
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.HarmCategory
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.SafetySetting
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "SaraAiRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiStreamResult(
    val text: String,
    val sources: List<String>
)

class SaraAiRepository {

    private fun buildSafetySettings(mode: AssistantMode): List<SafetySetting> {
        val threshold = if (mode == AssistantMode.KIDS) {
            HarmBlockThreshold.LOW_AND_ABOVE
        } else {
            HarmBlockThreshold.MEDIUM_AND_ABOVE
        }
        return listOf(
            SafetySetting(HarmCategory.HARASSMENT, threshold),
            SafetySetting(HarmCategory.HATE_SPEECH, threshold),
            SafetySetting(HarmCategory.SEXUALLY_EXPLICIT, threshold),
            SafetySetting(HarmCategory.DANGEROUS_CONTENT, threshold),
        )
    }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        mode: AssistantMode,
        language: AppLanguage,
        deepReasoning: Boolean,
        enableGoogleSearch: Boolean
    ): GenerativeModel {
        val tools = if (enableGoogleSearch && mode != AssistantMode.KIDS) {
            listOf(Tool.googleSearch())
        } else {
            null
        }
        return Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
                temperature = if (mode == AssistantMode.KIDS) 0.75f else if (deepReasoning) 0.4f else 0.7f
            },
            safetySettings = buildSafetySettings(mode),
            systemInstruction = content("system") {
                text(SaraPrompts.chatSystemPrompt(mode, language, deepReasoning, enableGoogleSearch))
            },
            tools = tools
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back to flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun buildHistoryContents(history: List<UiMessage>): List<Content> {
        // Keep last 14 turns for strong context with snappy latency
        return history
            .filter { it.text.isNotBlank() && !it.isStreaming }
            .takeLast(14)
            .map { msg ->
                val role = if (msg.role == "model") "model" else "user"
                content(role) { text(msg.text) }
            }
    }

    suspend fun sendMessageStreaming(
        userText: String,
        history: List<UiMessage>,
        mode: AssistantMode,
        language: AppLanguage,
        deepReasoning: Boolean,
        enableGoogleSearch: Boolean,
        attachment: MediaAttachment?,
        onChunk: (partialText: String) -> Unit
    ): AiStreamResult {
        val primaryLevel = if (deepReasoning && mode != AssistantMode.KIDS) {
            ThinkingLevel.MEDIUM
        } else {
            ThinkingLevel.LOW
        }
        val primaryModel = createModel(
            modelName = "gemini-4-hydrogen",
            level = primaryLevel,
            mode = mode,
            language = language,
            deepReasoning = deepReasoning,
            enableGoogleSearch = enableGoogleSearch
        )
        val fallbackModel = createModel(
            modelName = "gemini-3.5-flash-lite",
            level = ThinkingLevel.MINIMAL,
            mode = mode,
            language = language,
            deepReasoning = deepReasoning,
            enableGoogleSearch = enableGoogleSearch
        )

        val historyContents = buildHistoryContents(history)
        val userContent = content("user") {
            if (attachment != null) {
                if (attachment.isImage && attachment.bitmap != null) {
                    image(attachment.bitmap)
                } else if (!attachment.isImage && attachment.bytes != null) {
                    inlineData(attachment.bytes, attachment.mimeType)
                }
            }
            val promptText = userText.ifBlank {
                if (attachment?.isImage == true) {
                    "इस फ़ोटो को ध्यान से देखिए और सरल भाषा में समझाइए।"
                } else {
                    "इस दस्तावेज़ को पढ़कर मुख्य बातें सरल भाषा में समझाइए।"
                }
            }
            text(promptText)
        }

        return runWithFallback(primaryModel, fallbackModel) { model ->
            val chat = model.startChat(history = historyContents)
            val accumulated = StringBuilder()
            val sources = linkedSetOf<String>()

            chat.sendMessageStream(userContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
                chunk.candidates.forEach { candidate ->
                    candidate.groundingMetadata?.groundingChunks?.forEach { gChunk ->
                        val web = gChunk.web
                        if (web != null) {
                            val title = web.title?.takeIf { it.isNotBlank() }
                            val uri = web.uri?.takeIf { it.isNotBlank() }
                            when {
                                title != null && uri != null -> sources.add("$title|$uri")
                                uri != null -> sources.add(uri)
                                title != null -> sources.add(title)
                            }
                        }
                    }
                }
            }
            AiStreamResult(
                text = accumulated.toString().trim(),
                sources = sources.toList().take(10)
            )
        }
    }
}
