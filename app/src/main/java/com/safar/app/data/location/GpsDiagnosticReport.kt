package com.safar.app.data.location

import android.content.Context
import com.safar.app.domain.model.GeoPoint
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Builds a local, session-scoped report from the existing CSV streams. */
internal object GpsDiagnosticReport {
    private const val REPORTS_DIR = "gps-diagnostic-reports"
    private const val SUMMARY_NAME = "summary.csv"

    /** Development-only alert values; review against device traces before treating as product SLOs. */
    private object PreliminaryThresholds {
        const val MIN_GPS_GAP_MS = 5_000.0
        const val GPS_GAP_MEDIAN_MULTIPLIER = 2.0
        const val FILTER_P95_MS = 50.0
        const val GPS_TO_VM_P95_MS = 1_000.0
        const val VM_TO_GEOJSON_P95_MS = 250.0
        const val FILTER_TO_RENDER_P95_MS = 1_000.0
        const val CANCEL_RATE_PERCENT = 30.0
        const val MIN_ANIMATIONS_FOR_CANCEL_ALERT = 5
        const val MISSING_FEATURE_PERCENT = 10.0
        const val MIN_FRAMES_FOR_MISSING_ALERT = 20
        const val JUMP_MIN_METERS = 10.0
        const val STATIONARY_SPEED_MPS = 0.5
        const val MIN_STATIONARY_POINTS = 5
    }

    private data class CsvTable(val header: List<String>, val rows: List<Map<String, String>>) {
        fun value(row: Map<String, String>, name: String): String = row[name].orEmpty()
    }

    private data class Distribution(val count: Int, val min: Double, val mean: Double, val max: Double, val p50: Double, val p95: Double) {
        companion object {
            fun of(values: List<Double>): Distribution? {
                val sorted = values.filter(Double::isFinite).sorted()
                if (sorted.isEmpty()) return null
                fun percentile(p: Double): Double {
                    val position = (sorted.size - 1) * p
                    val low = position.toInt()
                    val high = kotlin.math.ceil(position).toInt()
                    return sorted[low] + (sorted[high] - sorted[low]) * (position - low)
                }
                return Distribution(sorted.size, sorted.first(), sorted.average(), sorted.last(), percentile(.5), percentile(.95))
            }
        }
    }

    private data class Metric(val role: String, val filter: String, val name: String, val unit: String, val values: List<Double>, val note: String = "")
    private data class Segment(val startNs: Long, val endNs: Long, val explicit: Boolean)
    private data class StationaryResult(
        val quality: String,
        val gpsCount: Int,
        val renderedCount: Int,
        val gpsMeanDeviationM: Double?,
        val gpsMaxDeviationM: Double?,
        val gpsAmplitudeM: Double?,
        val renderedMeanDeviationM: Double?,
        val renderedMaxDeviationM: Double?,
        val renderedAmplitudeM: Double?,
        val gpsRadialDeviationsM: List<Double>,
        val renderedRadialDeviationsM: List<Double>,
        val oscillations: Int,
        val note: String,
    )

    private data class RoleReport(
        val role: String,
        val raw: List<Map<String, String>>,
        val decisions: List<Map<String, String>>,
        val viewModels: List<Map<String, String>>,
        val geoJson: List<Map<String, String>>,
        val frames: List<Map<String, String>>,
        val metrics: List<Metric>,
        val warnings: List<String>,
        val stationary: StationaryResult,
        val animationsStarted: Int,
        val animationsEnded: Int,
        val animationsCancelled: Int,
        val framesMissingFeature: Int,
        val lostEvents: Long,
        val repeatedSamples: Long,
    )

    fun generate(context: Context, sessionId: String): File {
        val app = context.applicationContext
        val reportDir = File(File(app.filesDir, REPORTS_DIR), safeName(sessionId))
        val chartsDir = File(reportDir, "charts")
        if (!chartsDir.exists() && !chartsDir.mkdirs()) throw IOException("Could not create diagnostic report directory")
        val gpsSource = File(app.filesDir, "safar-gps-diagnostics.csv")
        val eventsSource = File(app.filesDir, "safar-location-diagnostics.csv")
        if (!gpsSource.exists() || !eventsSource.exists()) throw IOException("Diagnostic source CSV is missing")
        val gpsCopy = File(reportDir, "raw-gps.csv")
        val eventsCopy = File(reportDir, "raw-events.csv")
        gpsSource.copyTo(gpsCopy, overwrite = true)
        eventsSource.copyTo(eventsCopy, overwrite = true)

        readCsv(gpsCopy) // Validate the preserved GPS CSV as part of report generation.
        val eventTable = readCsv(eventsCopy)
        val events = eventTable.rows.filter { row ->
            eventTable.value(row, "session_id") == sessionId || eventTable.value(row, "session_id").isBlank() &&
                eventTable.value(row, "record_type") == "summary"
        }
        val roleReports = listOf("driver", "passenger").map { role ->
            analyzeRole(role, events, eventTable)
        }
        writeSummaryCsv(File(reportDir, SUMMARY_NAME), roleReports)
        roleReports.forEach { writeRoleCharts(chartsDir, it, eventTable) }
        writeRoleHtml(reportDir, roleReports)
        writeIndexHtml(File(reportDir, "report.html"), roleReports, sessionId)
        File(reportDir, "thresholds.txt").writeText(thresholdNotes(), Charsets.UTF_8)
        return reportDir
    }

