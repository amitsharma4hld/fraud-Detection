package com.example.frauddetection.fraud.model

data class FraudConfig(
    // Block 1 — Layer ON/OFF Switches
    val enableQualityGate: Boolean = true,
    val enableAntiSpoof: Boolean = true,
    val enableLayer1Heuristics: Boolean = true,
    val enableLayer2MlClassifier: Boolean = true,

    // Block 2 — Signal-Level ON/OFF Switches
    val signalToggles: SignalToggles = SignalToggles.allEnabled(),

    // Block 3 — Score Weights
    val layer1Weight: Float = 0.40f,
    val layer2Weight: Float = 0.60f,

    // Block 4 — Decision Thresholds
    val hardRejectThreshold: Float = 0.55f,   // was 0.75,0.58 — unreachable with real signals
    val suspiciousThreshold: Float = 0.40f,   // was 0.48,0.38
    val moireHardRejectScore: Float = 0.70f,  // was 0.82,0.68
    val halftoneHardRejectScore: Float = 0.70f, // was 0.78,.0.68
    val mlHardRejectProbability: Float = 0.88f, // unchanged

    // Block 5 — Quality Gate Thresholds
    val minImageWidth: Int = 200,
    val minImageHeight: Int = 80,
    val minBlurVariance: Double = 90.0,
    val minBrightness: Float = 25f,
    val maxBrightness: Float = 245f,

    // Block 6 — Anti-Spoof Thresholds
    val frameSkipRate: Int = 3,
    val antiSpoofFrameBufferSize: Int = 5,
    val minMotionScore: Float = 0.018f,

    val isLiveCameraCapture: Boolean = true,

    // Block 7 — TFLite Runtime Options
    val numTfliteThreads: Int = 4,
    val enableGpuDelegate: Boolean = false,
) {
    companion object {
        fun default(): FraudConfig = FraudConfig()

        fun heuristicsOnly(): FraudConfig = FraudConfig(
            enableLayer2MlClassifier = false,
            layer1Weight = 1.00f,
            layer2Weight = 0.00f,
        )

        fun mlClassifierOnly(): FraudConfig = FraudConfig(
            enableLayer1Heuristics = false,
            layer1Weight = 0.00f,
            layer2Weight = 1.00f,
        )

        fun singleImageMode(): FraudConfig = FraudConfig(
            enableAntiSpoof = false,
        )

        fun qualityGateOnly(): FraudConfig = FraudConfig(
            enableAntiSpoof = false,
            enableLayer1Heuristics = false,
            enableLayer2MlClassifier = false,
        )

        fun debugBypassAll(): FraudConfig = FraudConfig(
            enableQualityGate = false,
            enableAntiSpoof = false,
            enableLayer1Heuristics = false,
            enableLayer2MlClassifier = false,
        )
    }
}
