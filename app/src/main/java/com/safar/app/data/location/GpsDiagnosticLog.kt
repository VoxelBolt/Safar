package com.safar.app.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.safar.app.domain.model.GeoPoint
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Local-only diagnostic capture. Coordinates are never uploaded by this class. */
object GpsDiagnosticLog {
    private const val PREFS = "gps_diagnostics"
    private const val ENABLED = "enabled"
    private const val FILE_NAME = "safar-gps-diagnostics.csv"
    private const val HEADER = "event_time_ms,stream,fix_time_ms,provider,latitude,longitude,accuracy_m,speed_mps,speed_accuracy_mps,motion_detected,raw_fix_used,stabilized_latitude,stabilized_longitude,stabilized_delta_m,record_type,session_id,event_seq,lost_queue_events,size_limit_events,writer_errors\n"
    private const val EVENT_FILE_NAME = "safar-location-diagnostics.csv"
    private const val EVENT_HEADER = "event_time_ms,elapsed_realtime_ms,category,event,details,raw_sample_id,provider,latitude,longitude,accuracy_m,speed_mps,speed_accuracy_mps,motion_detected,session_id,event_seq,record_type,lost_queue_events,size_limit_events,writer_errors,gps_elapsed_realtime_ns,received_elapsed_realtime_ns,bearing_deg,filter_instance_id,filter_kind,filter_decision_id,decision,reason,confirmed_steps,output_latitude,output_longitude,coordinate_source_sample_id,viewmodel_received_elapsed_realtime_ns,viewmodel_update_elapsed_realtime_ns,processing_duration_ns,device_type,animation_id,event_elapsed_realtime_nanos,animation_started_elapsed_realtime_nanos,animation_duration_nanos,rendered_feature_count,filter_started_elapsed_realtime_nanos,filter_completed_elapsed_realtime_nanos,filter_duration_nanos,frame_interval_nanos,marker_speed_mps,distance_to_target_m,gps_to_render_delay_nanos,filter_to_render_delay_nanos,rendered_latitude,rendered_longitude\n"
    private const val MAX_LOG_BYTES = 8L * 1024L * 1024L
    private const val QUEUE_CAPACITY = 4096
    private const val RESERVED_CONTROL_SLOTS = 32
    private const val CONTROL_TIMEOUT_MS = 10_000L
    private const val LAST_REPORT_SESSION = "last_report_session"

