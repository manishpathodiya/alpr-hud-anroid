package com.example.alprhud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View

data class DetectedVehicle(
    val trackId: Int?,
    val label: String,
    val colorName: String,
    val box: RectF
)

data class DetectedPlate(
    val text: String,
    val rtoInfo: String,
    val ownerLine: String?,
    val isWatchlist: Boolean,
    val box: RectF
)

class HudOverlayView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var vehicles: List<DetectedVehicle> = emptyList()
    private var plates: List<DetectedPlate> = emptyList()
    private var recentLogs: List<String> = emptyList()
    private var activeSummary: String = "SCANNING VEHICLES & PLATES..."
    private var activeOwnerInfo: String = ""
    private var fpsText: String = "FPS: --"
    private var alertFlash: Boolean = false

    private val vehicleBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00D4FF")
        style = Paint.Style.STROKE
        strokeWidth = 4f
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
        color = Color.argb(195, 8, 14, 22)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint().apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 0, 229, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val cyanTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        textSize = 31f
        typeface = Typeface.MONOSPACE
    }
    private val smallTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7CEEFF")
        textSize = 26f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val plateLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00FF88")
        textSize = 36f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val alertTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF4D6D")
        textSize = 36f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val ownerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD166")
        textSize = 26f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val logTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C7F9CC")
        textSize = 26f
        typeface = Typeface.MONOSPACE
    }

    fun updateHud(
        detectedVehicles: List<DetectedVehicle>,
        detectedPlates: List<DetectedPlate>,
        logs: List<String>,
        latestSummary: String,
        latestOwnerInfo: String,
        fps: Float,
        isAlert: Boolean
    ) {
        vehicles = detectedVehicles
        plates = detectedPlates
        recentLogs = logs
        activeSummary = latestSummary
        activeOwnerInfo = latestOwnerInfo
        fpsText = "FPS:${"%.1f".format(fps)} | OBJ:${detectedVehicles.size}"
        alertFlash = isAlert
        postInvalidate()
    }

    fun updateOwnerOnly(ownerLine: String) {
        activeOwnerInfo = ownerLine
        postInvalidate()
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
        val maxTextW = (width - 56f).coerceAtLeast(100f)

        if (alertFlash) {
            canvas.drawRect(6f, 6f, width - 6f, height - 6f, alertBoxPaint)
        }

        val cx = width / 2f
        val cy = height / 2f - 40f
        canvas.drawLine(cx - 24f, cy, cx + 24f, cy, guidePaint)
        canvas.drawLine(cx, cy - 24f, cx, cy + 24f, guidePaint)

        canvas.drawRect(0f, 0f, width.toFloat(), 108f, barBgPaint)
        canvas.drawLine(0f, 108f, width.toFloat(), 108f, if (alertFlash) alertBoxPaint else borderPaint)
        canvas.drawText(
            if (alertFlash) "ALERT // WATCHLIST!" else "ALPR HUD v2.0",
            28f, 68f,
            if (alertFlash) alertTextPaint else cyanTextPaint
        )
        val fpsW = cyanTextPaint.measureText(fpsText)
        canvas.drawText(fpsText, width - fpsW - 24f, 68f, cyanTextPaint)

        for (v in vehicles) {
            drawCorners(canvas, v.box, 36f, vehicleBoxPaint)
            val idStr = v.trackId?.let { "#$it" } ?: ""
            val tag = listOf("${v.label.uppercase()} $idStr".trim(), v.colorName)
                .filter { it.isNotBlank() }
                .joinToString(" | ")
            val tagW = smallTagPaint.measureText(tag) + 20f
            val tagTop = (v.box.top - 42f).coerceAtLeast(116f)
            val tagLeft = v.box.left.coerceIn(8f, (width - tagW - 8f).coerceAtLeast(8f))
            canvas.drawRect(tagLeft, tagTop, tagLeft + tagW, tagTop + 38f, barBgPaint)
            canvas.drawText(tag, tagLeft + 10f, tagTop + 28f, smallTagPaint)
        }

        for (item in plates) {
            val paint = if (item.isWatchlist) alertBoxPaint else plateBoxPaint
            val textPaint = if (item.isWatchlist) alertTextPaint else plateLabelPaint
            drawCorners(canvas, item.box, 26f, paint)

            val line1 = if (item.isWatchlist) "! ${item.text}" else item.text
            val line2 = item.rtoInfo
            val badgeW = maxOf(textPaint.measureText(line1), smallTagPaint.measureText(line2)) + 28f
            val badgeTop = (item.box.top - 92f).coerceAtLeast(116f)
            val badgeLeft = item.box.left.coerceIn(8f, (width - badgeW - 8f).coerceAtLeast(8f))

            canvas.drawRect(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + 86f, barBgPaint)
            canvas.drawText(line1, badgeLeft + 12f, badgeTop + 40f, textPaint)
            canvas.drawText(line2, badgeLeft + 12f, badgeTop + 74f, smallTagPaint)
        }

        val panelTop = height - 340f
        canvas.drawRect(0f, panelTop, width.toFloat(), height.toFloat(), barBgPaint)
        canvas.drawLine(0f, panelTop, width.toFloat(), panelTop, if (alertFlash) alertBoxPaint else borderPaint)

        canvas.drawText(fitText(activeSummary, plateLabelPaint, maxTextW), 28f, panelTop + 44f, plateLabelPaint)
        if (activeOwnerInfo.isNotBlank()) {
            canvas.drawText(fitText(activeOwnerInfo, ownerTextPaint, maxTextW), 28f, panelTop + 86f, ownerTextPaint)
        }

        canvas.drawText("RECENT LOGS:", 28f, panelTop + 136f, cyanTextPaint)
        recentLogs.take(4).forEachIndexed { idx, log ->
            canvas.drawText(fitText(log, logTextPaint, maxTextW), 28f, panelTop + 180f + (idx * 36f), logTextPaint)
        }
    }
}
