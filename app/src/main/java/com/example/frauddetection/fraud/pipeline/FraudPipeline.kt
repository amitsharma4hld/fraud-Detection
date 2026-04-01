package com.example.frauddetection.fraud.pipeline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.frauddetection.fraud.classifier.FraudClassifier
import com.example.frauddetection.fraud.model.FraudConfig
import com.example.frauddetection.fraud.model.FraudSource
import com.example.frauddetection.fraud.model.FraudVerdict
import com.example.frauddetection.fraud.model.RejectReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Core.sqrt
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class FraudPipeline(
    private var config: FraudConfig,
    private val classifier: FraudClassifier
) {
    companion object {
        private const val TAG = "VinFraud.FraudPipeline"
    }

    suspend fun execute(bitmap: Bitmap): FraudVerdict = withContext(Dispatchers.Default) {
        val startTime = System.currentTimeMillis()
        val elapsed = { System.currentTimeMillis() - startTime }
        val audit = mutableListOf<String>()

        if (config.enableQualityGate) {
            if (bitmap.width < config.minImageWidth || bitmap.height < config.minImageHeight) {
                return@withContext FraudVerdict.Unprocessable(
                    unprocessableReason = "Resolution too low: ${bitmap.width}x${bitmap.height}",
                    processingTimeMs = elapsed(),
                    auditLog = listOf("[Quality] FAILED: resolution too low")
                )
            }
        } else {
            audit += "[Quality] SKIPPED (disabled in config)"
        }
        // ── Convert bitmap to OpenCV Mats (done once, reused by all signals) ──
        val rgbaMat = Mat()
        Utils.bitmapToMat(bitmap, rgbaMat)

        val bgrMat = Mat()
        Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)
        rgbaMat.release()

        val grayMat = Mat()
        Imgproc.cvtColor(bgrMat, grayMat, Imgproc.COLOR_BGR2GRAY)

        // ── Layer 0a: Brightness quality check ───────────────────────
        if (config.enableQualityGate) {
            val meanBrightness = Core.mean(grayMat).`val`[0].toFloat()
            if (meanBrightness < config.minBrightness || meanBrightness > config.maxBrightness) {
                bgrMat.release()
                grayMat.release()
                return@withContext FraudVerdict.Unprocessable(
                    unprocessableReason = "Brightness out of range (mean=${"%.1f".format(meanBrightness)})",
                    processingTimeMs    = elapsed(),
                    auditLog            = listOf("[Quality] FAILED: brightness=$meanBrightness")
                )
            }
            audit += "[Quality] PASSED: brightness OK"
        }

        // ─────────────────────────────────────────────────────────────
        // Layer 1: Signal-by-Signal Heuristics (all using real OpenCV)
        //
        // SIGNAL CONVENTION:
        //   normalizedScore = 0.0 → strongly indicates REAL vehicle
        //   normalizedScore = 1.0 → strongly indicates FAKE (screen/print/copy)
        //
        // Signals that detect presence of "fake" characteristics:
        //   → moire_fft, color_channel_imbalance, halftone, jpeg_ghost,
        //      edge_density, luminance_uniformity
        //
        // Signals that detect ABSENCE of "real" surface characteristics
        //   (inverted — high score = real property is missing = fake):
        //   → surface_texture (inverted), specular_reflection (inverted)
        // ─────────────────────────────────────────────────────────────

        var layer1Score = 0f
        if (config.enableLayer1Heuristics) {

            // ── Signal 1: Screen Luminance Uniformity ─────────────────
            // Screens emit uniform backlight → brightness is very uniform
            // across all regions. Real metal/sticker has uneven lighting
            // from ambient light, shadows, and angle.
            // HIGH score = uniform = screen-like
            val luminanceUniformityScore: Float = if (config.signalToggles.enableMoireFft) {
                computeLuminanceUniformity(grayMat).also { score ->
                    audit += "[L1][luminance_uniformity] normalized=${"%.3f".format(score)} weight=0.22"
                    if (score >= config.moireHardRejectScore) {
                        bgrMat.release(); grayMat.release()
                        return@withContext FraudVerdict.Rejected(
                            rejectReason    = RejectReason.SCREEN_DETECTED,
                            detectedSource  = FraudSource.SCREEN,
                            fraudScore      = score,
                            confidence      = 0.92f,
                            processingTimeMs = elapsed(),
                            auditLog        = audit + "[L1][luminance_uniformity] HARD_REJECT: score=$score"
                        )
                    }
                }
            } else {
                audit += "[L1][luminance_uniformity] status=disabled contrib=0.000"
                0f
            }

            // ── Signal 2: Color Channel Imbalance ─────────────────────
            // LCD/OLED screens have a blue-green backlight bias.
            // Real VIN plates photographed in ambient light are near neutral gray.
            // HIGH score = blue/green dominant = screen backlight signature

            val colorChannelScore: Float = if (config.signalToggles.enableColorChannel) {
                computeColorChannelImbalance(bgrMat).also { score ->
                    audit += "[L1][color_channel_imbalance] normalized=${"%.3f".format(score)} weight=0.18"
                }
            } else {
                audit += "[L1][color_channel_imbalance] status=disabled contrib=0.000"
                0f
            }

            // ── Signal 3: Surface Texture (inverted) ──────────────────
            // Real VIN plates are on embossed metal or vinyl sticker —
            // both have micro-texture visible as local pixel variance.
            // Screens (glass) and paper are optically flat.
            //
            // LOW local variance → flat surface → HIGH fake score
            // HIGH local variance → textured surface → LOW fake score
            val textureScore: Float = if (config.signalToggles.enableTexture) {
                computeSurfaceTextureScore(grayMat).also { score ->
                    audit += "[L1][surface_texture] normalized=${"%.3f".format(score)} weight=0.18"
                }
            } else {
                audit += "[L1][surface_texture] status=disabled contrib=0.000"
                0f
            }

            // ── Signal 4: Edge Density (Canny) ────────────────────────
            // Screens with sharp text and photocopies have unnaturally
            // uniform, dense edges. Real metal VINs have fewer, spatially
            // varied edges from the embossed characters.
            // HIGH edge density in uniform pattern → HIGH fake score
            val edgeDensityScore: Float = if (config.signalToggles.enableEdgeDensity) {
                computeEdgeDensity(grayMat).also { score ->
                    audit += "[L1][edge_density] normalized=${"%.3f".format(score)} weight=0.12"
                }
            } else {
                audit += "[L1][edge_density] status=disabled contrib=0.000"
                0f
            }


            // ── Signal 5: Specular Reflection (inverted) ──────────────
            // Real metal VIN plates produce localized specular highlights —
            // small very bright spots mixed with darker areas (high local
            // contrast). Screens are uniformly bright (emitting light).
            // Paper is uniformly matte.
            //
            // Isolated localized bright spots → LOW fake score (real)
            // No localized specular → HIGH fake score (screen/paper)
            val specularScore: Float = if (config.signalToggles.enableReflection) {
                computeSpecularAbsenceScore(grayMat).also { score ->
                    audit += "[L1][specular_reflection] normalized=${"%.3f".format(score)} weight=0.10"
                }
            } else {
                audit += "[L1][specular_reflection] status=disabled contrib=0.000"
                0f
            }

            // ── Signal 6: FFT Moiré (screen pixel grid) ───────────────
            // Screens photographed even at slight angles produce interference
            // patterns (Moiré) visible as sharp peaks in the FFT magnitude
            // spectrum. Real surfaces show diffuse frequency content.
            // HIGH peak count → HIGH fake score
            val moireScore: Float = if (config.signalToggles.enableMoireFft) {
                computeMoireScore(grayMat).also { score ->
                    audit += "[L1][moire_fft] normalized=${"%.3f".format(score)} weight=0.10"
                }
            } else {
                audit += "[L1][moire_fft] status=disabled contrib=0.000"
                0f
            }

            // ── Signal 7: JPEG Ghost (double-compression) ─────────────
            // Images photographed from a screen or re-photographed from a
            // print have already been JPEG-compressed once. Re-encoding them
            // at medium quality produces very little additional change (low
            // diff). Fresh camera photos of real surfaces show higher diff.
            // LOW re-compression diff → HIGH fake score
            val jpegGhostScore: Float = if (config.signalToggles.enableJpegGhost && config.isLiveCameraCapture) {
                computeJpegGhostScore(bitmap, grayMat).also { score ->
                    audit += "[L1][jpeg_ghost] normalized=${"%.3f".format(score)} weight=0.20"
                }
            } else {
                audit += "[L1][jpeg_ghost] status=disabled (${if (!config.isLiveCameraCapture) "server image" else "toggle off"}) contrib=0.000"
                0f
            }

            // ── Weighted combination ───────────────────────────────────
            // Weights: luminanceUniformity=0.22, colorChannel=0.18,
            //          texture=0.18, edgeDensity=0.12, specular=0.10,
            //          moire=0.10, jpegGhost=0.10  → sum = 1.00
            val enabledSignals = listOf(
                Triple(luminanceUniformityScore, 0.22f, config.signalToggles.enableMoireFft),
                Triple(colorChannelScore,        0.25f, config.signalToggles.enableColorChannel),
                //Triple(textureScore,             0.18f, config.signalToggles.enableTexture),
                Triple(edgeDensityScore,         0.15f, config.signalToggles.enableEdgeDensity),
                Triple(specularScore,            0.10f, config.signalToggles.enableReflection),
                Triple(moireScore,               0.20f, config.signalToggles.enableMoireFft),
                //Triple(jpegGhostScore,           0.20f, config.signalToggles.enableJpegGhost),
            )

            val totalActiveWeight = enabledSignals
                .filter { it.third }
                .sumOf { it.second.toDouble() }
                .toFloat()

            layer1Score = if (totalActiveWeight > 0f) {
                enabledSignals
                    .filter { it.third }
                    .sumOf { (score, weight, _) -> (score * weight).toDouble() }
                    .toFloat()
                    .div(totalActiveWeight)
                    .coerceIn(0f, 1f)
            } else { 0f }

            audit += "[L1] combinedScore=${"%.4f".format(layer1Score)}"

            // ── Halftone hard-reject (print-specific) ─────────────────
            if (config.signalToggles.enableHalftone) {
                val halftoneScore = computeHalftoneScore(grayMat)
                audit += "[L1][halftone_frequency] normalized=${"%.3f".format(halftoneScore)} weight=hardRejectOnly"
                if (halftoneScore >= config.halftoneHardRejectScore) {
                    bgrMat.release(); grayMat.release()
                    return@withContext FraudVerdict.Rejected(
                        rejectReason    = RejectReason.PRINT_DETECTED,
                        detectedSource  = FraudSource.PRINTED_PAPER,
                        fraudScore      = halftoneScore,
                        confidence      = 0.90f,
                        processingTimeMs = elapsed(),
                        auditLog        = audit + "[L1][halftone_frequency] HARD_REJECT: score=$halftoneScore"
                    )
                }
            }

        } else {
            layer1Score = 0f
            audit += "[Layer1] SKIPPED (disabled in config)"
        }

        // ── Layer 2: Teachable Machine MobileNetV2 classifier ─────────────
        val layer2Score: Float = if (config.enableLayer2MlClassifier && classifier.isLoaded()) {

            val result = classifier.classify(bitmap)

            audit += "[L2][ML] real=${"%.4f".format(result.probabilityReal)} " +
                    "fake=${"%.4f".format(result.probabilityFake)} " +
                    "ms=${result.inferenceTimeMs}"

            // Hard-reject: if ML is extremely confident this is fake, exit immediately
            if (result.probabilityFake >= config.mlHardRejectProbability) {
                bgrMat.release()
                grayMat.release()
                return@withContext FraudVerdict.Rejected(
                    rejectReason     = RejectReason.ML_CLASSIFIER_REJECTION,
                    detectedSource   = FraudSource.UNKNOWN,
                    fraudScore       = result.probabilityFake,
                    confidence       = (result.probabilityFake * 0.95f).coerceIn(0f, 0.95f),
                    processingTimeMs = elapsed(),
                    auditLog         = audit + "[L2][ML] HARD_REJECT: fake=${result.probabilityFake}"
                )
            }

            result.probabilityFake  // contributes fake probability to combined score

        } else if (!config.enableLayer2MlClassifier) {
            audit += "[Layer2] SKIPPED (disabled in config)"
            0f
        } else {
            audit += "[Layer2] SKIPPED (model not loaded)"
            0f
        }

        // ── Score fusion with auto-normalized weights ─────────────────
        val effectiveL1 = if (config.enableLayer1Heuristics) config.layer1Weight else 0f
        val effectiveL2 = if (config.enableLayer2MlClassifier) config.layer2Weight else 0f
        val totalWeight = effectiveL1 + effectiveL2

        val combinedFraudScore: Float = when {
            totalWeight <= 0f -> 0f
            else -> ((layer1Score * effectiveL1 + layer2Score * effectiveL2) / totalWeight)
                .coerceIn(0f, 1f)
        }
        // ── Confidence: distance from nearest threshold ───────────────
        // Removed the artificial confidenceCap based on activeLayerCount.
        // Confidence now reflects how far the score is from the decision
        // boundary — the further from 0.38/0.58, the more certain we are.
        val distFromSuspicious = abs(combinedFraudScore - config.suspiciousThreshold)
        val distFromReject     = abs(combinedFraudScore - config.hardRejectThreshold)
        val minDist            = min(distFromSuspicious, distFromReject)
        val confidence         = (0.58f + minDist * 1.8f).coerceIn(0.58f, 0.93f)

        audit += "[FINAL] combined=${"%.4f".format(combinedFraudScore)} confidence=${"%.4f".format(confidence)}"
        audit += "[Config] qualityGate=${config.enableQualityGate} antiSpoof=${config.enableAntiSpoof} layer1=${config.enableLayer1Heuristics} layer2=${config.enableLayer2MlClassifier}"
        audit += "[Config.Signals] moireFft=${config.signalToggles.enableMoireFft} colorChannel=${config.signalToggles.enableColorChannel} halftone=${config.signalToggles.enableHalftone} jpegGhost=${config.signalToggles.enableJpegGhost} edgeDensity=${config.signalToggles.enableEdgeDensity} reflection=${config.signalToggles.enableReflection} texture=${config.signalToggles.enableTexture}"

        bgrMat.release()
        grayMat.release()

        when {
            combinedFraudScore >= config.hardRejectThreshold -> FraudVerdict.Rejected(
                rejectReason    = RejectReason.MULTIPLE_FRAUD_SIGNALS,
                detectedSource  = inferFraudSource(layer1Score),
                fraudScore      = combinedFraudScore,
                confidence      = confidence,
                processingTimeMs = elapsed(),
                auditLog        = audit
            )
            combinedFraudScore >= config.suspiciousThreshold -> FraudVerdict.Suspicious(
                recommendedAction = "Photograph the VIN directly on the vehicle in good lighting",
                fraudScore        = combinedFraudScore,
                confidence        = confidence,
                processingTimeMs  = elapsed(),
                auditLog          = audit
            )
            else -> FraudVerdict.Authentic(
                fraudScore       = combinedFraudScore,
                confidence       = confidence,
                processingTimeMs = elapsed(),
                auditLog         = audit
            )
        }
    }

    // ═════════════════════════════════════════════════════════════════
    // Signal Computation Functions
    // Each returns a Float in [0.0, 1.0]:
    //   0.0 = strong evidence of REAL vehicle
    //   1.0 = strong evidence of FAKE (screen / print / copy)
    // ═════════════════════════════════════════════════════════════════

    // ─────────────────────────────────────────────────────────────────
    // Signal 1: Luminance Uniformity
    // Screens emit uniform backlight. Divides image into 4×4 regions
    // and measures how uniform the mean brightness is across them.
    // Low variance across regions = screen-like = HIGH fake score.
    // ─────────────────────────────────────────────────────────────────
    private fun computeLuminanceUniformity(grayMat: Mat): Float {
        val rows = grayMat.rows()
        val cols = grayMat.cols()

        if (rows < 16 || cols < 16) return 0.5f

        val regionMeans = mutableListOf<Double>()
        val gridSize    = 4

        for (row in 0 until gridSize) {
            for (col in 0 until gridSize) {
                val y1     = row * rows / gridSize
                val y2     = (row + 1) * rows / gridSize
                val x1     = col * cols / gridSize
                val x2     = (col + 1) * cols / gridSize
                val region = grayMat.submat(y1, y2, x1, x2)
                regionMeans.add(Core.mean(region).`val`[0])
                region.release()
            }
        }

        val meanOfMeans = regionMeans.average()
        val variance    = regionMeans.map { (it - meanOfMeans) * (it - meanOfMeans) }.average()
        val stdDev      = sqrt(variance)

        // ── Signal A: Screen uniformity ────────────────────────────────
        // Low stdDev = backlight perfectly uniform = screen (no bezels in frame)
        // Real VIN surfaces have uneven ambient lighting → higher stdDev
        val uniformityScore = (1.0 - (stdDev / 40.0)).coerceIn(0.0, 1.0).toFloat()
        // ── Signal B: Bezel + bright content pattern ───────────────────
        // Photographing a laptop/phone screen includes dark bezels at edges
        // and very bright emitted content in the center.
        // Dark regions (bezels/chrome) < 50 brightness
        // Bright regions (screen content) > 170 brightness
        // This extreme split is rare in real VIN photography
        val darkRegions   = regionMeans.count { it < 50.0 }
        val brightRegions = regionMeans.count { it > 170.0 }
        val totalRegions  = gridSize * gridSize  // 16

        val bezelScore = when {
            darkRegions >= 4 && brightRegions >= 5 -> 0.90f  // strong bezel+screen pattern
            darkRegions >= 3 && brightRegions >= 4 -> 0.75f
            darkRegions >= 2 && brightRegions >= 4 -> 0.60f
            darkRegions >= 1 && brightRegions >= 6 -> 0.55f  // mostly bright with some dark
            else -> 0.0f
        }

        // Return the higher of the two signals
        // uniformityScore catches screens without bezels (phone screen close-up)
        // bezelScore catches screens with visible bezels/browser chrome
        return maxOf(uniformityScore, bezelScore)
    }

    // ─────────────────────────────────────────────────────────────────
    // Signal 2: Color Channel Imbalance
    // LCD/OLED screens have a characteristic blue-green color cast from
    // their backlight. Real VIN plates in ambient light are near-neutral.
    // ─────────────────────────────────────────────────────────────────
    private fun computeColorChannelImbalance(bgrMat: Mat): Float {
        val channels = ArrayList<Mat>()
        Core.split(bgrMat, channels)

        val meanB = Core.mean(channels[0]).`val`[0]
        val meanG = Core.mean(channels[1]).`val`[0]
        val meanR = Core.mean(channels[2]).`val`[0]
        channels.forEach { it.release() }

        val maxCh    = maxOf(meanB, meanG, meanR)
        val minCh    = minOf(meanB, meanG, meanR)
        val imbalance = (maxCh - minCh) / maxOf(maxCh, 1.0)

        // Screen: blue-green dominant
        val isScreenColor = imbalance > 0.12 && (meanB > meanR * 1.08 || meanG > meanR * 1.08)

        return when {
            isScreenColor -> (imbalance / 0.28).coerceIn(0.0, 1.0).toFloat()
            else          -> (imbalance * 0.25).coerceIn(0.0, 1.0).toFloat()
        }
    }

    // ─────────────────────────────────────────────────────────────────
    // Signal 3: Surface Texture (inverted signal)
    // Real metal VIN plates have micro-texture = high local pixel variance.
    // Screens (glass surface) and paper are optically flat = low variance.
    // Returns HIGH score when texture is ABSENT (= fake surface).
    // ─────────────────────────────────────────────────────────────────
    private fun computeSurfaceTextureScore(grayMat: Mat): Float {
        val grayF    = Mat()
        grayMat.convertTo(grayF, CvType.CV_32F)

        val localMean = Mat()
        Imgproc.blur(grayF, localMean, Size(7.0, 7.0))

        val deviation = Mat()
        Core.subtract(grayF, localMean, deviation)

        val squaredDev = Mat()
        Core.multiply(deviation, deviation, squaredDev)

        val localVar = Mat()
        Imgproc.blur(squaredDev, localVar, Size(7.0, 7.0))

        val textureScore = Core.mean(localVar).`val`[0]
        listOf(grayF, localMean, deviation, squaredDev, localVar).forEach { it.release() }

        // textureScore > 350 → rough surface → real metal/sticker → LOW fake score
        // textureScore < 80  → smooth surface → screen/paper → HIGH fake score
        return (1.0 - (textureScore / 350.0)).coerceIn(0.0, 1.0).toFloat()
    }

    // ─────────────────────────────────────────────────────────────────
    // Signal 4: Edge Density
    // Screens with sharp anti-aliased text and photocopies have very
    // uniform, dense edge patterns. Real metal VINs have fewer, spatially
    // varied edges from embossed characters + surface irregularities.
    // ─────────────────────────────────────────────────────────────────
    private fun computeEdgeDensity(grayMat: Mat): Float {
        val edges = Mat()
        Imgproc.Canny(grayMat, edges, 80.0, 160.0)

        val edgePixels  = Core.countNonZero(edges)
        val totalPixels = grayMat.rows() * grayMat.cols()
        edges.release()

        val edgeDensity = edgePixels.toFloat() / totalPixels.toFloat()

        // edgeDensity > 0.20 → unnaturally dense (screen text / copy)
        // edgeDensity < 0.08 → sparse edges (real VIN plate)
        return when {
            edgeDensity > 0.20f -> ((edgeDensity - 0.15f) / 0.20f).coerceIn(0f, 1f)
            else                 -> 0f
        }
    }

    // ─────────────────────────────────────────────────────────────────
    // Signal 5: Specular Reflection Absence (inverted signal)
    // Real metal VIN plates reflect ambient light as localized bright
    // spots (specular highlights). Screens glow uniformly. Paper is matte.
    //
    // Returns HIGH score when specular highlights are ABSENT (= fake).
    // Detection: looks for small isolated clusters of very-bright pixels
    // in an otherwise mid-toned image — the specular fingerprint.
    // ─────────────────────────────────────────────────────────────────
    private fun computeSpecularAbsenceScore(grayMat: Mat): Float {
        val totalPixels  = grayMat.rows() * grayMat.cols()

        // Bright pixel fraction (> 240)
        val brightMask   = Mat()
        Imgproc.threshold(grayMat, brightMask, 240.0, 1.0, Imgproc.THRESH_BINARY)
        val brightCount  = Core.countNonZero(brightMask)
        brightMask.release()
        val brightFrac   = brightCount.toFloat() / totalPixels.toFloat()

        // Very bright pixel fraction (> 250 — only true specular)
        val specularMask = Mat()
        Imgproc.threshold(grayMat, specularMask, 250.0, 1.0, Imgproc.THRESH_BINARY)
        val specularCount = Core.countNonZero(specularMask)
        specularMask.release()
        val specularFrac  = specularCount.toFloat() / totalPixels.toFloat()

        // Real metal specular: specularFrac in 0.002..0.08, brightFrac > specularFrac
        // Screen: brightFrac very high (> 0.30) = uniform glow (not localized)
        // Paper/copy: both very low = matte surface
        val hasLocalizedSpecular = specularFrac in 0.002f..0.10f && brightFrac < 0.35f

        return if (hasLocalizedSpecular) {
            // Specular IS present → likely real surface → LOW fake score
            (0.1f + (1f - specularFrac / 0.10f) * 0.1f).coerceIn(0f, 0.25f)
        } else {
            // Specular absent → fake surface → HIGH fake score
            when {
                brightFrac > 0.40f -> 0.85f  // uniformly bright = screen
                brightFrac < 0.002f -> 0.30f // completely matte = photocopy/print
                else -> 0.55f
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────
    // Signal 6: FFT Moiré (screen pixel grid)
    // Screens have a regular pixel grid that creates periodic patterns
    // detectable as sharp peaks in the 2D frequency domain. Real
    // surfaces produce diffuse, aperiodic frequency content.
    // ─────────────────────────────────────────────────────────────────
    private fun computeMoireScore(grayMat: Mat): Float {
        return try {
            val floatMat = Mat()
            grayMat.convertTo(floatMat, CvType.CV_32F)

            val complex = Mat()
            Core.dft(floatMat, complex, Core.DFT_COMPLEX_OUTPUT)
            floatMat.release()

            val planes = ArrayList<Mat>()
            Core.split(complex, planes)
            complex.release()

            val magnitude = Mat()
            Core.magnitude(planes[0], planes[1], magnitude)
            planes.forEach { it.release() }

            // Log scale for visibility
            Core.add(magnitude, Scalar(1.0), magnitude)
            Core.log(magnitude, magnitude)

            // Shift quadrants so DC is at center
            shiftDftQuadrants(magnitude)

            // Normalize to [0, 1]
            Core.normalize(magnitude, magnitude, 0.0, 1.0, Core.NORM_MINMAX)

            // Zero out center circle (DC component — not periodic)
            val cx = magnitude.cols() / 2
            val cy = magnitude.rows() / 2
            val dcRoi = magnitude.submat(
                maxOf(0, cy - 20), minOf(magnitude.rows(), cy + 20),
                maxOf(0, cx - 20), minOf(magnitude.cols(), cx + 20)
            )
            dcRoi.setTo(Scalar(0.0))
            dcRoi.release()

            // Count sharp spectral peaks above threshold
            val peakMask = Mat()
            Imgproc.threshold(magnitude, peakMask, 0.60, 1.0, Imgproc.THRESH_BINARY)
            val peakCount = Core.countNonZero(peakMask)
            listOf(magnitude, peakMask).forEach { it.release() }
            // > 15 isolated peaks → clear screen pixel-grid → HIGH fake score
            (peakCount.toFloat() / 25f).coerceIn(0f, 1f)

        } catch (e: Exception) {
            Log.w(TAG, "FFT Moiré computation failed: ${e.message}")
            0f  // neutral — don't penalize on failure
        }
    }

    // ─────────────────────────────────────────────────────────────────
    // Signal 7: JPEG Ghost (double compression detection)
    // Images photographed from a screen or re-photo'd from a print have
    // been JPEG-compressed at least once before. Re-encoding them at a
    // lower quality produces very little additional change (small diff).
    // Fresh camera shots of real surfaces show higher re-compression diff.
    // LOW diff → already compressed → HIGH fake score.
    // ─────────────────────────────────────────────────────────────────
    private fun computeJpegGhostScore(originalBitmap: Bitmap, grayMat: Mat): Float {
        return try {
            // Re-encode at medium quality
            val baos = ByteArrayOutputStream()
            originalBitmap.compress(Bitmap.CompressFormat.JPEG, 60, baos)
            val recompressed = BitmapFactory.decodeByteArray(baos.toByteArray(), 0, baos.size())
                ?: return 0.5f

            val recompressedRgba = Mat()
            Utils.bitmapToMat(recompressed, recompressedRgba)
            val recompressedGray = Mat()
            Imgproc.cvtColor(recompressedRgba, recompressedGray, Imgproc.COLOR_RGBA2GRAY)
            recompressedRgba.release()

            val diff = Mat()
            Core.absdiff(grayMat, recompressedGray, diff)
            val meanDiff = Core.mean(diff).`val`[0]
            listOf(recompressedGray, diff).forEach { it.release() }

            // meanDiff < 4  → almost no change from re-compression → already compressed → fake
            // meanDiff > 18 → significant change → fresh original shot → likely real
            (1.0 - (meanDiff / 18.0)).coerceIn(0.0, 1.0).toFloat()

        } catch (e: Exception) {
            Log.w(TAG, "JPEG ghost computation failed: ${e.message}")
            0f
        }
    }

    // ─────────────────────────────────────────────────────────────────
    // Signal: Halftone Frequency (print-specific, hard-reject only)
    // Printed paper uses halftone dot patterns at specific spatial
    // frequencies. Detected via annular bandpass filter in FFT domain.
    // Used only for hard-reject — not included in weighted sum.
    // ─────────────────────────────────────────────────────────────────
    private fun computeHalftoneScore(grayMat: Mat): Float {
        return try {
            val floatMat = Mat()
            grayMat.convertTo(floatMat, CvType.CV_32F)

            val complex = Mat()
            Core.dft(floatMat, complex, Core.DFT_COMPLEX_OUTPUT)
            floatMat.release()

            val planes = ArrayList<Mat>()
            Core.split(complex, planes)
            complex.release()

            val magnitude = Mat()
            Core.magnitude(planes[0], planes[1], magnitude)
            planes.forEach { it.release() }

            val rows = magnitude.rows()
            val cols = magnitude.cols()
            val cx   = cols / 2
            val cy   = rows / 2

            shiftDftQuadrants(magnitude)

            // Build annular mask targeting halftone dot frequency band
            val innerRadius = minOf(rows, cols) * 0.16
            val outerRadius = minOf(rows, cols) * 0.32
            val mask        = Mat.zeros(rows, cols, CvType.CV_32F)

            // Draw outer filled circle (white), then inner filled circle (black)
            org.opencv.core.Point(cx.toDouble(), cy.toDouble()).let { center ->
                Imgproc.circle(mask, center, outerRadius.toInt(), Scalar(1.0), -1)
                Imgproc.circle(mask, center, innerRadius.toInt(), Scalar(0.0), -1)
            }

            val maskedMag = Mat()
            Core.multiply(magnitude, mask, maskedMag)

            val bandEnergy  = Core.mean(maskedMag).`val`[0]
            val totalEnergy = Core.mean(magnitude).`val`[0]
            listOf(magnitude, mask, maskedMag).forEach { it.release() }

            val bandRatio = bandEnergy / maxOf(totalEnergy, 0.001)

            // bandRatio > 0.45 → strong halftone energy band → print
            ((bandRatio - 0.30) / 0.25).coerceIn(0.0, 1.0).toFloat()

        } catch (e: Exception) {
            Log.w(TAG, "Halftone computation failed: ${e.message}")
            0f
        }
    }

    // ─────────────────────────────────────────────────────────────────
    // Helper: Shift DFT quadrants so DC component is at center
    // ─────────────────────────────────────────────────────────────────
    private fun shiftDftQuadrants(mat: Mat) {
        val cx = mat.cols() / 2
        val cy = mat.rows() / 2

        val q0 = mat.submat(0, cy, 0, cx)
        val q1 = mat.submat(0, cy, cx, mat.cols())
        val q2 = mat.submat(cy, mat.rows(), 0, cx)
        val q3 = mat.submat(cy, mat.rows(), cx, mat.cols())
        val tmp = Mat()

        q0.copyTo(tmp); q3.copyTo(q0); tmp.copyTo(q3)
        q1.copyTo(tmp); q2.copyTo(q1); tmp.copyTo(q2)

        listOf(q0, q1, q2, q3, tmp).forEach { it.release() }
    }

    // ─────────────────────────────────────────────────────────────────
    // Helper: Infer the most likely fraud source from signal patterns
    // ─────────────────────────────────────────────────────────────────
    private fun inferFraudSource(layer1Score: Float): FraudSource = when {
        layer1Score >= 0.65f -> FraudSource.SCREEN
        layer1Score >= 0.50f -> FraudSource.PRINTED_PAPER
        layer1Score >= 0.40f -> FraudSource.PHOTOCOPY
        else                  -> FraudSource.UNKNOWN
    }
    fun updateConfig(newConfig: FraudConfig) {
        config = newConfig
    }
}
