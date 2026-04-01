# 🚗 VIN Fraud Detection — Android Implementation Plan v2.0
**Agent:** `firebender` | **Language:** Kotlin | **Mode:** Fully Offline | **Min SDK:** 24

---

## 📋 Table of Contents

1. [Plan Comparison & Decision Matrix](#1-plan-comparison--decision-matrix)
2. [Executive Summary](#2-executive-summary)
3. [Final Architecture](#3-final-architecture)
4. [Project Package Structure](#4-project-package-structure)
5. [Gradle Dependencies — libs.versions.toml](#5-gradle-dependencies--libsversiontoml)
6. [Assets Folder Requirements](#6-assets-folder-requirements)
7. [Layer 0 — Image Quality Gate](#7-layer-0--image-quality-gate)
8. [Layer 0 — Anti-Spoof Guard (Multi-Frame)](#8-layer-0--anti-spoof-guard-multi-frame)
9. [OOP Contracts — All Interfaces](#9-oop-contracts--all-interfaces)
10. [Data Models — All Classes & Sealed Classes](#10-data-models--all-classes--sealed-classes)
11. [Layer 1 — OpenCV Heuristics Engine](#11-layer-1--opencv-heuristics-engine)
12. [Layer 2 — TFLite ML Classifier](#12-layer-2--tflite-ml-classifier)
13. [Layer 3 — CRNN VIN Confidence Bridge](#13-layer-3--crnn-vin-confidence-bridge)
14. [Score Fusion Engine](#14-score-fusion-engine)
15. [Fraud Detection Pipeline Orchestrator](#15-fraud-detection-pipeline-orchestrator)
16. [CameraX Frame Analyzer](#16-camerax-frame-analyzer)
17. [Public Facade — FraudDetectionModule](#17-public-facade--frauddetectionmodule)
18. [Threading & Coroutines Contract](#18-threading--coroutines-contract)
19. [Memory Management Rules](#19-memory-management-rules)
20. [Error Handling Strategy](#20-error-handling-strategy)
21. [Configuration Reference](#21-configuration-reference)
22. [Complete Data Flow](#22-complete-data-flow)
23. [Implementation Order for Agent](#23-implementation-order-for-agent)

---

## 1. Plan Comparison & Decision Matrix

Before writing a single file, `firebender` must understand what was kept, what was dropped, and why from each plan.

### Older Plan (`full_fraud_detection_plan.md`) — What Is Kept

| Component | Decision | Reason |
|---|---|---|
| `CameraX ImageAnalysis.Analyzer` integration | ✅ **KEPT & EXPANDED** | Critical real-world integration. Every other plan that omits CameraX forces the UI dev to reinvent it |
| `libs.versions.toml` dependency format | ✅ **KEPT** | Correct modern Android approach — version catalog |
| `BlurDetector` (Laplacian variance) | ✅ **KEPT as quality gate** | Moved from fraud signal to a quality pre-check — correct role |
| `BrightnessAnalyzer` | ✅ **KEPT as quality gate** | Same — quality pre-check, not fraud signal |
| `EdgeDetector` (Canny) | ✅ **KEPT as heuristic signal** | Screens and prints have unnaturally uniform edge density — useful signal when normalized correctly |
| Process every Nth frame | ✅ **KEPT** | Essential for real-time camera performance |
| Anti-spoof multi-frame mention | ✅ **KEPT & FULLY DESIGNED** | Critical for production — a static photo of a screen can fool single-frame checks |
| Motion check | ✅ **KEPT & SPECIFIED** | Prevents replay attacks with pre-captured fake images |

### Older Plan — What Is Dropped and Why

| Component | Decision | Reason |
|---|---|---|
| `FraudResult` as plain `data class` with just `score + label` | ❌ **DROPPED** | No audit trail. No per-signal breakdown. Impossible to debug in production |
| `FraudLabel` enum with REAL/SUSPICIOUS/FAKE | ❌ **REPLACED** by sealed class | Enum forces caller to use `score` field to understand severity. Sealed class carries full context |
| `ScoreFusion` weights: blur×0.2 + brightness×0.1 + edge×0.2 + texture×0.2 + ml×0.3 | ❌ **DROPPED** | Blur and brightness are quality checks — they should discard the frame, not contribute to fraud scoring. Mixing them distorts the fraud score |
| No interfaces on any class | ❌ **DROPPED** | Violates OOP. Makes the engine untestable and tightly coupled |
| Synchronous `fun analyze()` (blocking) | ❌ **REPLACED** by `suspend fun` | TFLite inference on main thread causes ANR on low-end devices |
| No memory management for OpenCV Mat | ❌ **FIXED** | Every Mat must be released. The older plan has no `.release()` calls — this causes native memory leaks |
| `TFLiteClassifier` with no input specification | ❌ **EXPANDED** | Input shape, normalization, channel order must be fully specified |
| No error handling | ❌ **FIXED** | Any crash inside the analyzer silently drops frames. Must use Result wrapper |

### Previous Plan (`VIN_Fraud_Detection_Android_Plan.md`) — What Is Kept

| Component | Decision | Reason |
|---|---|---|
| 3-layer architecture with early-exit | ✅ **KEPT** | Saves ~18ms when Layer 1 hard-rejects. Important for real-time |
| FFT Moiré analyzer | ✅ **KEPT** | Strongest screen detection signal available without ML |
| JPEG ghost / double-compression | ✅ **KEPT** | Detects photo-of-photo which no other signal catches |
| Specular reflection analyzer | ✅ **KEPT** | Distinguishes real metal surface from flat paper/screen |
| Color channel imbalance | ✅ **KEPT** | Screen backlight blue-shift is highly reliable |
| Sealed `FraudVerdict` | ✅ **KEPT** | Forces caller to handle all states |
| `FraudConfig` data class | ✅ **KEPT** | All thresholds in one injectable place |
| `ProcessedImage` container | ✅ **KEPT** | Prevents each layer from re-converting the same bitmap |
| CRNN confidence bridge | ✅ **KEPT** | Reuses existing model, adds zero extra size |
| Full interface hierarchy | ✅ **KEPT** | OOP foundation |
| Coroutines model | ✅ **KEPT** | Non-blocking, structured |
| Implementation order | ✅ **KEPT & UPDATED** | Agent needs clear sequencing to avoid compile errors |

### Previous Plan — What Is Added From Older Plan

| Addition | Source |
|---|---|
| CameraX `FrameAnalyzer` with frame-skip logic | Older plan |
| `AntiSpoofGuard` (multi-frame buffer + motion check) | Older plan |
| `BlurDetector` as image quality gate before pipeline | Older plan |
| `BrightnessAnalyzer` as image quality gate | Older plan |
| `EdgeDensityAnalyzer` as heuristic signal | Older plan (Canny) — renamed and role-corrected |
| `ImageProxy → Mat` conversion specification | Older plan |

---

## 2. Executive Summary

The module answers one question for every image frame from the camera:

> **"Is this VIN plate being photographed from a real vehicle, or is the user pointing the camera at a screen, printed paper, photocopy, or a photo of a photo?"**

### Detection Targets

| Source | Is Fraud | Primary Detection Signal |
|---|---|---|
| Real vehicle (metal emboss / dashboard sticker) | ❌ No | Specular reflection, surface texture, neutral color |
| Mobile / laptop screen | ✅ Yes | Moiré FFT peaks, blue-green color cast, pixel grid edges |
| Printed paper | ✅ Yes | Halftone frequency band, flat texture, ink color profile |
| Photocopy / xerox | ✅ Yes | Edge density spike, high contrast uniformity, grainy texture |
| Photo of a printed photo | ✅ Yes | JPEG ghost / double-compression artifact |
| Static screenshot replayed | ✅ Yes | Anti-spoof: zero motion across frames |

### Non-Negotiable Constraints for Agent

- **Fully offline** — zero network calls
- **Total inference < 30ms** on Snapdragon 6xx (4 threads, no GPU)
- **Added APK size < 6 MB** (TFLite model + Kotlin code, excluding OpenCV native)
- **No `!!` operator** anywhere in the codebase
- **No raw exceptions** reaching the ViewModel
- **Every OpenCV Mat must be released** after use
- **All OOP classes must be behind interfaces**
- **Coroutines only** — no callbacks, no RxJava

---

## 3. Final Architecture

```
Camera Feed (CameraX ImageAnalysis)
              │
              ▼
┌─────────────────────────────────────────────┐
│  FrameAnalyzer  (ImageAnalysis.Analyzer)    │
│  • Frame skip: process every 3rd frame      │
│  • ImageProxy → ProcessedImage conversion   │
│  • Dispatches to FraudDetectionModule       │
└─────────────────┬───────────────────────────┘
                  │
                  ▼
┌─────────────────────────────────────────────┐
│  AntiSpoofGuard                             │
│  • Maintains rolling buffer of last N frames│
│  • Motion score between consecutive frames  │
│  • Rejects static/replayed images           │
└─────────────────┬───────────────────────────┘
                  │ passes motion check
                  ▼
┌─────────────────────────────────────────────┐
│  Image Quality Gate                         │
│  • BlurDetector (Laplacian variance)        │
│  • BrightnessAnalyzer (mean pixel value)    │
│  • Resolution check                         │
│  → Returns FraudVerdict.Unprocessable       │
│    if image is too blurry / dark / small    │
└─────────────────┬───────────────────────────┘
                  │ quality passed
                  ▼
     ┌────────────┼────────────┐
     ▼            ▼            ▼
┌─────────┐ ┌─────────┐ ┌─────────┐
│Layer 1  │ │Layer 2  │ │Layer 3  │
│Heuristics│ │TFLite ML│ │CRNN     │
│~3ms     │ │~8ms     │ │Bridge   │
│         │ │         │ │~0ms     │
│7 signals│ │MobileNet│ │(reuse   │
│         │ │V2 INT8  │ │existing)│
└────┬────┘ └────┬────┘ └────┬────┘
     │           │            │
     └─────────┐ │ ┌──────────┘
               ▼ ▼ ▼
        ┌────────────────┐
        │ ScoreFusion    │
        │ Engine         │
        │ Weighted sum + │
        │ decision logic │
        └───────┬────────┘
                │
        ┌───────▼────────┐
        │  FraudVerdict  │  (sealed class)
        │  Authentic /   │
        │  Rejected /    │
        │  Suspicious /  │
        │  Unprocessable │
        └────────────────┘
```

### Early-Exit Rules (saves processing time)

| Condition | Exit At | Time Saved |
|---|---|---|
| Zero / near-zero motion across 5 frames | AntiSpoofGuard | ~29ms |
| Image too blurry (Laplacian variance < threshold) | Quality Gate | ~27ms |
| Image too dark (mean brightness < threshold) | Quality Gate | ~27ms |
| Moiré FFT score > 0.85 (screen almost certain) | Layer 1 | ~8ms |
| Halftone score > 0.80 (print almost certain) | Layer 1 | ~8ms |
| ML classifier fake probability > 0.95 | Layer 2 | ~0ms (CRNN skipped) |

---

## 4. Project Package Structure

The agent must create files in exactly this structure. Every folder maps to a single responsibility:

```
app/
├── src/main/
│   ├── assets/
│   │   ├── vin_crnn_int8.tflite             ← existing VIN OCR model
│   │   ├── vin_fraud_detector.tflite        ← NEW fraud classifier model
│   │   └── vin_model_config.json            ← charset + threshold config
│   │
│   └── java/com/yourcompany/vinscanner/
│       │
│       ├── fraud/
│       │   │
│       │   ├── contracts/                   ← INTERFACES ONLY. No implementation.
│       │   │   ├── FrameAnalyzerContract.kt
│       │   │   ├── FraudDetector.kt
│       │   │   ├── HeuristicSignalAnalyzer.kt
│       │   │   ├── ImageQualityChecker.kt
│       │   │   ├── ImageClassifier.kt
│       │   │   ├── AntiSpoofChecker.kt
│       │   │   └── ScoreFuser.kt
│       │   │
│       │   ├── model/                       ← DATA CLASSES & SEALED CLASSES ONLY.
│       │   │   ├── FraudVerdict.kt
│       │   │   ├── FraudConfig.kt
│       │   │   ├── HeuristicSignalResult.kt
│       │   │   ├── LayerResult.kt
│       │   │   ├── ProcessedImage.kt
│       │   │   ├── ImageQualityResult.kt
│       │   │   ├── AntiSpoofResult.kt
│       │   │   ├── FraudSource.kt
│       │   │   └── RejectReason.kt
│       │   │
│       │   ├── quality/                     ← Image Quality Gate (Layer 0a)
│       │   │   ├── BlurDetector.kt
│       │   │   ├── BrightnessAnalyzer.kt
│       │   │   └── ImageQualityGate.kt
│       │   │
│       │   ├── antispoof/                   ← Anti-Spoof Guard (Layer 0b)
│       │   │   ├── FrameMotionChecker.kt
│       │   │   └── AntiSpoofGuard.kt
│       │   │
│       │   ├── heuristics/                  ← OpenCV Heuristics (Layer 1)
│       │   │   ├── MoireFftAnalyzer.kt
│       │   │   ├── ColorChannelAnalyzer.kt
│       │   │   ├── JpegGhostAnalyzer.kt
│       │   │   ├── EdgeDensityAnalyzer.kt
│       │   │   ├── ReflectionAnalyzer.kt
│       │   │   ├── TextureAnalyzer.kt
│       │   │   ├── HalftoneAnalyzer.kt
│       │   │   └── HeuristicsEngine.kt
│       │   │
│       │   ├── classifier/                  ← TFLite ML Model (Layer 2)
│       │   │   ├── FraudModelLoader.kt
│       │   │   └── FraudClassifier.kt
│       │   │
│       │   ├── bridge/                      ← CRNN Reuse (Layer 3)
│       │   │   └── VinConfidenceBridge.kt
│       │   │
│       │   ├── fusion/                      ← Score Combination
│       │   │   └── ScoreFusionEngine.kt
│       │   │
│       │   ├── pipeline/                    ← Orchestration
│       │   │   ├── FraudPipeline.kt
│       │   │   └── ImagePreprocessor.kt
│       │   │
│       │   ├── camera/                      ← CameraX Integration
│       │   │   └── FraudFrameAnalyzer.kt
│       │   │
│       │   └── FraudDetectionModule.kt      ← SINGLE PUBLIC ENTRY POINT
│       │
│       └── ocr/
│           └── VinOcrEngine.kt              ← EXISTING. DO NOT MODIFY.
```

---

## 5. Gradle Dependencies — libs.versions.toml

The agent must update `gradle/libs.versions.toml` with the following entries. Do not duplicate existing entries — check first.

### Versions Section

```
[versions]
camerax         = "1.3.1"
lifecycle       = "2.7.0"
opencv          = "4.9.0"
tflite          = "2.14.0"
tflite-support  = "0.4.4"
coroutines      = "1.7.3"
gson            = "2.10.1"
```

### Libraries Section

```
[libraries]
# CameraX — real-time camera feed
camera-core      = { module = "androidx.camera:camera-core",      version.ref = "camerax" }
camera-camera2   = { module = "androidx.camera:camera-camera2",   version.ref = "camerax" }
camera-lifecycle = { module = "androidx.camera:camera-lifecycle",  version.ref = "camerax" }
camera-view      = { module = "androidx.camera:camera-view",       version.ref = "camerax" }

# Lifecycle — coroutine scope for ViewModel
lifecycle-runtime = { module = "androidx.lifecycle:lifecycle-runtime-ktx",  version.ref = "lifecycle" }
lifecycle-viewmodel = { module = "androidx.lifecycle:lifecycle-viewmodel-ktx", version.ref = "lifecycle" }

# OpenCV — all heuristic signal analysis
opencv = { module = "org.opencv:opencv-android", version.ref = "opencv" }

# TensorFlow Lite — ML fraud classifier
tflite         = { module = "org.tensorflow:tensorflow-lite",         version.ref = "tflite" }
tflite-support = { module = "org.tensorflow:tensorflow-lite-support", version.ref = "tflite-support" }

# Coroutines
coroutines-android = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-android", version.ref = "coroutines" }

# Gson — parse vin_model_config.json
gson = { module = "com.google.code.gson:gson", version.ref = "gson" }
```

### app/build.gradle.kts — Implementation Block

```
dependencies {
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.opencv)
    implementation(libs.tflite)
    implementation(libs.tflite.support)
    implementation(libs.coroutines.android)
    implementation(libs.gson)
}
```

### ABI Filters — Required in android { defaultConfig { } }

```
ndk {
    abiFilters += listOf("arm64-v8a", "armeabi-v7a")
}
```

### APK Splits — Reduces per-device OpenCV download size

```
splits {
    abi {
        isEnable = true
        reset()
        include("arm64-v8a", "armeabi-v7a")
        isUniversalApk = false
    }
}
```

### OpenCV Initialization — Must go in Application.onCreate()

OpenCV native libraries must be initialized before any Mat operation is called. The agent must add one call to `OpenCVLoader.initDebug()` in the `Application` subclass. If the app has no `Application` subclass yet, the agent must create one and register it in `AndroidManifest.xml` under `android:name`.

---

## 6. Assets Folder Requirements

Path: `app/src/main/assets/`

| File | Purpose | Input Shape | Output Shape | Normalization |
|---|---|---|---|---|
| `vin_fraud_detector.tflite` | Binary fake/real classifier | `[1, 224, 224, 3]` float32 RGB | `[1, 1]` float32 logit | Mean=[0.485,0.456,0.406] Std=[0.229,0.224,0.225] per channel |
| `vin_crnn_int8.tflite` | VIN character recognition (existing) | `[1, 32, 128, 1]` float32 grayscale | `[1, 32, 34]` softmax probs | [0, 1] divide by 255 |
| `vin_model_config.json` | Charset + runtime config | — | — | — |

**Output interpretation for fraud model:**
- `sigmoid(logit) > 0.5` → REAL vehicle
- `sigmoid(logit) <= 0.5` → FAKE / suspicious
- The closer to 1.0, the more confident it is real

---

## 7. Layer 0 — Image Quality Gate

This runs before any fraud detection. If the image fails quality, skip all layers and return `FraudVerdict.Unprocessable`. This saves processing time AND prevents meaningless fraud scores on unusable input.

---

### 7.1 `BlurDetector.kt`

**Package:** `fraud.quality`

**Implements:** Nothing directly — used by `ImageQualityGate`

**Purpose:** Compute Laplacian variance as a focus/sharpness metric. Taken from the older plan — it is correct and retained.

**Constructor:** No dependencies

**Method — `computeVariance(grayMat: Mat): Double`:**

Step-by-step logic:
1. Apply `Imgproc.Laplacian(grayMat, laplacian, CvType.CV_64F)` — computes second derivative highlighting edges
2. Create two `MatOfDouble` objects for mean and standard deviation
3. Call `Core.meanStdDev(laplacian, meanMat, stdMat)`
4. Extract std value: `stdValue = stdMat.get(0, 0)[0]`
5. Compute `variance = stdValue * stdValue`
6. Release both `MatOfDouble` and the `laplacian` Mat
7. Return `variance` as `Double`

**Why variance, not std:** Variance amplifies the signal difference between sharp (high) and blurry (low) images more cleanly.

**Interpretation by caller:**
- `variance < 100.0` → too blurry → discard frame
- `variance >= 100.0` → acceptable sharpness

---

### 7.2 `BrightnessAnalyzer.kt`

**Package:** `fraud.quality`

**Purpose:** Compute mean pixel brightness of grayscale image. Taken from older plan — retained.

**Method — `computeMeanBrightness(grayMat: Mat): Float`:**

Step-by-step logic:
1. Call `Core.mean(grayMat)` — returns `Scalar`
2. Extract `scalar.val[0]` — the mean value over all pixels
3. Return as `Float`

**Interpretation by caller:**
- `mean < 30f` → too dark (underground parking, lens covered) → discard
- `mean > 240f` → overexposed (direct sunlight) → discard
- Otherwise → acceptable

---

### 7.3 `ImageQualityGate.kt`

**Package:** `fraud.quality`

**Implements:** `ImageQualityChecker` (see contracts section)

**Constructor parameters:**
- `blurDetector: BlurDetector`
- `brightnessAnalyzer: BrightnessAnalyzer`
- `config: FraudConfig`

**Method — `check(processedImage: ProcessedImage): ImageQualityResult`:**

Step-by-step logic:
1. Check resolution: if `originalWidth < config.minImageWidth || originalHeight < config.minImageHeight` → return `ImageQualityResult` with `isAcceptable = false, reason = "Resolution too low: ${w}x${h}"`
2. Compute blur variance: `blurDetector.computeVariance(processedImage.grayMatFull)`
3. If `variance < config.minBlurVariance` → return not acceptable with `reason = "Image too blurry (variance=$variance)"`
4. Compute brightness: `brightnessAnalyzer.computeMeanBrightness(processedImage.grayMatFull)`
5. If `brightness < config.minBrightness` → return not acceptable with `reason = "Image too dark (mean=$brightness)"`
6. If `brightness > config.maxBrightness` → return not acceptable with `reason = "Image overexposed (mean=$brightness)"`
7. Return `ImageQualityResult(isAcceptable = true, blurVariance, meanBrightness, width, height, reason = null)`

---

## 8. Layer 0 — Anti-Spoof Guard (Multi-Frame)

This is one of the most important additions from the older plan's anti-spoof mention — now fully designed. A fraudster can hold up a static photo on their phone in front of the camera. Single-frame analysis may pass it. But a static image has **zero motion** between frames — detectable.

---

### 8.1 `FrameMotionChecker.kt`

**Package:** `fraud.antispoof`

**Purpose:** Measure optical motion between two consecutive grayscale frames by computing absolute difference and scoring it.

**Constructor:** No dependencies

**Method — `computeMotionScore(previousGray: Mat, currentGray: Mat): Float`:**

Step-by-step logic:
1. Verify both mats have same size — if not return `1.0f` (cannot check → assume motion)
2. Compute absolute difference: `Core.absdiff(previousGray, currentGray, diffMat)`
3. Compute mean of diff: `Core.mean(diffMat).val[0]`
4. Normalize: `motionScore = (meanDiff / 255.0).coerceIn(0.0, 1.0).toFloat()`
5. Release `diffMat`
6. Return `motionScore`

**Interpretation:**
- `motionScore < 0.02f` → near-zero motion → static / replayed image
- `motionScore >= 0.02f` → natural hand tremor → live camera

---

### 8.2 `AntiSpoofGuard.kt`

**Package:** `fraud.antispoof`

**Implements:** `AntiSpoofChecker`

**Purpose:** Maintain a rolling buffer of the last N grayscale frames. Compute average motion across consecutive pairs. Reject if average motion is below threshold (static image being held up).

**Constructor parameters:**
- `motionChecker: FrameMotionChecker`
- `config: FraudConfig`

**Internal state:**
- `private val frameBuffer: ArrayDeque<Mat>` — max size = `config.antiSpoofFrameBufferSize` (default 5)
- `private var frameCounter: Int = 0`

**Method — `addFrameAndCheck(grayMat: Mat): AntiSpoofResult`:**

Step-by-step logic:
1. Clone the incoming Mat and add to `frameBuffer` (do not store reference — the original will be released)
2. If `frameBuffer.size > config.antiSpoofFrameBufferSize`, remove the oldest frame and release its Mat
3. Increment `frameCounter`
4. If `frameBuffer.size < 2` → return `AntiSpoofResult(passed = true, motionScore = 1.0f, reason = "Buffer warming up")` — not enough frames to judge yet
5. Compute motion scores for each consecutive pair in the buffer
6. Compute `averageMotion = motionScores.average().toFloat()`
7. If `averageMotion < config.minMotionScore` → return `AntiSpoofResult(passed = false, motionScore = averageMotion, reason = "Static image detected — no camera motion detected across $bufferSize frames")`
8. Return `AntiSpoofResult(passed = true, motionScore = averageMotion, reason = null)`

**Method — `reset()`:** Release all Mats in buffer, clear buffer, reset counter. Call this when camera is stopped or module is released.

**Important note for agent:** Never store the original `ProcessedImage.grayMatFull` in the buffer. Always clone it with `mat.clone()`. The pipeline will release the original.

---

## 9. OOP Contracts — All Interfaces

The agent must create these interface files first, before any implementation class.

---

### 9.1 `FraudDetector.kt`

**Package:** `fraud.contracts`

**Purpose:** The one and only contract that the ViewModel interacts with. Everything else is `internal`.

**Methods:**

| Method | Suspend? | Parameters | Returns | Description |
|---|---|---|---|---|
| `analyze` | ✅ | `bitmap: Bitmap` | `FraudVerdict` | Full single-image analysis |
| `analyzeFrame` | ✅ | `imageProxy: ImageProxy` | `FraudVerdict?` | Camera frame analysis. Returns null if frame was skipped |
| `warmUp` | ✅ | none | `Unit` | Pre-loads TFLite models |
| `release` | ❌ | none | `Unit` | Frees all native resources |
| `isReady` | ❌ | none | `Boolean` | True after warmUp completes |
| `updateConfig` | ❌ | `config: FraudConfig` | `Unit` | Hot-swap configuration without restart |

---

### 9.2 `HeuristicSignalAnalyzer.kt`

**Package:** `fraud.contracts`

**Purpose:** Every individual OpenCV heuristic implements this. Allows `HeuristicsEngine` to process them polymorphically.

**Methods:**

| Method | Parameters | Returns | Description |
|---|---|---|---|
| `analyze` | `processedImage: ProcessedImage` | `HeuristicSignalResult` | Run this specific signal check |
| `getSignalName` | none | `String` | Unique identifier e.g. `"moire_fft"` |
| `getWeight` | none | `Float` | Contribution weight — all weights in engine must sum to 1.0 |
| `canHardReject` | none | `Boolean` | Whether this signal alone can trigger early exit |
| `getHardRejectThreshold` | none | `Float` | Score above which this signal hard-rejects (only used if `canHardReject == true`) |

---

### 9.3 `ImageQualityChecker.kt`

**Package:** `fraud.contracts`

**Methods:**

| Method | Parameters | Returns |
|---|---|---|
| `check` | `processedImage: ProcessedImage` | `ImageQualityResult` |

---

### 9.4 `ImageClassifier.kt`

**Package:** `fraud.contracts`

**Methods:**

| Method | Suspend? | Parameters | Returns |
|---|---|---|---|
| `loadModel` | ✅ | `context: Context` | `Unit` |
| `classify` | ✅ | `processedImage: ProcessedImage` | `ClassifierOutput` |
| `releaseModel` | ❌ | none | `Unit` |
| `isLoaded` | ❌ | none | `Boolean` |

**Inner data class `ClassifierOutput`:**
- `probabilityReal: Float` — sigmoid output [0, 1], 1.0 = real vehicle
- `probabilityFake: Float` — 1.0 - probabilityReal
- `rawLogit: Float` — pre-sigmoid value for diagnostic
- `inferenceTimeMs: Long`

---

### 9.5 `AntiSpoofChecker.kt`

**Package:** `fraud.contracts`

**Methods:**

| Method | Parameters | Returns |
|---|---|---|
| `addFrameAndCheck` | `grayMat: Mat` | `AntiSpoofResult` |
| `reset` | none | `Unit` |

---

### 9.6 `ScoreFuser.kt`

**Package:** `fraud.contracts`

**Methods:**

| Method | Parameters | Returns |
|---|---|---|
| `fuse` | `layer1Score: Float, layer2Score: Float, layer3Score: Float, heuristicSignals: List<HeuristicSignalResult>, classifierOutput: ClassifierOutput, vinConfidenceScore: Float, config: FraudConfig, processingTimeMs: Long` | `FraudVerdict` |

---

### 9.7 `FrameAnalyzerContract.kt`

**Package:** `fraud.contracts`

**Purpose:** Abstraction over `ImageAnalysis.Analyzer` connection to the fraud module.

**Methods:**

| Method | Parameters | Returns |
|---|---|---|
| `onFrameAvailable` | `imageProxy: ImageProxy` | `Unit` |
| `setResultCallback` | `callback: (FraudVerdict) -> Unit` | `Unit` |
| `setFrameSkipRate` | `everyNthFrame: Int` | `Unit` |

---

## 10. Data Models — All Classes & Sealed Classes

---

### 10.1 `FraudVerdict.kt` — Sealed Class

**Package:** `fraud.model`

**Purpose:** Final output. Sealed class forces the ViewModel to handle every possible outcome in a `when` expression with no `else` branch needed.

**Shared properties (defined in sealed class body, available on all subclasses):**
- `fraudScore: Float` — combined [0.0=real, 1.0=fake]
- `confidence: Float` — certainty of verdict [0.0, 1.0]
- `processingTimeMs: Long`
- `auditLog: List<String>` — trace of all checks for debugging and fraud report
- `timestamp: Long` — `System.currentTimeMillis()`

**Subclasses:**

`Authentic` — image passed all checks. Fields:
- `layer1HeuristicScore: Float`
- `layer2MlScore: Float`
- `layer3VinConfidenceScore: Float`
- `heuristicSignals: List<HeuristicSignalResult>`
- `antiSpoofMotionScore: Float`

`Rejected` — image is fraudulent. Fields:
- `rejectReason: RejectReason`
- `dominantSignal: String` — name of signal that caused rejection
- `layer1HeuristicScore: Float`
- `layer2MlScore: Float`
- `heuristicSignals: List<HeuristicSignalResult>`
- `detectedSource: FraudSource` — screen / print / photocopy etc.

`Suspicious` — borderline score. Fields:
- `suspicionReasons: List<String>`
- `layer1HeuristicScore: Float`
- `layer2MlScore: Float`
- `heuristicSignals: List<HeuristicSignalResult>`
- `recommendedAction: String` — e.g. `"Retake in better lighting away from screens"`

`Unprocessable` — frame could not be analyzed. Fields:
- `unprocessableReason: String`
- `qualityResult: ImageQualityResult?`

`Skipped` — frame was skipped by frame-skip logic. No heavy fields:
- `frameNumber: Int`

---

### 10.2 `FraudConfig.kt` — Data Class

**Package:** `fraud.model`

All configurable values in one injectable object. Must have a `companion object` with `fun default(): FraudConfig` that returns production-calibrated values.

**Fields:**

| Field | Type | Default | Description |
|---|---|---|---|
| `frameSkipRate` | Int | 3 | Process every Nth frame from camera |
| `antiSpoofFrameBufferSize` | Int | 5 | Frames to accumulate for motion check |
| `minMotionScore` | Float | 0.018f | Below this = static/replayed image |
| `minImageWidth` | Int | 200 | Minimum acceptable image width in pixels |
| `minImageHeight` | Int | 80 | Minimum acceptable image height in pixels |
| `minBlurVariance` | Double | 90.0 | Laplacian variance minimum |
| `minBrightness` | Float | 25f | Mean pixel value minimum |
| `maxBrightness` | Float | 245f | Mean pixel value maximum |
| `hardRejectThreshold` | Float | 0.75f | Combined fraud score above this = Rejected |
| `suspiciousThreshold` | Float | 0.48f | Combined fraud score above this = Suspicious |
| `moireHardRejectScore` | Float | 0.82f | Moiré FFT alone triggers rejection |
| `halftoneHardRejectScore` | Float | 0.78f | Halftone alone triggers rejection |
| `mlHardRejectProbability` | Float | 0.93f | ML fake probability above this = hard reject |
| `layer1Weight` | Float | 0.35f | Heuristics contribution to combined score |
| `layer2Weight` | Float | 0.50f | ML classifier contribution |
| `layer3Weight` | Float | 0.15f | CRNN confidence contribution |
| `minVinConfidenceForReal` | Float | 0.55f | Chars below this penalize score in Layer 3 |
| `numTfliteThreads` | Int | 4 | TFLite CPU threads |
| `enableGpuDelegate` | Boolean | false | GPU acceleration — false by default for stability |

---

### 10.3 `HeuristicSignalResult.kt` — Data Class

**Package:** `fraud.model`

**Fields:**
- `signalName: String` — e.g. `"moire_fft"`
- `rawScore: Double` — unscaled computed value (for debugging)
- `normalizedScore: Float` — [0.0, 1.0] where 1.0 = strong FAKE signal
- `triggered: Boolean` — whether this signal crossed its hard-reject threshold
- `weight: Float` — this signal's weight in the engine
- `weightedContribution: Float` — `normalizedScore * weight`
- `diagnosticMetadata: Map<String, String>` — key:value pairs for logging e.g. `"peak_count" to "14"`

---

### 10.4 `LayerResult.kt` — Sealed Class

**Package:** `fraud.model`

Used internally by the pipeline to communicate between layers.

**Subclasses:**
- `Pass(score: Float, signals: List<HeuristicSignalResult>)`
- `HardReject(reason: String, triggeringSignal: String, confidence: Float)`
- `LayerError(layerName: String, errorMessage: String)`

---

### 10.5 `ProcessedImage.kt` — Data Class

**Package:** `fraud.model`

Carries all preprocessed variants through the pipeline so each layer does not re-convert.

**Fields:**
- `originalBitmap: Bitmap` — original input, not modified
- `rgbBitmap224: Bitmap` — 224×224 RGB for ML classifier input
- `grayByteBuffer32x128: ByteBuffer` — 32×128 grayscale float32 for CRNN
- `bgrMatFull: Mat` — full-resolution BGR OpenCV Mat for heuristics
- `grayMatFull: Mat` — full-resolution grayscale OpenCV Mat for heuristics + quality + anti-spoof
- `originalWidth: Int`
- `originalHeight: Int`

**IMPORTANT for agent:** This class holds native OpenCV Mat memory. The pipeline MUST call `release()` on `bgrMatFull` and `grayMatFull` after the pipeline finishes. Create a `fun release()` method in this class that calls `.release()` on both Mats.

---

### 10.6 `ImageQualityResult.kt` — Data Class

**Package:** `fraud.model`

**Fields:**
- `isAcceptable: Boolean`
- `blurVariance: Double`
- `meanBrightness: Float`
- `width: Int`
- `height: Int`
- `rejectReason: String?` — null when acceptable

---

### 10.7 `AntiSpoofResult.kt` — Data Class

**Package:** `fraud.model`

**Fields:**
- `passed: Boolean`
- `motionScore: Float` — average motion across buffered frames
- `framesAnalyzed: Int`
- `reason: String?` — null when passed

---

### 10.8 `FraudSource.kt` — Enum Class

**Package:** `fraud.model`

Represents what type of fraudulent source was detected.

**Values:**
- `REAL_VEHICLE(displayName = "Real Vehicle", isFraud = false)`
- `SCREEN(displayName = "Screen / Display", isFraud = true)`
- `PRINTED_PAPER(displayName = "Printed Paper", isFraud = true)`
- `PHOTOCOPY(displayName = "Photocopy", isFraud = true)`
- `PHOTO_OF_PHOTO(displayName = "Re-photographed Image", isFraud = true)`
- `UNKNOWN(displayName = "Unknown", isFraud = false)`

Each enum value has two constructor properties: `val displayName: String` and `val isFraud: Boolean`.

---

### 10.9 `RejectReason.kt` — Enum Class

**Package:** `fraud.model`

**Values:**
- `SCREEN_DETECTED`
- `PRINT_DETECTED`
- `PHOTOCOPY_DETECTED`
- `PHOTO_OF_PHOTO_DETECTED`
- `MULTIPLE_FRAUD_SIGNALS`
- `ML_CLASSIFIER_REJECTION`
- `NO_CAMERA_MOTION`
- `IMAGE_QUALITY_FAILURE`

---

## 11. Layer 1 — OpenCV Heuristics Engine

All 7 analyzers implement `HeuristicSignalAnalyzer`. Each is `internal` visibility.

---

### 11.1 `MoireFftAnalyzer.kt`

**Package:** `fraud.heuristics`

**Signal name:** `"moire_fft"`
**Weight:** `0.28f`
**Can hard reject:** `true`
**Hard reject threshold:** uses `config.moireHardRejectScore`

**Purpose:** Screens (phones, laptops, monitors) display images using a regular pixel grid. When a camera photographs a screen, the regular pixel grid creates interference patterns (Moiré effect) visible as regular peaks in the 2D Fourier Transform. Real surfaces have no such periodic structure.

**analyze() step-by-step:**
1. Get `grayMatFull` from `ProcessedImage`
2. Convert Mat to `CvType.CV_32F` (float)
3. Apply `Core.dft()` with `Core.DFT_COMPLEX_OUTPUT` flag — produces real + imaginary planes
4. Split result into 2 planes using `Core.split()`
5. Compute magnitude: `Core.magnitude(planes[0], planes[1], magnitudeMat)`
6. Add 1 and apply log: `Core.add(magnitudeMat, Scalar(1.0), magnitudeMat)` then `Core.log(magnitudeMat, magnitudeMat)`
7. Rearrange quadrants (shift) so DC component is at center — swap top-left↔bottom-right and top-right↔bottom-left quadrants using `Mat.submat()` and `Core.copyTo()`
8. Normalize magnitude to [0, 1] using `Core.normalize()`
9. Zero out center circle (radius 30px) to remove DC component — use `Imgproc.circle()` with fill color 0
10. Count pixels above `0.85` threshold: `Imgproc.threshold()` then `Core.countNonZero()`
11. `normalizedScore = (peakCount / 20.0f).coerceIn(0f, 1f)`
12. `triggered = normalizedScore >= config.moireHardRejectScore`
13. Store `"peak_count" to "$peakCount"` in diagnosticMetadata
14. Release all intermediate Mats
15. Return `HeuristicSignalResult`

---

### 11.2 `ColorChannelAnalyzer.kt`

**Package:** `fraud.heuristics`

**Signal name:** `"color_channel_imbalance"`
**Weight:** `0.22f`
**Can hard reject:** `true`
**Hard reject threshold:** `0.80f`

**Purpose:** LCD and OLED screens emit a characteristic blue-green color cast from their backlight. This creates a measurable imbalance between the R, G, B channels of a photographed screen that differs from a naturally-lit real surface.

**analyze() step-by-step:**
1. Get `bgrMatFull` from `ProcessedImage` — this is BGR order
2. Split into 3 channels: `Core.split(bgrMat, channels)` — channels[0]=B, channels[1]=G, channels[2]=R
3. Compute mean of each channel: `Core.mean(channel).val[0]`
4. `meanB = channels[0] mean`, `meanG = channels[1] mean`, `meanR = channels[2] mean`
5. `maxChannel = max(meanB, meanG, meanR)`
6. `minChannel = min(meanB, meanG, meanR)`
7. `imbalanceRatio = (maxChannel - minChannel) / max(maxChannel, 1.0)`
8. `isScreenBlue = imbalanceRatio > 0.22 && meanB > meanR * 1.18`
9. `normalizedScore = if (isScreenBlue) (imbalanceRatio / 0.35f).coerceIn(0f, 1f) else imbalanceRatio.toFloat() * 0.3f`
10. `triggered = normalizedScore >= 0.80f`
11. Store channel means and imbalance ratio in diagnosticMetadata
12. Release channel Mats
13. Return `HeuristicSignalResult`

---

### 11.3 `JpegGhostAnalyzer.kt`

**Package:** `fraud.heuristics`

**Signal name:** `"jpeg_ghost"`
**Weight:** `0.18f`
**Can hard reject:** `false`

**Purpose:** When an image is JPEG-compressed, then printed, then photographed, it undergoes two rounds of JPEG quantization. The first quantization zeroes out many DCT high-frequency coefficients. The second quantization then operates on an already-cleaned signal, producing unnaturally uniform DCT block energy — the "JPEG ghost" artifact.

**analyze() step-by-step:**
1. Get `grayMatFull` from `ProcessedImage`
2. Convert to `CvType.CV_32F`
3. Process 8×8 pixel blocks across the image using nested loops (step = 8 in both x and y)
4. For each block: extract `Mat.submat()` for that 8×8 region
5. Apply `Core.dct(block, dctBlock)` — Discrete Cosine Transform
6. Compute AC energy: variance of all elements EXCEPT [0,0] (DC component) — use `Core.meanStdDev()` on a submat `dctBlock.submat(0, 8, 0, 8)` excluding position [0,0] via masking or manual computation
7. Add AC energy to `blockEnergies: MutableList<Double>`
8. Skip if fewer than 10 blocks collected
9. Compute `meanEnergy = blockEnergies.average()`
10. Compute `stdEnergy = standard deviation of blockEnergies`
11. `coefficientOfVariation = stdEnergy / max(meanEnergy, 0.001)`
12. Double-compressed images have low CV (energy is uniformly suppressed)
13. `normalizedScore = (1.0 - (coefficientOfVariation / 0.6)).coerceIn(0.0, 1.0).toFloat()`
14. `triggered = false`
15. Store `"cv_ratio" to "$coefficientOfVariation"` in metadata
16. Release all Mats
17. Return `HeuristicSignalResult`

---

### 11.4 `EdgeDensityAnalyzer.kt`

**Package:** `fraud.heuristics`

**Signal name:** `"edge_density"`
**Weight:** `0.12f`
**Can hard reject:** `false`

**Purpose:** Taken and refined from the older plan's `EdgeDetector`. Screens and photocopies have unnaturally uniform or unusually high edge density due to pixel grid lines and high-contrast artificial reproduction. This signal is a supporting one — not strong enough to reject alone.

**analyze() step-by-step:**
1. Get `grayMatFull` from `ProcessedImage`
2. Apply `Imgproc.Canny(grayMat, edgeMat, 80.0, 160.0)` — Canny edge detection
3. `edgePixels = Core.countNonZero(edgeMat)` — count edge pixels
4. `totalPixels = edgeMat.rows() * edgeMat.cols()`
5. `edgeDensity = edgePixels.toFloat() / totalPixels.toFloat()`
6. **Normalize into fake signal:** Screens and prints have edge density roughly in range [0.12, 0.35]. Real metal VINs in range [0.05, 0.18]. Significant overlap — this is only a supporting signal.
7. `normalizedScore = if (edgeDensity > 0.25f) ((edgeDensity - 0.20f) / 0.20f).coerceIn(0f, 1f) else 0f`
8. `triggered = false`
9. Store `"edge_density" to "$edgeDensity"` in metadata
10. Release edgeMat
11. Return `HeuristicSignalResult`

---

### 11.5 `ReflectionAnalyzer.kt`

**Package:** `fraud.heuristics`

**Signal name:** `"specular_reflection"`
**Weight:** `0.08f`
**Can hard reject:** `false`

**Purpose:** Real VIN plates (embossed metal) and dashboard stickers reflect ambient light, creating specular highlights — small very bright areas. Flat paper and screens have uniform brightness without these localized highlights.

**Note:** This is a REAL signal — high score means MORE likely real. The score is INVERTED before returning to represent fake probability.

**analyze() step-by-step:**
1. Get `grayMatFull` from `ProcessedImage`
2. Compute pixel distribution via histogram or percentile estimation
3. Find 95th percentile value: sort a flattened sample of pixel values (e.g. every 4th pixel for performance), take index at 95%
4. Find median (50th percentile) the same way
5. `highlightRatio = p95 / max(p50.toDouble(), 10.0)`
6. `brightPixelFraction = count of pixels > 240 / total pixels`
7. `hasSpecularHighlights = highlightRatio > 1.55 && brightPixelFraction < 0.12f`
8. **Invert — no specular = more likely fake:**
   `normalizedScore = if (hasSpecularHighlights) 0.15f else min(0.85f, 0.3f + (1.55f - highlightRatio).toFloat())`
9. `triggered = false`
10. Store highlight ratio and bright pixel fraction in metadata
11. Return `HeuristicSignalResult`

---

### 11.6 `TextureAnalyzer.kt`

**Package:** `fraud.heuristics`

**Signal name:** `"surface_texture"`
**Weight:** `0.07f`
**Can hard reject:** `false`

**Purpose:** Real metal surfaces and vinyl stickers have micro-texture visible at pixel level. Screens and printed paper are optically flat. This is computed as Local Binary Pattern (LBP) approximation using local variance — same approach as older plan's TextureAnalyzer but role-corrected and inverted.

**analyze() step-by-step:**
1. Get `grayMatFull` from `ProcessedImage`
2. Convert to `CvType.CV_32F`
3. Compute local mean using `Imgproc.blur(grayF, localMean, Size(5.0, 5.0))`
4. Compute deviation: `Core.subtract(grayF, localMean, deviationMat)`
5. Square deviation: `Core.multiply(deviationMat, deviationMat, squaredDeviation)`
6. Compute local variance by blurring the squared deviation: `Imgproc.blur(squaredDeviation, localVar, Size(5.0, 5.0))`
7. `textureScore = Core.mean(localVar).val[0]`
8. **Invert — low texture = more likely fake:**
   `normalizedScore = (1.0f - (textureScore / 350.0).coerceIn(0.0, 1.0)).toFloat()`
9. `triggered = false`
10. Release all intermediate Mats
11. Return `HeuristicSignalResult`

---

### 11.7 `HalftoneAnalyzer.kt`

**Package:** `fraud.heuristics`

**Signal name:** `"halftone_frequency"`
**Weight:** `0.05f`
**Can hard reject:** `true`
**Hard reject threshold:** uses `config.halftoneHardRejectScore`

**Purpose:** Printed paper (inkjet / laser / offset) uses halftone dot printing — a pattern of regularly-spaced ink dots. This creates energy in specific spatial frequency bands in the FFT — different frequencies from Moiré (which targets pixel grid), targeting the dot-pitch of common printers.

**analyze() step-by-step:**
1. Get `grayMatFull` from `ProcessedImage`
2. Apply FFT (same steps as `MoireFftAnalyzer` steps 1–6 to get magnitude)
3. Build an **annular bandpass mask** (ring shape) targeting mid-frequency print bands:
   - `innerRadius = min(height, width) * 0.07`
   - `outerRadius = min(height, width) * 0.32`
   - Create a zero Mat, draw a filled white circle of radius `outerRadius`, then draw a filled black circle of radius `innerRadius` — this creates the ring mask
4. Apply mask to magnitude: `Core.multiply(magnitudeMat, ringMask, maskedMag)`
5. `bandEnergy = Core.mean(maskedMag).val[0]`
6. `totalEnergy = Core.mean(magnitudeMat).val[0]`
7. `bandRatio = bandEnergy / max(totalEnergy, 0.001)`
8. `normalizedScore = ((bandRatio - 0.30) / 0.25).coerceIn(0.0, 1.0).toFloat()`
9. `triggered = normalizedScore >= config.halftoneHardRejectScore`
10. Store band ratio in metadata
11. Release all Mats
12. Return `HeuristicSignalResult`

---

### 11.8 `HeuristicsEngine.kt`

**Package:** `fraud.heuristics`

**Purpose:** Orchestrates all 7 analyzers. Returns a `LayerResult` to the pipeline.

**Constructor parameters:**
- `config: FraudConfig`

**Internal state:**
- `private val analyzers: List<HeuristicSignalAnalyzer>` — all 7 analyzers instantiated in `init {}` block

**`init {}` block — instantiate all analyzers:**
1. `MoireFftAnalyzer(config)`
2. `ColorChannelAnalyzer(config)`
3. `JpegGhostAnalyzer(config)`
4. `EdgeDensityAnalyzer(config)`
5. `ReflectionAnalyzer(config)`
6. `TextureAnalyzer(config)`
7. `HalftoneAnalyzer(config)`

**Method — `analyze(processedImage: ProcessedImage): LayerResult`:**

Step-by-step logic:
1. Create `signalResults: MutableList<HeuristicSignalResult>`
2. For each analyzer in `analyzers`:
   a. Call `analyzer.analyze(processedImage)` wrapped in `try/catch`
   b. On exception: add a zero-score `HeuristicSignalResult` with error flag and continue — do NOT abort
   c. Add result to `signalResults`
   d. **Early-exit check:** if `analyzer.canHardReject() && result.triggered && result.normalizedScore >= analyzer.getHardRejectThreshold()` → return `LayerResult.HardReject(reason = "Signal '${analyzer.getSignalName()}' triggered hard reject at score ${result.normalizedScore}", triggeringSignal = analyzer.getSignalName(), confidence = result.normalizedScore)`
3. Compute `combinedScore = signalResults.sumOf { it.weightedContribution.toDouble() }.toFloat()`
4. Verify weights sum to 1.0 — log a warning if they don't (defensive check)
5. Return `LayerResult.Pass(score = combinedScore, signals = signalResults)`

---

## 12. Layer 2 — TFLite ML Classifier

---

### 12.1 `FraudModelLoader.kt`

**Package:** `fraud.classifier`

**Purpose:** Loads and caches `vin_fraud_detector.tflite` from assets as a `MappedByteBuffer`.

**Constructor parameters:**
- `context: Context`

**Internal state:**
- `private var cachedBuffer: MappedByteBuffer? = null`

**Method — `suspend fun loadModel(): MappedByteBuffer`:**
1. Return cached buffer if not null
2. Call `withContext(Dispatchers.IO)` for file I/O
3. Open `context.assets.openFd("vin_fraud_detector.tflite")`
4. Use `FileInputStream(assetFileDescriptor.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, startOffset, length)`
5. Cache result
6. If `FileNotFoundException` is thrown: throw `FraudModelNotFoundException("vin_fraud_detector.tflite not found in assets. Place trained TFLite model in app/src/main/assets/")`
7. Return buffer

**Method — `releaseModel()`:** Sets `cachedBuffer = null`

---

### 12.2 `FraudClassifier.kt`

**Package:** `fraud.classifier`

**Implements:** `ImageClassifier`

**Constructor parameters:**
- `context: Context`
- `config: FraudConfig`
- `modelLoader: FraudModelLoader`

**Internal state:**
- `private var interpreter: Interpreter? = null`
- `private val inputBuffer: ByteBuffer` — pre-allocated `[1 × 224 × 224 × 3 × 4 bytes]` = 602,112 bytes, native order
- `private val outputBuffer: Array<FloatArray>` = `Array(1) { FloatArray(1) }`

**ImageNet normalization — companion object constants:**
- `IMAGENET_MEAN_R = 0.485f`, `IMAGENET_MEAN_G = 0.456f`, `IMAGENET_MEAN_B = 0.406f`
- `IMAGENET_STD_R  = 0.229f`, `IMAGENET_STD_G  = 0.224f`, `IMAGENET_STD_B  = 0.225f`

**`loadModel()` implementation:**
1. Get `MappedByteBuffer` from `modelLoader.loadModel()`
2. Build `Interpreter.Options`:
   - `setNumThreads(config.numTfliteThreads)`
   - If `config.enableGpuDelegate`: add `GpuDelegate()` to options — wrap in `try/catch`, fall back silently to CPU if GPU delegate fails to initialize
3. Create `Interpreter(buffer, options)`
4. Store in `interpreter`

**`classify()` implementation:**
1. Check `interpreter != null` — if null throw `IllegalStateException("FraudClassifier not loaded. Call loadModel() first.")`
2. Rewind `inputBuffer`
3. Get `rgbBitmap224` from `processedImage`
4. Extract all pixels: `bitmap.getPixels(pixels, 0, 224, 0, 0, 224, 224)` — one call for all 224×224 pixels
5. For each pixel in `pixels` array:
   - Extract `r = (pixel shr 16) and 0xFF`
   - Extract `g = (pixel shr 8) and 0xFF`
   - Extract `b = pixel and 0xFF`
   - Normalize: `normalizedR = (r / 255f - IMAGENET_MEAN_R) / IMAGENET_STD_R`
   - Write R, G, B floats to `inputBuffer` in that order (RGB channel order, not BGR)
6. Rewind `inputBuffer`
7. Record start time
8. `interpreter!!.run(inputBuffer, outputBuffer)`
9. Record inference time
10. `rawLogit = outputBuffer[0][0]`
11. `probabilityReal = sigmoid(rawLogit)`
12. Return `ClassifierOutput(probabilityReal, 1f - probabilityReal, rawLogit, inferenceTimeMs)`

**`releaseModel()` implementation:**
1. `interpreter?.close()`
2. Set `interpreter = null`

**Private sigmoid helper:**
`1f / (1f + exp(-x.toDouble()).toFloat())`

---

## 13. Layer 3 — CRNN VIN Confidence Bridge

### 13.1 `VinConfidenceBridge.kt`

**Package:** `fraud.bridge`

**Purpose:** Reuse the already-loaded VIN CRNN model. VIN plates that are being faked (screen/print) are often slightly distorted, blurry, or misaligned. This causes lower per-character prediction confidence from the CRNN. The bridge converts low VIN confidence into a small fraud penalty contribution. It adds ZERO extra model size.

**Constructor parameters:**
- `vinOcrEngine: VinOcrEngine` — reference to the EXISTING engine, injected — NOT created here
- `config: FraudConfig`

**Method — `computeFraudContribution(processedImage: ProcessedImage): Float`:**

Step-by-step logic:
1. Use `processedImage.grayByteBuffer32x128` — already sized and formatted for the CRNN
2. Call `vinOcrEngine`'s inference method to get per-character confidence list
3. If result list is empty → return `0.3f` (neutral contribution — cannot determine)
4. `meanConfidence = characterPredictions.map { it.confidence }.average().toFloat()`
5. `fraudContribution`:
   - If `meanConfidence >= config.minVinConfidenceForReal` → `0.0f` (no penalty — high confidence = real)
   - Else → `((config.minVinConfidenceForReal - meanConfidence) / config.minVinConfidenceForReal).coerceIn(0f, 1f)`
6. Return `fraudContribution`

**Note for agent:** Do NOT re-allocate a TFLite interpreter. Do NOT load a new model. Only call the inference method on the injected `VinOcrEngine`. The method used must be an existing public or internal method that returns character confidence values.

---

## 14. Score Fusion Engine

### 14.1 `ScoreFusionEngine.kt`

**Package:** `fraud.fusion`

**Implements:** `ScoreFuser`

**Purpose:** Stateless class. Combines all three layer scores into a final `FraudVerdict`. This is the only place where thresholds are applied to determine REAL vs SUSPICIOUS vs REJECTED.

**Constructor:** No parameters — stateless

**`fuse()` implementation:**

Step-by-step logic:

**Step 1 — Weighted combination:**
```
combinedFraudScore = (layer1Score  * config.layer1Weight)
                   + (layer2Score  * config.layer2Weight)
                   + (layer3Score  * config.layer3Weight)
```
Clamp to `[0f, 1f]`

**Step 2 — Determine `FraudSource`:** examine heuristic signals and classifier output to determine the most likely fraud type:
- High `moire_fft` score → `FraudSource.SCREEN`
- High `halftone_frequency` score → `FraudSource.PRINTED_PAPER`
- High `jpeg_ghost` score → `FraudSource.PHOTO_OF_PHOTO`
- High `edge_density` with low texture score → `FraudSource.PHOTOCOPY`
- If `layer2MlScore > 0.7f` and no dominant heuristic → `FraudSource.UNKNOWN`
- Otherwise → `FraudSource.REAL_VEHICLE`

**Step 3 — Determine `RejectReason`:** find the highest-scoring signal
- Iterate `heuristicSignals`, find max `normalizedScore` signal name
- Map signal name to `RejectReason` using a `when` expression

**Step 4 — Determine verdict subclass:**
```
when {
    combinedFraudScore >= config.hardRejectThreshold →
        FraudVerdict.Rejected(...)

    combinedFraudScore >= config.suspiciousThreshold →
        FraudVerdict.Suspicious(...)

    else →
        FraudVerdict.Authentic(...)
}
```

**Step 5 — Compute `confidence`:**
```
distanceFromNearestBoundary = min(
    abs(combinedFraudScore - config.suspiciousThreshold),
    abs(combinedFraudScore - config.hardRejectThreshold)
)
confidence = (0.5f + distanceFromNearestBoundary * 1.5f).coerceIn(0.5f, 0.99f)
```

**Step 6 — Build `auditLog`:**
Create one string per check:
- `"[Quality] blur=${blurVariance} brightness=${meanBrightness}"`
- `"[AntiSpoof] motionScore=${motionScore} passed=${passed}"`
- `"[L1][${signalName}] raw=${rawScore} normalized=${normalizedScore} weight=${weight} contrib=${weightedContribution}"`
- `"[L2][ML] logit=${rawLogit} probabilityReal=${probabilityReal} inferenceMs=${inferenceMs}"`
- `"[L3][CRNN] vinConfidence=${meanVinConfidence} fraudContrib=${fraudContribution}"`
- `"[FINAL] score=${combinedFraudScore} confidence=${confidence} verdict=${verdictType}"`

**Step 7 — Determine `recommendedAction`** (for `Suspicious` verdict):
```
when (detectedSource) {
    FraudSource.SCREEN → "Move away from screens and retake the photo"
    FraudSource.PRINTED_PAPER → "Photograph the VIN directly on the vehicle"
    FraudSource.PHOTOCOPY → "Photograph the original VIN plate on the vehicle"
    else → "Ensure good lighting and photograph directly from the vehicle"
}
```

---

## 15. Fraud Detection Pipeline Orchestrator

### 15.1 `ImagePreprocessor.kt`

**Package:** `fraud.pipeline`

**Purpose:** Converts any input `Bitmap` into a `ProcessedImage` with all required variants pre-computed.

**Constructor parameters:**
- `config: FraudConfig`

**Method — `preprocess(bitmap: Bitmap): ProcessedImage?`:**

Step-by-step logic:
1. Validate `bitmap` is not recycled — if recycled return null
2. Validate resolution — if `width < config.minImageWidth || height < config.minImageHeight` return null
3. **Create `rgbBitmap224`:** `Bitmap.createScaledBitmap(bitmap, 224, 224, true)` — ensure `ARGB_8888` config
4. **Create `bgrMatFull`:**
   - Create `Mat()` and call `Utils.bitmapToMat(bitmap, rgbaMat)` — this gives RGBA
   - `Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)`
   - Release `rgbaMat`
5. **Create `grayMatFull`:**
   - `Imgproc.cvtColor(bgrMat, grayMat, Imgproc.COLOR_BGR2GRAY)`
6. **Create `grayByteBuffer32x128`:**
   - Scale gray image: `Imgproc.resize(grayMat, smallGray, Size(128.0, 32.0), 0.0, 0.0, Imgproc.INTER_AREA)`
   - Allocate `ByteBuffer.allocateDirect(1 * 32 * 128 * 4)` in native order
   - Iterate all 32×128 pixels: get value, normalize to [0, 1] by dividing by 255f, put float into buffer
   - Rewind buffer
   - Release `smallGray`
7. Return `ProcessedImage(originalBitmap = bitmap, rgbBitmap224, grayByteBuffer32x128, bgrMatFull, grayMatFull, bitmap.width, bitmap.height)`

---

### 15.2 `FraudPipeline.kt`

**Package:** `fraud.pipeline`

**Purpose:** Runs all layers in order with early-exit capability.

**Constructor parameters:**
- `qualityGate: ImageQualityGate`
- `antiSpoofGuard: AntiSpoofGuard`
- `heuristicsEngine: HeuristicsEngine`
- `fraudClassifier: FraudClassifier`
- `vinConfidenceBridge: VinConfidenceBridge`
- `scoreFusionEngine: ScoreFusionEngine`
- `imagePreprocessor: ImagePreprocessor`
- `config: FraudConfig`

**Method — `suspend fun execute(bitmap: Bitmap): FraudVerdict`:**

All heavy work inside `withContext(Dispatchers.Default)`.

Detailed step-by-step logic:

**Step 1 — Start timing:**
`val startTime = System.currentTimeMillis()`

**Step 2 — Preprocess:**
```
val processedImage = imagePreprocessor.preprocess(bitmap)
    ?: return FraudVerdict.Unprocessable(
        unprocessableReason = "Image preprocessing failed",
        qualityResult = null,
        fraudScore = 0f,
        confidence = 0f,
        processingTimeMs = elapsed(),
        auditLog = listOf("Preprocessing returned null"),
        timestamp = System.currentTimeMillis()
    )
```

**Step 3 — Quality Gate:**
```
val qualityResult = qualityGate.check(processedImage)
if (!qualityResult.isAcceptable) {
    processedImage.release()
    return FraudVerdict.Unprocessable(
        unprocessableReason = qualityResult.rejectReason ?: "Quality check failed",
        qualityResult = qualityResult,
        ...
    )
}
```

**Step 4 — Anti-Spoof Check:**
```
val antiSpoofResult = antiSpoofGuard.addFrameAndCheck(processedImage.grayMatFull)
if (!antiSpoofResult.passed) {
    processedImage.release()
    return FraudVerdict.Rejected(
        rejectReason = RejectReason.NO_CAMERA_MOTION,
        dominantSignal = "motion_check",
        fraudScore = 0.85f,
        confidence = 0.90f,
        ...
    )
}
```

**Step 5 — Layer 1 Heuristics:**
```
val layer1Result = heuristicsEngine.analyze(processedImage)
if (layer1Result is LayerResult.HardReject) {
    processedImage.release()
    return scoreFusionEngine.buildHardRejectVerdict(layer1Result, elapsed())
}
val layer1Score = (layer1Result as LayerResult.Pass).score
val heuristicSignals = layer1Result.signals
```

**Step 6 — Layer 2 ML Classifier:**
```
val classifierOutput = fraudClassifier.classify(processedImage)
val layer2Score = classifierOutput.probabilityFake
if (layer2Score > config.mlHardRejectProbability) {
    processedImage.release()
    return scoreFusionEngine.buildMlHardRejectVerdict(classifierOutput, elapsed())
}
```

**Step 7 — Layer 3 CRNN Bridge:**
```
val layer3Score = vinConfidenceBridge.computeFraudContribution(processedImage)
```

**Step 8 — Fuse and return:**
```
processedImage.release()
return scoreFusionEngine.fuse(
    layer1Score, layer2Score, layer3Score,
    heuristicSignals, classifierOutput, layer3Score,
    config, elapsed()
)
```

**Step 9 — Wrap entire method in `try/catch`:**
If any unhandled exception occurs: log it, release `processedImage` if not null, return `FraudVerdict.Unprocessable(unprocessableReason = "Internal error: ${e.message}", ...)`.

---

## 16. CameraX Frame Analyzer

### 16.1 `FraudFrameAnalyzer.kt`

**Package:** `fraud.camera`

**Implements:** `ImageAnalysis.Analyzer` (from CameraX) AND `FrameAnalyzerContract`

**Purpose:** Bridges the CameraX camera feed into the fraud pipeline. Handles frame skipping, `ImageProxy` → `Bitmap` conversion, coroutine dispatching, and result callback delivery.

**Constructor parameters:**
- `fraudPipeline: FraudPipeline`
- `coroutineScope: CoroutineScope` — injected from ViewModel scope
- `config: FraudConfig`

**Internal state:**
- `private var frameCounter: Int = 0`
- `private var resultCallback: ((FraudVerdict) -> Unit)? = null`
- `private var frameSkipRate: Int = config.frameSkipRate`

**`setResultCallback(callback: (FraudVerdict) -> Unit)`:** stores callback reference

**`setFrameSkipRate(everyNthFrame: Int)`:** updates `frameSkipRate`

**`analyze(image: ImageProxy)` — CameraX callback (called on analysis thread):**

Step-by-step logic:
1. Increment `frameCounter`
2. If `frameCounter % frameSkipRate != 0`:
   - Call `image.close()` — MANDATORY or camera will stall
   - Return immediately — do NOT process this frame
3. Convert `ImageProxy` → `Bitmap`:
   - Use `image.toBitmap()` extension (available in CameraX 1.3+) OR manual `YUV_420_888 → Bitmap` conversion
   - Handle rotation: `image.imageInfo.rotationDegrees` — apply rotation to bitmap using `Matrix`
4. Close `image` immediately after conversion: `image.close()`
5. Launch coroutine: `coroutineScope.launch(Dispatchers.Default) { ... }`
   - Inside: call `fraudPipeline.execute(bitmap)`
   - On result: switch to main thread `withContext(Dispatchers.Main) { resultCallback?.invoke(verdict) }`
   - Wrap in `try/catch` — log any exception, do NOT propagate
6. **Critical note for agent:** `image.close()` must ALWAYS be called, even if an exception occurs during bitmap conversion. Use `try/finally`.

**ImageProxy → Bitmap conversion detail:**
- CameraX provides `imageProxy.toBitmap()` as an extension function if using `camera-core 1.3.x`
- If for any reason this is unavailable, the agent must implement manual YUV→RGB conversion using `ImageProxy.planes` directly
- After conversion, check if the resulting bitmap needs rotation correction using `image.imageInfo.rotationDegrees`. If `rotationDegrees != 0`, apply a Matrix rotation and create a new rotated bitmap, then recycle the unrotated one.

---

## 17. Public Facade — FraudDetectionModule

### 17.1 `FraudDetectionModule.kt`

**Package:** `fraud`

**Implements:** `FraudDetector`

**Visibility:** `public` — this is the only public class in the entire `fraud` package

**Constructor parameters:**
- `context: Context` — use Application context, not Activity context

**Internal state:**
- `private var fraudPipeline: FraudPipeline? = null`
- `private var fraudClassifier: FraudClassifier? = null`
- `private var fraudFrameAnalyzer: FraudFrameAnalyzer? = null`
- `private var antiSpoofGuard: AntiSpoofGuard? = null`
- `private var _isReady: Boolean = false`
- `private var currentConfig: FraudConfig = FraudConfig.default()`

**`warmUp()` — suspend fun:**

Full initialization sequence (must run on `Dispatchers.IO` for file I/O):
1. Create `currentConfig = FraudConfig.default()`
2. Create `imagePreprocessor = ImagePreprocessor(currentConfig)`
3. Create `blurDetector = BlurDetector()`
4. Create `brightnessAnalyzer = BrightnessAnalyzer()`
5. Create `qualityGate = ImageQualityGate(blurDetector, brightnessAnalyzer, currentConfig)`
6. Create `motionChecker = FrameMotionChecker()`
7. Create `antiSpoofGuard = AntiSpoofGuard(motionChecker, currentConfig)`
8. Create `heuristicsEngine = HeuristicsEngine(currentConfig)`
9. Create `fraudModelLoader = FraudModelLoader(context)`
10. Create `fraudClassifier = FraudClassifier(context, currentConfig, fraudModelLoader)`
11. Await `fraudClassifier.loadModel()` — this is where the TFLite model is loaded from assets
12. **VinOcrEngine integration:**
    - If `VinOcrEngine` is already instantiated by the application (check via Application class or DI), use that instance
    - If not: create a new `VinOcrEngine(context)` — the fraud module owns its lifecycle
    - Create `vinConfidenceBridge = VinConfidenceBridge(vinOcrEngine, currentConfig)`
13. Create `scoreFusionEngine = ScoreFusionEngine()`
14. Create `fraudPipeline = FraudPipeline(qualityGate, antiSpoofGuard, heuristicsEngine, fraudClassifier, vinConfidenceBridge, scoreFusionEngine, imagePreprocessor, currentConfig)`
15. Set `_isReady = true`
16. Log initialization: `Log.d("FraudDetectionModule", "Initialized in ${elapsed}ms")`

Wrap the entire sequence in `try/catch(e: Exception)` — if any step fails, set `_isReady = false`, log the error, and rethrow as `FraudModuleInitException`.

**`analyze(bitmap: Bitmap)` — suspend fun:**
```
check(isReady) { "Module not ready. Call warmUp() first." }
return fraudPipeline!!.execute(bitmap)
```

**`analyzeFrame(imageProxy: ImageProxy)` — suspend fun:**
```
check(isReady) { "Module not ready. Call warmUp() first." }
return fraudPipeline!!.execute(imageProxy.toBitmap())
    .also { imageProxy.close() }
```

**`release()`:**
1. `antiSpoofGuard?.reset()`
2. `fraudClassifier?.releaseModel()`
3. Set all references to null
4. Set `_isReady = false`

**`updateConfig(config: FraudConfig)`:**
- Store the new config
- Re-propagate to `antiSpoofGuard`, `heuristicsEngine`, `qualityGate` (each must have a `updateConfig()` method or be re-created)
- Note: Do NOT re-load TFLite model — only thresholds change

**`isReady` property:** returns `_isReady`

**`createFrameAnalyzer(coroutineScope: CoroutineScope): FraudFrameAnalyzer`:**
```
check(isReady) { "Module not ready. Call warmUp() first." }
return FraudFrameAnalyzer(fraudPipeline!!, coroutineScope, currentConfig)
    .also { fraudFrameAnalyzer = it }
```
The ViewModel should call this after `warmUp()` to obtain the `ImageAnalysis.Analyzer` to pass to CameraX.

---

### 17.2 Expected ViewModel Usage Pattern

The agent must add this as a KDoc comment block at the top of `FraudDetectionModule.kt`:

```
USAGE FROM VIEWMODEL:

private val fraudModule = FraudDetectionModule(application)
private var cameraProvider: ProcessCameraProvider? = null

init {
    viewModelScope.launch {
        fraudModule.warmUp()
        setupCamera()
    }
}

private fun setupCamera() {
    val frameAnalyzer = fraudModule.createFrameAnalyzer(viewModelScope)
    frameAnalyzer.setResultCallback { verdict ->
        // verdict delivered on Main thread
        _fraudState.value = verdict
    }
    val imageAnalysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
        .also { it.setAnalyzer(cameraExecutor, frameAnalyzer) }
    // bind imageAnalysis to your camera lifecycle
}

override fun onCleared() {
    fraudModule.release()
    super.onCleared()
}
```

---

## 18. Threading & Coroutines Contract

| Operation | Dispatcher | Mandatory? |
|---|---|---|
| `warmUp()` | `Dispatchers.IO` | Yes — file I/O |
| `ImagePreprocessor.preprocess()` | `Dispatchers.Default` | Yes — CPU bitmap ops |
| `ImageQualityGate.check()` | `Dispatchers.Default` | Yes — CPU OpenCV |
| `AntiSpoofGuard.addFrameAndCheck()` | `Dispatchers.Default` | Yes — CPU OpenCV |
| All 7 `*Analyzer.analyze()` | `Dispatchers.Default` | Yes — CPU OpenCV FFT/DCT |
| `FraudClassifier.classify()` | `Dispatchers.Default` | Yes — TFLite inference |
| `ScoreFusionEngine.fuse()` | `Dispatchers.Default` | Yes — pure computation |
| `FraudFrameAnalyzer` result callback | `Dispatchers.Main` | Yes — UI update |
| `image.close()` after ImageProxy conversion | Same thread as `analyze()` | Yes — must not delay |

**Rules for agent:**
1. Every `suspend fun` inside the pipeline must wrap its body in `withContext(Dispatchers.Default)` — this makes them safe to call from any dispatcher
2. `Dispatchers.Main.immediate` is NOT used — all work stays off main thread until the callback
3. Use `coroutineScope.launch` inside `FraudFrameAnalyzer` — never `GlobalScope`
4. Cancellation: if the ViewModel is cleared while inference is in progress, the coroutine is cancelled automatically because it uses `viewModelScope`

---

## 19. Memory Management Rules

OpenCV `Mat` objects allocate native (C++) memory that is NOT managed by the JVM garbage collector. Failing to release them causes native memory leaks that crash the app with `OutOfMemoryError` in native heap.

**Rules the agent must follow without exception:**

| Rule | Where Applied |
|---|---|
| Every Mat created must have a paired `.release()` call | All `*Analyzer.kt` files |
| All intermediate Mats in a method must be released before return — even on early return | All `*Analyzer.kt` files |
| `ProcessedImage.release()` must be called by `FraudPipeline` after pipeline completes | `FraudPipeline.kt` |
| `ProcessedImage.release()` must also be called on early-exit paths | All early-exit returns in `FraudPipeline.kt` |
| `AntiSpoofGuard` frame buffer Mats must be released when evicted AND in `reset()` | `AntiSpoofGuard.kt` |
| Mats cloned for the anti-spoof buffer must use `.clone()`, not reference copy | `AntiSpoofGuard.kt` |
| Do not store Mat references in fields unless explicitly lifecycle-managed | All files |
| Scaled/resized intermediate Mats inside `ImagePreprocessor` must be released | `ImagePreprocessor.kt` |

---

## 20. Error Handling Strategy

### Custom Exception Classes

Define in `fraud/` package:

| Exception | When Thrown | Caught By |
|---|---|---|
| `FraudModelNotFoundException` | `vin_fraud_detector.tflite` missing from assets | `FraudDetectionModule.warmUp()` → rethrows as `FraudModuleInitException` |
| `FraudModuleInitException` | Any failure during `warmUp()` | ViewModel — user sees "Scanner unavailable" |
| `FraudInferenceException` | TFLite `interpreter.run()` throws | `FraudClassifier.classify()` → returns `ClassifierOutput` with `probabilityReal = 0.5f` (neutral) |

### No-Throw Contract

Every `suspend fun` in the fraud package must guarantee it does not propagate exceptions to its caller. Instead:
- Heuristic analyzer exceptions → return zero-score `HeuristicSignalResult` with `diagnosticMetadata["error"] = e.message`
- Classifier exceptions → `Log.e("FraudClassifier", ...)`, return neutral output
- Pipeline exceptions → return `FraudVerdict.Unprocessable`
- Only `warmUp()` is allowed to throw — the ViewModel must handle it

### Logging Convention

All log tags follow the pattern `"VinFraud.[ClassName]"`:
- `"VinFraud.MoireFftAnalyzer"`
- `"VinFraud.FraudClassifier"`
- `"VinFraud.FraudPipeline"`

Use `Log.d` for normal flow, `Log.w` for degraded-mode fallbacks, `Log.e` for errors with exception.

---

## 21. Configuration Reference

### `FraudConfig.default()` — Production Calibrated Values

| Parameter | Value | Rationale |
|---|---|---|
| `frameSkipRate` | `3` | Process every 3rd frame = ~10fps analysis at 30fps camera |
| `antiSpoofFrameBufferSize` | `5` | 5 frames at 10fps = 0.5 seconds of motion history |
| `minMotionScore` | `0.018f` | Natural hand tremor averages ~0.03; static image ≈ 0.001 |
| `minImageWidth` | `200` | Below this, VIN characters are not distinguishable |
| `minImageHeight` | `80` | Same |
| `minBlurVariance` | `90.0` | Laplacian variance — calibrated on test device in poor lighting |
| `minBrightness` | `25f` | Very dark frames are noise, not images |
| `maxBrightness` | `245f` | Overexposed = washed out, unanalyzable |
| `hardRejectThreshold` | `0.75f` | Combined score above this = definite fraud |
| `suspiciousThreshold` | `0.48f` | Above this = ask for manual review |
| `moireHardRejectScore` | `0.82f` | FFT alone at this level = screen, no doubt |
| `halftoneHardRejectScore` | `0.78f` | Halftone at this level = print, no doubt |
| `mlHardRejectProbability` | `0.93f` | ML above 93% fake = skip CRNN |
| `layer1Weight` | `0.35f` | Heuristics: strong at known patterns |
| `layer2Weight` | `0.50f` | ML: strongest overall signal |
| `layer3Weight` | `0.15f` | CRNN: supporting signal, low weight |
| `minVinConfidenceForReal` | `0.55f` | Average char confidence below this = suspicious |
| `numTfliteThreads` | `4` | Optimal for Snapdragon 6xx (4 efficiency cores) |
| `enableGpuDelegate` | `false` | GPU delegate init sometimes fails on mid-range; stable CPU is preferred |

### Layer 1 Signal Weights (must sum exactly to 1.0)

| Signal | Weight | Primary Fraud Type Detected |
|---|---|---|
| `moire_fft` | `0.28f` | Screen |
| `color_channel_imbalance` | `0.22f` | Screen |
| `jpeg_ghost` | `0.18f` | Photo-of-photo |
| `edge_density` | `0.12f` | Photocopy / screen |
| `reflection` (inverted) | `0.08f` | Real surface absence |
| `texture` (inverted) | `0.07f` | Real surface absence |
| `halftone_frequency` | `0.05f` | Print |
| **Total** | **1.00f** | |

---

## 22. Complete Data Flow

```
CameraX stream
      │
      │ every frame
      ▼
FraudFrameAnalyzer.analyze(ImageProxy)
      │
      │ skip if frameCounter % frameSkipRate != 0
      │ close ImageProxy immediately
      │
      ▼ every 3rd frame
Convert ImageProxy → Bitmap (with rotation correction)
      │
      ▼
coroutineScope.launch(Dispatchers.Default)
      │
      ▼
FraudPipeline.execute(Bitmap)
      │
      ├─► ImagePreprocessor.preprocess()
      │     └─► ProcessedImage {
      │           rgbBitmap224, grayByteBuffer32x128,
      │           bgrMatFull, grayMatFull, original
      │         }
      │
      ├─► ImageQualityGate.check(processedImage)
      │     ├─► BlurDetector.computeVariance(grayMat)
      │     └─► BrightnessAnalyzer.computeMean(grayMat)
      │     IF FAIL → FraudVerdict.Unprocessable ──────────────────────────►
      │
      ├─► AntiSpoofGuard.addFrameAndCheck(grayMat)
      │     └─► FrameMotionChecker (rolling 5-frame buffer)
      │     IF STATIC → FraudVerdict.Rejected(NO_CAMERA_MOTION) ─────────►
      │
      ├─► HeuristicsEngine.analyze(processedImage)          [Layer 1 ~3ms]
      │     ├─► MoireFftAnalyzer        → score 0.0–1.0
      │     ├─► ColorChannelAnalyzer    → score 0.0–1.0
      │     ├─► JpegGhostAnalyzer       → score 0.0–1.0
      │     ├─► EdgeDensityAnalyzer     → score 0.0–1.0
      │     ├─► ReflectionAnalyzer      → score 0.0–1.0 (inverted)
      │     ├─► TextureAnalyzer         → score 0.0–1.0 (inverted)
      │     └─► HalftoneAnalyzer        → score 0.0–1.0
      │     IF HARD REJECT → FraudVerdict.Rejected ────────────────────────►
      │     layer1Score = weighted_sum(all signals)
      │
      ├─► FraudClassifier.classify(processedImage)          [Layer 2 ~8ms]
      │     TFLite MobileNetV2 INT8
      │     Input: rgbBitmap224 → [1,224,224,3] normalized float32
      │     Output: [1,1] logit → sigmoid → probabilityReal
      │     IF ML > 0.93 fake → FraudVerdict.Rejected ───────────────────►
      │     layer2Score = probabilityFake
      │
      ├─► VinConfidenceBridge.computeFraudContribution()    [Layer 3 ~0ms]
      │     Reuses existing VinOcrEngine
      │     Input: grayByteBuffer32x128
      │     low VIN char confidence → higher fraud contribution
      │     layer3Score = fraudContribution
      │
      └─► ScoreFusionEngine.fuse(l1, l2, l3, signals, output, vinConf, config)
            combined = l1×0.35 + l2×0.50 + l3×0.15
                │
                ├── >= 0.75 → FraudVerdict.Rejected(reason, source, signals, auditLog)
                ├── >= 0.48 → FraudVerdict.Suspicious(reasons, action, auditLog)
                └── <  0.48 → FraudVerdict.Authentic(scores, signals, auditLog)
                      │
                      ▼
            withContext(Dispatchers.Main)
            resultCallback.invoke(verdict)
                      │
                      ▼
            ViewModel._fraudState.value = verdict
                      │
                      ▼
            UI renders result
```

---

## 23. Implementation Order for Agent

The agent `firebender` must implement files in this exact sequence to avoid compilation errors from missing types:

### Phase 1 — Model Classes (zero dependencies)
1. `fraud/model/FraudSource.kt`
2. `fraud/model/RejectReason.kt`
3. `fraud/model/FraudConfig.kt`
4. `fraud/model/ImageQualityResult.kt`
5. `fraud/model/AntiSpoofResult.kt`
6. `fraud/model/HeuristicSignalResult.kt`
7. `fraud/model/LayerResult.kt`
8. `fraud/model/ProcessedImage.kt` — add `fun release()` method
9. `fraud/model/FraudVerdict.kt` — sealed class

### Phase 2 — Contracts (depends only on model classes)
10. `fraud/contracts/ImageQualityChecker.kt`
11. `fraud/contracts/HeuristicSignalAnalyzer.kt`
12. `fraud/contracts/ImageClassifier.kt`
13. `fraud/contracts/AntiSpoofChecker.kt`
14. `fraud/contracts/ScoreFuser.kt`
15. `fraud/contracts/FrameAnalyzerContract.kt`
16. `fraud/contracts/FraudDetector.kt`

### Phase 3 — Quality Gate
17. `fraud/quality/BlurDetector.kt`
18. `fraud/quality/BrightnessAnalyzer.kt`
19. `fraud/quality/ImageQualityGate.kt`

### Phase 4 — Anti-Spoof
20. `fraud/antispoof/FrameMotionChecker.kt`
21. `fraud/antispoof/AntiSpoofGuard.kt`

### Phase 5 — Heuristic Analyzers (all independent)
22. `fraud/heuristics/MoireFftAnalyzer.kt`
23. `fraud/heuristics/ColorChannelAnalyzer.kt`
24. `fraud/heuristics/JpegGhostAnalyzer.kt`
25. `fraud/heuristics/EdgeDensityAnalyzer.kt`
26. `fraud/heuristics/ReflectionAnalyzer.kt`
27. `fraud/heuristics/TextureAnalyzer.kt`
28. `fraud/heuristics/HalftoneAnalyzer.kt`
29. `fraud/heuristics/HeuristicsEngine.kt`

### Phase 6 — ML Classifier
30. `fraud/classifier/FraudModelLoader.kt`
31. `fraud/classifier/FraudClassifier.kt`

### Phase 7 — CRNN Bridge
32. `fraud/bridge/VinConfidenceBridge.kt`

### Phase 8 — Fusion
33. `fraud/fusion/ScoreFusionEngine.kt`

### Phase 9 — Pipeline
34. `fraud/pipeline/ImagePreprocessor.kt`
35. `fraud/pipeline/FraudPipeline.kt`

### Phase 10 — CameraX
36. `fraud/camera/FraudFrameAnalyzer.kt`

### Phase 11 — Public Facade
37. `fraud/FraudDetectionModule.kt`

### Phase 12 — Project Config
38. Update `gradle/libs.versions.toml` — add all missing versions and libraries
39. Update `app/build.gradle.kts` — add implementations, abiFilters, splits
40. Create or update `Application` subclass — add `OpenCVLoader.initDebug()`
41. Register Application class in `AndroidManifest.xml` if not already present
42. Verify `vin_fraud_detector.tflite` is in `app/src/main/assets/`

---

## 📎 Appendix A — OpenCV Android SDK Method Reference

| Purpose | OpenCV Method | Notes |
|---|---|---|
| Bitmap → RGBA Mat | `Utils.bitmapToMat(bitmap, mat)` | Produces RGBA |
| RGBA → BGR | `Imgproc.cvtColor(rgba, bgr, COLOR_RGBA2BGR)` | |
| BGR → Gray | `Imgproc.cvtColor(bgr, gray, COLOR_BGR2GRAY)` | |
| DFT / FFT | `Core.dft(src, dst, Core.DFT_COMPLEX_OUTPUT)` | |
| FFT Magnitude | `Core.magnitude(real, imag, mag)` | |
| Log scale | `Core.log(mag, mag)` after `Core.add(mag, Scalar(1.0), mag)` | |
| Normalize | `Core.normalize(src, dst, 0.0, 1.0, Core.NORM_MINMAX)` | |
| Count nonzero | `Core.countNonZero(mat)` | |
| Threshold | `Imgproc.threshold(src, dst, thresh, maxVal, type)` | |
| Laplacian | `Imgproc.Laplacian(src, dst, CvType.CV_64F)` | |
| Canny edges | `Imgproc.Canny(src, dst, 80.0, 160.0)` | |
| DCT | `Core.dct(src, dst)` | Input must be CV_32F |
| Mean + Std | `Core.meanStdDev(src, mean, stddev)` | Use `MatOfDouble` |
| Channel split | `Core.split(bgr, channels)` | Returns `List<Mat>` |
| Channel merge | `Core.merge(channels, dst)` | |
| Local blur | `Imgproc.blur(src, dst, Size(5.0, 5.0))` | |
| Gaussian blur | `Imgproc.GaussianBlur(src, dst, Size(5.0, 5.0), 0.0)` | |
| Resize | `Imgproc.resize(src, dst, Size(w, h), 0.0, 0.0, INTER_AREA)` | |
| Draw filled circle | `Imgproc.circle(mat, center, radius, Scalar(0.0), -1)` | -1 = fill |
| Absolute diff | `Core.absdiff(a, b, dst)` | For motion detection |

---

## 📎 Appendix B — APK Size Budget

| Component | Size |
|---|---|
| `vin_fraud_detector.tflite` (MobileNetV2 INT8) | ~1.1 MB |
| `vin_crnn_int8.tflite` (existing CRNN) | ~2.3 MB |
| OpenCV Android native (arm64-v8a only, with ABI split) | ~4.5 MB per-device |
| All Kotlin source (.kt files compiled to DEX) | < 300 KB |
| CameraX libraries | ~500 KB |
| **Per-device download total** | **~8.7 MB** |

---

## 📎 Appendix C — Performance Budget

Target device: Snapdragon 665 (mid-range), 4 threads

| Stage | Target | Notes |
|---|---|---|
| Frame skip check | < 0.1ms | Integer modulo |
| ImageProxy → Bitmap | ~2ms | CameraX built-in |
| Image preprocessing | ~3ms | Bitmap scale + Mat create |
| Quality gate | ~1ms | Simple mean + std |
| Anti-spoof check | ~1ms | Frame diff |
| Layer 1 (all 7 heuristics) | ~3ms | FFT dominates |
| Layer 2 (TFLite INT8) | ~8ms | MobileNetV2 INT8 4-thread |
| Layer 3 (CRNN bridge) | ~0ms | Already ran for OCR |
| Score fusion | < 0.5ms | Pure arithmetic |
| **Total (all layers)** | **~19ms** | Well within 30ms target |
| **Early-exit (Layer 1 hard reject)** | **~10ms** | Saves 9ms on clear fakes |

---

*End of Implementation Plan — Version 2.0*
*For: firebender Android Studio Agent*
*Replaces: full_fraud_detection_plan.md (older), VIN_Fraud_Detection_Android_Plan.md (v1)*
*Language: Kotlin | Min SDK: 24 | Target SDK: 34 | OpenCV: 4.9.0 | TFLite: 2.14.0*