    fun reportDirectory(context: Context, sessionId: String): File =
        File(File(context.applicationContext.filesDir, REPORTS_DIR), safeName(sessionId))

    private fun analyzeRole(role: String, allEvents: List<Map<String, String>>, table: CsvTable): RoleReport {
        fun rows(event: String) = allEvents.filter { table.value(it, "event") == event && table.value(it, "device_type") == role }
        val raw = rows("raw_sample")
        val decisions = rows("filter_decision")
        val viewModels = rows("viewmodel_update")
        val geoJson = rows("geojson_applied")
        val frames = rows("rendered_frame")
        val byRawId = raw.associateBy { table.value(it, "raw_sample_id") }
        val rawReceivedTimes = raw.mapNotNull { table.value(it, "raw_sample_id").takeIf(String::isNotBlank)?.let { id -> id to table.value(it, "received_elapsed_realtime_ns").toLongOrNull() } }
            .filter { it.second != null }.associate { it.first to it.second!! }
        val filterCompletionByDecision = decisions.mapNotNull { row ->
            table.value(row, "filter_decision_id").takeIf(String::isNotBlank)?.let { it to table.value(row, "filter_completed_elapsed_realtime_nanos").toLongOrNull() }
        }.filter { it.second != null }.associate { it.first to it.second!! }

        val rawIntervalsMs = intervals(raw, table, "received_elapsed_realtime_ns")
        val accuracy = raw.mapNotNull { table.value(it, "accuracy_m").toDoubleOrNull() }
        val filterKinds = decisions.map { table.value(it, "filter_kind").ifBlank { "unknown" } }.distinct().sorted()
        val metrics = mutableListOf<Metric>()
        metrics += Metric(role, "all", "gps_samples", "count", listOf(raw.map { table.value(it, "raw_sample_id") }.filter(String::isNotBlank).distinct().size.toDouble()))
        metrics += Metric(role, "all", "gps_interval", "ms", rawIntervalsMs)
        metrics += Metric(role, "all", "accuracy", "m", accuracy)
        metrics += Metric(role, "all", "gps_to_viewmodel", "ms", viewModels.mapNotNull { row ->
            val receive = table.value(row, "received_elapsed_realtime_ns").toLongOrNull()
            val update = table.value(row, "viewmodel_update_elapsed_realtime_ns").toLongOrNull()
            if (receive != null && update != null && update >= receive) (update - receive) / 1e6 else null
        })

        val vmByDecision = viewModels.mapNotNull { row ->
            table.value(row, "filter_decision_id").takeIf(String::isNotBlank)?.let { id ->
                id to table.value(row, "viewmodel_update_elapsed_realtime_ns").toLongOrNull()
            }
        }.filter { it.second != null }.associate { it.first to it.second!! }
        metrics += Metric(role, "all", "viewmodel_to_geojson", "ms", geoJson.mapNotNull { row ->
            val decisionId = table.value(row, "filter_decision_id")
            val vmTime = vmByDecision[decisionId]
            val mapTime = table.value(row, "event_elapsed_realtime_nanos").toLongOrNull()
            if (vmTime != null && mapTime != null && mapTime >= vmTime) (mapTime - vmTime) / 1e6 else null
        })
        metrics += Metric(role, "all", "geojson_to_rendered_feature", "ms", firstRenderedDelay(geoJson, frames, table))
        metrics += Metric(role, "all", "filter_to_render", "ms", frames.mapNotNull { table.value(it, "filter_to_render_delay_nanos").toDoubleOrNull()?.div(1e6) })
        metrics += Metric(role, "all", "gps_to_render", "ms", frames.mapNotNull { table.value(it, "gps_to_render_delay_nanos").toDoubleOrNull()?.div(1e6) })
        metrics += Metric(role, "all", "distance_to_target", "m", frames.mapNotNull { table.value(it, "distance_to_target_m").toDoubleOrNull() })
        metrics += Metric(role, "all", "rendered_marker_speed", "m/s", frames.mapNotNull { table.value(it, "marker_speed_mps").toDoubleOrNull() })
        metrics += Metric(role, "all", "rendered_frame_interval", "ms", frames.mapNotNull { table.value(it, "frame_interval_nanos").toDoubleOrNull()?.div(1e6) })

        filterKinds.forEach { kind ->
            val decisionsForKind = decisions.filter { table.value(it, "filter_kind") == kind }
            metrics += Metric(role, kind, "filter_processing", "ms", decisionsForKind.mapNotNull { table.value(it, "filter_duration_nanos").toDoubleOrNull()?.div(1e6) })
            metrics += Metric(role, kind, "filter_input_interval", "ms", intervals(decisionsForKind, table, "received_elapsed_realtime_ns"))
            metrics += Metric(role, kind, "filter_input_accuracy", "m", decisionsForKind.mapNotNull { table.value(it, "accuracy_m").toDoubleOrNull() })
            metrics += Metric(role, kind, "filter_decisions", "count", listOf(decisionsForKind.size.toDouble()))
            listOf("accepted", "rejected", "held").forEach { outcome ->
                metrics += Metric(role, kind, "filter_$outcome", "count", listOf(decisionsForKind.count { table.value(it, "decision") == outcome }.toDouble()))
            }
            decisionsForKind.filter { table.value(it, "decision") == "rejected" }
                .groupingBy { table.value(it, "reason").ifBlank { "unspecified" } }.eachCount()
                .forEach { (reason, count) -> metrics += Metric(role, kind, "rejected_reason:$reason", "count", listOf(count.toDouble())) }
        }

        val started = rows("animation_start").size
        val ended = rows("animation_end").size
        val cancelled = rows("animation_cancel").size
        val frameMissing = frames.count { table.value(it, "rendered_latitude").isBlank() || table.value(it, "rendered_longitude").isBlank() }
        metrics += Metric(role, "all", "animation_started", "count", listOf(started.toDouble()))
        metrics += Metric(role, "all", "animation_ended", "count", listOf(ended.toDouble()))
        metrics += Metric(role, "all", "animation_cancelled", "count", listOf(cancelled.toDouble()))
        metrics += Metric(role, "all", "rendered_frames_missing_feature", "count", listOf(frameMissing.toDouble()))

        val summary = allEvents.lastOrNull { table.value(it, "event") == "capture_summary" }
        val summaryText = summary?.let { table.value(it, "details") }.orEmpty()
        val lostTotal = Regex("lost_queue_events=(\\d+)").find(summaryText)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val lostRole = Regex("lost_${Regex.escape(role)}=(\\d+)").find(summaryText)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val duplicateCount = Regex("gps_${Regex.escape(role)}=\\{[^}]*duplicates:(\\d+)").find(summaryText)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        metrics += Metric(role, "all", "repeated_filter_processing", "count", listOf(duplicateCount.toDouble()))
        metrics += Metric(role, "all", "lost_events", "count", listOf(lostRole.toDouble()))
        metrics += Metric(role, "all", "lost_events_total", "count", listOf(lostTotal.toDouble()))

        val segmentRows = allEvents.filter {
            table.value(it, "event") == "stationary_test_segment_start" || table.value(it, "event") == "stationary_test_segment_end"
        }.filter { table.value(it, "device_type") == role }.sortedBy { elapsedNs(it, table) ?: Long.MAX_VALUE }
        val segments = parseSegments(segmentRows, allEvents, table)
        val stationary = stationaryAnalysis(raw, frames, segments, table)
        metrics += Metric(role, "stationary_test", "gps_stationary_deviation", "m", stationary.gpsRadialDeviationsM, stationary.note)
        metrics += Metric(role, "stationary_test", "rendered_stationary_deviation", "m", stationary.renderedRadialDeviationsM, stationary.note)

        val warnings = mutableListOf<String>()
        val medianInterval = Distribution.of(rawIntervalsMs)?.p50
        val gapThresholdMs = max(PreliminaryThresholds.MIN_GPS_GAP_MS, (medianInterval ?: 0.0) * PreliminaryThresholds.GPS_GAP_MEDIAN_MULTIPLIER)
        if (rawIntervalsMs.any { it > gapThresholdMs }) warnings += "GPS gap: ${rawIntervalsMs.count { it > gapThresholdMs }} interval(s) exceeded ${fmt(gapThresholdMs)} ms (preliminary dynamic threshold)."
        val lastFixNs = raw.maxByOrNull { table.value(it, "received_elapsed_realtime_ns").toLongOrNull() ?: 0L }
            ?.let { table.value(it, "received_elapsed_realtime_ns").toLongOrNull() }
        val stopNs = allEvents.lastOrNull { table.value(it, "event") == "capture_stopped" }?.let { elapsedNs(it, table) }
        if (lastFixNs != null && stopNs != null && stopNs > lastFixNs && (stopNs - lastFixNs) / 1e6 > gapThresholdMs) {
            warnings += "No final GPS fix for ${(stopNs - lastFixNs) / 1e6} ms before capture stopped (threshold ${fmt(gapThresholdMs)} ms)."
        }
        decisions.groupBy { table.value(it, "filter_kind").ifBlank { "unknown" } }.forEach { (kind, list) ->
            val p95 = Distribution.of(list.mapNotNull { table.value(it, "filter_duration_nanos").toDoubleOrNull()?.div(1e6) })?.p95
            if (p95 != null && p95 > PreliminaryThresholds.FILTER_P95_MS) warnings += "$kind filter P95 was ${fmt(p95)} ms (preliminary limit ${fmt(PreliminaryThresholds.FILTER_P95_MS)} ms)."
        }
        val gpsVmP95 = metrics.first { it.name == "gps_to_viewmodel" }.let { Distribution.of(it.values)?.p95 }
        if (gpsVmP95 != null && gpsVmP95 > PreliminaryThresholds.GPS_TO_VM_P95_MS) warnings += "GPS-to-ViewModel P95 was ${fmt(gpsVmP95)} ms (preliminary limit)."
        val vmGeoP95 = metrics.first { it.name == "viewmodel_to_geojson" }.let { Distribution.of(it.values)?.p95 }
        if (vmGeoP95 != null && vmGeoP95 > PreliminaryThresholds.VM_TO_GEOJSON_P95_MS) warnings += "ViewModel-to-GeoJSON P95 was ${fmt(vmGeoP95)} ms (preliminary limit)."
        val acceptedRenderP95 = metrics.first { it.name == "filter_to_render" }.let { Distribution.of(it.values)?.p95 }
        if (acceptedRenderP95 != null && acceptedRenderP95 > PreliminaryThresholds.FILTER_TO_RENDER_P95_MS) warnings += "Filter-to-render P95 was ${fmt(acceptedRenderP95)} ms (preliminary limit)."
        val cancelRate = if (started == 0) 0.0 else cancelled * 100.0 / started
        metrics += Metric(role, "all", "animation_cancel_rate", "%", listOf(cancelRate))
        if (started >= PreliminaryThresholds.MIN_ANIMATIONS_FOR_CANCEL_ALERT && cancelRate > PreliminaryThresholds.CANCEL_RATE_PERCENT) warnings += "Animation cancellation rate ${fmt(cancelRate)}% exceeded the preliminary ${fmt(PreliminaryThresholds.CANCEL_RATE_PERCENT)}% limit."
        val missingRate = if (frames.isEmpty()) 0.0 else frameMissing * 100.0 / frames.size
        metrics += Metric(role, "all", "missing_feature_frame_rate", "%", listOf(missingRate))
        if (frames.size >= PreliminaryThresholds.MIN_FRAMES_FOR_MISSING_ALERT && missingRate > PreliminaryThresholds.MISSING_FEATURE_PERCENT) warnings += "Rendered feature was absent in ${fmt(missingRate)}% of sampled frames (preliminary limit)."
        val jumpCount = jumpCount(frames, byRawId, table)
        metrics += Metric(role, "all", "rendered_coordinate_jumps", "count", listOf(jumpCount.toDouble()))
        val frameIntervalsMs = frames.mapNotNull { table.value(it, "frame_interval_nanos").toDoubleOrNull()?.div(1e6) }
        val frameMedianMs = Distribution.of(frameIntervalsMs)?.p50
        val longFrameLimitMs = max(50.0, (frameMedianMs ?: 0.0) * 2.0)
        val longFrameGaps = frameIntervalsMs.count { it > longFrameLimitMs }
        metrics += Metric(role, "all", "long_frame_gaps", "count", listOf(longFrameGaps.toDouble()), "Preliminary threshold max(50 ms, 2×P50 frame interval)")
        if (longFrameGaps > 0) warnings += "$longFrameGaps frame gap(s) exceeded ${fmt(longFrameLimitMs)} ms (preliminary dynamic threshold)."
        if (jumpCount > 0) warnings += "$jumpCount rendered coordinate jump(s) exceeded max(${fmt(PreliminaryThresholds.JUMP_MIN_METERS)} m, 3× reported accuracy); heuristic, not proof of GPS fault."
        if (lostTotal > 0L || lostRole > 0L) warnings += "Diagnostic event loss detected: total=$lostTotal, role=$lostRole."
        if (segments.isEmpty()) warnings += "No manually marked stationary test segment. Stationary analysis uses an approximate motion/speed heuristic."
        if (stationary.gpsCount < PreliminaryThresholds.MIN_STATIONARY_POINTS || stationary.renderedCount < PreliminaryThresholds.MIN_STATIONARY_POINTS) warnings += "Stationary sample count is too low for a stable estimate (recommended minimum ${PreliminaryThresholds.MIN_STATIONARY_POINTS}); see report notes."
        if (raw.isEmpty()) warnings += "No raw GPS measurements were recorded for this role."
        if (decisions.isEmpty()) warnings += "No filter decisions were recorded for this role."
        if (viewModels.isEmpty()) warnings += "No ViewModel updates were recorded for this role."
        if (frames.isEmpty()) warnings += "No completed-frame marker measurements were recorded for this role."

        return RoleReport(role, raw, decisions, viewModels, geoJson, frames, metrics, warnings, stationary, started, ended, cancelled, frameMissing, lostRole, duplicateCount)
    }

