package com.example.frauddetection.fraud.model

data class SignalToggles(
    val enableMoireFft: Boolean = true,
    val enableColorChannel: Boolean = true,
    val enableHalftone: Boolean = true,
    val enableJpegGhost: Boolean = false,
    val enableEdgeDensity: Boolean = true,
    val enableReflection: Boolean = true,
    val enableTexture: Boolean = false,
) {
    companion object {
        fun allEnabled(): SignalToggles = SignalToggles()

        fun allDisabled(): SignalToggles = SignalToggles(
            enableMoireFft = false,
            enableColorChannel = false,
            enableHalftone = false,
            enableJpegGhost = false,
            enableEdgeDensity = false,
            enableReflection = false,
            enableTexture = false,
        )

        fun screenDetectionOnly(): SignalToggles = SignalToggles(
            enableMoireFft = true,
            enableColorChannel = true,
            enableHalftone = false,
            enableJpegGhost = false,
            enableEdgeDensity = false,
            enableReflection = false,
            enableTexture = false,
        )

        fun printDetectionOnly(): SignalToggles = SignalToggles(
            enableMoireFft = false,
            enableColorChannel = false,
            enableHalftone = true,
            enableJpegGhost = true,
            enableEdgeDensity = true,
            enableReflection = false,
            enableTexture = false,
        )

        fun realSurfaceSignalsOnly(): SignalToggles = SignalToggles(
            enableMoireFft = false,
            enableColorChannel = false,
            enableHalftone = false,
            enableJpegGhost = false,
            enableEdgeDensity = false,
            enableReflection = true,
            enableTexture = true,
        )

        fun noRealSurfaceSignals(): SignalToggles = SignalToggles(
            enableMoireFft = true,
            enableColorChannel = true,
            enableHalftone = true,
            enableJpegGhost = true,
            enableEdgeDensity = true,
            enableReflection = false,
            enableTexture = false,
        )
    }
}
