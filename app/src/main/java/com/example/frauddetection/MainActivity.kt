package com.example.frauddetection

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.frauddetection.fraud.FraudDetectionModule
import com.example.frauddetection.fraud.model.FraudVerdict
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    private lateinit var fraudDetectionModule: FraudDetectionModule
    private lateinit var detectionValue: TextView
    private lateinit var previewView: PreviewView
    private lateinit var capturedImageView: ImageView
    private lateinit var resetButton: TextView
    private lateinit var cameraExecutor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            startCamera()
        } else {
            Toast.makeText(this, "Camera permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        fraudDetectionModule = FraudDetectionModule(applicationContext)
        detectionValue = findViewById(R.id.detectionValue)
        previewView = findViewById(R.id.cameraPreviewView)
        capturedImageView = findViewById(R.id.capturedImageView)
        resetButton = findViewById(R.id.bt_reset)
        cameraExecutor = Executors.newSingleThreadExecutor()

        lifecycleScope.launch {
            fraudDetectionModule.warmUp()
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        findViewById<FrameLayout>(R.id.bt_capture).setOnClickListener {
            lockFocusAndCapture()
        }

        resetButton.setOnClickListener {
            resetCapture()
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            imageCapture = ImageCapture.Builder().build()

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageCapture)
                capturedImageView.visibility = View.GONE
                previewView.visibility = View.VISIBLE
                resetButton.visibility = View.GONE
            } catch (_: Exception) {
                Toast.makeText(this, "Unable to start camera", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureImageFromPreview() {
        val capture = imageCapture ?: return

        updateStatusText(getString(R.string.vin_processing), R.color.vin_primary)
        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    //testWithLocalImage()
                    val rotationDegrees = image.imageInfo.rotationDegrees
                    val rawBitmap = image.toBitmap()
                    image.close()

                    val bitmap = rotateBitmapIfNeeded(rawBitmap, rotationDegrees)

                    lifecycleScope.launch {
                        val verdict = fraudDetectionModule.analyze(bitmap)
                        logPrediction(verdict)
                        runOnUiThread {
                            capturedImageView.setImageBitmap(bitmap)
                            capturedImageView.visibility = View.VISIBLE
                            previewView.visibility = View.GONE
                            resetButton.visibility = View.VISIBLE
                            renderVerdict(verdict)
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, getString(R.string.vin_capture_failed), Toast.LENGTH_SHORT).show()
                        updateStatusText(getString(R.string.vin_ready), R.color.vin_primary_light)
                    }
                }
            }
        )
    }

    private fun lockFocusAndCapture() {
        val activeCamera = camera ?: run {
            captureImageFromPreview()
            return
        }

        val factory = previewView.meteringPointFactory
        val point = factory.createPoint(previewView.width / 2f, previewView.height / 2f)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(2, TimeUnit.SECONDS)
            .build()

        updateStatusText(getString(R.string.vin_processing), R.color.vin_primary)

        activeCamera.cameraControl.startFocusAndMetering(action).addListener({
            captureImageFromPreview()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun rotateBitmapIfNeeded(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        if (rotationDegrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun resetCapture() {
        capturedImageView.setImageDrawable(null)
        capturedImageView.visibility = View.GONE
        previewView.visibility = View.VISIBLE
        resetButton.visibility = View.GONE
        updateStatusText(getString(R.string.vin_ready), R.color.vin_primary_light)
    }

    private fun logPrediction(verdict: FraudVerdict) {
        val verdictType = verdict::class.simpleName ?: "Unknown"
        val score = String.format(Locale.US, "%.4f", verdict.fraudScore)
        val confidence = String.format(Locale.US, "%.4f", verdict.confidence)
        val processingMs = verdict.processingTimeMs
        val audit = if (verdict.auditLog.isEmpty()) "[]" else verdict.auditLog.joinToString(prefix = "[", postfix = "]")

        Log.d(
            TAG,
            "Prediction -> type=$verdictType, fraudScore=$score, confidence=$confidence, processingTimeMs=$processingMs, auditLog=$audit"
        )
    }

    private fun renderVerdict(verdict: FraudVerdict) {
        val label = when (verdict) {
            is FraudVerdict.Authentic -> getString(R.string.vin_authentic)
            is FraudVerdict.Rejected -> getString(R.string.vin_rejected)
            is FraudVerdict.Suspicious -> getString(R.string.vin_suspicious)
            is FraudVerdict.Unprocessable -> getString(R.string.vin_unprocessable)
        }

        val colorRes = when (verdict) {
            is FraudVerdict.Authentic -> R.color.vin_primary_light
            is FraudVerdict.Rejected -> android.R.color.holo_red_light
            is FraudVerdict.Suspicious -> android.R.color.holo_orange_light
            is FraudVerdict.Unprocessable -> android.R.color.holo_orange_dark
        }

        val confidencePercent = (verdict.confidence * 100f).coerceIn(0f, 100f)
        updateStatusText("$label (${String.format(Locale.US, "%.1f", confidencePercent)}%)", colorRes)
    }

    private fun updateStatusText(label: String, colorRes: Int) {
        detectionValue.text = label
        detectionValue.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        fraudDetectionModule.release()
        super.onDestroy()
    }

    private fun loadBitmapFromInternalStorage(fileName: String): Bitmap? {
        return try {
            val file = File(filesDir, fileName)
            if (file.exists()) {
                BitmapFactory.decodeFile(file.absolutePath)
            } else {
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun loadBitmapFromAssets(fileName: String): Bitmap? {
        return try {
            val inputStream = assets.open(fileName)
            BitmapFactory.decodeStream(inputStream)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun testWithLocalImage() {
        //val bitmap = loadBitmapFromAssets("fake_origional.jpg")
        val bitmap = loadBitmapFromAssets("img_2664.jpg")

        if (bitmap == null) {
            runOnUiThread {
                Toast.makeText(this, "Test image not found in assets", Toast.LENGTH_SHORT).show()
            }
            return
        }

        runOnUiThread {
            updateStatusText(getString(R.string.vin_processing), R.color.vin_primary)
        }

        lifecycleScope.launch {
            val verdict = fraudDetectionModule.analyze(bitmap)
            logPrediction(verdict)

            runOnUiThread {
                capturedImageView.setImageBitmap(bitmap)
                capturedImageView.visibility = View.VISIBLE
                previewView.visibility = View.GONE
                resetButton.visibility = View.VISIBLE
                renderVerdict(verdict)
            }
        }
    }
}