    private fun intervals(rows: List<Map<String, String>>, table: CsvTable, timestampField: String): List<Double> {
        val times = rows.mapNotNull { table.value(it, timestampField).toLongOrNull() }.sorted()
        return times.zipWithNext().map { (a, b) -> (b - a).coerceAtLeast(0L) / 1e6 }
    }

    private fun firstRenderedDelay(geoJson: List<Map<String, String>>, frames: List<Map<String, String>>, table: CsvTable): List<Double> {
        val appliedByAnimation = geoJson.filter { table.value(it, "event").contains("geojson") }.mapNotNull { row ->
            val animation = table.value(row, "animation_id")
            val time = elapsedNs(row, table)
            if (animation.isNotBlank() && time != null) animation to time else null
        }.toMap()
        return frames.mapNotNull { row ->
            val animation = table.value(row, "animation_id")
            val applied = appliedByAnimation[animation] ?: return@mapNotNull null
            val rendered = elapsedNs(row, table) ?: return@mapNotNull null
            if (rendered >= applied) animation to ((rendered - applied) / 1e6) else null
        }.groupBy({ it.first }, { it.second }).values.mapNotNull { it.firstOrNull() }
    }

    private fun parseSegments(markers: List<Map<String, String>>, allEvents: List<Map<String, String>>, table: CsvTable): List<Segment> {
        val result = mutableListOf<Segment>()
        var open: Long? = null
        markers.forEach { row ->
            val time = elapsedNs(row, table) ?: return@forEach
            if (table.value(row, "event") == "stationary_test_segment_start") open = time
            else if (table.value(row, "event") == "stationary_test_segment_end" && open != null) {
                result += Segment(open!!, time, true)
                open = null
            }
        }
        if (open != null) {
            val stop = allEvents.lastOrNull { table.value(it, "event") == "capture_stopped" }?.let { elapsedNs(it, table) }
            if (stop != null && stop >= open!!) result += Segment(open!!, stop, true)
        }
        return result
    }

