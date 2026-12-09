package com.example.alprhud

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.TextWatcher
import android.util.Size
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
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
import androidx.camera.core.FocusMeteringAction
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
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    companion object {
        private const val DEFAULT_RC_API_URL = "https://moose.kmanish86867.workers.dev/rc?plate={PLATE}"
        private const val DEFAULT_RC_API_KEY = "manish-alpr-2026"
        private const val DEFAULT_RC_API_HEADER = "x-api-key"
        private const val DEFAULT_JUNCTION = "Narmadapuram ANPR"
        private const val RESIGHT_COOLDOWN_MS = 120_000L
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var historyStore: ScanHistoryStore

    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )
    private val consensusEngine = PlateConsensusEngine()
    private val rcLookupClient = RcLookupClient()

    private var toneGenerator: ToneGenerator? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var camera: Camera? = null
    private var isTorchOn = false
    private var isHudMirrored = false
    private var currentZoomRatio = 1.0f

    private val recentOverlayLogs = mutableListOf<String>()
    private val lastSavedPlateTime = mutableMapOf<String, Long>()
    private val lastAlertTime = mutableMapOf<String, Long>()
    private val lastSpokenPlateTime = mutableMapOf<String, Long>()

    @Volatile private var watchlistCache: Map<String, WatchlistEntry> = emptyMap()
    @Volatile private var lastLockedPlate: String? = null
    @Volatile private var latestSummaryText: String = "SCANNING VEHICLES & PLATES..."
    @Volatile private var latestOwnerText: String = ""
    @Volatile private var lockedTargetPlate: String? = null

    private var lastFrameTimestamp = System.currentTimeMillis()
    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val prefs by lazy { getSharedPreferences("alpr_hud_prefs", Context.MODE_PRIVATE) }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else {
                Toast.makeText(this, "Camera permission is required.", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    private fun getEffectiveRcApiUrl(): String {
        return prefs.getString("rc_api_url", "")?.trim().takeUnless { it.isNullOrBlank() }
            ?: DEFAULT_RC_API_URL
    }

    private fun getEffectiveRcApiKey(): String {
        return prefs.getString("rc_api_key", "")?.trim().takeUnless { it.isNullOrBlank() }
            ?: DEFAULT_RC_API_KEY
    }

    private fun getEffectiveRcApiHeader(): String {
        return prefs.getString("rc_api_header", "")?.trim().takeUnless { it.isNullOrBlank() }
            ?: DEFAULT_RC_API_HEADER
    }

    private fun getCurrentJunctionName(): String {
        val base = prefs.getString("junction_name", DEFAULT_JUNCTION)?.trim().takeUnless { it.isNullOrBlank() }
            ?: DEFAULT_JUNCTION
        val gps = getQuickGpsTag()
        return if (gps != null) "$base ($gps)" else base
    }

    private fun getQuickGpsTag(): String? {
        return try {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!hasFine && !hasCoarse) return null
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: return null
            "${"%.4f".format(loc.latitude)},${"%.4f".format(loc.longitude)}"
        } catch (_: Exception) {
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (prefs.getString("rc_api_url", "").isNullOrBlank()) {
            prefs.edit()
                .putString("rc_api_url", DEFAULT_RC_API_URL)
                .putString("rc_api_key", DEFAULT_RC_API_KEY)
                .putString("rc_api_header", DEFAULT_RC_API_HEADER)
                .putBoolean("rc_api_post", false)
                .apply()
        }

        historyStore = ScanHistoryStore(this)
        migrateLegacyWatchlistIfNeeded()
        refreshWatchlistCache()

        cameraExecutor = Executors.newSingleThreadExecutor()
        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
        } catch (_: Exception) { }
        tts = TextToSpeech(this, this)

        historyStore.queryScans(limit = 4).forEach { rec ->
            val flag = if (rec.isAlert) "[${rec.alertCategory.ifBlank { "ALERT" }}] " else ""
            recentOverlayLogs.add("$flag${rec.plate} @ ${rec.junctionName}")
        }

        setupControls()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun migrateLegacyWatchlistIfNeeded() {
        val raw = prefs.getString("watchlist", "") ?: ""
        if (raw.isNotBlank()) {
            raw.uppercase()
                .split(",", "\n", " ")
                .map { it.replace(Regex("[^A-Z0-9]"), "") }
                .filter { it.length >= 6 }
                .forEach { plate ->
                    historyStore.upsertWatchlist(plate, "WATCHLIST", "Migrated alert")
                }
            prefs.edit().remove("watchlist").apply()
        }
    }

    private fun refreshWatchlistCache() {
        watchlistCache = historyStore.getWatchlistMap()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
            ttsReady = true
        }
    }

    private fun setupControls() {
        binding.hudOverlay.setRoiVisible(prefs.getBoolean("roi_enabled", true))
        binding.hudOverlay.setJunctionLabel(
            prefs.getString("junction_name", DEFAULT_JUNCTION)?.ifBlank { DEFAULT_JUNCTION } ?: DEFAULT_JUNCTION
        )

        binding.hudOverlay.onTargetTapped = { trackId, plateText ->
            lockedTargetPlate = plateText
            val msg = when {
                plateText != null -> "Target Locked: $plateText"
                trackId != null -> "Vehicle #$trackId Locked"
                else -> "Target Lock Cleared"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnAlerts.setOnClickListener {
            showWatchlistAlertManagerDialog()
        }

        binding.btnHistory.setOnClickListener {
            showHistoryVaultDialog()
        }

        binding.btnTorch.setOnClickListener {
            val cam = camera ?: return@setOnClickListener
            if (cam.cameraInfo.hasFlashUnit()) {
                isTorchOn = !isTorchOn
                cam.cameraControl.enableTorch(isTorchOn)
                binding.btnTorch.text = if (isTorchOn) "FLASH ON" else "FLASH"
            }
        }

        binding.btnSettings.setOnClickListener {
            showSettingsDialog()
        }

        binding.btnVahanQuick.setOnClickListener {
            openInAppVahanPortal(lastLockedPlate)
        }

        binding.btnSmsQuick.setOnClickListener {
            openOfficialVahanSms(lastLockedPlate)
        }

        binding.btnMirror.setOnClickListener {
            isHudMirrored = !isHudMirrored
            binding.hudOverlay.setMirrorMode(isHudMirrored)
            binding.btnMirror.text = if (isHudMirrored) "MIRROR" else "HUD"
            Toast.makeText(
                this,
                if (isHudMirrored) "Windshield Mirror Mode ON" else "Normal HUD Mode",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.btnZoomIn.setOnClickListener { adjustZoom(0.5f) }
        binding.btnZoomOut.setOnClickListener { adjustZoom(-0.5f) }
    }

    private fun adjustZoom(delta: Float) {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value ?: return
        val newZoom = (currentZoomRatio + delta).coerceIn(zoomState.minZoomRatio, minOf(zoomState.maxZoomRatio, 5.0f))
        currentZoomRatio = newZoom
        cam.cameraControl.setZoomRatio(newZoom)
        binding.tvZoomLabel.text = "${"%.1f".format(newZoom)}x"
    }

    private fun openOfficialVahanSms(plate: String?) {
        if (plate.isNullOrBlank()) {
            Toast.makeText(this, "Scan a vehicle plate first.", Toast.LENGTH_SHORT).show()
            return
        }
        val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:7738299899")).apply {
            putExtra("sms_body", "VAHAN $plate")
        }
        try {
            startActivity(smsIntent)
        } catch (_: Exception) {
            Toast.makeText(this, "SMS app not found.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showWatchlistAlertManagerDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 16)
        }

        val etPlate = EditText(this).apply {
            hint = "Vehicle Number (e.g. MP05AB1234)"
            setText(lastLockedPlate ?: "")
        }
        container.addView(etPlate)

        val categories = arrayOf("STOLEN", "SUSPICIOUS", "WANTED")
        val spCategory = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, categories)
        }
        container.addView(spCategory)

        val etNote = EditText(this).apply {
            hint = "Alert note / FIR / reason (optional)"
        }
        container.addView(etNote)

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 14, 0, 8)
        }

        lateinit var renderAlerts: () -> Unit
        renderAlerts = {
            listContainer.removeAllViews()
            val all = historyStore.getAllWatchlist()
            if (all.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "No active vehicle alerts."
                    setPadding(6, 16, 6, 16)
                })
            } else {
                for (entry in all) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(16, 12, 16, 12)
                        setBackgroundColor(0x33FF2E4C)
                    }
                    row.addView(TextView(this).apply {
                        text = "[${entry.category}] ${entry.plate}"
                        textSize = 14f
                        setTextColor(0xFFFF4D6D.toInt())
                    })
                    if (entry.note.isNotBlank()) {
                        row.addView(TextView(this).apply {
                            text = "Note: ${entry.note} (${entry.addedAtText})"
                            textSize = 12f
                        })
                    }
                    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    btnRow.addView(Button(this).apply {
                        text = "Travel History"
                        textSize = 11f
                        setOnClickListener { showVehicleTimelineDialog(entry.plate) }
                    })
                    btnRow.addView(Button(this).apply {
                        text = "Remove"
                        textSize = 11f
                        setOnClickListener {
                            historyStore.removeWatchlist(entry.plate)
                            refreshWatchlistCache()
                            renderAlerts()
                        }
                    })
                    row.addView(btnRow)
                    listContainer.addView(row)
                    listContainer.addView(TextView(this).apply { height = 8 })
                }
            }
        }

        val btnAdd = Button(this).apply {
            text = "Add Alert Watchlist"
            setOnClickListener {
                val p = etPlate.text.toString().uppercase().replace(Regex("[^A-Z0-9]"), "")
                if (p.length < 6) {
                    Toast.makeText(this@MainActivity, "Enter a valid vehicle plate.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val cat = spCategory.selectedItem?.toString() ?: "SUSPICIOUS"
                historyStore.upsertWatchlist(p, cat, etNote.text.toString())
                refreshWatchlistCache()
                etPlate.setText("")
                etNote.setText("")
                renderAlerts()
                Toast.makeText(this@MainActivity, "Alert set: [$cat] $p", Toast.LENGTH_SHORT).show()
            }
        }
        container.addView(btnAdd)

        val scroll = ScrollView(this).apply { addView(listContainer) }
        container.addView(scroll)
        renderAlerts()

        AlertDialog.Builder(this)
            .setTitle("Alerts Watchlist (Stolen / Suspicious / Wanted)")
            .setView(container)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showVehicleTimelineDialog(plate: String) {
        val sightings = historyStore.getVehicleTimeline(plate, limit = 50)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 16, 28, 16)
        }

        val savedOwner = historyStore.getLocalOwner(plate)
        container.addView(TextView(this).apply {
            text = "Total Sightings: ${sightings.size}\nRTO: ${IndianPlateValidator.getRtoInfo(plate)}" +
                if (!savedOwner.isNullOrBlank()) "\nSaved Owner: $savedOwner" else ""
            textSize = 13f
            setTextColor(0xFFFFD166.toInt())
            setPadding(0, 0, 0, 12)
        })

        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (sightings.isEmpty()) {
            listLayout.addView(TextView(this).apply {
                text = "No ANPR movement sightings recorded for $plate yet."
                setPadding(8, 20, 8, 20)
            })
        } else {
            for ((idx, rec) in sightings.withIndex()) {
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(14, 12, 14, 12)
                    setBackgroundColor(if (rec.isAlert) 0x33FF2E4C else 0x2200E5FF)
                }
                val spd = if (rec.speedKmh > 2) " | ~${rec.speedKmh} km/h" else ""
                item.addView(TextView(this).apply {
                    text = "#${idx + 1} • ${rec.timestampText} @ ${rec.junctionName}"
                    textSize = 13f
                    setTextColor(0xFF00FF88.toInt())
                })
                item.addView(TextView(this).apply {
                    text = "Color: ${rec.vehicleColor.ifBlank { "N/A" }} | Type: ${rec.plateType}$spd\nHash: #${rec.evidenceHash}"
                    textSize = 11f
                })
                if (rec.snapshotPath.isNotBlank() && File(rec.snapshotPath).exists()) {
                    val bmp = BitmapFactory.decodeFile(rec.snapshotPath)
                    if (bmp != null) {
                        item.addView(ImageView(this).apply {
                            setImageBitmap(bmp)
                            adjustViewBounds = true
                            maxHeight = 200
                            setPadding(0, 6, 0, 4)
                        })
                    }
                }
                listLayout.addView(item)
                listLayout.addView(TextView(this).apply { height = 8 })
            }
        }

        container.addView(ScrollView(this).apply { addView(listLayout) })

        AlertDialog.Builder(this)
            .setTitle("Travel History: $plate")
            .setView(container)
            .setPositiveButton("Close", null)
            .setNeutralButton("Share Report") { _, _ ->
                val report = buildString {
                    appendLine("ANPR TRAVEL HISTORY REPORT: $plate")
                    appendLine("RTO: ${IndianPlateValidator.getRtoInfo(plate)}")
                    if (!savedOwner.isNullOrBlank()) appendLine("Owner: $savedOwner")
                    appendLine("Total Sightings: ${sightings.size}")
                    appendLine("---")
                    for (r in sightings) {
                        appendLine("${r.timestampText} | ${r.junctionName} | ${r.vehicleColor} | ~${r.speedKmh} km/h | #${r.evidenceHash}")
                    }
                }
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "ANPR Travel History - $plate")
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                startActivity(Intent.createChooser(share, "Share Vehicle Movement Report"))
            }
            .show()
    }

    private fun showEditLocalOwnerDialog(plate: String, currentOwner: String, onSaved: () -> Unit) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 12)
        }
        val etOwner = EditText(this).apply {
            hint = "e.g. OWNER: RAJESH VERMA | HERO SPLENDOR | PETROL"
            setText(if (currentOwner.startsWith("RC ") || currentOwner.contains("TEST MODE")) "" else currentOwner)
        }
        container.addView(TextView(this).apply {
            text = "Save verified owner details for $plate. Future camera scans will auto-display this in 0.1s:"
            textSize = 12f
            setPadding(0, 0, 0, 10)
        })
        container.addView(etOwner)

        AlertDialog.Builder(this)
            .setTitle("Save Owner Details ($plate)")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val txt = etOwner.text.toString().trim()
                if (txt.isNotBlank()) {
                    val formatted = if (txt.uppercase().startsWith("OWNER:")) txt else "OWNER: $txt"
                    historyStore.saveLocalOwner(plate, formatted)
                    if (lastLockedPlate == plate) {
                        latestOwnerText = formatted
                        binding.hudOverlay.updateOwnerOnly(formatted)
                    }
                    Toast.makeText(this, "Saved owner for $plate!", Toast.LENGTH_SHORT).show()
                    onSaved()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showHistoryVaultDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 16)
        }

        val etSearch = EditText(this).apply {
            hint = "Search plate, junction, city, alert or owner..."
        }
        container.addView(etSearch)

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 8)
        }
        val scroll = ScrollView(this).apply { addView(listContainer) }
        container.addView(scroll)

        lateinit var renderList: (String) -> Unit
        renderList = { query ->
            listContainer.removeAllViews()
            val records = historyStore.queryScans(query, limit = 40)
            if (records.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "No ANPR scan records found."
                    setPadding(8, 24, 8, 24)
                })
            } else {
                for (rec in records) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(16, 14, 16, 14)
                        setBackgroundColor(if (rec.isAlert) 0x33FF2E4C else 0x2200E5FF)
                    }
                    val alertTag = if (rec.isAlert) "[${rec.alertCategory.ifBlank { "ALERT" }}] " else ""
                    val title = TextView(this).apply {
                        text = "$alertTag${rec.plate} (${rec.plateType}) • ${rec.vehicleColor}"
                        textSize = 14f
                        setTextColor(if (rec.isAlert) 0xFFFF4D6D.toInt() else 0xFF00FF88.toInt())
                    }
                    val sub = TextView(this).apply {
                        val spd = if (rec.speedKmh > 2) " | ~${rec.speedKmh} km/h" else ""
                        text = "Junction: ${rec.junctionName}\n${rec.rtoInfo}$spd | ${rec.timestampText}\nID Hash: #${rec.evidenceHash}"
                        textSize = 12f
                    }
                    val localOwner = historyStore.getLocalOwner(rec.plate)
                    val displayOwner = localOwner ?: rec.ownerInfo
                    val ownerTv = TextView(this).apply {
                        val hasOwner = displayOwner.isNotBlank()
                        text = if (hasOwner) displayOwner else "OWNER: Tap Vahan or Save Owner below"
                        textSize = 12f
                        setTextColor(if (hasOwner) 0xFFFFD166.toInt() else 0xFFAAAAAA.toInt())
                        setPadding(0, 6, 0, 4)
                    }
                    card.addView(title)
                    card.addView(sub)
                    card.addView(ownerTv)

                    val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    val sightingsCount = historyStore.getSightingCount(rec.plate)
                    actionRow.addView(Button(this).apply {
                        text = "History ($sightingsCount)"
                        textSize = 10f
                        setOnClickListener { showVehicleTimelineDialog(rec.plate) }
                    })
                    actionRow.addView(Button(this).apply {
                        text = "Vahan"
                        textSize = 10f
                        setOnClickListener { openInAppVahanPortal(rec.plate) }
                    })
                    actionRow.addView(Button(this).apply {
                        text = "Edit Owner"
                        textSize = 10f
                        setOnClickListener {
                            showEditLocalOwnerDialog(rec.plate, displayOwner) {
                                renderList(etSearch.text?.toString() ?: "")
                            }
                        }
                    })
                    card.addView(actionRow)

                    if (rec.snapshotPath.isNotBlank() && File(rec.snapshotPath).exists()) {
                        val bmp = BitmapFactory.decodeFile(rec.snapshotPath)
                        if (bmp != null) {
                            val iv = ImageView(this).apply {
                                setImageBitmap(bmp)
                                adjustViewBounds = true
                                maxHeight = 220
                                setPadding(0, 8, 0, 4)
                            }
                            card.addView(iv)
                        }
                    }

                    listContainer.addView(card)
                    listContainer.addView(TextView(this).apply { height = 10 })
                }
            }
        }

        renderList("")
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderList(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        AlertDialog.Builder(this)
            .setTitle("ANPR Evidence Vault & Travel Logs")
            .setView(container)
            .setPositiveButton("Close", null)
            .setNeutralButton("Export CSV") { _, _ -> shareCsvLogs() }
            .setNegativeButton("Clear All") { _, _ ->
                historyStore.clearAll()
                recentOverlayLogs.clear()
                lastSavedPlateTime.clear()
                consensusEngine.clear()
                rcLookupClient.clearCache()
                Toast.makeText(this, "History & snapshots cleared.", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showSettingsDialog() {
        val pad = 38
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 20, pad, 16)
        }

        fun addLabel(txt: String) {
            container.addView(TextView(this).apply {
                text = txt
                textSize = 13f
                setPadding(0, 16, 0, 4)
            })
        }

        addLabel("ANPR Junction / Checkpoint Name:")
        val etJunction = EditText(this).apply {
            hint = DEFAULT_JUNCTION
            setText(prefs.getString("junction_name", DEFAULT_JUNCTION))
        }
        container.addView(etJunction)

        addLabel("Night De-Glare Exposure (-2 = Dark/Anti-Glare, 0 = Auto):")
        val seekExposure = SeekBar(this).apply {
            max = 4
            progress = prefs.getInt("exposure_idx", 2)
        }
        container.addView(seekExposure)

        val swRoi = SwitchCompat(this).apply {
            text = "Focus Scan Zone (ROI Box - Higher FPS)"
            isChecked = prefs.getBoolean("roi_enabled", true)
            setPadding(0, 14, 0, 6)
        }
        container.addView(swRoi)

        val swVoice = SwitchCompat(this).apply {
            text = "Voice Co-Pilot (Speak Alerts & Plates)"
            isChecked = prefs.getBoolean("voice_enabled", true)
            setPadding(0, 10, 0, 6)
        }
        container.addView(swVoice)

        val swBeep = SwitchCompat(this).apply {
            text = "Alert Alarm Beep Sound"
            isChecked = prefs.getBoolean("beep_enabled", true)
            setPadding(0, 10, 0, 10)
        }
        container.addView(swBeep)

        addLabel("Owner / RC API URL (use {PLATE} placeholder):")
        val etApiUrl = EditText(this).apply {
            hint = DEFAULT_RC_API_URL
            setText(getEffectiveRcApiUrl())
        }
        container.addView(etApiUrl)

        addLabel("RC API Key:")
        val etApiKey = EditText(this).apply {
            hint = "Your API Key"
            setText(getEffectiveRcApiKey())
        }
        container.addView(etApiKey)

        addLabel("API Header Name (Default: x-api-key):")
        val etApiHeader = EditText(this).apply {
            hint = "x-api-key"
            setText(getEffectiveRcApiHeader())
        }
        container.addView(etApiHeader)

        val swPost = SwitchCompat(this).apply {
            text = "Use POST JSON Request (Surepass / RapidAPI)"
            isChecked = prefs.getBoolean("rc_api_post", false)
            setPadding(0, 12, 0, 8)
        }
        container.addView(swPost)

        val tvTestResult = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(0xFFFFD166.toInt())
            setPadding(0, 6, 0, 6)
        }

        val btnTestApi = Button(this).apply {
            text = "Test RC API Connection (MP05AB1234)"
            setOnClickListener {
                val url = etApiUrl.text.toString().trim()
                val key = etApiKey.text.toString().trim()
                val header = etApiHeader.text.toString().trim().ifBlank { "x-api-key" }
                val usePost = swPost.isChecked
                tvTestResult.text = "Testing connection..."
                rcLookupClient.testConnection("MP05AB1234", url, key, header, usePost) { details ->
                    runOnUiThread {
                        tvTestResult.text = if (details.isSuccess) {
                            "OK: ${details.toHudLine()}"
                        } else {
                            "FAILED: ${details.toHudLine()}"
                        }
                    }
                }
            }
        }
        container.addView(btnTestApi)
        container.addView(tvTestResult)

        addLabel("Alert Webhook URL (Optional - Telegram/n8n/Server):")
        val etWebhook = EditText(this).apply {
            hint = "Enter Webhook POST URL"
            setText(prefs.getString("webhook_url", ""))
        }
        container.addView(etWebhook)

        container.addView(TextView(this).apply {
            text = "App Version: ALPR Tactical HUD v3.3"
            textSize = 12f
            setPadding(0, 14, 0, 4)
        })

        val scroll = ScrollView(this).apply { addView(container) }

        AlertDialog.Builder(this)
            .setTitle("Tactical HUD Settings")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val expIdx = seekExposure.progress
                val junc = etJunction.text.toString().trim().ifBlank { DEFAULT_JUNCTION }
                prefs.edit()
                    .putString("junction_name", junc)
                    .putInt("exposure_idx", expIdx)
                    .putBoolean("roi_enabled", swRoi.isChecked)
                    .putBoolean("voice_enabled", swVoice.isChecked)
                    .putBoolean("beep_enabled", swBeep.isChecked)
                    .putString("rc_api_url", etApiUrl.text.toString().trim().ifBlank { DEFAULT_RC_API_URL })
                    .putString("rc_api_key", etApiKey.text.toString().trim().ifBlank { DEFAULT_RC_API_KEY })
                    .putString("rc_api_header", etApiHeader.text.toString().trim().ifBlank { DEFAULT_RC_API_HEADER })
                    .putBoolean("rc_api_post", swPost.isChecked)
                    .putString("webhook_url", etWebhook.text.toString().trim())
                    .apply()

                binding.hudOverlay.setRoiVisible(swRoi.isChecked)
                binding.hudOverlay.setJunctionLabel(junc)
                applyCameraExposure(expIdx - 2)
                rcLookupClient.clearCache()
                Toast.makeText(this, "Settings applied!", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Vahan Portal") { _, _ -> openInAppVahanPortal(lastLockedPlate) }
            .show()
    }

    private fun openInAppVahanPortal(plate: String?) {
        if (!plate.isNullOrBlank()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Vehicle Plate", plate))
            Toast.makeText(this, "$plate copied! Paste in Vahan box.", Toast.LENGTH_SHORT).show()
        }

        val vahanUrl = "https" + "://vahan.parivahan.gov.in/nrservices/faces/user/citizen/citizenlogin.xhtml"

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topInfo = TextView(this).apply {
            text = if (!plate.isNullOrBlank()) {
                "Copied Plate: $plate (Long-press search box to Paste)"
            } else {
                "Vahan Citizen Portal (In-App View)"
            }
            textSize = 12f
            setTextColor(0xFFFFD166.toInt())
            setBackgroundColor(0xFF0A1622.toInt())
            setPadding(24, 16, 24, 16)
        }
        rootLayout.addView(topInfo)

        val webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.68f).toInt()
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = false
            }
            loadUrl(vahanUrl)
        }
        rootLayout.addView(webView)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Vahan Portal (In-App)")
            .setView(rootLayout)
            .setPositiveButton("Close") { d, _ -> d.dismiss() }
            .setNeutralButton("Save Owner") { _, _ ->
                if (!plate.isNullOrBlank()) {
                    showEditLocalOwnerDialog(plate, historyStore.getLocalOwner(plate) ?: "") {}
                } else {
                    Toast.makeText(this, "No plate scanned yet.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("SMS 7738299899") { _, _ -> openOfficialVahanSms(plate) }
            .create()

        dialog.setOnDismissListener {
            webView.stopLoading()
            webView.destroy()
        }
        dialog.show()
    }

    private fun applyCameraExposure(step: Int) {
        val cam = camera ?: return
        val range = cam.cameraInfo.exposureState.exposureCompensationRange
        if (range.lower == 0 && range.upper == 0) return
        val target = (step * 2).coerceIn(range.lower, range.upper)
        cam.cameraControl.setExposureCompensationIndex(target)
    }

    private fun shareCsvLogs() {
        val all = historyStore.queryScans(limit = 300)
        if (all.isEmpty()) {
            Toast.makeText(this, "No plates recorded yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val csvContent = buildString {
            appendLine("Plate,Type,Junction,RTO,Color,Speed_Kmh,Alert,Time,Owner,Hash")
            for (r in all) {
                appendLine("${r.plate},${r.plateType},\"${r.junctionName}\",\"${r.rtoInfo}\",${r.vehicleColor},${r.speedKmh},${r.alertCategory},\"${r.timestampText}\",\"${r.ownerInfo}\",${r.evidenceHash}")
            }
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ALPR Tactical ANPR Evidence Log")
            putExtra(Intent.EXTRA_TEXT, csvContent)
        }
        startActivity(Intent.createChooser(shareIntent, "Share ALPR CSV Log"))
    }

    private fun triggerAlertFeedback(plate: String, spokenPhrase: String, isPriority: Boolean) {
        val now = System.currentTimeMillis()
        if (isPriority) {
            val prevAlert = lastAlertTime[plate] ?: 0L
            if (now - prevAlert > 4500L) {
                lastAlertTime[plate] = now
                if (prefs.getBoolean("beep_enabled", true)) {
                    try {
                        toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 420)
                    } catch (_: Exception) { }
                }
                if (ttsReady && prefs.getBoolean("voice_enabled", true)) {
                    tts?.speak(spokenPhrase, TextToSpeech.QUEUE_FLUSH, null, "alert_$plate")
                }
            }
        } else if (ttsReady && prefs.getBoolean("voice_enabled", true)) {
            val prevSpoken = lastSpokenPlateTime[plate] ?: 0L
            if (now - prevSpoken > 15_000L) {
                lastSpokenPlateTime[plate] = now
                val spacedPlate = plate.toCharArray().joinToString(" ")
                tts?.speak("Detected $spacedPlate", TextToSpeech.QUEUE_ADD, null, "read_$plate")
            }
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
                applyCameraExposure(prefs.getInt("exposure_idx", 2) - 2)
                val factory = binding.previewView.meteringPointFactory
                val centerPt = factory.createPoint(0.5f, 0.45f)
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(centerPt).build())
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
                val roiEnabled = prefs.getBoolean("roi_enabled", true)
                val roiRect = binding.hudOverlay.getRoiRect()
                val nowMs = System.currentTimeMillis()

                val detectedVehicles = mutableListOf<DetectedVehicle>()
                if (objTask.isSuccessful) {
                    val objects = objTask.result ?: emptyList()
                    for (obj in objects) {
                        val b = obj.boundingBox
                        if (b.width() < 60 || b.height() < 60) continue
                        val colorName = VehicleColorDetector.detectVehicleColor(imageProxy, b, rotation)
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
                val activeWatchlist = watchlistCache
                var activeAlertBanner: String? = null

                val apiUrl = getEffectiveRcApiUrl()
                val apiKey = getEffectiveRcApiKey()
                val apiHeader = getEffectiveRcApiHeader()
                val usePost = prefs.getBoolean("rc_api_post", false)
                val webhookUrl = prefs.getString("webhook_url", "") ?: ""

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

                            if (roiEnabled && !roiRect.contains(mappedBox.centerX(), mappedBox.centerY())) {
                                continue
                            }

                            val metrics = consensusEngine.evaluate(validPlate, mappedBox, viewW, nowMs) ?: continue
                            val rtoInfo = IndianPlateValidator.getRtoInfo(validPlate)
                            val plateType = VehicleColorDetector.detectPlateCategory(
                                imageProxy, box, rotation, IndianPlateValidator.isBhSeries(validPlate)
                            )

                            val matchedVehicleColor = detectedVehicles.firstOrNull {
                                RectF.intersects(it.box, mappedBox)
                            }?.colorName ?: ""

                            val localOwner = historyStore.getLocalOwner(validPlate)
                            val cachedRc = rcLookupClient.getCached(validPlate)
                            val watchEntry = activeWatchlist[validPlate]
                            val isColorMismatch = cachedRc?.checkVisualMismatch(matchedVehicleColor) == true
                            val isFollowing = metrics.isFollowing
                            val isAnyAlert = watchEntry != null || isColorMismatch || isFollowing

                            val alertCategory = when {
                                watchEntry != null -> watchEntry.category
                                isColorMismatch -> "MISMATCH"
                                isFollowing -> "FOLLOWING"
                                else -> ""
                            }

                            val alertReason = when {
                                watchEntry != null -> "${watchEntry.category}: $validPlate"
                                isColorMismatch -> "COLOR MISMATCH"
                                isFollowing -> "FOLLOWING: $validPlate"
                                else -> ""
                            }

                            if (isAnyAlert) {
                                activeAlertBanner = alertReason
                                val spaced = validPlate.toCharArray().joinToString(" ")
                                val speech = when {
                                    watchEntry != null -> "Warning! ${watchEntry.category} vehicle $spaced detected"
                                    isColorMismatch -> "Alert! Vehicle colour mismatch for $spaced"
                                    else -> "Caution! Vehicle $spaced following repeatedly"
                                }
                                triggerAlertFeedback(validPlate, speech, isPriority = true)
                            } else {
                                triggerAlertFeedback(validPlate, "", isPriority = false)
                            }

                            val resolvedOwnerLine = localOwner
                                ?: cachedRc?.toHudLine()?.takeIf { it.isNotBlank() }

                            detectedPlates.add(
                                DetectedPlate(
                                    text = validPlate,
                                    plateType = plateType,
                                    rtoInfo = rtoInfo,
                                    ownerShort = resolvedOwnerLine ?: "Fetching RC...",
                                    distanceMeters = metrics.distanceMeters,
                                    speedKmh = metrics.speedKmh,
                                    isAlert = isAnyAlert,
                                    alertReason = alertCategory,
                                    box = mappedBox
                                )
                            )

                            if (lockedTargetPlate == null || lockedTargetPlate == validPlate) {
                                lastLockedPlate = validPlate
                                val spdPart = if (metrics.speedKmh > 2) " | ~${metrics.speedKmh}km/h" else ""
                                val colPart = if (matchedVehicleColor.isNotBlank()) " | $matchedVehicleColor" else ""
                                latestSummaryText = "$validPlate [$plateType]$colPart$spdPart"
                                latestOwnerText = resolvedOwnerLine
                                    ?: "Fetching owner details for $validPlate..."
                            }

                            val prevSaved = lastSavedPlateTime[validPlate] ?: 0L
                            if (nowMs - prevSaved >= RESIGHT_COOLDOWN_MS) {
                                lastSavedPlateTime[validPlate] = nowMs
                                val junction = getCurrentJunctionName()
                                val ts = timeFormatter.format(Date())
                                val flag = if (isAnyAlert) "[$alertCategory] " else ""
                                recentOverlayLogs.add(0, "$flag$validPlate @ $junction [$ts]")
                                if (recentOverlayLogs.size > 20) recentOverlayLogs.removeAt(recentOverlayLogs.lastIndex)

                                val snapPath = historyStore.saveSnapshotFromProxy(imageProxy, validPlate, rotation)
                                val savedRec = historyStore.insertScan(
                                    plate = validPlate,
                                    plateType = plateType,
                                    rtoInfo = rtoInfo,
                                    vehicleColor = matchedVehicleColor,
                                    speedKmh = metrics.speedKmh,
                                    ownerInfo = resolvedOwnerLine ?: "",
                                    isAlert = isAnyAlert,
                                    alertCategory = alertCategory,
                                    junctionName = junction,
                                    snapshotPath = snapPath
                                )

                                if (webhookUrl.isNotBlank()) {
                                    val payload = JSONObject().apply {
                                        put("plate", validPlate)
                                        put("plate_type", plateType)
                                        put("junction", junction)
                                        put("rto", rtoInfo)
                                        put("color", matchedVehicleColor)
                                        put("speed_kmh", metrics.speedKmh)
                                        put("distance_m", metrics.distanceMeters)
                                        put("alert", isAnyAlert)
                                        put("alert_category", alertCategory)
                                        put("hash", savedRec.evidenceHash)
                                        put("timestamp", nowMs)
                                    }.toString()
                                    rcLookupClient.emitWebhookAsync(webhookUrl, payload)
                                }
                            }

                            if (localOwner == null && (cachedRc == null || !cachedRc.isSuccess)) {
                                rcLookupClient.fetchIfNeeded(validPlate, apiUrl, apiKey, apiHeader, usePost) { p, details ->
                                    val line = details.toHudLine()
                                    if (line.isNotBlank() && historyStore.getLocalOwner(p) == null) {
                                        historyStore.updateOwnerInfo(p, line)
                                        if (p == lastLockedPlate || lastLockedPlate == null) {
                                            latestOwnerText = line
                                            runOnUiThread { binding.hudOverlay.updateOwnerOnly(line) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                binding.hudOverlay.updateHud(
                    detectedVehicles = detectedVehicles,
                    detectedPlates = detectedPlates,
                    logs = recentOverlayLogs.toList(),
                    latestSummary = latestSummaryText,
                    latestOwnerInfo = latestOwnerText,
                    fps = calculateFps(),
                    alertReason = activeAlertBanner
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
        tts?.stop()
        tts?.shutdown()
    }
}
