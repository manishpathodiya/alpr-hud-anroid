package com.example.alprhud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

data class DetectedVehicle(
    val trackId: Int?,
    val label: String,
    val colorName: String,
    val box: RectF
)

data class DetectedPlate(
    val text: String,
    val plateType: String,
    val rtoInfo: String,
    val ownerShort: String,
    val distanceMeters: Float,
    val speedKmh: Int,
    val isAlert: Boolean,
    val alertReason: String,
    val box: RectF
)

class HudOverlayView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var vehicles: List<DetectedVehicle> = emptyList()
    private var plates: List<DetectedPlate> = emptyList()
    private var recentLogs: List<String> = emptyList()
    private var activeSummary: String = "SCANNING VEHICLES & PLATES..."
    private var activeOwnerInfo: String = ""
    private var junctionBanner: String = "ANPR UNIT"
    private var fpsText: String = "FPS: --"
    private var alertBanner: String? = null
    private var lockedTrackId: Int? = null
    private var lockedPlateText: String? = null
    private var isMirrored: Boolean = false
    private var showRoiBox: Boolean = true

    var onTargetTapped: ((trackId: Int?, plateText: String?) -> Unit)? = null

    private val vehicleBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00D4FF")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val dimBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 0, 212, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val lockedTargetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD166")
        style = Paint.Style.STROKE
        strokeWidth = 7f
    }
    private val plateBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00FF88")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val alertBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF2E4C")
        style = Paint.Style.STROKE
        strokeWidth = 9f
    }
    private val barBgPaint = Paint().apply {
        color = Color.argb(198, 8, 14, 22)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint().apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val roiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 255, 136)
        style = Paint.Style.STROKE
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }
    private val cyanTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        textSize = 28f
        typeface = Typeface.MONOSPACE
    }
    private val smallTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7CEEFF")
        textSize = 24f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val plateLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00FF88")
        textSize = 33f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val alertTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF4D6D")
        textSize = 32f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val ownerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD166")
        textSize = 24f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val logTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C7F9CC")
        textSize = 24f
        typeface = Typeface.MONOSPACE
    }

    fun getRoiRect(): RectF {
        val left = width * 0.08f
        val right = width * 0.92f
        val top = height * 0.22f
        val bottom = height * 0.68f
        return RectF(left, top, right, bottom)
    }

    fun setMirrorMode(enabled: Boolean) {
        isMirrored = enabled
        postInvalidate()
    }

    fun setRoiVisible(visible: Boolean) {
        showRoiBox = visible
        postInvalidate()
    }

    fun setJunctionLabel(label: String) {
        junctionBanner = label
        postInvalidate()
    }

    fun updateHud(
        detectedVehicles: List<DetectedVehicle>,
        detectedPlates: List<DetectedPlate>,
        logs: List<String>,
        latestSummary: String,
        latestOwnerInfo: String,
        fps: Float,
        alertReason: String?
    ) {
        vehicles = detectedVehicles
        plates = detectedPlates
        recentLogs = logs
        activeSummary = latestSummary
        activeOwnerInfo = latestOwnerInfo
        fpsText = "FPS:${"%.1f".format(fps)} | OBJ:${detectedVehicles.size}"
        alertBanner = alertReason
        postInvalidate()
    }

    fun updateOwnerOnly(ownerLine: String) {
        activeOwnerInfo = ownerLine
        postInvalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            val tapX = if (isMirrored) width - event.x else event.x
            val tapY = event.y

            val hitPlate = plates.firstOrNull { it.box.contains(tapX, tapY) }
            if (hitPlate != null) {
                lockedPlateText = if (lockedPlateText == hitPlate.text) null else hitPlate.text
                onTargetTapped?.invoke(lockedTrackId, lockedPlateText)
                postInvalidate()
                return true
            }

            val hitVeh = vehicles.firstOrNull { it.box.contains(tapX, tapY) }
            if (hitVeh != null) {
                lockedTrackId = if (lockedTrackId == hitVeh.trackId) null else hitVeh.trackId
                onTargetTapped?.invoke(lockedTrackId, lockedPlateText)
                postInvalidate()
                return true
            }

            if (lockedTrackId != null || lockedPlateText != null) {
                lockedTrackId = null
                lockedPlateText = null
                onTargetTapped?.invoke(null, null)
                postInvalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun drawCorners(canvas: Canvas, r: RectF, len: Float, paint: Paint) {
        canvas.drawLine(r.left, r.top, r.left + len, r.top, paint)
        canvas.drawLine(r.left, r.top, r.left, r.top + len, paint)
        canvas.drawLine(r.right, r.top, r.right - len, r.top, paint)
        canvas.drawLine(r.right, r.top, r.right, r.top + len, paint)
        canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, paint)
        canvas.drawLine(r.left, r.bottom, r.left, r.bottom - len, paint)
        canvas.drawLine(r.right, r.bottom, r.right - len, r.bottom, paint)
        canvas.drawLine(r.right, r.bottom, r.right, r.bottom - len, paint)
    }

    private fun fitText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 3 && paint.measureText(text.substring(0, end) + "...") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "..."
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        if (isMirrored) {
            canvas.scale(-1f, 1f, width / 2f, height / 2f)
        }

        val maxTextW = (width - 56f).coerceAtLeast(100f)
        val hasAlert = !alertBanner.isNullOrBlank()

        if (hasAlert) {
            canvas.drawRect(6f, 6f, width - 6f, height - 6f, alertBoxPaint)
        }

        if (showRoiBox) {
            val roi = getRoiRect()
            canvas.drawRect(roi, roiPaint)
            canvas.drawText("ANPR ZONE // $junctionBanner", roi.left + 12f, roi.top - 10f, smallTagPaint)
        }

        canvas.drawRect(0f, 0f, width.toFloat(), 108f, barBgPaint)
        canvas.drawLine(0f, 108f, width.toFloat(), 108f, if (hasAlert) alertBoxPaint else borderPaint)
        val headerTitle = when {
            hasAlert -> "ALERT // $alertBanner"
            lockedTrackId != null || lockedPlateText != null -> "TARGET LOCKED"
            else -> "ALPR HUD v3.3"
        }
        canvas.drawText(
            fitText(headerTitle, cyanTextPaint, width - 290f),
            24f, 68f,
            if (hasAlert) alertTextPaint else cyanTextPaint
        )
        val fpsW = cyanTextPaint.measureText(fpsText)
        canvas.drawText(fpsText, width - fpsW - 20f, 68f, cyanTextPaint)

        for (v in vehicles) {
            val isThisLocked = lockedTrackId != null && v.trackId == lockedTrackId
            val boxPaint = when {
                isThisLocked -> lockedTargetPaint
                lockedTrackId != null -> dimBoxPaint
                else -> vehicleBoxPaint
            }
            drawCorners(canvas, v.box, 36f, boxPaint)

            val idStr = v.trackId?.let { "#$it" } ?: ""
            val lockPrefix = if (isThisLocked) "[LOCK] " else ""
            val tag = listOf("$lockPrefix${v.label.uppercase()} $idStr".trim(), v.colorName)
                .filter { it.isNotBlank() }
                .joinToString(" | ")
            val tagW = smallTagPaint.measureText(tag) + 20f
            val tagTop = (v.box.top - 42f).coerceAtLeast(116f)
            val tagLeft = v.box.left.coerceIn(8f, (width - tagW - 8f).coerceAtLeast(8f))
            canvas.drawRect(tagLeft, tagTop, tagLeft + tagW, tagTop + 38f, barBgPaint)
            canvas.drawText(tag, tagLeft + 10f, tagTop + 28f, if (isThisLocked) ownerTextPaint else smallTagPaint)
        }

        for (item in plates) {
            val isThisLocked = lockedPlateText != null && item.text == lockedPlateText
            val paint = when {
                item.isAlert -> alertBoxPaint
                isThisLocked -> lockedTargetPaint
                else -> plateBoxPaint
            }
            val textPaint = if (item.isAlert) alertTextPaint else plateLabelPaint
            drawCorners(canvas, item.box, 26f, paint)

            val line1 = if (item.isAlert && item.alertReason.isNotBlank()) {
                "${item.text} [${item.alertReason}]"
            } else {
                "${item.text} [${item.plateType}]"
            }
            val distStr = "~${"%.1f".format(item.distanceMeters)}m"
            val spdStr = if (item.speedKmh > 2) " | ~${item.speedKmh} km/h" else ""
            val line2 = "${item.rtoInfo} | $distStr$spdStr"
            val hasOwner = item.ownerShort.isNotBlank()

            val badgeH = if (hasOwner) 120f else 86f
            val rawBadgeW = maxOf(
                textPaint.measureText(line1),
                smallTagPaint.measureText(line2),
                if (hasOwner) ownerTextPaint.measureText(item.ownerShort) else 0f
            ) + 28f
            val badgeW = rawBadgeW.coerceAtMost(width - 16f)
            val badgeTop = (item.box.top - badgeH - 6f).coerceAtLeast(116f)
            val badgeLeft = item.box.left.coerceIn(8f, (width - badgeW - 8f).coerceAtLeast(8f))

            canvas.drawRect(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH, barBgPaint)
            canvas.drawText(fitText(line1, textPaint, badgeW - 24f), badgeLeft + 12f, badgeTop + 40f, textPaint)
            canvas.drawText(fitText(line2, smallTagPaint, badgeW - 24f), badgeLeft + 12f, badgeTop + 74f, smallTagPaint)
            if (hasOwner) {
                canvas.drawText(fitText(item.ownerShort, ownerTextPaint, badgeW - 24f), badgeLeft + 12f, badgeTop + 108f, ownerTextPaint)
            }
        }

        val panelTop = height - 340f
        canvas.drawRect(0f, panelTop, width.toFloat(), height.toFloat(), barBgPaint)
        canvas.drawLine(0f, panelTop, width.toFloat(), panelTop, if (hasAlert) alertBoxPaint else borderPaint)

        canvas.drawText(fitText(activeSummary, plateLabelPaint, maxTextW), 24f, panelTop + 44f, plateLabelPaint)
        if (activeOwnerInfo.isNotBlank()) {
            canvas.drawText(fitText(activeOwnerInfo, ownerTextPaint, maxTextW), 24f, panelTop + 86f, ownerTextPaint)
        }

        canvas.drawText("ANPR SIGHTINGS:", 24f, panelTop + 136f, cyanTextPaint)
        recentLogs.take(4).forEachIndexed { idx, log ->
            canvas.drawText(fitText(log, logTextPaint, maxTextW), 24f, panelTop + 180f + (idx * 36f), logTextPaint)
        }

        canvas.restore()
    }
}
