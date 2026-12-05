package com.example.alprhud

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.RectF
import android.os.Bundle
import android.util.Size
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.example.alprhud.databinding.ActivityMainBinding
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService

    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var camera: Camera? = null
    private var isTorchOn = false

    private val loggedPlates = mutableListOf<String>()
    private val seenPlates = mutableSetOf<String>()
    private var lastFrameTimestamp = System.currentTimeMillis()
    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                Toast.makeText(this, "ALPR HUD chalane ke liye Camera permission zaroori hai.", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        cameraExecutor = Executors.newSingleThreadExecutor()
        setupButtons()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun setupButtons() {
        binding.btnTorch.setOnClickListener {
            val cam = camera ?: return@setOnClickListener
            if (cam.cameraInfo.hasFlashUnit()) {
                isTorchOn = !isTorchOn
                cam.cameraControl.enableTorch(isTorchOn)
                binding.btnTorch.text = if (isTorchOn) "FLASH: ON" else "FLASH: OFF"
            }
        }

        binding.btnClear.setOnClickListener {
            loggedPlates.clear()
            seenPlates.clear()
            binding.hudOverlay.updateHud(emptyList(), emptyList(), 0f)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = binding.previewView.surfaceProvider
            }

            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val imageAnalyzer = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { analysis ->
                    analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                        analyzeFrame(imageProxy)
                    }
                }

            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalyzer
                )
            } catch (e: Exception) {
                Toast.makeText(this, "Camera start error: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeFrame(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image ?: run {
            imageProxy.close()
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)

        val rotatedW = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
        val rotatedH = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height

        textRecognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val viewW = binding.hudOverlay.width.toFloat()
                val viewH = binding.hudOverlay.height.toFloat()
                if (viewW == 0f || viewH == 0f) return@addOnSuccessListener

                val scale = maxOf(viewW / rotatedW.toFloat(), viewH / rotatedH.toFloat())
                val offsetX = (viewW - rotatedW * scale) / 2f
                val offsetY = (viewH - rotatedH * scale) / 2f

                val detectedList = mutableListOf<DetectedPlate>()

                for (block in visionText.textBlocks) {
                    val validPlate = IndianPlateValidator.extractValidPlate(block.text)
                    val box = block.boundingBox
                    if (validPlate != null && box != null) {
                        val mappedBox = RectF(
                            box.left * scale + offsetX,
                            box.top * scale + offsetY,
                            box.right * scale + offsetX,
                            box.bottom * scale + offsetY
                        )
                        detectedList.add(DetectedPlate(validPlate, mappedBox))

                        if (seenPlates.add(validPlate)) {
                            val ts = timeFormatter.format(Date())
                            loggedPlates.add(0, "$validPlate  [$ts]")
                            if (loggedPlates.size > 30) {
                                loggedPlates.removeAt(loggedPlates.lastIndex)
                            }
                        }
                    }
                }

                binding.hudOverlay.updateHud(detectedList, loggedPlates.toList(), calculateFps())
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun calculateFps(): Float {
        val now = System.currentTimeMillis()
        val delta = (now - lastFrameTimestamp).coerceAtLeast(1L)
        lastFrameTimestamp = now
        return 1000f / delta
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        textRecognizer.close()
    }
}
