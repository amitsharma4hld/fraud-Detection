package com.example.frauddetection.fraud

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.frauddetection.fraud.classifier.FraudClassifier
import com.example.frauddetection.fraud.contracts.FraudDetector
import com.example.frauddetection.fraud.model.FraudConfig
import com.example.frauddetection.fraud.model.FraudVerdict
import com.example.frauddetection.fraud.pipeline.FraudPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
USAGE FROM VIEWMODEL:

private val fraudModule = FraudDetectionModule(application)

init {
    viewModelScope.launch {
        fraudModule.warmUp()
    }
}

override fun onCleared() {
    fraudModule.release()
    super.onCleared()
}
 */
class FraudDetectionModule(
    private val context: Context
) : FraudDetector {
    private var currentConfig: FraudConfig = FraudConfig.default()
    private var fraudPipeline: FraudPipeline? = null
    private var fraudClassifier: FraudClassifier? = null
    private var ready: Boolean = false

    override suspend fun warmUp() {
        withContext(Dispatchers.IO) {
            try {
                currentConfig = FraudConfig.default()
                // Create and load the Teachable Machine classifier
                val classifier = FraudClassifier(context, currentConfig)
                classifier.loadModel()
                fraudClassifier = classifier
                // Pass classifier into pipeline
                fraudPipeline = FraudPipeline(currentConfig, classifier)
                ready = true
                Log.d("VinFraud.FraudDetectionModule", "Initialized — ML model loaded")

            } catch (e: Exception) {
                ready = false
                Log.e("VinFraud.FraudDetectionModule", "warmUp failed", e)
                throw FraudModuleInitException("Failed to initialize fraud module", e)
            }
        }
    }

    override suspend fun analyze(bitmap: Bitmap): FraudVerdict {
        check(ready) { "Module not ready. Call warmUp() first." }
        return fraudPipeline?.execute(bitmap)
            ?: FraudVerdict.Unprocessable(
                unprocessableReason = "Fraud pipeline unavailable",
                processingTimeMs = 0,
                auditLog = listOf("Pipeline null")
            )
    }

    override fun release() {
        fraudClassifier?.releaseModel()
        fraudClassifier = null
        ready = false
        fraudPipeline = null
    }

    override fun isReady(): Boolean = ready

    override fun updateConfig(config: FraudConfig) {
        currentConfig = config
        fraudPipeline?.updateConfig(config)
        // antiSpoofGuard / heuristicsEngine are internalized in this simplified pipeline.
        // Config still propagates immediately through FraudPipeline.
    }
}
