package com.example.frauddetection

import android.app.Application
import android.util.Log
import org.opencv.android.OpenCVLoader

class VinFraudApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (OpenCVLoader.initDebug()) {
            Log.d("VinFraudApplication", "OpenCV initialized successfully")
        } else {
            Log.e("VinFraudApplication", "OpenCV initialization FAILED — fraud signals will not work")
        }
    }
}