    private fun stationaryAnalysis(
        raw: List<Map<String, String>>,
        frames: List<Map<String, String>>,
        segments: List<Segment>,
        table: CsvTable,
    ): StationaryResult {
        val explicit = segments.isNotEmpty()
        val selectedRaw: List<Map<String, String>>
        val selectedFrames: List<Map<String, String>>
        if (explicit) {
            selectedRaw = raw.filter { row -> elapsedNs(row, table)?.let { t -> segments.any { t in it.startNs..it.endNs } } == true }
            selectedFrames = frames.filter { row -> elapsedNs(row, table)?.let { t -> segments.any { t in it.startNs..it.endNs } } == true }
        } else {
            val quietRaw = raw.filter { row ->
                table.value(row, "motion_detected").equals("false", true) &&
                    (table.value(row, "speed_mps").toDoubleOrNull()?.let { it <= PreliminaryThresholds.STATIONARY_SPEED_MPS } != false)
            }
            val ids = quietRaw.map { table.value(it, "raw_sample_id") }.toSet()
            selectedRaw = quietRaw
            selectedFrames = frames.filter { table.value(it, "raw_sample_id") in ids }
        }
        val gpsPoints = selectedRaw.mapNotNull { point(it, "latitude", "longitude", table) }
        val markerPoints = selectedFrames.mapNotNull { point(it, "rendered_latitude", "rendered_longitude", table) }
        val gpsDeviation = radialDeviations(gpsPoints)
        val markerDeviation = radialDeviations(markerPoints)
        val radial = markerDeviation
        var oscillations = 0
        var lastSign = 0
        radial.zipWithNext().forEach { (a, b) ->
            val delta = b - a
            val sign = when { delta > .05 -> 1; delta < -.05 -> -1; else -> 0 }
            if (sign != 0 && lastSign != 0 && sign != lastSign) oscillations++
            if (sign != 0) lastSign = sign
        }
        val note = if (explicit) "Manually marked stationary test interval; still validate that the handset remained physically still." else
            "Approximate only: accelerometer motionDetected=false and GPS speed absent or ≤ ${fmt(PreliminaryThresholds.STATIONARY_SPEED_MPS)} m/s. GPS noise can still affect this selection."
        return StationaryResult(
            if (explicit) "manual_test_segment" else "approximate_motion_speed_heuristic",
            gpsPoints.size, markerPoints.size,
            gpsDeviation.averageOrNull(), gpsDeviation.maxOrNull(), amplitude(gpsPoints),
            markerDeviation.averageOrNull(), markerDeviation.maxOrNull(), amplitude(markerPoints),
            gpsDeviation, markerDeviation, oscillations, note,
        )
    }

