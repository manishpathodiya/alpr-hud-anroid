package com.example.alprhud

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.roundToInt

data class PlateObservation(
    val plate: String,
    val box: RectF,
    val timestampMs: Long
)

data class TrackingMetrics(
    val confirmedPlate: String,
    val confidenceCount: Int,
    val distanceMeters: Float,
    val speedKmh: Int,
    val isFollowing: Boolean
)

class PlateConsensusEngine {
    private val recentReads = ArrayDeque<PlateObservation>()
    private val plateHistory = mutableMapOf<String, MutableList<PlateObservation>>()
    private val confirmedSet = mutableSetOf<String>()

    fun clear() {
        recentReads.clear()
        plateHistory.clear()
        confirmedSet.clear()
    }

    fun evaluate(
        plate: String,
        box: RectF,
        viewWidthPx: Float,
        nowMs: Long,
        minVotesRequired: Int = 2
    ): TrackingMetrics? {
        recentReads.addLast(PlateObservation(plate, RectF(box), nowMs))
        while (recentReads.isNotEmpty() && nowMs - recentReads.first().timestampMs > 2500L) {
            recentReads.removeFirst()
        }

        val votes = recentReads.count { it.plate == plate }
        if (votes < minVotesRequired && plate !in confirmedSet) {
            return null
        }
        confirmedSet.add(plate)

        val plateWidthPx = box.width().coerceAtLeast(12f)
        val focalPx = (viewWidthPx * 0.86f).coerceAtLeast(300f)
        val distMeters = ((0.50f * focalPx) / plateWidthPx).coerceIn(1.5f, 65.0f)

        val history = plateHistory.getOrPut(plate) { mutableListOf() }
        var speedKmh = 0
        val prev = history.lastOrNull()
        if (prev != null) {
            val dtSec = ((nowMs - prev.timestampMs) / 1000f)
            if (dtSec in 0.25f..4.0f) {
                val prevDist = ((0.50f * focalPx) / prev.box.width().coerceAtLeast(12f)).coerceIn(1.5f, 65.0f)
                val deltaDist = abs(distMeters - prevDist)
                speedKmh = ((deltaDist / dtSec) * 3.6f).roundToInt().coerceIn(0, 160)
            }
        }

        history.add(PlateObservation(plate, RectF(box), nowMs))
        history.removeAll { nowMs - it.timestampMs > 15 * 60 * 1000L }

        val distinctWindows = mutableListOf<Long>()
        for (obs in history) {
            if (distinctWindows.none { abs(obs.timestampMs - it) < 45_000L }) {
                distinctWindows.add(obs.timestampMs)
            }
        }
        val isFollowing = distinctWindows.size >= 3

        return TrackingMetrics(
            confirmedPlate = plate,
            confidenceCount = votes,
            distanceMeters = distMeters,
            speedKmh = speedKmh,
            isFollowing = isFollowing
        )
    }
}
