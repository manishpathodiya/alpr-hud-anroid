package com.example.alprhud

import android.graphics.Color
import android.graphics.Rect
import androidx.camera.core.ImageProxy

object VehicleColorDetector {

    fun detectVehicleColor(imageProxy: ImageProxy, rotatedBox: Rect, rotation: Int): String {
        return sampleRegionColor(imageProxy, rotatedBox, rotation, isPlate = false)
    }

    fun detectPlateCategory(imageProxy: ImageProxy, rotatedBox: Rect, rotation: Int, isBh: Boolean): String {
        if (isBh) return "BH SERIES"
        val rawColor = sampleRegionColor(imageProxy, rotatedBox, rotation, isPlate = true)
        return when (rawColor) {
            "YELLOW" -> "COMMERCIAL"
            "GREEN" -> "EV / GREEN"
            "RED" -> "TEMP / TRADE"
            "BLUE" -> "DIPLOMATIC"
            "BLACK" -> "RENTAL / DEF"
            else -> "PRIVATE"
        }
    }

    private fun sampleRegionColor(imageProxy: ImageProxy, rotatedBox: Rect, rotation: Int, isPlate: Boolean): String {
        return try {
            val planes = imageProxy.planes
            if (planes.size < 3) return ""

            val w = imageProxy.width
            val h = imageProxy.height
            val yBuf = planes[0].buffer
            val uBuf = planes[1].buffer
            val vBuf = planes[2].buffer

            val yRowStride = planes[0].rowStride
            val yPixelStride = planes[0].pixelStride
            val uRowStride = planes[1].rowStride
            val uPixelStride = planes[1].pixelStride
            val vRowStride = planes[2].rowStride
            val vPixelStride = planes[2].pixelStride

            var rSum = 0
            var gSum = 0
            var bSum = 0
            var count = 0

            val cx = rotatedBox.centerX()
            val cy = rotatedBox.centerY()
            val div = if (isPlate) 8 else 6
            val dx = (rotatedBox.width() / div).coerceAtLeast(1)
            val dy = (rotatedBox.height() / div).coerceAtLeast(1)

            for (ox in -1..1) {
                for (oy in -1..1) {
                    val rx = cx + ox * dx
                    val ry = cy + oy * dy

                    val (sxRaw, syRaw) = when (rotation) {
                        90 -> ry to (h - 1 - rx)
                        180 -> (w - 1 - rx) to (h - 1 - ry)
                        270 -> (w - 1 - ry) to rx
                        else -> rx to ry
                    }

                    val sx = sxRaw.coerceIn(0, w - 1)
                    val sy = syRaw.coerceIn(0, h - 1)

                    val yIdx = sy * yRowStride + sx * yPixelStride
                    val uvX = sx / 2
                    val uvY = sy / 2
                    val uIdx = uvY * uRowStride + uvX * uPixelStride
                    val vIdx = uvY * vRowStride + uvX * vPixelStride

                    if (yIdx in 0 until yBuf.limit() &&
                        uIdx in 0 until uBuf.limit() &&
                        vIdx in 0 until vBuf.limit()
                    ) {
                        val y = yBuf.get(yIdx).toInt() and 0xFF
                        val u = (uBuf.get(uIdx).toInt() and 0xFF) - 128
                        val v = (vBuf.get(vIdx).toInt() and 0xFF) - 128

                        val r = (y + 1.370705f * v).toInt().coerceIn(0, 255)
                        val g = (y - 0.337633f * u - 0.698001f * v).toInt().coerceIn(0, 255)
                        val b = (y + 1.732446f * u).toInt().coerceIn(0, 255)

                        if (isPlate && (r + g + b) < 160) continue

                        rSum += r
                        gSum += g
                        bSum += b
                        count++
                    }
                }
            }

            if (count == 0) return ""
            val hsv = FloatArray(3)
            Color.RGBToHSV(rSum / count, gSum / count, bSum / count, hsv)
            val hue = hsv[0]
            val sat = hsv[1]
            val valBr = hsv[2]

            when {
                valBr < 0.22f -> "BLACK"
                sat < 0.22f && valBr > 0.68f -> "WHITE"
                sat < 0.22f -> "SILVER/GREY"
                hue < 18f || hue >= 340f -> "RED"
                hue < 40f -> "ORANGE/BROWN"
                hue < 68f -> "YELLOW"
                hue < 165f -> "GREEN"
                hue < 255f -> "BLUE"
                else -> "PURPLE"
            }
        } catch (_: Exception) {
            ""
        }
    }
}