    /** Covers in-memory bookkeeping and queue insertion only; it is never held for file I/O. */
    private val lock = Any()
    private val lastAccepted = mutableMapOf<String, GeoPoint>()
    private val lastEventAtMs = mutableMapOf<String, Long>()
    private var writer = newWriter()
    private var activeSession: Session? = null
    private var lastSession: Session? = null
    private var persistedEnabled: Boolean? = null
    private var droppedBeforeSession = 0L
    private var controlFailuresBeforeSession = 0L
    private val recordedRawSampleIds = object : LinkedHashMap<String, Unit>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean = size > 4096
    }
    private val processedRawFilterPairs = object : LinkedHashMap<String, Unit>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean = size > 8192
    }
    private val rawReceiveTimes = object : LinkedHashMap<String, Long>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 8192
    }
    private val filterDecisionTimes = object : LinkedHashMap<String, Long>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 8192
    }

    private data class Session(
        val id: String = UUID.randomUUID().toString(),
        var nextEventSeq: Long = 0L,
        var lostQueueEvents: Long = 0L,
        var sizeLimitEvents: Long = 0L,
        var writerErrors: Long = 0L,
        var controlFailures: Long = 0L,
        var gpsLimitReached: Boolean = false,
        var eventLimitReached: Boolean = false,
        var ready: Boolean = false,
        val gpsMetrics: MutableMap<String, GpsMetrics> = mutableMapOf(),
        val filterMetrics: MutableMap<String, FilterMetrics> = mutableMapOf(),
        val roleLostEvents: MutableMap<String, Long> = mutableMapOf(),
        val stationaryTestRoles: MutableSet<String> = mutableSetOf(),
        val renderMetrics: MutableMap<String, RenderMetrics> = mutableMapOf(),
        val animationMetrics: MutableMap<String, AnimationMetrics> = mutableMapOf(),
    )

    private data class GpsMetrics(
        val intervalsNanos: MutableList<Long> = mutableListOf(),
        val accuracyMeters: MutableList<Double> = mutableListOf(),
        var previousReceivedNanos: Long? = null,
        var duplicateSamples: Long = 0,
        var sampleCount: Long = 0,
    )
    private data class FilterMetrics(
        val durationsNanos: MutableList<Long> = mutableListOf(),
        val intervalsNanos: MutableList<Long> = mutableListOf(),
        val accuracyMeters: MutableList<Double> = mutableListOf(),
        val outcomes: MutableMap<String, Long> = mutableMapOf(),
        val reasons: MutableMap<String, Long> = mutableMapOf(),
        var previousReceivedNanos: Long? = null,
        var sampleCount: Long = 0,
    )
    private data class RenderMetrics(
        val frameIntervalsNanos: MutableList<Long> = mutableListOf(),
        val markerSpeedsMps: MutableList<Double> = mutableListOf(),
        val targetDistancesMeters: MutableList<Double> = mutableListOf(),
        val gpsDelayNanos: MutableList<Long> = mutableListOf(),
        val filterDelayNanos: MutableList<Long> = mutableListOf(),
        var frames: Long = 0,
        var missingFeatureFrames: Long = 0,
    )
    private data class AnimationMetrics(var started: Long = 0, var ended: Long = 0, var cancelled: Long = 0)

    private fun newWriter() = ThreadPoolExecutor(
        1,
        1,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(QUEUE_CAPACITY),
        { task -> Thread(task, "SafarDiagnosticWriter").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    /** File creation/truncation is serialized on the writer, never on the caller. */
    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        synchronized(lock) {
            val executor = ensureWriterLocked()
            if (enabled) {
                val session = Session(
                    lostQueueEvents = droppedBeforeSession,
                    controlFailures = controlFailuresBeforeSession,
                )
                lastAccepted.clear()
                lastEventAtMs.clear()
                recordedRawSampleIds.clear()
                processedRawFilterPairs.clear()
                rawReceiveTimes.clear()
                filterDecisionTimes.clear()
                val startSeq = 1L
                val accepted = enqueueControlLocked(executor, session, Runnable {
                    runCatching {
                        file(appContext).writeText(HEADER)
                        eventFile(appContext).writeText(EVENT_HEADER)
                        session.ready = true
                        appendBounded(
                            session,
                            eventFile(appContext),
                            EVENT_HEADER,
                            eventRow(session, startSeq, "diagnostics", "capture_started", "gps_and_map_capture=true"),
                            gps = false,
                        )
                    }.onFailure { incrementWriterErrors(session) }
                })
                if (accepted) {
                    session.nextEventSeq = startSeq
                    activeSession = session
                    lastSession = session
                    persistedEnabled = true
                    appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putBoolean(ENABLED, true)
                        .remove(LAST_REPORT_SESSION)
                        .apply()
                } else {
                    controlFailuresBeforeSession++
                }
            } else {
                val session = activeSession
                if (session == null) {
                    persistedEnabled = false
                    appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, false).apply()
                } else {
                    val stopSeq = session.nextEventSeq + 1L
                    val summarySeq = stopSeq + 1L
                    val summaryAccepted = enqueueControlLocked(executor, session, Runnable {
                        appendBounded(
                            session,
                            eventFile(appContext),
                            EVENT_HEADER,
                            eventRow(session, stopSeq, "diagnostics", "capture_stopped", "gps_and_map_capture=false"),
                            gps = false,
                        )
                        appendSummaryEvent(appContext, session, summarySeq, "capture_summary")
                        runCatching {
                            GpsDiagnosticReport.generate(appContext, session.id)
                            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                .putString(LAST_REPORT_SESSION, session.id).apply()
                        }.onFailure { error ->
                            incrementWriterErrors(session)
                            val failureSeq = synchronized(lock) {
                                (session.nextEventSeq + 1L).also { session.nextEventSeq = it }
                            }
                            val failureRow = eventRow(
                                session, failureSeq, "diagnostics", "report_generation_failed",
                                "class=${error.javaClass.simpleName}; message=${error.message.orEmpty()}",
                            )
                            appendBounded(session, eventFile(appContext), EVENT_HEADER, failureRow, gps = false)
                        }
                    })
                    if (summaryAccepted) {
                        session.nextEventSeq = summarySeq
                        activeSession = null
                        lastSession = session
                        persistedEnabled = false
                        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, false).apply()
                    }
                }
            }
        }
        if (enabled && isEnabled(appContext)) recordEnvironment(appContext, "capture_started")
    }

    fun isEnabled(context: Context): Boolean = synchronized(lock) {
        val enabled = persistedEnabled ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ENABLED, false)
            .also { persistedEnabled = it }
        if (enabled && activeSession == null) resumeSessionLocked(context.applicationContext)
        enabled
    }

    /** Mark a manually observed stationary test interval for later analysis. */
    fun setStationaryTestSection(context: Context, deviceType: String, active: Boolean) {
        require(deviceType == "driver" || deviceType == "passenger")
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        synchronized(lock) {
            val session = activeSession ?: return
            val changed = if (active) session.stationaryTestRoles.add(deviceType) else session.stationaryTestRoles.remove(deviceType)
            if (!changed) return
            val event = if (active) "stationary_test_segment_start" else "stationary_test_segment_end"
            val elapsedNs = SystemClock.elapsedRealtimeNanos()
            enqueueEventLocked(ensureWriterLocked(), session, row = { seq ->
                eventRow(
                    session, seq, "gps_test", event,
                    "device_type=$deviceType;segment=stationary;manually_marked=true",
                    elapsedMs = elapsedNs / 1_000_000L,
                    deviceType = deviceType,
                    eventElapsedRealtimeNanos = elapsedNs,
                )
            }, lossRole = deviceType, write = { row -> appendBounded(session, eventFile(appContext), EVENT_HEADER, row, gps = false) })
        }
    }

    fun isStationaryTestSectionActive(context: Context, deviceType: String): Boolean = synchronized(lock) {
        activeSession?.stationaryTestRoles?.contains(deviceType) == true
    }

    /** Restore the persisted capture after process recreation without truncating its logs. */
    private fun resumeSessionLocked(context: Context) {
        val session = Session()
        val firstSeq = 1L
        val accepted = enqueueControlLocked(ensureWriterLocked(), session, Runnable {
            runCatching {
                ensureCsvSchema(file(context), HEADER)
                ensureCsvSchema(eventFile(context), EVENT_HEADER)
                session.ready = true
                appendBounded(
                    session,
                    eventFile(context),
                    EVENT_HEADER,
                    eventRow(session, firstSeq, "diagnostics", "capture_resumed", "process_recreated=true"),
                    gps = false,
                )
            }.onFailure { incrementWriterErrors(session) }
        })
        if (accepted) {
            session.nextEventSeq = firstSeq
            activeSession = session
            lastSession = session
            lastAccepted.clear()
            lastEventAtMs.clear()
        }
    }

    /** Upgrade old CSV rows on the writer, preserving their values and a backup copy. */
    private fun ensureCsvSchema(target: File, header: String) {
        if (!target.exists()) {
            target.writeText(header)
            return
        }
        val contents = target.readText()
        val records = csvRecords(contents)
        val expectedColumns = csvColumnCount(header.trimEnd('\n', '\r'))
        if (records.firstOrNull()?.trimEnd('\r') == header.trimEnd('\n', '\r')) return

        val migrated = buildString {
            append(header)
            records.drop(1).forEach { record ->
                if (record.isEmpty()) return@forEach
                append(record)
                repeat((expectedColumns - csvColumnCount(record)).coerceAtLeast(0)) { append(',') }
                append('\n')
            }
        }
        if (migrated.toByteArray(Charsets.UTF_8).size > MAX_LOG_BYTES) {
            throw IOException("Legacy diagnostic log is too large to migrate")
        }
        val backup = File(target.parentFile, target.name + ".pre-sequence")
        if (!backup.exists()) target.copyTo(backup)
        val temporary = File(target.parentFile, target.name + ".migrating")
        temporary.writeText(migrated)
        if (!target.delete() || !temporary.renameTo(target)) {
            if (!target.exists()) backup.copyTo(target, overwrite = true)
            throw IOException("Could not migrate diagnostic CSV schema")
        }
    }

    /** Split CSV logical rows while respecting quoted commas, quotes, and newlines. */
    private fun csvRecords(contents: String): List<String> {
        val records = mutableListOf<String>()
        var quoted = false
        var start = 0
        var index = 0
        while (index < contents.length) {
            when (contents[index]) {
                '"' -> if (quoted && index + 1 < contents.length && contents[index + 1] == '"') {
                    index++
                } else {
                    quoted = !quoted
                }
                '\n' -> if (!quoted) {
                    records += contents.substring(start, index).trimEnd('\r')
                    start = index + 1
                }
            }
            index++
        }
        if (start < contents.length) records += contents.substring(start).trimEnd('\r')
        return records
    }

    private fun csvColumnCount(record: String): Int {
        var quoted = false
        var columns = 1
        var index = 0
        while (index < record.length) {
            when (record[index]) {
                '"' -> if (quoted && index + 1 < record.length && record[index + 1] == '"') {
                    index++
                } else {
                    quoted = !quoted
                }
                ',' -> if (!quoted) columns++
            }
            index++
        }
        return columns
    }

    fun record(context: Context, stream: String, raw: LocationSample, accepted: LocationSample?) {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        synchronized(lock) {
            val session = activeSession ?: return
            val prior = lastAccepted[stream]
            val acceptedDelta = if (accepted != null && prior != null) distanceMeters(prior, accepted.point) else null
            if (accepted != null) lastAccepted[stream] = accepted.point
            val rawFixUsed = accepted != null && distanceMeters(raw.point, accepted.point) < 0.1
            val values = listOf(
                System.currentTimeMillis().toString(), csv(stream), raw.timestampEpochMs.toString(),
                csv(raw.provider), number(raw.point.latitude), number(raw.point.longitude),
                number(raw.accuracyMeters), number(raw.speedMetersPerSecond),
                number(raw.speedAccuracyMetersPerSecond), raw.motionDetected.toString(), rawFixUsed.toString(),
                accepted?.point?.latitude?.let(::number).orEmpty(),
                accepted?.point?.longitude?.let(::number).orEmpty(), number(acceptedDelta),
            )
            enqueueEventLocked(
                ensureWriterLocked(), session,
                row = { seq -> (values + listOf("event", csv(session.id), seq.toString(), "", "", "")).joinToString(",") + "\n" },
                write = { row -> appendBounded(session, file(appContext), HEADER, row, gps = true) },
            )
        }
    }

    /** Record each physical Android fix once; all file work remains on the writer. */
    fun recordRawSample(context: Context, sample: LocationSample, deviceType: String, filterInstanceId: String) {
        val id = sample.sampleId ?: return
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        synchronized(lock) {
            val session = activeSession ?: return
            val key = "$deviceType|$id"
            val metrics = session.gpsMetrics.getOrPut(deviceType) { GpsMetrics() }
            if (processedRawFilterPairs.put("$key|$filterInstanceId", Unit) != null) {
                metrics.duplicateSamples++
            }
            if (recordedRawSampleIds.put(key, Unit) != null) return
            metrics.sampleCount++
            val received = sample.receivedElapsedRealtimeNanos
            metrics.previousReceivedNanos?.let { previous ->
                if (received > previous) metrics.intervalsNanos += received - previous
            }
            if (received > 0L) metrics.previousReceivedNanos = received
            rawReceiveTimes[key] = received
            sample.accuracyMeters?.takeIf { it.isFinite() && it >= 0.0 }?.let(metrics.accuracyMeters::add)
            enqueueStructuredEventLocked(
                appContext, session, "gps", "raw_sample", sample.sampleId, sample.provider,
                sample.point, sample.accuracyMeters, sample.speedMetersPerSecond,
                sample.speedAccuracyMetersPerSecond, sample.motionDetected,
                gpsElapsedRealtimeNanos = sample.gpsElapsedRealtimeNanos,
                receivedElapsedRealtimeNanos = sample.receivedElapsedRealtimeNanos,
                bearingDegrees = sample.bearingDegrees, deviceType = deviceType,
                lossRole = deviceType,
            )
        }
    }

    /** Link one filter decision to its input sample without treating output as a GPS fix. */
    internal fun recordFilterDecision(
        context: Context,
        decision: LocationFilterDecision,
        sample: LocationSample,
        deviceType: String,
        filterStartedElapsedRealtimeNanos: Long,
        filterCompletedElapsedRealtimeNanos: Long,
    ) {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        synchronized(lock) {
            val session = activeSession ?: return
            val key = "$deviceType|${decision.filterKind}"
            val metrics = session.filterMetrics.getOrPut(key) { FilterMetrics() }
            metrics.sampleCount++
            metrics.previousReceivedNanos?.let { previous ->
                if (sample.receivedElapsedRealtimeNanos > previous) {
                    metrics.intervalsNanos += sample.receivedElapsedRealtimeNanos - previous
                }
            }
            if (sample.receivedElapsedRealtimeNanos > 0L) metrics.previousReceivedNanos = sample.receivedElapsedRealtimeNanos
            sample.accuracyMeters?.takeIf { it.isFinite() && it >= 0.0 }?.let(metrics.accuracyMeters::add)
            val duration = (filterCompletedElapsedRealtimeNanos - filterStartedElapsedRealtimeNanos).coerceAtLeast(0L)
            filterDecisionTimes[decision.filterDecisionId] = filterCompletedElapsedRealtimeNanos
            metrics.durationsNanos += duration
            metrics.outcomes[decision.outcome] = (metrics.outcomes[decision.outcome] ?: 0L) + 1L
            metrics.reasons[decision.reason] = (metrics.reasons[decision.reason] ?: 0L) + 1L
            enqueueStructuredEventLocked(
                appContext, session, "gps_filter", "filter_decision", decision.rawSampleId, sample.provider,
                null, sample.accuracyMeters, sample.speedMetersPerSecond,
                sample.speedAccuracyMetersPerSecond, sample.motionDetected,
                gpsElapsedRealtimeNanos = sample.gpsElapsedRealtimeNanos,
                receivedElapsedRealtimeNanos = sample.receivedElapsedRealtimeNanos,
                filterInstanceId = decision.filterInstanceId, filterKind = decision.filterKind,
                filterDecisionId = decision.filterDecisionId, decision = decision.outcome,
                reason = decision.reason, confirmedSteps = decision.confirmedSteps,
                outputPoint = decision.outputPoint,
                coordinateSourceSampleId = decision.coordinateSourceSampleId,
                deviceType = deviceType,
                filterStartedElapsedRealtimeNanos = filterStartedElapsedRealtimeNanos,
                filterCompletedElapsedRealtimeNanos = filterCompletedElapsedRealtimeNanos,
                filterDurationNanos = duration,
                lossRole = deviceType,
            )
        }
    }

    /** Records one ViewModel state update; this is called per location sample, never per animation frame. */
    internal fun recordViewModelUpdate(
        context: Context,
        deviceType: String,
        uiPoint: GeoPoint,
        sample: LocationSample?,
        receivedElapsedRealtimeNanos: Long,
        updateElapsedRealtimeNanos: Long,
    ) {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        val durationNanos = (updateElapsedRealtimeNanos - receivedElapsedRealtimeNanos).coerceAtLeast(0L)
        synchronized(lock) {
            val session = activeSession ?: return
            enqueueEventLocked(ensureWriterLocked(), session, row = { seq ->
                eventRow(
                    session, seq, "viewmodel", "viewmodel_update",
                    details = "device_type=$deviceType;linked=${sample?.diagnosticInputSampleId != null && sample.diagnosticFilterDecisionId != null}",
                    elapsedMs = updateElapsedRealtimeNanos / 1_000_000L,
                    sampleId = sample?.diagnosticInputSampleId,
                    provider = sample?.provider,
                    accuracyMeters = sample?.accuracyMeters,
                    speedMetersPerSecond = sample?.speedMetersPerSecond,
                    speedAccuracyMetersPerSecond = sample?.speedAccuracyMetersPerSecond,
                    motionDetected = sample?.motionDetected,
                    gpsElapsedRealtimeNanos = sample?.diagnosticInputGpsElapsedRealtimeNanos ?: 0L,
                    receivedElapsedRealtimeNanos = sample?.diagnosticInputReceivedElapsedRealtimeNanos ?: 0L,
                    filterInstanceId = sample?.diagnosticFilterInstanceId,
                    filterKind = sample?.diagnosticFilterKind,
                    filterDecisionId = sample?.diagnosticFilterDecisionId,
                    decision = if (sample == null || sample.diagnosticFilterDecisionId == null) "unlinked" else "linked",
                    outputPoint = uiPoint,
                    coordinateSourceSampleId = sample?.diagnosticCoordinateSourceSampleId,
                    viewModelReceivedElapsedRealtimeNanos = receivedElapsedRealtimeNanos,
                    viewModelUpdateElapsedRealtimeNanos = updateElapsedRealtimeNanos,
                    processingDurationNanos = durationNanos,
                    eventElapsedRealtimeNanos = updateElapsedRealtimeNanos,
                )
            }, write = { row -> appendBounded(session, eventFile(appContext), EVENT_HEADER, row, gps = false) })
        }
    }

    /** One structured map/animation boundary event; no per-frame updates are written. */
    internal fun recordMapTelemetryEvent(
        context: Context,
        deviceType: String,
        event: String,
        details: String,
        point: GeoPoint?,
        rawSampleId: String?,
        filterDecisionId: String?,
        filterInstanceId: String?,
        filterKind: String?,
        coordinateSourceSampleId: String?,
        animationId: String? = null,
        animationStartedElapsedRealtimeNanos: Long? = null,
        animationDurationNanos: Long? = null,
        renderedFeatureCount: Int? = null,
        frameIntervalNanos: Long? = null,
        markerSpeedMetersPerSecond: Double? = null,
        distanceToTargetMeters: Double? = null,
        frameElapsedRealtimeNanos: Long? = null,
        targetPoint: GeoPoint? = null,
    ) {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        val eventElapsedNanos = frameElapsedRealtimeNanos ?: android.os.SystemClock.elapsedRealtimeNanos()
        synchronized(lock) {
            val session = activeSession ?: return
            val receiveNanos = rawSampleId?.let { rawReceiveTimes["$deviceType|$it"] }
            val gpsToRenderDelayNanos = receiveNanos?.let { (eventElapsedNanos - it).coerceAtLeast(0L) }
            val filterDecisionNanos = filterDecisionId?.let(filterDecisionTimes::get)
            val filterToRenderDelayNanos = filterDecisionNanos?.let { (eventElapsedNanos - it).coerceAtLeast(0L) }
            if (event == "animation_start" || event == "animation_end" || event == "animation_cancel") {
                val metrics = session.animationMetrics.getOrPut(deviceType) { AnimationMetrics() }
                when (event) {
                    "animation_start" -> metrics.started++
                    "animation_end" -> metrics.ended++
                    "animation_cancel" -> metrics.cancelled++
                }
            }
            if (event == "rendered_frame") {
                val metrics = session.renderMetrics.getOrPut(deviceType) { RenderMetrics() }
                metrics.frames++
                if (point == null) metrics.missingFeatureFrames++
                frameIntervalNanos?.takeIf { it > 0L }?.let(metrics.frameIntervalsNanos::add)
                markerSpeedMetersPerSecond?.takeIf { it.isFinite() && it >= 0.0 }?.let(metrics.markerSpeedsMps::add)
                distanceToTargetMeters?.takeIf { it.isFinite() && it >= 0.0 }?.let(metrics.targetDistancesMeters::add)
                gpsToRenderDelayNanos?.let(metrics.gpsDelayNanos::add)
                filterToRenderDelayNanos?.let(metrics.filterDelayNanos::add)
            }
            enqueueEventLocked(ensureWriterLocked(), session, row = { seq ->
                eventRow(
                    session, seq, "map", event, details,
                    elapsedMs = eventElapsedNanos / 1_000_000L,
                    sampleId = rawSampleId,
                    filterInstanceId = filterInstanceId,
                    filterKind = filterKind,
                    filterDecisionId = filterDecisionId,
                    decision = null,
                    outputPoint = targetPoint ?: if (event == "rendered_frame") null else point,
                    renderedPoint = point.takeIf { event == "rendered_frame" },
                    coordinateSourceSampleId = coordinateSourceSampleId,
                    deviceType = deviceType,
                    animationId = animationId,
                    eventElapsedRealtimeNanos = eventElapsedNanos,
                    animationStartedElapsedRealtimeNanos = animationStartedElapsedRealtimeNanos,
                    animationDurationNanos = animationDurationNanos,
                    renderedFeatureCount = renderedFeatureCount,
                    receivedElapsedRealtimeNanos = receiveNanos ?: 0L,
                    frameIntervalNanos = frameIntervalNanos,
                    markerSpeedMetersPerSecond = markerSpeedMetersPerSecond,
                    distanceToTargetMeters = distanceToTargetMeters,
                    gpsToRenderDelayNanos = gpsToRenderDelayNanos,
                    filterToRenderDelayNanos = filterToRenderDelayNanos,
                )
            }, write = { row -> appendBounded(session, eventFile(appContext), EVENT_HEADER, row, gps = false) })
        }
    }

    private fun enqueueStructuredEventLocked(
        context: Context, session: Session, category: String, event: String, sampleId: String?, provider: String?,
        point: GeoPoint?, accuracyMeters: Double?, speedMetersPerSecond: Double?, speedAccuracyMetersPerSecond: Double?,
        motionDetected: Boolean?, gpsElapsedRealtimeNanos: Long = 0L, receivedElapsedRealtimeNanos: Long = 0L,
        bearingDegrees: Double? = null, filterInstanceId: String? = null, filterKind: String? = null,
        filterDecisionId: String? = null, decision: String? = null, reason: String? = null, confirmedSteps: Int? = null,
        outputPoint: GeoPoint? = null, coordinateSourceSampleId: String? = null,
        deviceType: String? = null, filterStartedElapsedRealtimeNanos: Long = 0L,
        filterCompletedElapsedRealtimeNanos: Long = 0L, filterDurationNanos: Long = 0L,
        lossRole: String? = null,
    ) {
        val elapsedNs = android.os.SystemClock.elapsedRealtimeNanos()
        enqueueEventLocked(ensureWriterLocked(), session, row = { seq ->
            eventRow(
                session, seq, category, event,
                details = "filter_instance_id=${filterInstanceId.orEmpty()};filter_kind=${filterKind.orEmpty()};filter_decision_id=${filterDecisionId.orEmpty()};decision=${decision.orEmpty()};reason=${reason.orEmpty()};confirmed_steps=${confirmedSteps ?: ""}",
                elapsedMs = elapsedNs / 1_000_000L, sampleId = sampleId, provider = provider, point = point,
                accuracyMeters = accuracyMeters, speedMetersPerSecond = speedMetersPerSecond,
                speedAccuracyMetersPerSecond = speedAccuracyMetersPerSecond, motionDetected = motionDetected,
                gpsElapsedRealtimeNanos = gpsElapsedRealtimeNanos,
                receivedElapsedRealtimeNanos = receivedElapsedRealtimeNanos, bearingDegrees = bearingDegrees,
                filterInstanceId = filterInstanceId, filterKind = filterKind, filterDecisionId = filterDecisionId,
                decision = decision, reason = reason, confirmedSteps = confirmedSteps,
                outputPoint = outputPoint, coordinateSourceSampleId = coordinateSourceSampleId,
                deviceType = deviceType,
                eventElapsedRealtimeNanos = elapsedNs,
                filterStartedElapsedRealtimeNanos = filterStartedElapsedRealtimeNanos,
                filterCompletedElapsedRealtimeNanos = filterCompletedElapsedRealtimeNanos,
                filterDurationNanos = filterDurationNanos,
            )
        }, lossRole = lossRole, write = { row -> appendBounded(session, eventFile(context), EVENT_HEADER, row, gps = false) })
    }

    /** Append a detailed local event even when there is no valid GPS fix or map marker. */
    fun recordEvent(
        context: Context,
        category: String,
        event: String,
        details: String,
        point: GeoPoint? = null,
        accuracyMeters: Double? = null,
        throttleKey: String? = null,
        throttleMs: Long = 0L,
        provider: String? = null,
        speedMetersPerSecond: Double? = null,
        speedAccuracyMetersPerSecond: Double? = null,
        motionDetected: Boolean? = null,
        sampleId: String? = null,
    ) {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        synchronized(lock) {
            val session = activeSession ?: return
            val elapsedMs = SystemClock.elapsedRealtime()
            if (throttleKey != null) {
                val previous = lastEventAtMs[throttleKey]
                if (previous != null && elapsedMs - previous < throttleMs) return
                lastEventAtMs[throttleKey] = elapsedMs
            }
            enqueueEventLocked(
                ensureWriterLocked(), session,
                row = { seq ->
                    eventRow(
                        session, seq, category, event, details, elapsedMs, sampleId, provider,
                        point, accuracyMeters, speedMetersPerSecond, speedAccuracyMetersPerSecond, motionDetected,
                    )
                },
                write = { row -> appendBounded(session, eventFile(appContext), EVENT_HEADER, row, gps = false) },
            )
        }
    }

    /** Snapshot system inputs that affect location, including before any fix arrives. */
    fun recordEnvironment(context: Context, reason: String) {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gpsEnabled = runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val networkEnabled = runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        val locationEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { manager.isLocationEnabled }.getOrDefault(false)
        } else gpsEnabled || networkEnabled
        val fine = granted(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(appContext, Manifest.permission.ACCESS_COARSE_LOCATION)
        val background = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            granted(appContext, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else false
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val packageInfo = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0) }.getOrNull()
        val appVersion = packageInfo?.versionName ?: "unknown"
        val appVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) packageInfo?.longVersionCode else packageInfo?.versionCode?.toLong()
        val details = buildString {
            append("reason=").append(reason)
            append("; sdk=").append(Build.VERSION.SDK_INT)
            append("; app_version=").append(appVersion)
            append("; app_version_code=").append(appVersionCode ?: "unknown")
            append("; manufacturer=").append(Build.MANUFACTURER)
            append("; model=").append(Build.MODEL)
            append("; permission_fine=").append(fine)
            append("; permission_coarse=").append(coarse)
            append("; permission_background=").append(background)
            append("; location_enabled=").append(locationEnabled)
            append("; provider_gps_enabled=").append(gpsEnabled)
            append("; provider_network_enabled=").append(networkEnabled)
            append("; power_save_mode=").append(powerManager.isPowerSaveMode)
            append("; sensor_accelerometer_available=").append(sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null)
            append("; sensor_rotation_vector_available=").append(sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null)
            append("; sensor_magnetometer_available=").append(sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null)
        }
        recordEvent(appContext, "system", "environment", details)
    }

    /** Copies a consistent GPS CSV snapshot on the writer thread and includes counters. */
    fun copyTo(context: Context, output: OutputStream) = copySnapshot(context, output, gps = true)

    /** Copies a consistent event CSV snapshot on the writer thread and includes counters. */
    fun copyEventsTo(context: Context, output: OutputStream) = copySnapshot(context, output, gps = false)

    /** Exports the generated HTML/CSV/SVG report together with session raw CSVs. */
    fun copyLatestReportTo(context: Context, output: OutputStream) {
        val appContext = context.applicationContext
        runControlAndWait(appContext, "export GPS report") { _ ->
            val sessionId = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(LAST_REPORT_SESSION, null)
                ?: throw IOException("No completed diagnostic report is available")
            val directory = GpsDiagnosticReport.reportDirectory(appContext, sessionId)
            if (!directory.isDirectory) throw IOException("The latest diagnostic report directory is missing")
            ZipOutputStream(output).use { zip ->
                directory.walkTopDown().filter(File::isFile).sortedBy { it.relativeTo(directory).invariantSeparatorsPath }.forEach { source ->
                    val path = source.relativeTo(directory).invariantSeparatorsPath
                    zip.putNextEntry(ZipEntry(path))
                    source.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                zip.finish()
            }
        }
    }

    /** Clears only diagnostic files, after all previously accepted writes. */
    fun clear(context: Context) {
        val appContext = context.applicationContext
        runControlAndWait(appContext, "clear diagnostic files") { session ->
            if (file(appContext).exists() && !file(appContext).delete()) throw IOException("Could not clear GPS diagnostic file")
            if (eventFile(appContext).exists() && !eventFile(appContext).delete()) throw IOException("Could not clear event diagnostic file")
            synchronized(lock) {
                lastAccepted.clear()
                lastEventAtMs.clear()
            recordedRawSampleIds.clear()
            processedRawFilterPairs.clear()
            rawReceiveTimes.clear()
            filterDecisionTimes.clear()
                session?.let {
                    it.gpsLimitReached = false
                    it.eventLimitReached = false
                    it.sizeLimitEvents = 0L
                    it.writerErrors = 0L
                }
            }
        }
    }

    /** Drains queued writes and releases the writer; later use creates a fresh writer. */
    fun shutdownAndFlush(context: Context, timeoutMs: Long = CONTROL_TIMEOUT_MS): Boolean {
        val appContext = context.applicationContext
        val executor: ThreadPoolExecutor
        synchronized(lock) {
            executor = ensureWriterLocked()
            val session = activeSession
            if (session != null) {
                val summarySeq = session.nextEventSeq + 1L
                if (!enqueueControlLocked(executor, session, Runnable {
                        appendSummaryEvent(appContext, session, summarySeq, "writer_shutdown_summary")
                    })
                ) return false
                session.nextEventSeq = summarySeq
                activeSession = null
                lastSession = session
                persistedEnabled = false
                appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, false).apply()
            }
            executor.shutdown()
        }
        return try {
            executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun copySnapshot(context: Context, output: OutputStream, gps: Boolean) {
        val appContext = context.applicationContext
        isEnabled(appContext)
        runControlAndWait(appContext, if (gps) "export GPS diagnostics" else "export event diagnostics") { session ->
            val target = if (gps) file(appContext) else eventFile(appContext)
            val header = if (gps) HEADER else EVENT_HEADER
            if (!target.exists()) target.writeText(header)
            target.inputStream().use { it.copyTo(output) }
            val snapshot = session ?: Session()
            val summary = if (gps) gpsSummaryRow(snapshot) else summaryEventRow(snapshot, "export_summary")
            output.write(summary.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }

    private fun runControlAndWait(context: Context, operation: String, action: (Session?) -> Unit) {
        var capturedSession: Session? = null
        val completion = FutureTask<Unit> {
            action(capturedSession)
        }
        synchronized(lock) {
            capturedSession = activeSession ?: lastSession
            val executor = ensureWriterLocked()
            if (!enqueueControlLocked(executor, capturedSession, completion)) {
                throw IOException("Diagnostic writer queue is full; could not $operation")
            }
        }
        try {
            completion.get(CONTROL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (error: TimeoutException) {
            throw IOException("Timed out while attempting to $operation", error)
        } catch (error: ExecutionException) {
            throw IOException("Could not $operation", error.cause ?: error)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while attempting to $operation", error)
        }
    }

    private fun enqueueControlLocked(executor: ThreadPoolExecutor, session: Session?, task: Runnable): Boolean = try {
        executor.execute(task)
        true
    } catch (_: RejectedExecutionException) {
        session?.let { it.controlFailures++ } ?: run { controlFailuresBeforeSession++ }
        false
    }

    /** Called only under [lock]. Sequence assignment and queue insertion are one atomic operation. */
    private fun enqueueEventLocked(
        executor: ThreadPoolExecutor,
        session: Session,
        row: (Long) -> String,
        lossRole: String? = null,
        write: (String) -> Unit,
    ): Boolean {
        if (executor.queue.size >= QUEUE_CAPACITY - RESERVED_CONTROL_SLOTS) {
            session.lostQueueEvents++
            lossRole?.let { session.roleLostEvents[it] = (session.roleLostEvents[it] ?: 0L) + 1L }
            return false
        }
        val nextSeq = session.nextEventSeq + 1L
        val task = Runnable {
            if (!session.ready) {
                incrementWriterErrors(session)
            } else {
                runCatching { write(row(nextSeq)) }.onFailure { incrementWriterErrors(session) }
            }
        }
        return try {
            executor.execute(task)
            session.nextEventSeq = nextSeq
            true
        } catch (_: RejectedExecutionException) {
            session.lostQueueEvents++
            lossRole?.let { session.roleLostEvents[it] = (session.roleLostEvents[it] ?: 0L) + 1L }
            false
        }
    }

    private fun ensureWriterLocked(): ThreadPoolExecutor {
        if (writer.isShutdown || writer.isTerminated) writer = newWriter()
        return writer
    }

    /** The sole writer calls this; the lock protects counters only, never disk operations. */
    private fun appendBounded(session: Session, target: File, header: String, row: String, gps: Boolean): Boolean {
        val limitAlreadyReached = synchronized(lock) {
            val reached = if (gps) session.gpsLimitReached else session.eventLimitReached
            if (reached) session.sizeLimitEvents++
            reached
        }
        if (limitAlreadyReached) return false
        if (!target.exists()) target.writeText(header)
        val rowBytes = row.toByteArray(Charsets.UTF_8).size
        if (target.length() + rowBytes > MAX_LOG_BYTES) {
            synchronized(lock) {
                session.sizeLimitEvents++
                if (gps) session.gpsLimitReached = true else session.eventLimitReached = true
            }
            return false
        }
        target.appendText(row)
        return true
    }

    private fun appendSummaryEvent(context: Context, session: Session, seq: Long, event: String) {
        val row = summaryEventRow(session, event, seq)
        appendBounded(session, eventFile(context), EVENT_HEADER, row, gps = false)
    }

    private fun eventRow(
        session: Session,
        seq: Long,
        category: String,
        event: String,
        details: String,
        elapsedMs: Long = SystemClock.elapsedRealtime(),
        sampleId: String? = null,
        provider: String? = null,
        point: GeoPoint? = null,
        accuracyMeters: Double? = null,
        speedMetersPerSecond: Double? = null,
        speedAccuracyMetersPerSecond: Double? = null,
        motionDetected: Boolean? = null,
        gpsElapsedRealtimeNanos: Long = 0L,
        receivedElapsedRealtimeNanos: Long = 0L,
        bearingDegrees: Double? = null,
        filterInstanceId: String? = null,
        filterKind: String? = null,
        filterDecisionId: String? = null,
        decision: String? = null,
        reason: String? = null,
        confirmedSteps: Int? = null,
        outputPoint: GeoPoint? = null,
        coordinateSourceSampleId: String? = null,
        viewModelReceivedElapsedRealtimeNanos: Long = 0L,
        viewModelUpdateElapsedRealtimeNanos: Long = 0L,
        processingDurationNanos: Long = 0L,
        deviceType: String? = null,
        animationId: String? = null,
        eventElapsedRealtimeNanos: Long = 0L,
        animationStartedElapsedRealtimeNanos: Long? = null,
        animationDurationNanos: Long? = null,
        renderedFeatureCount: Int? = null,
        filterStartedElapsedRealtimeNanos: Long = 0L,
        filterCompletedElapsedRealtimeNanos: Long = 0L,
        filterDurationNanos: Long = 0L,
        frameIntervalNanos: Long? = null,
        markerSpeedMetersPerSecond: Double? = null,
        distanceToTargetMeters: Double? = null,
        gpsToRenderDelayNanos: Long? = null,
        filterToRenderDelayNanos: Long? = null,
        renderedPoint: GeoPoint? = null,
    ): String = listOf(
        System.currentTimeMillis().toString(), elapsedMs.toString(), csv(category), csv(event), csv(details), csv(sampleId),
        csv(provider), point?.latitude?.let(::number).orEmpty(), point?.longitude?.let(::number).orEmpty(),
        number(accuracyMeters), number(speedMetersPerSecond), number(speedAccuracyMetersPerSecond), motionDetected?.toString().orEmpty(),
        csv(session.id), seq.toString(), "event", "", "", "",
        gpsElapsedRealtimeNanos.toString(), receivedElapsedRealtimeNanos.toString(), number(bearingDegrees),
        csv(filterInstanceId), csv(filterKind), csv(filterDecisionId), csv(decision), csv(reason),
        confirmedSteps?.toString().orEmpty(), outputPoint?.latitude?.let(::number).orEmpty(),
        outputPoint?.longitude?.let(::number).orEmpty(), csv(coordinateSourceSampleId),
        viewModelReceivedElapsedRealtimeNanos.toString(), viewModelUpdateElapsedRealtimeNanos.toString(),
        processingDurationNanos.toString(),
        csv(deviceType), csv(animationId), eventElapsedRealtimeNanos.toString(),
        animationStartedElapsedRealtimeNanos?.toString().orEmpty(), animationDurationNanos?.toString().orEmpty(),
        renderedFeatureCount?.toString().orEmpty(),
        filterStartedElapsedRealtimeNanos.takeIf { it > 0L }?.toString().orEmpty(),
        filterCompletedElapsedRealtimeNanos.takeIf { it > 0L }?.toString().orEmpty(),
        filterDurationNanos.takeIf { it > 0L }?.toString().orEmpty(),
        frameIntervalNanos?.toString().orEmpty(),
        markerSpeedMetersPerSecond?.takeIf { it.isFinite() }?.let(::number).orEmpty(),
        distanceToTargetMeters?.takeIf { it.isFinite() }?.let(::number).orEmpty(),
        gpsToRenderDelayNanos?.toString().orEmpty(),
        filterToRenderDelayNanos?.toString().orEmpty(),
        renderedPoint?.latitude?.let(::number).orEmpty(),
        renderedPoint?.longitude?.let(::number).orEmpty(),
    ).joinToString(",") + "\n"

    private fun summaryEventRow(session: Session, event: String, seq: Long? = null): String = synchronized(lock) {
        listOf(
            System.currentTimeMillis().toString(), SystemClock.elapsedRealtime().toString(), csv("diagnostics"), csv(event),
            csv(summaryDetailsLocked(session)), csv(null), csv(null), "", "", "", "", "", "", csv(session.id), seq?.toString().orEmpty(), "summary",
            session.lostQueueEvents.toString(), session.sizeLimitEvents.toString(), session.writerErrors.toString(),
            "", "", "", "", "", "", "", "", "", "", "", "",
            "", "", "", "", "", "",
            "", "", "", "", "",
            "", "", "", "", "", "", "",
        ).joinToString(",") + "\n"
    }

    private fun gpsSummaryRow(session: Session): String = synchronized(lock) {
        listOf(
            System.currentTimeMillis().toString(), csv("diagnostics"), "", "", "", "", "", "", "", "", "", "", "", "",
            "summary", csv(session.id), session.nextEventSeq.toString(), session.lostQueueEvents.toString(),
            session.sizeLimitEvents.toString(), session.writerErrors.toString(),
        ).joinToString(",") + "\n"
    }

    private fun summaryDetailsLocked(session: Session): String =
        buildString {
            append("lost_queue_events=").append(session.lostQueueEvents)
            append("; size_limit_events=").append(session.sizeLimitEvents)
            append("; writer_errors=").append(session.writerErrors)
            append("; control_failures=").append(session.controlFailures)
            append("; gps_limit_reached=").append(session.gpsLimitReached)
            append("; event_limit_reached=").append(session.eventLimitReached)
            append("; session_ready=").append(session.ready)
            session.gpsMetrics.toSortedMap().forEach { (role, metric) ->
                append("; gps_").append(role).append("={count:").append(metric.sampleCount)
                    .append(",interval_ns:").append(stats(metric.intervalsNanos))
                    .append(",accuracy_m:").append(stats(metric.accuracyMeters))
                    .append(",sample_count:").append(metric.sampleCount)
                    .append(",duplicates:").append(metric.duplicateSamples).append('}')
            }
            session.filterMetrics.toSortedMap().forEach { (key, metric) ->
                append("; filter_").append(key.replace('|', '_')).append("={duration_ns:").append(stats(metric.durationsNanos))
                    .append(",interval_ns:").append(stats(metric.intervalsNanos))
                    .append(",accuracy_m:").append(stats(metric.accuracyMeters))
                    .append(",sample_count:").append(metric.sampleCount)
                    .append(",outcomes:").append(metric.outcomes.toSortedMap().entries.joinToString("|", transform = { "${it.key}:${it.value}" }))
                    .append(",reasons:").append(metric.reasons.toSortedMap().entries.joinToString("|", transform = { "${it.key}:${it.value}" })).append('}')
            }
            session.roleLostEvents.toSortedMap().forEach { (role, count) ->
                append("; lost_").append(role).append("=").append(count)
            }
            session.animationMetrics.toSortedMap().forEach { (role, metrics) ->
                val total = metrics.started
                val cancelPercent = if (total == 0L) 0.0 else metrics.cancelled * 100.0 / total
                append("; animations_").append(role).append("={started:").append(metrics.started)
                    .append(",ended:").append(metrics.ended).append(",cancelled:").append(metrics.cancelled)
                    .append(",cancel_percent:").append(fmt(cancelPercent)).append("%}")
            }
            session.renderMetrics.toSortedMap().forEach { (role, metrics) ->
                append("; rendered_").append(role).append("={frames:").append(metrics.frames)
                    .append(",missing_feature_frames:").append(metrics.missingFeatureFrames)
                    .append(",frame_interval_ns:").append(stats(metrics.frameIntervalsNanos))
                    .append(",marker_speed_mps:").append(stats(metrics.markerSpeedsMps))
                    .append(",distance_to_target_m:").append(stats(metrics.targetDistancesMeters))
                    .append(",gps_to_render_delay_ns:").append(stats(metrics.gpsDelayNanos))
                    .append(",filter_to_render_delay_ns:").append(stats(metrics.filterDelayNanos)).append('}')
            }
        }

    private fun stats(values: List<Number>): String {
        if (values.isEmpty()) return "n=0"
        val sorted = values.map(Number::toDouble).sorted()
        fun percentile(p: Double): Double {
            val position = (sorted.size - 1) * p
            val low = position.toInt()
            val high = kotlin.math.ceil(position).toInt()
            return sorted[low] + (sorted[high] - sorted[low]) * (position - low)
        }
        val mean = sorted.average()
        return "n=${values.size},min=${fmt(sorted.first())},mean=${fmt(mean)},max=${fmt(sorted.last())},p50=${fmt(percentile(0.50))},p95=${fmt(percentile(0.95))}"
    }

    private fun fmt(value: Double) = String.format(Locale.US, "%.3f", value)

    private fun incrementWriterErrors(session: Session) {
        synchronized(lock) { session.writerErrors++ }
    }

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)
    private fun eventFile(context: Context) = File(context.filesDir, EVENT_FILE_NAME)
    private fun number(value: Double?): String = value?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.7f", it) }.orEmpty()
    private fun csv(value: String?): String = "\"${(value ?: "").replace("\"", "\"\"")}\""

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val result = FloatArray(1)
        android.location.Location.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude, result)
        return result[0].toDouble()
    }
}
