package com.safar.app.data.location

import com.safar.app.domain.model.GeoPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Uses a sustained, coherent GPS track as the vehicle's travel direction. */
internal class TravelDirectionEstimator(
    private val maxAccuracyMeters: Double = 25.0,
    private val minTravelDistanceMeters: Double = 12.0,
    private val minTravelDurationMs: Long = 3_000L,
    private val maxFixGapMs: Long = 5_000L,
    private val idleResetMs: Long = 5_000L,
    private val maxStepTurnDegrees: Float = 40f,
) {
    private data class Track(
        val startPoint: GeoPoint,
        val startTimeMs: Long,
        val lastStepBearing: Float,
        val fixCount: Int,
    )

    private var previousSample: LocationSample? = null
    private var track: Track? = null
    private var stableTravelHeading: Float? = null
    private var lastMovementAtMs: Long = 0L

    @Synchronized
    fun update(sample: LocationSample): Float? {
        val previous = previousSample
        previousSample = sample
        expireIfIdle(sample.timestampEpochMs)

        val accuracy = sample.accuracyMeters
        if (accuracy == null || !accuracy.isFinite() || accuracy > maxAccuracyMeters) {
            track = null
            expireIfIdle(sample.timestampEpochMs)
            return stableTravelHeading
        }

        if (previous == null) return stableTravelHeading
        val elapsedMs = sample.timestampEpochMs - previous.timestampEpochMs
        if (elapsedMs <= 0L || elapsedMs > maxFixGapMs) {
            track = null
            expireIfIdle(sample.timestampEpochMs)
            return stableTravelHeading
        }

        val stepDistance = distanceMeters(previous.point, sample.point)
        if (stepDistance < MIN_DIRECTIONAL_STEP_METERS) {
            expireIfIdle(sample.timestampEpochMs)
            return stableTravelHeading
        }

        val stepBearing = bearingDegrees(previous.point, sample.point)
        val oldTrack = track
        val turnFromTrack = oldTrack?.let { angularDifference(it.lastStepBearing, stepBearing) }
        val continuesTrack = oldTrack != null && turnFromTrack != null && turnFromTrack <= maxStepTurnDegrees
        val updatedTrack = if (oldTrack == null || turnFromTrack == null || turnFromTrack > maxStepTurnDegrees) {
            Track(
                startPoint = previous.point,
                startTimeMs = previous.timestampEpochMs,
                lastStepBearing = stepBearing,
                fixCount = 2,
            )
        } else {
            oldTrack.copy(lastStepBearing = stepBearing, fixCount = oldTrack.fixCount + 1)
        }
        track = updatedTrack

        val traveledDistance = distanceMeters(updatedTrack.startPoint, sample.point)
        val traveledDurationMs = sample.timestampEpochMs - updatedTrack.startTimeMs
        if (continuesTrack && stableTravelHeading != null) lastMovementAtMs = sample.timestampEpochMs
        if (updatedTrack.fixCount >= REQUIRED_DIRECTION_FIXES &&
            traveledDistance >= minTravelDistanceMeters &&
            traveledDurationMs >= minTravelDurationMs
        ) {
            val measuredCourse = bearingDegrees(updatedTrack.startPoint, sample.point)
            stableTravelHeading = stableTravelHeading
                ?.let { smoothHeading(it, measuredCourse, COURSE_SMOOTHING_ALPHA) }
                ?: measuredCourse
            lastMovementAtMs = sample.timestampEpochMs
        }

        return stableTravelHeading
    }

    @Synchronized
    fun reset() {
        previousSample = null
        track = null
        stableTravelHeading = null
        lastMovementAtMs = 0L
    }

    private fun expireIfIdle(timestampEpochMs: Long) {
        if (stableTravelHeading != null && lastMovementAtMs > 0L &&
            timestampEpochMs - lastMovementAtMs >= idleResetMs
        ) {
            stableTravelHeading = null
            track = null
        }
    }

    private fun distanceMeters(from: GeoPoint, to: GeoPoint): Double {
        val earthRadiusMeters = 6_371_000.0
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val deltaLat = lat2 - lat1
        val deltaLon = Math.toRadians(to.longitude - from.longitude)
        val h = sin(deltaLat / 2.0) * sin(deltaLat / 2.0) +
            cos(lat1) * cos(lat2) * sin(deltaLon / 2.0) * sin(deltaLon / 2.0)
        return 2.0 * earthRadiusMeters * kotlin.math.asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun bearingDegrees(from: GeoPoint, to: GeoPoint): Float {
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val deltaLon = Math.toRadians(to.longitude - from.longitude)
        val y = sin(deltaLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
        return ((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0).toFloat()
    }

    private fun smoothHeading(from: Float, to: Float, alpha: Float): Float {
        val delta = ((to - from + 540f) % 360f) - 180f
        return (from + delta * alpha + 360f) % 360f
    }

    private fun angularDifference(first: Float, second: Float): Float {
        val delta = kotlin.math.abs(first - second) % 360f
        return minOf(delta, 360f - delta)
    }

    private companion object {
        const val MIN_DIRECTIONAL_STEP_METERS = 0.75
        const val REQUIRED_DIRECTION_FIXES = 3
        const val COURSE_SMOOTHING_ALPHA = 0.35f
    }
}
