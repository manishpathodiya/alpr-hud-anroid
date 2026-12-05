package com.example.alprhud

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.RectF
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.util.Size
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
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
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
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
    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )
    private val rcLookupClient = RcLookupClient()
    private var toneGenerator: ToneGenerator? = null

    private var camera: Camera? = null
    private var isTorchOn = false

    private val loggedPlates = mutableListOf<String>()
    private val csvRows = mutableListOf<String>()
    private val seenPlates = mutableSetOf<String>()
    private val lastBeepTime = mutableMapOf<String, Long>()

    @Volatile private var lastLockedPlate: String? = null
    @Volatile private var latestSummaryText: String = "SCANNING VEHICLES & PLATES..."
    @Volatile private var latestOwnerText: String = ""

    private var lastFrameTimestamp = System.currentTimeMillis()
    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val prefs by lazy { getSharedPreferences("alpr_hud_prefs", Context.MODE_PRIVATE) }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else {
                Toast.makeText(this, "Camera permission zaroori hai.", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        cameraExecutor = Executors.newSingleThreadExecutor()
        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
        } catch (_: Exception) { }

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
                binding.btnTorch.text = if (isTorchOn) "FLASH ON" else "FLASH"
            }
        }

        binding.btnRcLookup.setOnClickListener {
            val plate = lastLockedPlate
            if (plate.isNullOrBlank()) {
                Toast.makeText(this, "Pehle koi number plate scan karein.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Vehicle Plate", plate))
            Toast.makeText(this, "$plate copied! Vahan portal khul raha hai...", Toast.LENGTH_SHORT).show()
            val vahanPortal = "https" + "://vahan.parivahan.gov.in/nrservices/faces/user/citizen/citizenlogin.xhtml"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(vahanPortal))
            startActivity(intent)
        }

        binding.btnSettings.setOnClickListener {
            showSettingsDialog()
        }
    }

    private fun getWatchlistSet(): Set<String> {
        val raw = prefs.getString("watchlist", "") ?: ""
        return raw.uppercase()
            .split(",", "\n", " ")
            .map { it.replace(Regex("[^A-Z0-9]"), "") }
            .filter { it.length >= 6 }
            .toSet()
    }

    private fun showSettingsDialog() {
        val pad = 40
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 24, pad, 16)
        }

        fun addLabel(txt: String) {
            container.addView(TextView(this).apply {
                text = txt
                textSize = 13f
                setPadding(0, 18, 0, 4)
            })
        }

        addLabel("Watchlist Numbers (comma se alag karein, e.g. MP05AB1234):")
        val etWatchlist = EditText(this).apply {
            hint = "MP05AB1234, MH12DE1433"
            setText(prefs.getString("watchlist", ""))
        }
        container.addView(etWatchlist)

        addLabel("Owner / RC API URL (Optional - {PLATE} jahan number jayega):")
        val etApiUrl = EditText(this).apply {
            hint = "Enter RC API endpoint URL (use {PLATE})"
            setText(prefs.getString("rc_api_url", ""))
        }
        container.addView(etApiUrl)

        addLabel("RC API Key (Optional):")
        val etApiKey = EditText(this).apply {
            hint = "Your API Key"
            setText(prefs.getString("rc_api_key", ""))
        }
        container.addView(etApiKey)

        addLabel("API Key Header Name (Default: x-api-key):")
        val etApiHeader = EditText(this).apply {
            hint = "x-api-key"
            setText(prefs.getString("rc_api_header", "x-api-key"))
        }
        container.addView(etApiHeader)

        val swPost = SwitchCompat(this).apply {
            text = "Use POST JSON Request (for Surepass / RapidAPI)"
            isChecked = prefs.getBoolean("rc_api_post", false)
            setPadding(0, 16, 0, 8)
        }
        container.addView(swPost)

        val swBeep = SwitchCompat(this).apply {
            text = "Watchlist Alert Beep Sound"
            isChecked = prefs.getBoolean("beep_enabled", true)
            setPadding(0, 12, 0, 16)
        }
        container.addView(swBeep)

        container.addView(TextView(this).apply {
            text = "App Version: ALPR Tactical HUD v2.0"
            textSize = 12f
            setPadding(0, 12, 0, 6)
        })

        val scroll = ScrollView(this).apply { addView(container) }

        AlertDialog.Builder(this)
            .setTitle("HUD Settings & RC API")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("watchlist", etWatchlist.text.toString().trim())
                    .putString("rc_api_url", etApiUrl.text.toString().trim())
                    .putString("rc_api_key", etApiKey.text.toString().trim())
                    .putString("rc_api_header", etApiHeader.text.toString().trim().ifBlank { "x-api-key" })
                    .putBoolean("rc_api_post", swPost.isChecked)
                    .putBoolean("beep_enabled", swBeep.isChecked)
                    .apply()
                rcLookupClient.clearCache()
                Toast.makeText(this, "Settings saved!", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Export CSV") { _, _ ->
                shareCsvLogs()
            }
            .setNegativeButton("Clear Logs") { _, _ ->
                loggedPlates.clear()
                csvRows.clear()
                seenPlates.clear()
                rcLookupClient.clearCache()
                lastLockedPlate = null
                latestSummaryText = "SCANNING VEHICLES & PLATES..."
                latestOwnerText = ""
                binding.hudOverlay.updateHud(emptyList(), emptyList(), emptyList(), latestSummaryText, "", 0f, false)
            }
            .show()
    }

    private fun shareCsvLogs() {
        if (csvRows.isEmpty()) {
            Toast.makeText(this, "Abhi koi plate record nahi hui hai.", Toast.LENGTH_SHORT).show()
            return
        }
        val csvContent = buildString {
            appendLine("Plate,RTO_Location,Color,Time,Owner_Info")
            csvRows.forEach { appendLine(it) }
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ALPR Scanned Vehicles Log")
            putExtra(Intent.EXTRA_TEXT, csvContent)
        }
        startActivity(Intent.createChooser(shareIntent, "Share ALPR CSV Log"))
    }

    private fun playAlertBeep(plate: String) {
        if (!prefs.getBoolean("beep_enabled", true)) return
        val now = System.currentTimeMillis()
        val prev = lastBeepTime[plate] ?: 0L
        if (now - prev < 4000L) return
        lastBeepTime[plate] = now
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)
        } catch (_: Exception) { }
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
                Toast.makeText(this, "Camera error: ${e.message}", Toast.LENGTH_SHORT).show()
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

        val textTask = textRecognizer.process(inputImage)
        val objTask = objectDetector.process(inputImage)

        Tasks.whenAllComplete(textTask, objTask).addOnCompleteListener {
            try {
                val viewW = binding.hudOverlay.width.toFloat()
                val viewH = binding.hudOverlay.height.toFloat()
                if (viewW == 0f || viewH == 0f) return@addOnCompleteListener

                val scale = maxOf(viewW / rotatedW.toFloat(), viewH / rotatedH.toFloat())
                val offsetX = (viewW - rotatedW * scale) / 2f
                val offsetY = (viewH - rotatedH * scale) / 2f

                val detectedVehicles = mutableListOf<DetectedVehicle>()
                if (objTask.isSuccessful) {
                    val objects = objTask.result ?: emptyList()
                    for (obj in objects) {
                        val b = obj.boundingBox
                        if (b.width() < 60 || b.height() < 60) continue
                        val colorName = VehicleColorDetector.detectColor(imageProxy, b, rotation)
                        val mapped = RectF(
                            b.left * scale + offsetX,
                            b.top * scale + offsetY,
                            b.right * scale + offsetX,
                            b.bottom * scale + offsetY
                        )
                        val label = obj.labels.firstOrNull()?.text ?: "VEHICLE"
                        detectedVehicles.add(DetectedVehicle(obj.trackingId, label, colorName, mapped))
                    }
                }

                val detectedPlates = mutableListOf<DetectedPlate>()
                val watchlist = getWatchlistSet()
                var anyWatchlistHit = false

                val apiUrl = prefs.getString("rc_api_url", "") ?: ""
                val apiKey = prefs.getString("rc_api_key", "") ?: ""
                val apiHeader = prefs.getString("rc_api_header", "x-api-key") ?: "x-api-key"
                val usePost = prefs.getBoolean("rc_api_post", false)

                if (textTask.isSuccessful) {
                    val blocks = textTask.result?.textBlocks ?: emptyList()
                    for (block in blocks) {
                        val validPlate = IndianPlateValidator.extractValidPlate(block.text)
                        val box = block.boundingBox
                        if (validPlate != null && box != null) {
                            val mappedBox = RectF(
                                box.left * scale + offsetX,
                                box.top * scale + offsetY,
                                box.right * scale + offsetX,
                                box.bottom * scale + offsetY
                            )
                            val rtoInfo = IndianPlateValidator.getRtoInfo(validPlate)
                            val isAlert = validPlate in watchlist
                            if (isAlert) {
                                anyWatchlistHit = true
                                playAlertBeep(validPlate)
                            }

                            val cachedRc = rcLookupClient.getCached(validPlate)
                            if (cachedRc == null) {
                                rcLookupClient.fetchIfNeeded(validPlate, apiUrl, apiKey, apiHeader, usePost) { p, details ->
                                    if (p == lastLockedPlate) {
                                        val line = details.toHudLine()
                                        latestOwnerText = line
                                        runOnUiThread { binding.hudOverlay.updateOwnerOnly(line) }
                                    }
                                }
                            }

                            val ownerLine = cachedRc?.toHudLine()
                            detectedPlates.add(DetectedPlate(validPlate, rtoInfo, ownerLine, isAlert, mappedBox))

                            val matchedVehicleColor = detectedVehicles.firstOrNull {
                                RectF.intersects(it.box, mappedBox)
                            }?.colorName ?: ""

                            lastLockedPlate = validPlate
                            latestSummaryText = if (matchedVehicleColor.isNotBlank()) {
                                "$validPlate | $matchedVehicleColor | $rtoInfo"
                            } else {
                                "$validPlate | $rtoInfo"
                            }
                            if (!ownerLine.isNullOrBlank()) {
                                latestOwnerText = ownerLine
                            }

                            if (seenPlates.add(validPlate)) {
                                val ts = timeFormatter.format(Date())
                                val flag = if (isAlert) "[ALERT] " else ""
                                loggedPlates.add(0, "$flag$validPlate | $rtoInfo [$ts]")
                                csvRows.add(0, "$validPlate,\"$rtoInfo\",$matchedVehicleColor,$ts,\"${ownerLine ?: ""}\"")
                                if (loggedPlates.size > 30) loggedPlates.removeAt(loggedPlates.lastIndex)
                            }
                        }
                    }
                }

                binding.hudOverlay.updateHud(
                    detectedVehicles = detectedVehicles,
                    detectedPlates = detectedPlates,
                    logs = loggedPlates.toList(),
                    latestSummary = latestSummaryText,
                    latestOwnerInfo = latestOwnerText,
                    fps = calculateFps(),
                    isAlert = anyWatchlistHit
                )
            } finally {
                imageProxy.close()
            }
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
        objectDetector.close()
        toneGenerator?.release()
    }
}
