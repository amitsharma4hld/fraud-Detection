package com.example.frauddetection.fraud.contracts

import android.graphics.Bitmap
import com.example.frauddetection.fraud.model.FraudConfig
import com.example.frauddetection.fraud.model.FraudVerdict

interface FraudDetector {
    suspend fun analyze(bitmap: Bitmap): FraudVerdict
    suspend fun warmUp()
    fun release()
    fun isReady(): Boolean
    fun updateConfig(config: FraudConfig)
}