    private fun radialDeviations(points: List<GeoPoint>): List<Double> {
        if (points.isEmpty()) return emptyList()
        val center = GeoPoint(points.map { it.latitude }.average(), points.map { it.longitude }.average())
        return points.map { distance(center, it) }
    }

    private fun amplitude(points: List<GeoPoint>): Double? {
        if (points.size < 2) return null
        val meanLatitude = Math.toRadians(points.map { it.latitude }.average())
        val xs = points.map { Math.toRadians(it.longitude) * 6_371_000.0 * cos(meanLatitude) }
        val ys = points.map { Math.toRadians(it.latitude) * 6_371_000.0 }
        return hypot(xs.max() - xs.min(), ys.max() - ys.min())
    }

    private fun distance(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = kotlin.math.sin(dLat / 2).let { it * it } + cos(lat1) * cos(lat2) * kotlin.math.sin(dLon / 2).let { it * it }
        return 2 * 6_371_000.0 * kotlin.math.asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun jumpCount(frames: List<Map<String, String>>, rawById: Map<String, Map<String, String>>, table: CsvTable): Int {
        val ordered = frames.mapNotNull { row -> point(row, "rendered_latitude", "rendered_longitude", table)?.let { row to it } }
        return ordered.zipWithNext().count { (a, b) ->
            val step = distance(a.second, b.second)
            val accuracyA = rawById[table.value(a.first, "raw_sample_id")]?.let { table.value(it, "accuracy_m").toDoubleOrNull() } ?: 0.0
            val accuracyB = rawById[table.value(b.first, "raw_sample_id")]?.let { table.value(it, "accuracy_m").toDoubleOrNull() } ?: 0.0
            step > max(PreliminaryThresholds.JUMP_MIN_METERS, 3 * max(accuracyA, accuracyB))
        }
    }

    private fun writeSummaryCsv(target: File, reports: List<RoleReport>) {
        val header = listOf("role", "filter_kind", "metric", "unit", "count", "min", "mean", "max", "p50", "p95", "notes")
        target.bufferedWriter(Charsets.UTF_8).use { out ->
            out.appendLine(header.joinToString(","))
            reports.forEach { report -> report.metrics.forEach { metric ->
                val d = Distribution.of(metric.values)
                out.appendLine(listOf(report.role, metric.filter, metric.name, metric.unit, d?.count?.toString().orEmpty(), d?.let { fmt(it.min) }.orEmpty(), d?.let { fmt(it.mean) }.orEmpty(), d?.let { fmt(it.max) }.orEmpty(), d?.let { fmt(it.p50) }.orEmpty(), d?.let { fmt(it.p95) }.orEmpty(), metric.note).joinToString(",") { csv(it) })
            } }
        }
    }

    private fun writeRoleCharts(chartsDir: File, report: RoleReport, table: CsvTable) {
        val role = report.role
        val rawTrack = report.raw.mapNotNull { point(it, "latitude", "longitude", table) }
        val renderedTrack = report.frames.mapNotNull { point(it, "rendered_latitude", "rendered_longitude", table) }
        val latencies = listOf(
            ChartSeries("GPS → ViewModel", report.metrics.first { it.name == "gps_to_viewmodel" }.values, "#246bfd"),
            ChartSeries("ViewModel → GeoJSON", report.metrics.first { it.name == "viewmodel_to_geojson" }.values, "#ed8b00"),
            ChartSeries("Filter → feature", report.metrics.first { it.name == "filter_to_render" }.values, "#14804a"),
        )
        val validFrames = report.frames.filter { table.value(it, "rendered_latitude").isNotBlank() }
        val stationaryRaw = report.stationary.gpsRadialDeviationsM
        val stationaryRendered = report.stationary.renderedRadialDeviationsM
        val charts = linkedMapOf(
            "$role-track.svg" to trackSvg("GPS and rendered feature coordinates · $role", rawTrack, renderedTrack),
            "$role-latency.svg" to lineSvg("Latency · $role", "Sample index", "ms", latencies),
            "$role-speed.svg" to lineSvg("Rendered marker speed · $role", "Rendered frame", "m/s", listOf(ChartSeries("Marker", validFrames.mapNotNull { table.value(it, "marker_speed_mps").toDoubleOrNull() }, "#14804a"))),
            "$role-jitter.svg" to lineSvg("Stationary position deviation · $role", "Sample", "m", listOf(ChartSeries("GPS", stationaryRaw, "#246bfd"), ChartSeries("Rendered marker", stationaryRendered, "#ed8b00"))),
            "$role-frame-interval.svg" to lineSvg("Completed frame intervals · $role", "Rendered frame", "ms", listOf(ChartSeries("Frame interval", validFrames.mapNotNull { table.value(it, "frame_interval_nanos").toDoubleOrNull()?.div(1e6) }, "#753bbd"))),
        )
        charts.forEach { (name, body) -> File(chartsDir, name).writeText(body, Charsets.UTF_8) }
    }

    private data class ChartSeries(val name: String, val values: List<Double>, val color: String)

    private fun lineSvg(title: String, xLabel: String, yLabel: String, series: List<ChartSeries>): String {
        val width = 920.0; val height = 380.0; val left = 75.0; val right = 25.0; val top = 45.0; val bottom = 55.0
        val all = series.flatMap { it.values }.filter(Double::isFinite)
        if (all.isEmpty()) return emptySvg(title, "Insufficient data for this graph")
        val minY = all.min(); val maxY = all.max().let { if (it == all.min()) it + 1.0 else it }
        val plotW = width - left - right; val plotH = height - top - bottom
        val paths = series.mapNotNull { s ->
            val values = s.values.filter(Double::isFinite)
            if (values.isEmpty()) null else {
                val denom = (values.size - 1).coerceAtLeast(1)
                val points = values.mapIndexed { i, value ->
                    val x = left + plotW * i / denom
                    val y = top + plotH * (maxY - value) / (maxY - minY)
                    "${fmt(x)} ${fmt(y)}"
                }
                "<polyline fill=\"none\" stroke=\"${s.color}\" stroke-width=\"2\" points=\"${points.joinToString(" ")}\"/>"
            }
        }.joinToString("\n")
        val legend = series.mapIndexedNotNull { i, s -> if (s.values.isEmpty()) null else "<text x=\"${left + i * 205}\" y=\"25\" fill=\"${s.color}\">${xml(s.name)}</text>" }.joinToString()
        return """<svg xmlns="http://www.w3.org/2000/svg" width="920" height="380" viewBox="0 0 920 380"><rect width="100%" height="100%" fill="white"/><text x="460" y="20" text-anchor="middle" font-size="16">${xml(title)}</text>$legend<path d="M$left $top V${height-bottom} H${width-right}" fill="none" stroke="#555"/><text x="460" y="370" text-anchor="middle">${xml(xLabel)}</text><text transform="translate(18 205) rotate(-90)" text-anchor="middle">${xml(yLabel)}</text>$paths</svg>"""
    }

    private fun trackSvg(title: String, gps: List<GeoPoint>, rendered: List<GeoPoint>): String {
        val all = gps + rendered
        if (all.size < 2) return emptySvg(title, "Insufficient GPS or rendered-feature coordinates")
        val width = 920.0; val height = 420.0; val pad = 45.0
        val minLat = all.minOf { it.latitude }; val maxLat = all.maxOf { it.latitude }.let { if (it == minLat) it + 1e-6 else it }
        val minLon = all.minOf { it.longitude }; val maxLon = all.maxOf { it.longitude }.let { if (it == minLon) it + 1e-6 else it }
        fun xy(point: GeoPoint): String {
            val x = pad + (point.longitude - minLon) / (maxLon - minLon) * (width - 2 * pad)
            val y = height - pad - (point.latitude - minLat) / (maxLat - minLat) * (height - 2 * pad)
            return "${fmt(x)},${fmt(y)}"
        }
        val gpsPoints = gps.joinToString(" ", transform = ::xy)
        val renderedPoints = rendered.joinToString(" ", transform = ::xy)
        return """<svg xmlns="http://www.w3.org/2000/svg" width="920" height="420"><rect width="100%" height="100%" fill="white"/><text x="460" y="24" text-anchor="middle">${xml(title)}</text><polyline fill="none" stroke="#246bfd" stroke-width="2" points="$gpsPoints"/><polyline fill="none" stroke="#ed8b00" stroke-width="2" points="$renderedPoints"/><text x="50" y="405" fill="#246bfd">Raw GPS (${gps.size})</text><text x="250" y="405" fill="#ed8b00">Rendered geometry (${rendered.size})</text><text x="460" y="405">Longitude</text><text x="12" y="210" transform="rotate(-90 12 210)">Latitude</text></svg>"""
    }

    private fun emptySvg(title: String, message: String) =
        """<svg xmlns="http://www.w3.org/2000/svg" width="920" height="380"><rect width="100%" height="100%" fill="white"/><text x="460" y="175" text-anchor="middle" font-size="16">${xml(title)}</text><text x="460" y="210" text-anchor="middle" fill="#777">${xml(message)}</text></svg>"""

    private fun writeRoleHtml(dir: File, reports: List<RoleReport>) {
        reports.forEach { report ->
            val role = report.role
            val tables = report.metrics.joinToString("\n") { metric ->
                val d = Distribution.of(metric.values)
                "<tr><td>${xml(metric.filter)}</td><td>${xml(metric.name)}</td><td>${d?.count ?: 0}</td><td>${d?.let { fmt(it.min) } ?: "—"}</td><td>${d?.let { fmt(it.mean) } ?: "—"}</td><td>${d?.let { fmt(it.max) } ?: "—"}</td><td>${d?.let { fmt(it.p50) } ?: "—"}</td><td>${d?.let { fmt(it.p95) } ?: "—"}</td><td>${xml(metric.unit)}</td></tr>"
            }
            val warnings = if (report.warnings.isEmpty()) "<li>No configured anomaly thresholds were exceeded.</li>" else report.warnings.joinToString("") { "<li>${xml(it)}</li>" }
            val stationary = report.stationary
            val stationaryHtml = """<p>Basis: ${xml(stationary.quality)}. ${xml(stationary.note)}</p><p>GPS points: ${stationary.gpsCount}; rendered points: ${stationary.renderedCount}; radial mean/max GPS deviation: ${fmtOrDash(stationary.gpsMeanDeviationM)} / ${fmtOrDash(stationary.gpsMaxDeviationM)} m; GPS amplitude: ${fmtOrDash(stationary.gpsAmplitudeM)} m; rendered marker radial mean/max deviation: ${fmtOrDash(stationary.renderedMeanDeviationM)} / ${fmtOrDash(stationary.renderedMaxDeviationM)} m; rendered amplitude: ${fmtOrDash(stationary.renderedAmplitudeM)} m; estimated radial oscillation reversals: ${stationary.oscillations}.</p>"""
            val graphs = listOf("track", "latency", "speed", "jitter", "frame-interval").joinToString("") { key -> "<h3>${xml(key.replace('-', ' ').replaceFirstChar(Char::uppercase))}</h3><img src=\"charts/$role-$key.svg\" alt=\"$key chart\"/>" }
            val body = """<!doctype html><html><head><meta charset="utf-8"><title>Safar GPS report · $role</title><style>body{font:15px system-ui;max-width:1200px;margin:24px auto;padding:0 18px;color:#17202b}table{border-collapse:collapse;width:100%;font-size:13px}th,td{border:1px solid #ccd3dc;padding:6px;text-align:left}th{background:#eef2f7}img{max-width:100%;border:1px solid #ddd}.warning{background:#fff6df;padding:12px}</style></head><body><h1>Safar GPS diagnostic report: ${xml(role)}</h1><p>Computed from the preserved raw CSV. Time intervals use elapsed realtime. Missing values are omitted rather than imputed.</p><h2>Metrics</h2><table><thead><tr><th>Filter</th><th>Metric</th><th>N</th><th>Min</th><th>Mean</th><th>Max</th><th>P50</th><th>P95</th><th>Unit</th></tr></thead><tbody>$tables</tbody></table><h2>Stationary test</h2>$stationaryHtml<h2>Anomaly warnings</h2><ul class="warning">$warnings</ul><h2>Charts</h2>$graphs<p><a href="report.html">Session report index</a> · <a href="summary.csv">Summary CSV</a> · <a href="raw-events.csv">Raw event CSV</a></p></body></html>"""
            File(dir, "$role-report.html").writeText(body, Charsets.UTF_8)
        }
    }

    private fun writeIndexHtml(target: File, reports: List<RoleReport>, sessionId: String) {
        val content = reports.joinToString("") { report ->
            val warningItems = report.warnings.joinToString("") { "<li>${xml(it)}</li>" }.ifEmpty { "<li>No configured anomaly threshold exceeded.</li>" }
            "<section><h2>${xml(report.role)}</h2><p>Raw fixes: ${report.raw.size}; filter decisions: ${report.decisions.size}; ViewModel updates: ${report.viewModels.size}; GeoJSON targets: ${report.geoJson.size}; rendered frames: ${report.frames.size} (missing feature: ${report.framesMissingFeature}); animations start/end/cancel: ${report.animationsStarted}/${report.animationsEnded}/${report.animationsCancelled}; repeated processing: ${report.repeatedSamples}; lost events: ${report.lostEvents}.</p><ul>$warningItems</ul><a href=\"${report.role}-report.html\">Open detailed report and graphs</a></section>"
        }
        target.writeText("""<!doctype html><html><head><meta charset="utf-8"><title>Safar GPS report</title><style>body{font:16px system-ui;max-width:900px;margin:30px auto;padding:0 20px}section{border-top:1px solid #ccd3dc;padding:12px 0}</style></head><body><h1>Safar diagnostic session</h1><p>Session: ${xml(sessionId)}</p><p>Alerts use preliminary development thresholds listed in thresholds.txt. Stationary metrics are approximate unless a manual stationary test segment was marked.</p>$content<p><a href="summary.csv">Summary CSV</a> · <a href="raw-gps.csv">Raw GPS CSV</a> · <a href="raw-events.csv">Raw event CSV</a></p></body></html>""", Charsets.UTF_8)
    }

    private fun thresholdNotes() = """Preliminary development-only thresholds (not product SLOs):
GPS gap: max(5000 ms, 2 x session median sample interval)
Filter duration P95: 50 ms
GPS-to-ViewModel P95: 1000 ms
ViewModel-to-GeoJSON P95: 250 ms
Filter-decision-to-rendered-feature P95: 1000 ms
Animation cancellation alert: >30%, only at least 5 starts
Missing rendered feature alert: >10%, only at least 20 sampled frames
Rendered coordinate jump: >max(10 m, 3 x the higher adjacent reported accuracy)
Diagnostic event loss: any positive count
Stationary heuristic GPS speed: <=0.5 m/s when motionDetected=false; always approximate unless manually marked.
P50/P95 use linear interpolation over sorted samples. Frames without a matching feature are recorded as missing, not assigned a target coordinate.
"""

    private fun elapsedNs(row: Map<String, String>, table: CsvTable): Long? =
        table.value(row, "event_elapsed_realtime_nanos").toLongOrNull()?.takeIf { it > 0L }
            ?: table.value(row, "received_elapsed_realtime_ns").toLongOrNull()?.takeIf { it > 0L }
            ?: table.value(row, "elapsed_realtime_ms").toLongOrNull()?.takeIf { it > 0L }?.times(1_000_000L)

    private fun point(row: Map<String, String>, latitude: String, longitude: String, table: CsvTable): GeoPoint? {
        val lat = table.value(row, latitude).toDoubleOrNull() ?: return null
        val lon = table.value(row, longitude).toDoubleOrNull() ?: return null
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return GeoPoint(lat, lon)
    }

    private fun readCsv(file: File): CsvTable {
        val records = parseRecords(file.readText(Charsets.UTF_8))
        val header = records.firstOrNull()?.let(::splitRow).orEmpty().mapIndexed { index, value -> if (index == 0) value.removePrefix("\uFEFF") else value }
        val rows = records.drop(1).filter(String::isNotBlank).map { record ->
            val columns = splitRow(record)
            header.mapIndexed { i, name -> name to columns.getOrNull(i).orEmpty() }.toMap()
        }
        return CsvTable(header, rows)
    }

    private fun parseRecords(text: String): List<String> {
        val result = mutableListOf<String>()
        var inQuotes = false
        var start = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '"' -> if (inQuotes && i + 1 < text.length && text[i + 1] == '"') i++ else inQuotes = !inQuotes
                '\n' -> if (!inQuotes) { result += text.substring(start, i).trimEnd('\r'); start = i + 1 }
            }
            i++
        }
        if (start < text.length) result += text.substring(start).trimEnd('\r')
        return result
    }

    private fun splitRow(record: String): List<String> {
        val columns = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < record.length) {
            val c = record[i]
            when {
                c == '"' && inQuotes && i + 1 < record.length && record[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> { columns += cell.toString(); cell.setLength(0) }
                else -> cell.append(c)
            }
            i++
        }
        columns += cell.toString()
        return columns
    }

    private fun csv(value: String): String = "\"${value.replace("\"", "\"\"")}\""
    private fun xml(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun fmt(value: Double): String = String.format(Locale.US, "%.3f", value)
    private fun fmtOrDash(value: Double?): String = value?.let(::fmt) ?: "insufficient data"
    private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()
    private fun safeName(value: String) = value.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(80).ifBlank { "session" }
}
