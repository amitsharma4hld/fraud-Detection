# 🔧 VIN Fraud Detection — Change Log v2.1
**Agent:** `firebender` | **Base Plan:** `VIN_Fraud_Detection_Firebender_v2.md`
**Change Type:** Feature Addition — Two-Level Toggle System

---

## 📋 Table of Contents

1. [What Changed & Why](#1-what-changed--why)
2. [Two-Level Toggle Architecture](#2-two-level-toggle-architecture)
3. [File 1 — SignalToggles.kt (NEW FILE)](#3-file-1--signaltoggleskt-new-file)
4. [File 2 — FraudConfig.kt (UPDATED)](#4-file-2--fraudconfigkt-updated)
5. [File 3 — HeuristicSignalResult.kt (UPDATED)](#5-file-3--heuristicsignalresultkt-updated)
6. [File 4 — HeuristicsEngine.kt (UPDATED)](#6-file-4--heuristicsengine kt-updated)
7. [File 5 — FraudPipeline.kt (UPDATED)](#7-file-5--fraudpipelinekt-updated)
8. [File 6 — ScoreFusionEngine.kt (UPDATED)](#8-file-6--scorefusionenginekt-updated)
9. [File 7 — FraudDetectionModule.kt (MINOR UPDATE)](#9-file-7--frauddetectionmodulekt-minor-update)
10. [Audit Log Changes](#10-audit-log-changes)
11. [Preset Config Reference](#11-preset-config-reference)
12. [Usage Examples](#12-usage-examples)
13. [Implementation Order for Agent](#13-implementation-order-for-agent)

---

## 1. What Changed & Why

### Requirement

> Every individual fraud check and every detection layer must be switchable ON or OFF
> from a single place in the codebase without touching any detection logic.

### Two Changes Removed From v2.0

Point 2 from the previous session is also incorporated here:

- **CRNN / VIN Confidence Bridge removed** from the fraud pipeline entirely.
  `VinConfidenceBridge.kt`, `fraud/bridge/` folder, `layer3Weight`, and all
  `VinOcrEngine` references are deleted from the fraud module. OCR runs
  independently after fraud passes.

### What Stays Unchanged

Every file not listed in this document stays exactly as specified in
`VIN_Fraud_Detection_Firebender_v2.md`. The agent must NOT re-implement
those files — only apply the diffs described here.

---

## 2. Two-Level Toggle Architecture

```
FraudConfig  ← single source of truth
    │
    ├── enableQualityGate          Boolean  ← Layer 0a ON/OFF
    ├── enableAntiSpoof            Boolean  ← Layer 0b ON/OFF
    ├── enableLayer1Heuristics     Boolean  ← Layer 1 ON/OFF
    ├── enableLayer2MlClassifier   Boolean  ← Layer 2 ON/OFF
    │
    └── signalToggles: SignalToggles
            ├── enableMoireFft          Boolean  ← screen FFT check
            ├── enableColorChannel      Boolean  ← screen color check
            ├── enableHalftone          Boolean  ← print dot check
            ├── enableJpegGhost         Boolean  ← photo-of-photo check
            ├── enableEdgeDensity       Boolean  ← photocopy check
            ├── enableReflection        Boolean  ← real surface check
            └── enableTexture           Boolean  ← real surface check
```

### How a Toggle Works at Runtime

```
Toggle OFF  →  analyzer is skipped entirely
            →  HeuristicSignalResult.disabled(name) returned  (zero score)
            →  weighted contribution = 0f
            →  fusion math still works without special-casing
            →  audit log records "status=disabled" for traceability

Toggle ON   →  normal execution path (no change from v2.0)
```

### How Layer Toggle Affects Score Weights

When a layer is disabled its weight drops to zero. The remaining active
layer weight is normalized so the combined score always stays in [0, 1]:

```
effectiveTotal = sum of weights of ENABLED layers only

combined = (l1Score × l1Weight + l2Score × l2Weight) / effectiveTotal

Special case: if ALL layers disabled → combined = 0f → FraudVerdict.Authentic
```

This means **no manual weight editing is needed when toggling layers**.
The math self-corrects.

---

## 3. File 1 — `SignalToggles.kt` (NEW FILE)

**Action:** CREATE this file. It does not exist in v2.0.

**Package:** `fraud.model`

**Full specification:**

### Class: `SignalToggles` (data class)

All fields are `Boolean` with default `true` (all signals enabled).

| Field | Default | Fraud Type It Detects |
|---|---|---|
| `enableMoireFft` | `true` | Screen — pixel grid FFT peaks |
| `enableColorChannel` | `true` | Screen — blue-green backlight bias |
| `enableHalftone` | `true` | Print — ink halftone dot frequency |
| `enableJpegGhost` | `true` | Photo-of-photo — double JPEG compression |
| `enableEdgeDensity` | `true` | Photocopy — unnatural edge uniformity |
| `enableReflection` | `true` | Real surface absent — no specular highlight |
| `enableTexture` | `true` | Real surface absent — flat micro-texture |

### Companion Object Presets

The companion object must contain these named preset factory functions.
Each one is a convenience shortcut so the caller never has to specify
individual booleans unless they need a custom mix.

---

**`fun allEnabled(): SignalToggles`**
- Returns `SignalToggles()` — all defaults = all true
- Use case: production default

---

**`fun allDisabled(): SignalToggles`**
- All fields = `false`
- Use case: debug mode — Layer 1 runs but contributes zero score

---

**`fun screenDetectionOnly(): SignalToggles`**
- `enableMoireFft = true`
- `enableColorChannel = true`
- All others = `false`
- Use case: controlled indoor environment with no printers or photocopiers

---

**`fun printDetectionOnly(): SignalToggles`**
- `enableHalftone = true`
- `enableJpegGhost = true`
- `enableEdgeDensity = true`
- All others = `false`
- Use case: environment where screens are not a concern

---

**`fun realSurfaceSignalsOnly(): SignalToggles`**
- `enableReflection = true`
- `enableTexture = true`
- All others = `false`
- Use case: when only positive real-surface confirmation is needed

---

**`fun noRealSurfaceSignals(): SignalToggles`**
- `enableReflection = false`
- `enableTexture = false`
- All other fields = `true`
- Use case: indoor low-light environment where specular checks are unreliable

---

## 4. File 2 — `FraudConfig.kt` (UPDATED)

**Action:** REPLACE the entire `FraudConfig.kt` from v2.0 with this specification.

**Package:** `fraud.model`

### Class: `FraudConfig` (data class)

All fields listed below in their exact grouping order. Grouping is enforced
by block comments inside the class body — the agent must include these
comments verbatim as they serve as inline documentation for `firebender`
and future developers.

---

#### Block 1 — Layer ON/OFF Switches

| Field | Type | Default | Description |
|---|---|---|---|
| `enableQualityGate` | Boolean | `true` | Blur + brightness pre-check before any fraud layer |
| `enableAntiSpoof` | Boolean | `true` | Motion check across frames. Set false for gallery images |
| `enableLayer1Heuristics` | Boolean | `true` | All 7 OpenCV signal checks |
| `enableLayer2MlClassifier` | Boolean | `true` | TFLite MobileNetV2 binary classifier |

---

#### Block 2 — Signal-Level ON/OFF Switches

| Field | Type | Default | Description |
|---|---|---|---|
| `signalToggles` | SignalToggles | `SignalToggles.allEnabled()` | Controls each individual OpenCV check inside Layer 1 |

---

#### Block 3 — Score Weights

| Field | Type | Default | Description |
|---|---|---|---|
| `layer1Weight` | Float | `0.40f` | Layer 1 contribution. Auto-normalized at runtime if layer disabled |
| `layer2Weight` | Float | `0.60f` | Layer 2 contribution. Auto-normalized at runtime if layer disabled |

**Rule:** `layer1Weight + layer2Weight` should equal `1.0f` in the default
case. When a layer is disabled the fusion engine normalizes automatically —
the developer does NOT need to manually adjust weights when toggling layers.

---

#### Block 4 — Decision Thresholds

| Field | Type | Default | Description |
|---|---|---|---|
| `hardRejectThreshold` | Float | `0.75f` | Combined score at or above this → `FraudVerdict.Rejected` |
| `suspiciousThreshold` | Float | `0.48f` | Combined score at or above this → `FraudVerdict.Suspicious` |
| `moireHardRejectScore` | Float | `0.82f` | Moiré FFT score alone at or above this → immediate Layer 1 hard reject |
| `halftoneHardRejectScore` | Float | `0.78f` | Halftone score alone at or above this → immediate Layer 1 hard reject |
| `mlHardRejectProbability` | Float | `0.93f` | ML fake probability at or above this → immediate Layer 2 hard reject |

---

#### Block 5 — Quality Gate Thresholds

| Field | Type | Default | Description |
|---|---|---|---|
| `minImageWidth` | Int | `200` | Frame rejected below this width |
| `minImageHeight` | Int | `80` | Frame rejected below this height |
| `minBlurVariance` | Double | `90.0` | Laplacian variance minimum — below = too blurry |
| `minBrightness` | Float | `25f` | Mean pixel value minimum — below = too dark |
| `maxBrightness` | Float | `245f` | Mean pixel value maximum — above = overexposed |

---

#### Block 6 — Anti-Spoof Thresholds

| Field | Type | Default | Description |
|---|---|---|---|
| `frameSkipRate` | Int | `3` | Analyze every Nth frame from camera stream |
| `antiSpoofFrameBufferSize` | Int | `5` | Number of frames in motion history buffer |
| `minMotionScore` | Float | `0.018f` | Average frame-to-frame motion below this → static image |

---

#### Block 7 — TFLite Runtime Options

| Field | Type | Default | Description |
|---|---|---|---|
| `numTfliteThreads` | Int | `4` | CPU threads for TFLite inference |
| `enableGpuDelegate` | Boolean | `false` | GPU acceleration — false for stability on mid-range devices |

---

### Companion Object Presets for `FraudConfig`

Each preset is a named factory function. These are the layer-level presets.
Signal-level presets live in `SignalToggles` companion object.

---

**`fun default(): FraudConfig`**
- Returns `FraudConfig()` — all defaults
- All layers ON, all signals ON
- Use case: production

---

**`fun heuristicsOnly(): FraudConfig`**
- `enableLayer2MlClassifier = false`
- `layer1Weight = 1.00f`
- `layer2Weight = 0.00f`
- All other fields = default
- Use case: device without enough RAM for TFLite, or testing Layer 1 in isolation

---

**`fun mlClassifierOnly(): FraudConfig`**
- `enableLayer1Heuristics = false`
- `layer1Weight = 0.00f`
- `layer2Weight = 1.00f`
- All other fields = default
- Use case: testing Layer 2 in isolation, or when OpenCV unavailable

---

**`fun singleImageMode(): FraudConfig`**
- `enableAntiSpoof = false`
- All other fields = default
- Use case: user picks image from gallery (no camera stream, no motion data)

---

**`fun qualityGateOnly(): FraudConfig`**
- `enableAntiSpoof = false`
- `enableLayer1Heuristics = false`
- `enableLayer2MlClassifier = false`
- All other fields = default
- Use case: pure image quality validation without fraud scoring

---

**`fun debugBypassAll(): FraudConfig`**
- `enableQualityGate = false`
- `enableAntiSpoof = false`
- `enableLayer1Heuristics = false`
- `enableLayer2MlClassifier = false`
- Use case: debug mode where every image must pass to test downstream VIN OCR

---

## 5. File 3 — `HeuristicSignalResult.kt` (UPDATED)

**Action:** ADD a `companion object` to the existing `HeuristicSignalResult`
data class. Do not change any existing fields.

**Package:** `fraud.model`

### Addition — Companion Object

Add this companion object inside the `HeuristicSignalResult` data class body:

```
companion object {

    /**
     * Returns a zeroed-out HeuristicSignalResult for a disabled signal.
     *
     * Purpose: allows HeuristicsEngine to skip the analyzer but still
     * return a result object so the fusion math requires no null checks
     * or special-casing for disabled signals.
     *
     * The diagnosticMetadata entry "status=disabled" makes it visible
     * in the audit log that this signal was intentionally skipped.
     */
    fun disabled(signalName: String): HeuristicSignalResult {
        return HeuristicSignalResult(
            signalName            = signalName,
            rawScore              = 0.0,
            normalizedScore       = 0f,
            triggered             = false,
            weight                = 0f,
            weightedContribution  = 0f,
            diagnosticMetadata    = mapOf("status" to "disabled"),
        )
    }
}
```

**Why this approach:**
- Fusion engine iterates the signal list without needing to check for
  nulls or skip logic
- Audit log automatically records which signals were disabled
- If a signal is re-enabled later, zero code changes in fusion or pipeline

---

## 6. File 4 — `HeuristicsEngine.kt` (UPDATED)

**Action:** UPDATE the `analyze()` method. Constructor and initializer
block stay unchanged.

**Package:** `fraud.heuristics`

### Updated `analyze()` Method — Full Specification

The method signature does not change:
`fun analyze(processedImage: ProcessedImage): LayerResult`

**Replace the existing analyzer-call block** with the following toggle-aware pattern.
Apply this same pattern for all 7 analyzers:

---

#### Pattern for each analyzer call

For each of the 7 analyzers, the engine checks the corresponding toggle
from `config.signalToggles` before calling the analyzer:

- If the toggle is `true` → run the analyzer normally (same as v2.0)
- If the toggle is `false` → return `HeuristicSignalResult.disabled(signalName)` immediately, skip the analyzer entirely

---

#### Toggle-to-Analyzer Mapping

| Toggle Field | Analyzer Called | Signal Name String |
|---|---|---|
| `signalToggles.enableMoireFft` | `moireFftAnalyzer.analyze(processedImage)` | `"moire_fft"` |
| `signalToggles.enableColorChannel` | `colorChannelAnalyzer.analyze(processedImage)` | `"color_channel_imbalance"` |
| `signalToggles.enableHalftone` | `halftoneAnalyzer.analyze(processedImage)` | `"halftone_frequency"` |
| `signalToggles.enableJpegGhost` | `jpegGhostAnalyzer.analyze(processedImage)` | `"jpeg_ghost"` |
| `signalToggles.enableEdgeDensity` | `edgeDensityAnalyzer.analyze(processedImage)` | `"edge_density"` |
| `signalToggles.enableReflection` | `reflectionAnalyzer.analyze(processedImage)` | `"specular_reflection"` |
| `signalToggles.enableTexture` | `textureAnalyzer.analyze(processedImage)` | `"surface_texture"` |

---

#### Hard-Reject Check Rule for Disabled Signals

A disabled signal's result has `triggered = false` and `normalizedScore = 0f`.
The existing hard-reject check in the engine:

```
if (analyzer.canHardReject() && result.triggered && result.normalizedScore >= threshold)
```

This condition is naturally `false` for a disabled signal because `triggered = false`.
**No special-casing needed** — the hard-reject logic works unchanged.

---

#### Weighted Score Computation for Disabled Signals

A disabled signal has `weightedContribution = 0f`.
The combined score sum:

```
combinedScore = signalResults.sumOf { it.weightedContribution.toDouble() }.toFloat()
```

Disabled signals contribute `0f` — mathematically correct. No change to
this line required.

---

#### Weight Consistency Warning

Keep the existing weight-sum validation log warning. It must now log
only the sum of weights of **enabled** signals:

```
val enabledWeightSum = signalResults
    .filter { it.diagnosticMetadata["status"] != "disabled" }
    .sumOf { it.weight.toDouble() }
    .toFloat()

if (abs(enabledWeightSum - 1.0f) > 0.01f) {
    Log.w("VinFraud.HeuristicsEngine",
        "Enabled signal weights sum to $enabledWeightSum, not 1.0. " +
        "Review SignalToggles configuration.")
}
```

This warning fires if the developer toggles off a signal but forgets
that the remaining enabled weights no longer sum to 1.0. It is advisory
only — the fusion engine normalizes weights automatically. But it helps
catch unintended configurations during development.

---

## 7. File 5 — `FraudPipeline.kt` (UPDATED)

**Action:** UPDATE the `execute()` method. Constructor and field
declarations stay unchanged.

**Package:** `fraud.pipeline`

### Removed Items (from v2.0 — CRNN removal)

Delete the following from the constructor parameters and `execute()` body:
- `vinConfidenceBridge: VinConfidenceBridge` — remove constructor parameter
- Step 7 (Layer 3 CRNN bridge call) — remove entirely
- `layer3Score` variable — remove
- Layer 3 audit log entry — remove

The constructor after removal has these parameters only:
- `qualityGate: ImageQualityGate`
- `antiSpoofGuard: AntiSpoofGuard`
- `heuristicsEngine: HeuristicsEngine`
- `fraudClassifier: FraudClassifier`
- `scoreFusionEngine: ScoreFusionEngine`
- `imagePreprocessor: ImagePreprocessor`
- `config: FraudConfig`

---

### Updated `execute()` Method — Layer Toggle Logic

Replace each layer call block in `execute()` with the toggle-aware version
below. All other code in the method (start timer, preprocess, try/catch
wrapper, `processedImage.release()`) stays unchanged.

---

#### Quality Gate Block (replaces existing Step 3)

```
if (config.enableQualityGate) {
    val qualityResult = qualityGate.check(processedImage)
    if (!qualityResult.isAcceptable) {
        processedImage.release()
        return FraudVerdict.Unprocessable(
            unprocessableReason = qualityResult.rejectReason ?: "Quality check failed",
            qualityResult       = qualityResult,
            fraudScore          = 0f,
            confidence          = 0f,
            processingTimeMs    = elapsed(),
            auditLog            = listOf("[Quality] FAILED: ${qualityResult.rejectReason}"),
            timestamp           = System.currentTimeMillis(),
        )
    }
}
// If enableQualityGate = false: skip entirely, log it
// Audit log entry: "[Quality] SKIPPED (disabled in config)"
```

---

#### Anti-Spoof Block (replaces existing Step 4)

```
if (config.enableAntiSpoof) {
    val antiSpoofResult = antiSpoofGuard.addFrameAndCheck(processedImage.grayMatFull)
    if (!antiSpoofResult.passed) {
        processedImage.release()
        return FraudVerdict.Rejected(
            rejectReason    = RejectReason.NO_CAMERA_MOTION,
            dominantSignal  = "motion_check",
            fraudScore      = 0.85f,
            confidence      = 0.90f,
            processingTimeMs = elapsed(),
            auditLog        = listOf("[AntiSpoof] REJECTED: ${antiSpoofResult.reason}"),
            timestamp       = System.currentTimeMillis(),
            // remaining fields
        )
    }
}
// If enableAntiSpoof = false: skip entirely
// Audit log entry: "[AntiSpoof] SKIPPED (disabled in config)"
```

---

#### Layer 1 Block (replaces existing Step 5)

```
val layer1Score: Float
val heuristicSignals: List<HeuristicSignalResult>

if (config.enableLayer1Heuristics) {
    val layer1Result = heuristicsEngine.analyze(processedImage)
    if (layer1Result is LayerResult.HardReject) {
        processedImage.release()
        return scoreFusionEngine.buildHardRejectVerdict(layer1Result, elapsed())
    }
    val pass = layer1Result as LayerResult.Pass
    layer1Score      = pass.score
    heuristicSignals = pass.signals
} else {
    layer1Score      = 0f
    heuristicSignals = emptyList()
    // Audit log entry: "[Layer1] SKIPPED (disabled in config)"
}
```

---

#### Layer 2 Block (replaces existing Step 6)

```
val layer2Score: Float
val classifierOutput: ClassifierOutput

if (config.enableLayer2MlClassifier) {
    classifierOutput = fraudClassifier.classify(processedImage)
    if (classifierOutput.probabilityFake > config.mlHardRejectProbability) {
        processedImage.release()
        return scoreFusionEngine.buildMlHardRejectVerdict(classifierOutput, elapsed())
    }
    layer2Score = classifierOutput.probabilityFake
} else {
    classifierOutput = ClassifierOutput.disabled()
    layer2Score      = 0f
    // Audit log entry: "[Layer2] SKIPPED (disabled in config)"
}
```

`ClassifierOutput.disabled()` is a new factory method — see File 6 below
for its specification.

---

#### Fusion Call (unchanged except CRNN parameter removed)

```
processedImage.release()
return scoreFusionEngine.fuse(
    layer1Score      = layer1Score,
    layer2Score      = layer2Score,
    heuristicSignals = heuristicSignals,
    classifierOutput = classifierOutput,
    config           = config,
    processingTimeMs = elapsed(),
)
```

---

## 8. File 6 — `ScoreFusionEngine.kt` (UPDATED)

**Action:** UPDATE in two places:
1. Add `ClassifierOutput.disabled()` factory
2. Update `fuse()` to use normalized weight calculation

**Package:** `fraud.fusion`

---

### Addition 1 — `ClassifierOutput.disabled()` Factory

Locate `ClassifierOutput` data class (currently defined inside `ImageClassifier.kt`
interface as an inner class). Add a companion object with a disabled factory:

```
companion object {
    /**
     * Returns a neutral ClassifierOutput for when Layer 2 is disabled.
     * probabilityReal = 0.5f signals maximum uncertainty (neither real nor fake).
     * This contributes 0.5 × layer2Weight to the combined score before
     * weight normalization removes its effect entirely.
     * After normalization with layer2Weight = 0f, contribution = 0f.
     */
    fun disabled(): ClassifierOutput = ClassifierOutput(
        probabilityReal  = 0.5f,
        probabilityFake  = 0.5f,
        rawLogit         = 0f,
        inferenceTimeMs  = 0L,
    )
}
```

---

### Addition 2 — Normalized Weight Calculation in `fuse()`

**Replace** the combined score computation inside `fuse()`. The method
signature does not change except the `layer3Score` and `vinConfidenceScore`
parameters are removed (CRNN removal from point 2).

Updated method signature:
```
fun fuse(
    layer1Score      : Float,
    layer2Score      : Float,
    heuristicSignals : List<HeuristicSignalResult>,
    classifierOutput : ClassifierOutput,
    config           : FraudConfig,
    processingTimeMs : Long,
): FraudVerdict
```

**Replace the weight application block** with this normalized version:

```
// ── Step 1: Compute effective weights for ENABLED layers only ────
val effectiveL1Weight = if (config.enableLayer1Heuristics) config.layer1Weight else 0f
val effectiveL2Weight = if (config.enableLayer2MlClassifier) config.layer2Weight else 0f
val totalEffectiveWeight = effectiveL1Weight + effectiveL2Weight

// ── Step 2: Compute combined fraud score ─────────────────────────
val combinedFraudScore: Float = when {

    totalEffectiveWeight <= 0f -> {
        // ALL layers disabled — no fraud signals → treat as authentic
        // Log a warning: this config disables all detection
        Log.w("VinFraud.ScoreFusionEngine",
            "All layers disabled in FraudConfig. " +
            "Every image will pass as Authentic. " +
            "Use debugBypassAll() preset intentionally.")
        0f
    }

    else -> {
        val rawScore = (layer1Score * effectiveL1Weight) +
                       (layer2Score * effectiveL2Weight)
        // Normalize so disabled layer weight does not shrink the score range
        (rawScore / totalEffectiveWeight).coerceIn(0f, 1f)
    }
}
```

**All other logic in `fuse()` stays unchanged:** FraudSource determination,
RejectReason mapping, verdict subclass selection, confidence computation,
and audit log building remain identical to v2.0.

---

### Addition 3 — Toggle Status in Audit Log

Add these entries to the audit log builder inside `fuse()`, after the
existing layer entries:

```
// Append toggle status to audit log for traceability
"[Config] qualityGate=${config.enableQualityGate} " +
    "antiSpoof=${config.enableAntiSpoof} " +
    "layer1=${config.enableLayer1Heuristics} " +
    "layer2=${config.enableLayer2MlClassifier}",

"[Config.Signals] " +
    "moireFft=${config.signalToggles.enableMoireFft} " +
    "colorChannel=${config.signalToggles.enableColorChannel} " +
    "halftone=${config.signalToggles.enableHalftone} " +
    "jpegGhost=${config.signalToggles.enableJpegGhost} " +
    "edgeDensity=${config.signalToggles.enableEdgeDensity} " +
    "reflection=${config.signalToggles.enableReflection} " +
    "texture=${config.signalToggles.enableTexture}",
```

This means every `FraudVerdict.auditLog` records exactly which checks
were active when the verdict was produced — essential for fraud report
reproducibility.

---

## 9. File 7 — `FraudDetectionModule.kt` (MINOR UPDATE)

**Action:** Apply two small changes only.

**Package:** `fraud`

---

### Change 1 — Remove CRNN wiring from `warmUp()`

Delete these lines from `warmUp()`:
- `VinOcrEngine` instantiation or reference lookup
- `VinConfidenceBridge` creation
- Any line passing `vinConfidenceBridge` to `FraudPipeline`

---

### Change 2 — Update `FraudPipeline` constructor call in `warmUp()`

The `FraudPipeline` constructor no longer takes `vinConfidenceBridge`.
Update the construction call to match the updated constructor from File 5:

```
fraudPipeline = FraudPipeline(
    qualityGate      = qualityGate,
    antiSpoofGuard   = antiSpoofGuard,
    heuristicsEngine = heuristicsEngine,
    fraudClassifier  = fraudClassifier,
    scoreFusionEngine = scoreFusionEngine,
    imagePreprocessor = imagePreprocessor,
    config           = currentConfig,
)
```

---

### Change 3 — `updateConfig()` must propagate toggles

The existing `updateConfig(config: FraudConfig)` method must re-propagate
the new config to `antiSpoofGuard` and `heuristicsEngine` since their
behavior changes based on toggles. Ensure both have an `updateConfig()`
method and that the module calls them:

```
fun updateConfig(config: FraudConfig) {
    currentConfig = config
    antiSpoofGuard?.updateConfig(config)
    heuristicsEngine?.updateConfig(config)
    // fraudClassifier thresholds do not need re-propagation
    // (it reads config.mlHardRejectProbability from pipeline, not internally)
}
```

---

## 10. Audit Log Changes

Every `FraudVerdict.auditLog` now contains one additional category of
entries at the end — the config snapshot. Example of what an audit log
looks like after these changes:

```
[Quality]         blur=142.3 brightness=118.4 → PASSED
[AntiSpoof]       motionScore=0.034 frames=5 → PASSED
[L1][moire_fft]   raw=14.0 normalized=0.70 weight=0.28 contrib=0.196
[L1][color_channel_imbalance] raw=0.31 normalized=0.62 weight=0.22 contrib=0.136
[L1][jpeg_ghost]  status=disabled contrib=0.000
[L1][edge_density] raw=0.18 normalized=0.30 weight=0.12 contrib=0.036
[L1][specular_reflection] raw=1.42 normalized=0.65 weight=0.08 contrib=0.052
[L1][surface_texture] raw=112.0 normalized=0.37 weight=0.07 contrib=0.026
[L1][halftone_frequency] status=disabled contrib=0.000
[L1] combinedScore=0.446
[L2][ML]          logit=0.82 probabilityReal=0.31 probabilityFake=0.69 ms=8
[FINAL]           combined=0.593 confidence=0.72 verdict=Suspicious
[Config]          qualityGate=true antiSpoof=true layer1=true layer2=true
[Config.Signals]  moireFft=true colorChannel=true halftone=false
                  jpegGhost=false edgeDensity=true reflection=true texture=true
```

This makes every verdict fully reproducible and explainable.

---

## 11. Preset Config Reference

Quick reference for `firebender` showing all available presets across
both classes and what they enable:

### `FraudConfig` Presets

| Preset | Q.Gate | AntiSpoof | Layer 1 | Layer 2 | Use Case |
|---|---|---|---|---|---|
| `default()` | ✅ | ✅ | ✅ | ✅ | Production |
| `heuristicsOnly()` | ✅ | ✅ | ✅ | ❌ | No TFLite model available |
| `mlClassifierOnly()` | ✅ | ✅ | ❌ | ✅ | Skip OpenCV heuristics |
| `singleImageMode()` | ✅ | ❌ | ✅ | ✅ | Gallery image, no camera |
| `qualityGateOnly()` | ✅ | ❌ | ❌ | ❌ | Only blur/brightness check |
| `debugBypassAll()` | ❌ | ❌ | ❌ | ❌ | Debug: everything passes |

### `SignalToggles` Presets

| Preset | Moiré | Color | Halftone | JPEG Ghost | Edge | Reflection | Texture |
|---|---|---|---|---|---|---|---|
| `allEnabled()` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| `allDisabled()` | ❌ | ❌ | ❌ | ❌ | ❌ | ❌ | ❌ |
| `screenDetectionOnly()` | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| `printDetectionOnly()` | ❌ | ❌ | ✅ | ✅ | ✅ | ❌ | ❌ |
| `realSurfaceSignalsOnly()` | ❌ | ❌ | ❌ | ❌ | ❌ | ✅ | ✅ |
| `noRealSurfaceSignals()` | ✅ | ✅ | ✅ | ✅ | ✅ | ❌ | ❌ |

---

## 12. Usage Examples

All from a single call site — no touching detection logic.

---

**Production default — everything on:**
```kotlin
val module = FraudDetectionModule(context, FraudConfig.default())
```

---

**Disable halftone + texture + reflection only (PM request):**
```kotlin
val module = FraudDetectionModule(
    context,
    FraudConfig.default().copy(
        signalToggles = SignalToggles.allEnabled().copy(
            enableHalftone   = false,
            enableTexture    = false,
            enableReflection = false,
        )
    )
)
```

---

**Disable Layer 2 (no TFLite model on device for now):**
```kotlin
val module = FraudDetectionModule(context, FraudConfig.heuristicsOnly())
```

---

**Layer 1 off, Layer 2 only:**
```kotlin
val module = FraudDetectionModule(context, FraudConfig.mlClassifierOnly())
```

---

**Gallery image mode (no anti-spoof):**
```kotlin
val module = FraudDetectionModule(context, FraudConfig.singleImageMode())
```

---

**Screen detection only — disable all print/photocopy checks:**
```kotlin
val module = FraudDetectionModule(
    context,
    FraudConfig.default().copy(
        signalToggles = SignalToggles.screenDetectionOnly()
    )
)
```

---

**Debug mode — bypass everything, test OCR only:**
```kotlin
val module = FraudDetectionModule(context, FraudConfig.debugBypassAll())
```

---

**Hot-swap config without restarting the module:**
```kotlin
// Already running with default()
fraudModule.updateConfig(
    FraudConfig.default().copy(
        signalToggles = SignalToggles.allEnabled().copy(
            enableJpegGhost = false  // disable this one signal at runtime
        )
    )
)
```

---

## 13. Implementation Order for Agent

Apply changes in this exact order to avoid compile errors:

| Step | File | Action |
|---|---|---|
| 1 | `fraud/model/SignalToggles.kt` | CREATE new file |
| 2 | `fraud/model/FraudConfig.kt` | REPLACE entirely with updated spec |
| 3 | `fraud/model/HeuristicSignalResult.kt` | ADD `companion object { fun disabled() }` |
| 4 | `fraud/contracts/ImageClassifier.kt` | ADD `companion object { fun disabled() }` to `ClassifierOutput` |
| 5 | `fraud/heuristics/HeuristicsEngine.kt` | UPDATE `analyze()` — add toggle checks per signal |
| 6 | `fraud/pipeline/FraudPipeline.kt` | UPDATE constructor — remove CRNN param. UPDATE `execute()` — add layer toggle blocks |
| 7 | `fraud/fusion/ScoreFusionEngine.kt` | UPDATE `fuse()` — normalized weight calc. ADD toggle audit log entries |
| 8 | `fraud/FraudDetectionModule.kt` | REMOVE CRNN wiring. UPDATE FraudPipeline constructor call. UPDATE `updateConfig()` |
| 9 | DELETE `fraud/bridge/VinConfidenceBridge.kt` | Remove file entirely |
| 10 | DELETE `fraud/bridge/` folder | Remove empty folder |

### Files That Do NOT Change

All other files from `VIN_Fraud_Detection_Firebender_v2.md` remain
unchanged. The agent must NOT re-implement or touch:

- All 7 `*Analyzer.kt` files in `fraud/heuristics/`
- `fraud/quality/BlurDetector.kt`
- `fraud/quality/BrightnessAnalyzer.kt`
- `fraud/quality/ImageQualityGate.kt`
- `fraud/antispoof/FrameMotionChecker.kt`
- `fraud/antispoof/AntiSpoofGuard.kt`
- `fraud/classifier/FraudModelLoader.kt`
- `fraud/classifier/FraudClassifier.kt`
- `fraud/pipeline/ImagePreprocessor.kt`
- `fraud/camera/FraudFrameAnalyzer.kt`
- All contract interfaces
- All model classes except `FraudConfig.kt` and `HeuristicSignalResult.kt`

---

*End of Change Document — v2.1*
*Base document: VIN_Fraud_Detection_Firebender_v2.md*
*Applied changes: CRNN removal (point 2) + Two-level toggle system (point 3)*
*For: firebender Android Studio Agent*
