package com.example.alprhud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View

data class DetectedPlate(val text: String, val box: RectF)

class HudOverlayView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var plates: List<DetectedPlate> = emptyList()
    private var recentLogs: List<String> = emptyList()
    private var fpsText: String = "FPS: --"

    private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00FF88")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val barBgPaint = Paint().apply {
        color = Color.argb(185, 10, 16, 24)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint().apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val cyanTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        textSize = 36f
        typeface = Typeface.MONOSPACE
    }
    private val plateLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00FF88")
        textSize = 42f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val logTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00FF88")
        textSize = 32f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    fun updateHud(detected: List<DetectedPlate>, logs: List<String>, fps: Float) {
        plates = detected
        recentLogs = logs
        fpsText = "FPS: ${"%.1f".format(fps)}"
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        canvas.drawRect(0f, 0f, width.toFloat(), 110f, barBgPaint)
        canvas.drawLine(0f, 110f, width.toFloat(), 110f, borderPaint)
        canvas.drawText("ALPR HUD // LIVE", 32f, 70f, cyanTextPaint)
        canvas.drawText(fpsText, width - 250f, 70f, cyanTextPaint)

        for (item in plates) {
            val r = item.box
            val len = 28f
            canvas.drawLine(r.left, r.top, r.left + len, r.top, reticlePaint)
            canvas.drawLine(r.left, r.top, r.left, r.top + len, reticlePaint)
            canvas.drawLine(r.right, r.top, r.right - len, r.top, reticlePaint)
            canvas.drawLine(r.right, r.top, r.right, r.top + len, reticlePaint)
            canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, reticlePaint)
            canvas.drawLine(r.left, r.bottom, r.left, r.bottom - len, reticlePaint)
            canvas.drawLine(r.right, r.bottom, r.right - len, r.bottom, reticlePaint)
            canvas.drawLine(r.right, r.bottom, r.right, r.bottom - len, reticlePaint)

            val badgeW = plateLabelPaint.measureText(item.text) + 28f
            val badgeTop = (r.top - 58f).coerceAtLeast(118f)
            canvas.drawRect(r.left, badgeTop, r.left + badgeW, badgeTop + 52f, barBgPaint)
            canvas.drawText(item.text, r.left + 14f, badgeTop + 39f, plateLabelPaint)
        }

        val panelTop = height - 260f
        canvas.drawRect(0f, panelTop, width.toFloat(), height.toFloat(), barBgPaint)
        canvas.drawLine(0f, panelTop, width.toFloat(), panelTop, borderPaint)
        canvas.drawText("LOCKED PLATES:", 32f, panelTop + 48f, cyanTextPaint)
        recentLogs.take(4).forEachIndexed { idx, log ->
            canvas.drawText(log, 32f, panelTop + 100f + (idx * 40f), logTextPaint)
        }
    }
}
