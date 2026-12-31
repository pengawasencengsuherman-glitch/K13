package com.example.data.ai

import com.example.core.EngineSnapshot
import com.example.core.SignalRecapSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

const val GEMINI_PRIMARY_MODEL = "gemini-4-hydrogen"
const val GEMINI_FALLBACK_MODEL = "gemini-3.5-flash-lite"

sealed interface AiStreamState {
    data object Idle : AiStreamState
    data class Loading(val kind: String, val title: String, val modelUsed: String) : AiStreamState
    data class Streaming(
        val kind: String,
        val title: String,
        val partialText: String,
        val groundingStamp: String,
        val modelUsed: String
    ) : AiStreamState
    data class Success(
        val kind: String,
        val insight: AiInsightResult,
        val modelUsed: String
    ) : AiStreamState
    data class Error(
        val kind: String,
        val message: String,
        val causeTag: String = ""
    ) : AiStreamState
}

/**
 * Decides whether a failed AI call is transient and eligible for fallback model retry.
 * Never falls back on CancellationException, HTTP 400/401/403, or App Check errors.
 */
fun isTransientGeminiError(error: Throwable): Boolean {
    if (error is CancellationException && error !is TimeoutCancellationException) return false
    if (error is TimeoutCancellationException) return true
    val msg = error.message.orEmpty()
    return msg.contains("429") || msg.contains("503") || msg.contains("504") ||
        msg.contains("UNAVAILABLE", ignoreCase = true) ||
        msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
        msg.contains("DEADLINE_EXCEEDED", ignoreCase = true)
}

/**
 * Offline-first stub delegating to [OfflineDisciplineEvaluator] while Firebase AI SDK
 * dependencies remain disabled in app/build.gradle.kts.
 */
class GeminiAiCompanionRepository : AiCompanionRepository {
    private val delegate = OfflineDisciplineEvaluator()

    override val isConnected: Boolean = false

    override suspend fun reviewPerformance(recap: SignalRecapSummary): AiInsightResult =
        delegate.reviewPerformance(recap)

    override suspend fun summarizeMacroRisk(snapshot: EngineSnapshot): AiInsightResult =
        delegate.summarizeMacroRisk(snapshot)
}
