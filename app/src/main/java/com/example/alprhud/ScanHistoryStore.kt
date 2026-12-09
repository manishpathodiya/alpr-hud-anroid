package com.example.alprhud

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ScanRecord(
    val id: Long,
    val plate: String,
    val plateType: String,
    val rtoInfo: String,
    val vehicleColor: String,
    val speedKmh: Int,
    val ownerInfo: String,
    val isAlert: Boolean,
    val alertCategory: String,
    val junctionName: String,
    val timestampText: String,
    val snapshotPath: String,
    val evidenceHash: String
)

data class WatchlistEntry(
    val plate: String,
    val category: String,
    val note: String,
    val addedAtText: String
)

class ScanHistoryStore(private val context: Context) :
    SQLiteOpenHelper(context, "alpr_tactical_v3.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE scans (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                plate TEXT NOT NULL,
                plate_type TEXT,
                rto_info TEXT,
                vehicle_color TEXT,
                speed_kmh INTEGER,
                owner_info TEXT,
                is_alert INTEGER,
                alert_category TEXT,
                junction_name TEXT,
                timestamp_ms INTEGER,
                timestamp_text TEXT,
                snapshot_path TEXT,
                evidence_hash TEXT
            )
            """.trimIndent()
        )
        createAuxTables(db)
    }

    private fun createAuxTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS watchlist_alerts (
                plate TEXT PRIMARY KEY,
                category TEXT NOT NULL,
                note TEXT,
                added_at TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_owners (
                plate TEXT PRIMARY KEY,
                owner_info TEXT NOT NULL,
                updated_at INTEGER
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            try { db.execSQL("ALTER TABLE scans ADD COLUMN alert_category TEXT DEFAULT ''") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE scans ADD COLUMN junction_name TEXT DEFAULT 'Mobile ANPR'") } catch (_: Exception) {}
            createAuxTables(db)
        }
    }

    @Synchronized
    fun insertScan(
        plate: String,
        plateType: String,
        rtoInfo: String,
        vehicleColor: String,
        speedKmh: Int,
        ownerInfo: String,
        isAlert: Boolean,
        alertCategory: String,
        junctionName: String,
        snapshotPath: String
    ): ScanRecord {
        val now = System.currentTimeMillis()
        val tsText = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()).format(Date(now))
        val hash = sha256("$plate|$rtoInfo|$junctionName|$now|$snapshotPath").take(16).uppercase()

        val values = ContentValues().apply {
            put("plate", plate)
            put("plate_type", plateType)
            put("rto_info", rtoInfo)
            put("vehicle_color", vehicleColor)
            put("speed_kmh", speedKmh)
            put("owner_info", ownerInfo)
            put("is_alert", if (isAlert) 1 else 0)
            put("alert_category", alertCategory)
            put("junction_name", junctionName)
            put("timestamp_ms", now)
            put("timestamp_text", tsText)
            put("snapshot_path", snapshotPath)
            put("evidence_hash", hash)
        }
        val id = writableDatabase.insert("scans", null, values)
        return ScanRecord(
            id, plate, plateType, rtoInfo, vehicleColor, speedKmh,
            ownerInfo, isAlert, alertCategory, junctionName, tsText, snapshotPath, hash
        )
    }

    @Synchronized
    fun updateOwnerInfo(plate: String, ownerInfo: String) {
        if (ownerInfo.isBlank()) return
        val values = ContentValues().apply { put("owner_info", ownerInfo) }
        writableDatabase.update("scans", values, "plate = ?", arrayOf(plate))
    }

    @Synchronized
    fun saveLocalOwner(plate: String, ownerInfo: String) {
        val cleanPlate = plate.uppercase().replace(Regex("[^A-Z0-9]"), "")
        if (cleanPlate.isBlank() || ownerInfo.isBlank()) return
        val values = ContentValues().apply {
            put("plate", cleanPlate)
            put("owner_info", ownerInfo.trim())
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("local_owners", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        updateOwnerInfo(cleanPlate, ownerInfo.trim())
    }

    @Synchronized
    fun getLocalOwner(plate: String): String? {
        val cursor = readableDatabase.query(
            "local_owners",
            arrayOf("owner_info"),
            "plate = ?",
            arrayOf(plate.uppercase()),
            null, null, null
        )
        cursor.use { c ->
            if (c.moveToFirst()) {
                return c.getString(0)?.takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    @Synchronized
    fun upsertWatchlist(plate: String, category: String, note: String) {
        val cleanPlate = plate.uppercase().replace(Regex("[^A-Z0-9]"), "")
        if (cleanPlate.length < 6) return
        val ts = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date())
        val values = ContentValues().apply {
            put("plate", cleanPlate)
            put("category", category.uppercase())
            put("note", note.trim())
            put("added_at", ts)
        }
        writableDatabase.insertWithOnConflict("watchlist_alerts", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun removeWatchlist(plate: String) {
        writableDatabase.delete("watchlist_alerts", "plate = ?", arrayOf(plate.uppercase()))
    }

    @Synchronized
    fun getAllWatchlist(): List<WatchlistEntry> {
        val list = mutableListOf<WatchlistEntry>()
        val cursor = readableDatabase.query("watchlist_alerts", null, null, null, null, null, "plate ASC")
        cursor.use { c ->
            while (c.moveToNext()) {
                list.add(
                    WatchlistEntry(
                        plate = c.getString(c.getColumnIndexOrThrow("plate")),
                        category = c.getString(c.getColumnIndexOrThrow("category")) ?: "SUSPICIOUS",
                        note = c.getString(c.getColumnIndexOrThrow("note")) ?: "",
                        addedAtText = c.getString(c.getColumnIndexOrThrow("added_at")) ?: ""
                    )
                )
            }
        }
        return list
    }

    @Synchronized
    fun getWatchlistMap(): Map<String, WatchlistEntry> {
        return getAllWatchlist().associateBy { it.plate }
    }

    @Synchronized
    fun getVehicleTimeline(plate: String, limit: Int = 50): List<ScanRecord> {
        val list = mutableListOf<ScanRecord>()
        val cursor = readableDatabase.query(
            "scans",
            null,
            "plate = ?",
            arrayOf(plate.uppercase()),
            null,
            null,
            "id DESC",
            "$limit"
        )
        cursor.use { c ->
            while (c.moveToNext()) {
                list.add(readScanCursor(c))
            }
        }
        return list
    }

    @Synchronized
    fun getSightingCount(plate: String): Int {
        val cursor = readableDatabase.rawQuery("SELECT COUNT(*) FROM scans WHERE plate = ?", arrayOf(plate.uppercase()))
        cursor.use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    @Synchronized
    fun queryScans(searchQuery: String = "", limit: Int = 60): List<ScanRecord> {
        val list = mutableListOf<ScanRecord>()
        val q = searchQuery.trim()
        val cursor = if (q.isEmpty()) {
            readableDatabase.query("scans", null, null, null, null, null, "id DESC", "$limit")
        } else {
            val like = "%$q%"
            readableDatabase.query(
                "scans",
                null,
                "plate LIKE ? OR rto_info LIKE ? OR vehicle_color LIKE ? OR owner_info LIKE ? OR junction_name LIKE ? OR alert_category LIKE ?",
                arrayOf(like, like, like, like, like, like),
                null,
                null,
                "id DESC",
                "$limit"
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                list.add(readScanCursor(c))
            }
        }
        return list
    }

    private fun readScanCursor(c: android.database.Cursor): ScanRecord {
        val alertCatIdx = c.getColumnIndex("alert_category")
        val juncIdx = c.getColumnIndex("junction_name")
        return ScanRecord(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            plate = c.getString(c.getColumnIndexOrThrow("plate")),
            plateType = c.getString(c.getColumnIndexOrThrow("plate_type")) ?: "",
            rtoInfo = c.getString(c.getColumnIndexOrThrow("rto_info")) ?: "",
            vehicleColor = c.getString(c.getColumnIndexOrThrow("vehicle_color")) ?: "",
            speedKmh = c.getInt(c.getColumnIndexOrThrow("speed_kmh")),
            ownerInfo = c.getString(c.getColumnIndexOrThrow("owner_info")) ?: "",
            isAlert = c.getInt(c.getColumnIndexOrThrow("is_alert")) == 1,
            alertCategory = if (alertCatIdx >= 0) (c.getString(alertCatIdx) ?: "") else "",
            junctionName = if (juncIdx >= 0) (c.getString(juncIdx) ?: "Mobile ANPR") else "Mobile ANPR",
            timestampText = c.getString(c.getColumnIndexOrThrow("timestamp_text")) ?: "",
            snapshotPath = c.getString(c.getColumnIndexOrThrow("snapshot_path")) ?: "",
            evidenceHash = c.getString(c.getColumnIndexOrThrow("evidence_hash")) ?: ""
        )
    }

    @Synchronized
    fun clearAll() {
        writableDatabase.delete("scans", null, null)
        val snapDir = File(context.filesDir, "snapshots")
        snapDir.listFiles()?.forEach { it.delete() }
    }

    fun saveSnapshotFromProxy(imageProxy: ImageProxy, plate: String, rotation: Int): String {
        return try {
            val nv21 = yuv420ToNv21(imageProxy) ?: return ""
            val yuvImage = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
            val baos = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, imageProxy.width, imageProxy.height), 72, baos)
            val jpegBytes = baos.toByteArray()
            val rawBmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return ""

            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotatedBmp = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true)
            if (rotatedBmp != rawBmp) rawBmp.recycle()

            val snapDir = File(context.filesDir, "snapshots").apply { mkdirs() }
            val outFile = File(snapDir, "${plate}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { fos ->
                rotatedBmp.compress(Bitmap.CompressFormat.JPEG, 78, fos)
            }
            rotatedBmp.recycle()
            outFile.absolutePath
        } catch (_: Exception) {
            ""
        }
    }

    private fun yuv420ToNv21(image: ImageProxy): ByteArray? {
        val planes = image.planes
        if (planes.size < 3) return null
        val w = image.width
        val h = image.height
        val nv21 = ByteArray(w * h * 3 / 2)

        val yBuf = planes[0].buffer
        val uBuf = planes[1].buffer
        val vBuf = planes[2].buffer
        val yRowStride = planes[0].rowStride
        val yPixelStride = planes[0].pixelStride
        val uvRowStride = planes[1].rowStride
        val uvPixelStride = planes[1].pixelStride

        var pos = 0
        for (row in 0 until h) {
            for (col in 0 until w) {
                nv21[pos++] = yBuf.get(row * yRowStride + col * yPixelStride)
            }
        }
        val uvH = h / 2
        val uvW = w / 2
        for (row in 0 until uvH) {
            for (col in 0 until uvW) {
                val idx = row * uvRowStride + col * uvPixelStride
                nv21[pos++] = vBuf.get(idx)
                nv21[pos++] = uBuf.get(idx)
            }
        }
        return nv21
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
