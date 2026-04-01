package com.example.frauddetection.fraud.model

sealed class FraudVerdict(
    open val fraudScore: Float,
    open val confidence: Float,
    open val processingTimeMs: Long,
    open val auditLog: List<String>,
    open val timestamp: Long = System.currentTimeMillis()
) {
    data class Authentic(
        override val fraudScore: Float,
        override val confidence: Float,
        override val processingTimeMs: Long,
        override val auditLog: List<String>
    ) : FraudVerdict(fraudScore, confidence, processingTimeMs, auditLog)

    data class Rejected(
        val rejectReason: RejectReason,
        val detectedSource: FraudSource,
        override val fraudScore: Float,
        override val confidence: Float,
        override val processingTimeMs: Long,
        override val auditLog: List<String>
    ) : FraudVerdict(fraudScore, confidence, processingTimeMs, auditLog)

    data class Suspicious(
        val recommendedAction: String,
        override val fraudScore: Float,
        override val confidence: Float,
        override val processingTimeMs: Long,
        override val auditLog: List<String>
    ) : FraudVerdict(fraudScore, confidence, processingTimeMs, auditLog)

    data class Unprocessable(
        val unprocessableReason: String,
        override val fraudScore: Float = 0f,
        override val confidence: Float = 0f,
        override val processingTimeMs: Long,
        override val auditLog: List<String>
    ) : FraudVerdict(fraudScore, confidence, processingTimeMs, auditLog)
}
