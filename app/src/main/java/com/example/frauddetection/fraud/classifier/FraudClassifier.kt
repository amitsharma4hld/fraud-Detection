package com.example.frauddetection.fraud.classifier

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.frauddetection.fraud.model.FraudConfig
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Teachable Machine MobileNetV2 fraud classifier.
 *
 * Input : [1, 224, 224, 3] float32  — RGB, normalized to [0, 1] (pixel / 255f)
 * Output: [1, 2]           float32  — softmax [not_vin_prob, vin_prob]
 *
 * Label 0 = not_vin  (fake — screen, print, photocopy)
 * Label 1 = vin      (real — genuine vehicle VIN)
 *
 * probabilityReal = output[0][1]   (index 1 = vin class)
 * probabilityFake = output[0][0]   (index 0 = not_vin class)
 */
internal class FraudClassifier(
    private val context: Context,
    private val config: FraudConfig
) {

    companion object {
        private const val TAG          = "VinFraud.FraudClassifier"
        private const val MODEL_FILE   = "model_unquant.tflite"
        private const val INPUT_SIZE   = 224
        private const val PIXEL_COUNT  = INPUT_SIZE * INPUT_SIZE * 3  // 150,528 floats
        private const val BUFFER_BYTES = PIXEL_COUNT * 4              // 4 bytes per float
    }

    private var interpreter: Interpreter? = null

    // Pre-allocated buffers — reused across calls to avoid GC pressure
    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(BUFFER_BYTES)
        .apply { order(ByteOrder.nativeOrder()) }

    // Output: [1][2] — two class probabilities
    private val outputBuffer: Array<FloatArray> = Array(1) { FloatArray(2) }

    // ── Model lifecycle ────────────────────────────────────────────

    fun loadModel() {
        try {
            val modelBuffer = FileUtil.loadMappedFile(context, MODEL_FILE)
            val options = Interpreter.Options().apply {
                numThreads = config.numTfliteThreads
                // GPU delegate intentionally skipped for stability on mid-range devices
            }
            interpreter = Interpreter(modelBuffer, options)
            Log.d(
                TAG,
                "Model loaded: $MODEL_FILE (${"%.2f".format(modelBuffer.capacity() / 1e6f)} MB)"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load model: $MODEL_FILE", e)
            throw e
        }
    }

    fun releaseModel() {
        interpreter?.close()
        interpreter = null
        Log.d(TAG, "Model released")
    }

    fun isLoaded(): Boolean = interpreter != null

    // ── Inference ──────────────────────────────────────────────────

    /**
     * Classifies a bitmap. Returns ClassifierOutput with real/fake probabilities.
     * Bitmap can be any size — it will be scaled to 224x224 internally.
     * Thread-safe: ByteBuffer is rewound before each use.
     */
    fun classify(bitmap: Bitmap): ClassifierOutput {
        val interp = interpreter
            ?: return ClassifierOutput.unavailable()

        val startMs = System.currentTimeMillis()

        // ── Step 1: Scale to 224×224 ──
        val scaled = if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        }

        // ── Step 2: Pixels → ByteBuffer ──
        // Teachable Machine normalization: pixel / 255f  (NOT ImageNet mean/std)
        // Channel order: RGB (Android getPixel returns ARGB — extract R,G,B in that order)
        inputBuffer.rewind()
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)

        for (pixel in pixels) {
            inputBuffer.putFloat(((pixel shr 16) and 0xFF) / 255f)  // R
            inputBuffer.putFloat(((pixel shr 8)  and 0xFF) / 255f)  // G
            inputBuffer.putFloat((pixel           and 0xFF) / 255f)  // B
        }

        // Clean up scaled bitmap if we created a new one
        if (scaled !== bitmap) scaled.recycle()

        // ── Step 3: Inference ──
        inputBuffer.rewind()
        interp.run(inputBuffer, outputBuffer)

        val inferenceMs = System.currentTimeMillis() - startMs

        // ── Step 4: Extract probabilities ──
        // outputBuffer[0][0] = not_vin probability (FAKE)
        // outputBuffer[0][1] = vin probability     (REAL)
        val probabilityFake = outputBuffer[0][0]
        val probabilityReal = outputBuffer[0][1]

        Log.d(TAG, "Inference: real=${"%.4f".format(probabilityReal)} " +
                "fake=${"%.4f".format(probabilityFake)} ms=$inferenceMs")

        return ClassifierOutput(
            probabilityReal  = probabilityReal,
            probabilityFake  = probabilityFake,
            inferenceTimeMs  = inferenceMs
        )
    }
}

/**
 * Result from the Teachable Machine classifier.
 * probabilityReal + probabilityFake always sum to ~1.0 (softmax output).
 */
data class ClassifierOutput(
    val probabilityReal : Float,   // 0.0–1.0, higher = more likely real VIN
    val probabilityFake : Float,   // 0.0–1.0, higher = more likely fake
    val inferenceTimeMs : Long,
) {
    companion object {
        /** Returned when interpreter is not loaded — neutral 50/50 */
        fun unavailable() = ClassifierOutput(0.5f, 0.5f, 0L)
    }
}