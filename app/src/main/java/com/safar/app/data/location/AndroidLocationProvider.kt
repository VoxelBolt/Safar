package com.safar.app.data.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Looper
import android.content.Intent
import android.provider.Settings
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.safar.app.domain.model.GeoPoint
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.sample
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AndroidLocationProvider(context: Context) {
    private val context = context.applicationContext
    private val fusedClient = LocationServices.getFusedLocationProviderClient(this.context)
    private val locationManager = this.context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    // Shared by streaming and one-shot fixes so cached/current callbacks cannot
    // overwrite a stable map point with an unfiltered GPS wobble.
    private val locationStabilizer = LocationStabilizer()
    // Keep a separate display filter so the local marker can show Android's
    // approximate-location fixes without relaxing the driver's odometer filter.
    private val displayLocationStabilizer = LocationStabilizer.display()

    @SuppressLint("MissingPermission")
    fun locationSamples(): Flow<LocationSample> = filteredLocationSamples(
        stabilizer = locationStabilizer,
        maxAcceptedAccuracyMeters = TRACKING_MAX_ACCURACY_METERS,
        deviceType = "driver",
    )

    @SuppressLint("MissingPermission")
    private fun filteredLocationSamples(
        stabilizer: LocationStabilizer,
        maxAcceptedAccuracyMeters: Double,
        diagnosticStream: String = "tracking",
        deviceType: String,
    ): Flow<LocationSample> = SharedAndroidLocationFeed.locations(context)
        .onStart {
            GpsDiagnosticLog.recordEnvironment(context, "${diagnosticStream}_stream_started")
            GpsDiagnosticLog.recordEvent(context, "gps", "display_stream_started", "stream=$diagnosticStream; max_accuracy_m=$maxAcceptedAccuracyMeters")
        }
        .onCompletion { cause ->
            GpsDiagnosticLog.recordEvent(context, "gps", "display_stream_stopped", "stream=$diagnosticStream; cause=${cause?.javaClass?.simpleName ?: "normal"}")
        }
        .mapNotNull { sample ->
            filterWithDiagnostics(stabilizer, sample, maxAcceptedAccuracyMeters, deviceType)
        }
        .distinctUntilChanged { previous, current ->
            // Telemetry linkage must not make an unchanged filtered fix look like a new UI location.
            previous.copy(
                diagnosticInputSampleId = null,
                diagnosticFilterDecisionId = null,
                diagnosticFilterInstanceId = null,
                diagnosticFilterKind = null,
                diagnosticCoordinateSourceSampleId = null,
                diagnosticInputGpsElapsedRealtimeNanos = 0L,
                diagnosticInputReceivedElapsedRealtimeNanos = 0L,
            ) == current.copy(
                diagnosticInputSampleId = null,
                diagnosticFilterDecisionId = null,
                diagnosticFilterInstanceId = null,
                diagnosticFilterKind = null,
                diagnosticCoordinateSourceSampleId = null,
                diagnosticInputGpsElapsedRealtimeNanos = 0L,
                diagnosticInputReceivedElapsedRealtimeNanos = 0L,
            )
        }

    /** Single fused/platform GPS request shared by the map and foreground service. */
    @SuppressLint("MissingPermission")
    internal fun rawLocationSamples(): Flow<LocationSample> = callbackFlow {
        GpsDiagnosticLog.recordEnvironment(context, "raw_location_flow_started")
        GpsDiagnosticLog.recordEvent(context, "gps", "raw_flow_started", "location_callbacks_requested=true")
        val platformFallbackRequested = AtomicBoolean(false)
        // Lock one provider for the lifetime of this stream. Switching between
        // Fused and LocationManager fixes can turn their coordinate offsets
        // into apparent movement even when both fixes are recent.
        val selectedSource = AtomicInteger(SOURCE_UNDECIDED)
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val motionThread = accelerometer?.let { HandlerThread("SafarMotionSensor").apply { start() } }
        val motionTracker = MotionActivityTracker()
        val motionListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) motionTracker.onAcceleration(event)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val motionSensorRegistered = accelerometer != null && motionThread != null && runCatching {
            sensorManager.registerListener(
                motionListener,
                accelerometer,
                SensorManager.SENSOR_DELAY_NORMAL,
                Handler(motionThread.looper),
            )
        }.getOrDefault(false)

        fun Location.toMotionAwareSample(): LocationSample {
            val motionDetected = motionSensorRegistered && motionTracker.isMotionRecent(SystemClock.elapsedRealtime())
            return toLocationSample().copy(motionDetected = motionDetected)
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val sample = location.toMotionAwareSample()
                val rejection = location.rejectionReason(MAX_RAW_ACCURACY_METERS)
                if (rejection != null) return
                if (!selectedSource.compareAndSet(SOURCE_UNDECIDED, SOURCE_PLATFORM) &&
                    selectedSource.get() != SOURCE_PLATFORM
                ) {
                    GpsDiagnosticLog.recordEvent(context, "gps", "raw_fix_ignored", "source=platform; selected_source=${selectedSource.get()}", throttleKey = "platform_source_ignored", throttleMs = 1_000L, sampleId = sample.sampleId)
                    return
                }
                    GpsDiagnosticLog.recordEvent(context, "gps", "provider_selected", "source=platform")
                val sent = trySend(sample)
                GpsDiagnosticLog.recordEvent(context, "gps", "raw_fix_enqueued", "source=platform; success=${sent.isSuccess}; failure=${sent.exceptionOrNull()?.javaClass?.simpleName ?: "none"}", sampleId = sample.sampleId)
            }
        }

        val gpsEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        val networkEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
        val locationEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { locationManager.isLocationEnabled }.getOrDefault(false)
        } else {
            gpsEnabled || networkEnabled
        }

        fun requestPlatformFallback() {
            if (!platformFallbackRequested.compareAndSet(false, true)) {
                GpsDiagnosticLog.recordEvent(context, "gps", "platform_fallback_skipped", "reason=already_requested", throttleKey = "platform_fallback_skipped", throttleMs = 1_000L)
                return
            }
            val fallbackProvider = when {
                hasFineLocationPermission() && gpsEnabled -> LocationManager.GPS_PROVIDER
                networkEnabled -> LocationManager.NETWORK_PROVIDER
                gpsEnabled -> LocationManager.GPS_PROVIDER
                else -> null
            }
            if (fallbackProvider == null) {
                GpsDiagnosticLog.recordEvent(context, "gps", "platform_fallback_unavailable", "gps_enabled=$gpsEnabled; network_enabled=$networkEnabled; fine_permission=${hasFineLocationPermission()}")
                return
            }

            runCatching {
                locationManager.requestLocationUpdates(
                    fallbackProvider,
                    5_000L,
                    SHARED_MIN_UPDATE_DISTANCE_METERS,
                    listener,
                    Looper.getMainLooper(),
                )
            }.onSuccess {
                GpsDiagnosticLog.recordEvent(context, "gps", "platform_fallback_submitted", "provider=$fallbackProvider; interval_ms=5000; min_distance_m=$SHARED_MIN_UPDATE_DISTANCE_METERS")
                // Fused can recover while the platform fallback is being started.
                if (selectedSource.get() == SOURCE_FUSED && platformFallbackRequested.compareAndSet(true, false)) {
                    locationManager.removeUpdates(listener)
                    GpsDiagnosticLog.recordEvent(context, "gps", "platform_fallback_removed", "reason=fused_source_selected")
                }
            }.onFailure {
                platformFallbackRequested.set(false)
                GpsDiagnosticLog.recordEvent(context, "gps", "platform_fallback_failed", "provider=$fallbackProvider; message=${it.message}; class=${it.javaClass.simpleName}")
                Log.w(TAG, "Platform GPS fallback failed", it)
            }
        }

        Log.d(TAG, "locationSamples: locationEnabled=$locationEnabled gps=$gpsEnabled network=$networkEnabled")
        GpsDiagnosticLog.recordEvent(context, "gps", "providers_state", "location_enabled=$locationEnabled; gps_enabled=$gpsEnabled; network_enabled=$networkEnabled; fine_permission=${hasFineLocationPermission()}; coarse_permission=${hasCoarseLocationPermission()}")

        // Use one live provider so raw GPS and fused fixes cannot alternate and
        // turn source-to-source offsets into apparent movement. Fall back to the
        // platform provider only if fused updates fail or never deliver a fix.
        val fusedPriority = if (hasFineLocationPermission()) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY

        val fusedRequest = LocationRequest.Builder(fusedPriority, 2_000L)
            .setMinUpdateIntervalMillis(1_000L)
            .setMinUpdateDistanceMeters(SHARED_MIN_UPDATE_DISTANCE_METERS)
            // A fresh install may have approximate-only permission. Do not let
            // Play Services wait indefinitely for a fine fix before showing the
            // user's location dot.
            .setWaitForAccurateLocation(false)
            .build()

        val fusedCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.maxByOrNull { it.elapsedRealtimeNanos }?.let {
                    val sample = it.toMotionAwareSample()
                    val rejection = it.rejectionReason(MAX_RAW_ACCURACY_METERS)
                    if (rejection == null &&
                        (selectedSource.compareAndSet(SOURCE_UNDECIDED, SOURCE_FUSED) ||
                            selectedSource.get() == SOURCE_FUSED)
                    ) {
                        GpsDiagnosticLog.recordEvent(context, "gps", "provider_selected", "source=fused", throttleKey = "provider_selected_fused", throttleMs = 1_000L)
                        if (platformFallbackRequested.compareAndSet(true, false)) {
                            locationManager.removeUpdates(listener)
                        }
                        val sent = trySend(sample)
                        GpsDiagnosticLog.recordEvent(context, "gps", "raw_fix_enqueued", "source=fused; success=${sent.isSuccess}; failure=${sent.exceptionOrNull()?.javaClass?.simpleName ?: "none"}", sampleId = sample.sampleId)
                    } else if (rejection == null) {
                        GpsDiagnosticLog.recordEvent(context, "gps", "raw_fix_ignored", "source=fused; selected_source=${selectedSource.get()}", throttleKey = "fused_source_ignored", throttleMs = 1_000L, sampleId = sample.sampleId)
                    }
                } ?: GpsDiagnosticLog.recordEvent(context, "gps", "empty_location_result", "source=fused; batch_size=0", throttleKey = "empty_fused_result", throttleMs = 1_000L)
            }
        }

        runCatching {
            fusedClient.requestLocationUpdates(
                fusedRequest,
                fusedCallback,
                Looper.getMainLooper(),
            )
        }.onSuccess { task ->
            GpsDiagnosticLog.recordEvent(context, "gps", "fused_request_submitted", "priority=$fusedPriority; interval_ms=2000; min_interval_ms=1000; wait_for_accurate=false")
            task.addOnSuccessListener { GpsDiagnosticLog.recordEvent(context, "gps", "fused_request_ready", "request_location_updates_task=success") }
            task.addOnFailureListener { error ->
                GpsDiagnosticLog.recordEvent(context, "gps", "fused_request_failed", "message=${error.message}; class=${error.javaClass.simpleName}")
                Log.w(TAG, "Fused requestLocationUpdates failed; using platform GPS", error)
                requestPlatformFallback()
            }
        }.onFailure {
            GpsDiagnosticLog.recordEvent(context, "gps", "fused_request_failed", "message=${it.message}; class=${it.javaClass.simpleName}")
            Log.w(TAG, "Fused requestLocationUpdates failed; using platform GPS", it)
            requestPlatformFallback()
        }

        launch {
            delay(10_000L)
            if (selectedSource.get() == SOURCE_UNDECIDED) {
                GpsDiagnosticLog.recordEnvironment(context, "no_fix_timeout")
                GpsDiagnosticLog.recordEvent(context, "gps", "no_fix_timeout", "elapsed_since_stream_start_ms=10000; selected_source=undecided; fallback_requested=${platformFallbackRequested.get()}")
                requestPlatformFallback()
            }
        }

        awaitClose {
            GpsDiagnosticLog.recordEvent(context, "gps", "raw_flow_stopped", "selected_source=${selectedSource.get()}; platform_fallback_requested=${platformFallbackRequested.get()}")
            if (motionSensorRegistered) sensorManager.unregisterListener(motionListener)
            motionThread?.quitSafely()
            locationManager.removeUpdates(listener)
            fusedClient.removeLocationUpdates(fusedCallback)
        }
    }

    @SuppressLint("MissingPermission")
    fun locations(): Flow<GeoPoint> = locationSamples().map { it.point }

    /** Local driver marker stream; tracking and passenger location publishing stay strict. */
    @SuppressLint("MissingPermission")
    fun displayLocations(): Flow<GeoPoint> = displayLocationSamples().map { it.point }

    /** Best recent position for the local blue dot, including Android approximate-location fixes. */
    @SuppressLint("MissingPermission")
    fun displayLocationSamples(deviceType: String = "driver"): Flow<LocationSample> = filteredLocationSamples(
        stabilizer = displayLocationStabilizer,
        maxAcceptedAccuracyMeters = displayFixAccuracyLimit(),
        diagnosticStream = "display",
        deviceType = deviceType,
    )

    /** Fresh precise raw fixes used only to estimate sustained vehicle travel direction. */
    @SuppressLint("MissingPermission")
    internal fun travelDirectionSamples(): Flow<LocationSample> = SharedAndroidLocationFeed.locations(context)
        .filter { sample -> sample.isRecentAccurateFix(TRAVEL_DIRECTION_MAX_ACCURACY_METERS) }

    /**
     * Device orientation as a compass azimuth in degrees clockwise from north.
     * Sensor updates are independent of GPS, so heading remains available while stopped.
     */
    fun headingDegrees(): Flow<Float> = SharedAndroidLocationFeed.headings(context)

    @OptIn(FlowPreview::class)
    @SuppressLint("MissingPermission")
    internal fun rawHeadingDegrees(): Flow<Float> = callbackFlow {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        // Fallback for devices that expose only the game rotation vector. It still
        // tracks physical turns when a calibrated compass vector is unavailable.
        val gameRotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        @Suppress("DEPRECATION")
        val legacyOrientationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ORIENTATION)

        // Prefer the rotation vector. Fall back to accelerometer + magnetometer,
        // then the legacy orientation sensor on devices exposing neither pair.
        if (rotationSensor == null && gameRotationSensor == null &&
            (accelerometer == null || magnetometer == null) &&
            legacyOrientationSensor == null
        ) {
            Log.e(TAG, "No usable orientation sensor found; heading stream unavailable")
            close()
            return@callbackFlow
        }

        val rotationMatrix = FloatArray(9)
        val orientation = FloatArray(3)
        var gravityValues: FloatArray? = null
        var magneticValues: FloatArray? = null
        var lastEmittedHeading: Float? = null
        var filteredHeading: Float? = null
        fun emitHeading(rawDegrees: Float) {
            val normalized = ((rawDegrees % 360f) + 360f) % 360f
            if (!normalized.isFinite()) return
            val previous = filteredHeading
            val delta = if (previous == null) 0f else ((normalized - previous + 540f) % 360f) - 180f
            val filtered = if (previous == null) normalized else (previous + delta * HEADING_SMOOTHING_ALPHA + 360f) % 360f
            val emitted = lastEmittedHeading
            val emitDelta = if (emitted == null) 360f else kotlin.math.abs(((filtered - emitted + 540f) % 360f) - 180f)
            filteredHeading = filtered
            if (emitDelta >= MIN_HEADING_EMIT_DELTA_DEGREES) {
                lastEmittedHeading = filtered
                trySend(filtered)
            }
        }
        // Android's azimuth is measured clockwise from magnetic north using the
        // device's natural Y axis (the top edge in portrait). Read that value
        // directly from the sensor matrix. The previous display-axis remapping
        // used the current UI rotation as a second coordinate transform and could
        // cancel/offset the physical yaw on some handsets, leaving the sector static.
        fun emitHeadingFromMatrix() {
            SensorManager.getOrientation(rotationMatrix, orientation)
            val rawDegrees = Math.toDegrees(orientation[0].toDouble()).toFloat()
            val degrees = ((rawDegrees % 360f) + 360f) % 360f
            if (!degrees.isFinite()) return

            // Filter only sub-degree sensor noise. A physical turn must update both
            // the driver's heading sector and the heading sent to passenger maps.
            emitHeading(degrees)
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR ||
                    event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR
                ) {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    emitHeadingFromMatrix()
                    return
                }

                // Last-resort compatibility path for older or unusual Android devices.
                @Suppress("DEPRECATION")
                if (event.sensor.type == Sensor.TYPE_ORIENTATION) {
                    val degrees = ((event.values[0] % 360f) + 360f) % 360f
                    if (degrees.isFinite()) {
                        emitHeading(degrees)
                        Log.d(TAG, "Legacy compass heading updated: ${degrees.toInt()}°")
                    }
                    return
                }

                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> gravityValues = event.values.clone()
                    Sensor.TYPE_MAGNETIC_FIELD -> magneticValues = event.values.clone()
                }
                val gravity = gravityValues ?: return
                val magnetic = magneticValues ?: return
                if (SensorManager.getRotationMatrix(rotationMatrix, null, gravity, magnetic)) {
                    emitHeadingFromMatrix()
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        // Register exactly one heading source. Registering ROTATION_VECTOR and the
        // legacy ORIENTATION sensor together lets their different coordinate conventions
        // overwrite each other, which can make the heading appear frozen on some devices.
        // Prefer an absolute compass source; use one fallback only if registration fails.
        var registered = false
        if (rotationSensor != null) {
            registered = sensorManager.registerListener(
                listener, rotationSensor, SensorManager.SENSOR_DELAY_NORMAL
            )
            Log.d(TAG, "Heading sensor started: rotation vector, registered=$registered")
        }

        if (!registered && accelerometer != null && magnetometer != null) {
            val accelRegistered = sensorManager.registerListener(
                listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL
            )
            val magneticRegistered = sensorManager.registerListener(
                listener, magnetometer, SensorManager.SENSOR_DELAY_NORMAL
            )
            registered = accelRegistered && magneticRegistered
            if (!registered) sensorManager.unregisterListener(listener)
            Log.d(TAG, "Heading sensor started: accelerometer + magnetometer, registered=$registered")
        }

        if (!registered && legacyOrientationSensor != null) {
            @Suppress("DEPRECATION")
            registered = sensorManager.registerListener(
                listener, legacyOrientationSensor, SensorManager.SENSOR_DELAY_NORMAL
            )
            Log.d(TAG, "Heading sensor started: legacy orientation, registered=$registered")
        }

        if (!registered && gameRotationSensor != null) {
            registered = sensorManager.registerListener(
                listener, gameRotationSensor, SensorManager.SENSOR_DELAY_NORMAL
            )
            Log.d(TAG, "Heading sensor started: game rotation vector, registered=$registered")
        }

        if (!registered) {
            Log.e(TAG, "Compass sensor registration failed; heading stream cannot update")
            close()
            return@callbackFlow
        }

        awaitClose { sensorManager.unregisterListener(listener) }
    }.distinctUntilChanged().sample(500L)

    @SuppressLint("MissingPermission")
    fun currentLocation(onResult: (GeoPoint?) -> Unit) {
        currentLocationSample { sample -> onResult(sample?.point) }
    }

    @SuppressLint("MissingPermission")
    fun currentLocationSample(onResult: (LocationSample?) -> Unit) =
        currentLocationSample(locationStabilizer, TRACKING_MAX_ACCURACY_METERS, onResult)

    @SuppressLint("MissingPermission")
    fun currentDisplayLocationSample(onResult: (LocationSample?) -> Unit) =
        currentLocationSample(
            displayLocationStabilizer,
            displayFixAccuracyLimit(),
            onResult,
            openSettingsWhenLocationDisabled = false,
        )

    @SuppressLint("MissingPermission")
    private fun currentLocationSample(
        stabilizer: LocationStabilizer,
        maxAcceptedAccuracyMeters: Double,
        onResult: (LocationSample?) -> Unit,
        openSettingsWhenLocationDisabled: Boolean = true,
    ) {
        GpsDiagnosticLog.recordEnvironment(context, "one_shot_location_request")
        val fine = hasFineLocationPermission()
        val coarse = hasCoarseLocationPermission()
        val gpsEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        val networkEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
        val locationEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { locationManager.isLocationEnabled }.getOrDefault(false)
        } else {
            gpsEnabled || networkEnabled
        }

        Log.d(
            TAG,
            "currentLocation: fine=$fine coarse=$coarse locationEnabled=$locationEnabled gps=$gpsEnabled network=$networkEnabled"
        )
        GpsDiagnosticLog.recordEvent(context, "gps", "one_shot_requested", "max_accuracy_m=$maxAcceptedAccuracyMeters; fine_permission=$fine; coarse_permission=$coarse; location_enabled=$locationEnabled; gps_enabled=$gpsEnabled; network_enabled=$networkEnabled; source=LocationManager+Fused")

        // First use an already cached fix if Android has one.
        val cached = listOfNotNull(
            runCatching { locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull(),
            runCatching { locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull(),
        ).maxByOrNull { it.elapsedRealtimeNanos }

        val cachedRejection = cached?.rejectionReason(maxAcceptedAccuracyMeters)
        GpsDiagnosticLog.recordEvent(
            context, "gps", "cached_fix_result", "present=${cached != null}; accepted=${cached != null && cachedRejection == null}; reason=${cachedRejection ?: if (cached == null) "no_cached_fix" else "accepted"}; provider=${cached?.provider}",
            provider = cached?.provider,
        )
        if (cached != null) {
            Log.d(TAG, "LocationManager cached fix: ${cached.latitude},${cached.longitude} accuracy=${cached.accuracy}")
            filterWithDiagnostics(stabilizer, cached.toLocationSample(), maxAcceptedAccuracyMeters)?.let(onResult)
        }

        // If the phone-wide Location switch is off, no provider can produce
        // a coordinate. Open the system Location settings immediately instead
        // of silently returning null.
        if (!locationEnabled) {
            Log.w(TAG, "Location services are disabled")
            GpsDiagnosticLog.recordEvent(context, "gps", "one_shot_unavailable", "reason=location_services_disabled; open_settings=$openSettingsWhenLocationDisabled")
            if (openSettingsWhenLocationDisabled) {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure {
                    Log.e(TAG, "Could not open Location settings", it)
                }
            }
            onResult(null)
            return
        }

        // On Android 11+ ask Android's own location manager for a fresh fix.
        // This is independent from Google Play Services and is important when
        // FusedLocationProvider returns null without a cached location.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && locationEnabled) {
            val providers = buildList {
                if (fine && gpsEnabled) add(LocationManager.GPS_PROVIDER)
                if (networkEnabled) add(LocationManager.NETWORK_PROVIDER)
                if (!fine && gpsEnabled) add(LocationManager.GPS_PROVIDER)
            }.distinct()

            for (provider in providers) {
                GpsDiagnosticLog.recordEvent(context, "gps", "platform_current_fix_requested", "provider=$provider")
                runCatching {
                    locationManager.getCurrentLocation(
                        provider,
                        null,
                        context.mainExecutor,
                    ) { location ->
                        val rejection = location?.rejectionReason(maxAcceptedAccuracyMeters) ?: if (location == null) "no_fix" else null
                        GpsDiagnosticLog.recordEvent(
                            context, "gps", "platform_current_fix_result", "provider=$provider; accepted=${location != null && rejection == null}; reason=${rejection ?: "accepted"}",
                            provider = location?.provider,
                        )
                        Log.d(
                            TAG,
                            "LocationManager current fix provider=$provider result=${location?.latitude},${location?.longitude}"
                        )
                        if (location != null) {
                            filterWithDiagnostics(stabilizer, location.toLocationSample(), maxAcceptedAccuracyMeters)?.let(onResult)
                        }
                    }
                }.onFailure {
                    GpsDiagnosticLog.recordEvent(context, "gps", "platform_current_fix_failed", "provider=$provider; message=${it.message}; class=${it.javaClass.simpleName}")
                    Log.w(TAG, "LocationManager getCurrentLocation failed provider=$provider", it)
                }
            }
        } else if (!locationEnabled) {
            Log.w(TAG, "Location services are disabled")
        }

        val priority = if (fine) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        Log.d(TAG, "Fused request: priority=$priority")

        fusedClient.getCurrentLocation(
            priority,
            CancellationTokenSource().token,
        ).addOnSuccessListener { location ->
            val rejection = location?.rejectionReason(maxAcceptedAccuracyMeters) ?: if (location == null) "no_fix" else null
            GpsDiagnosticLog.recordEvent(
                context, "gps", "fused_current_fix_result", "priority=$priority; accepted=${location != null && rejection == null}; reason=${rejection ?: "accepted"}",
                provider = location?.provider,
            )
            Log.d(TAG, "Fused getCurrentLocation result: ${location?.latitude},${location?.longitude}")
            if (location != null) {
                filterWithDiagnostics(stabilizer, location.toLocationSample(), maxAcceptedAccuracyMeters)?.let(onResult)
            }
        }.addOnFailureListener { error ->
            GpsDiagnosticLog.recordEvent(context, "gps", "fused_current_fix_failed", "priority=$priority; message=${error.message}; class=${error.javaClass.simpleName}")
            Log.w(TAG, "Fused getCurrentLocation failed", error)
        }
    }
    @SuppressLint("MissingPermission")
    fun lastKnownLocation(onResult: (GeoPoint?) -> Unit) {
        lastKnownLocation(locationStabilizer, TRACKING_MAX_ACCURACY_METERS, onResult)
    }

    @SuppressLint("MissingPermission")
    fun lastKnownDisplayLocation(onResult: (GeoPoint?) -> Unit) {
        lastKnownLocation(displayLocationStabilizer, displayFixAccuracyLimit(), onResult)
    }

    @SuppressLint("MissingPermission")
    private fun lastKnownLocation(
        stabilizer: LocationStabilizer,
        maxAcceptedAccuracyMeters: Double,
        onResult: (GeoPoint?) -> Unit,
    ) {
        val candidates = listOfNotNull(
            runCatching { locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull(),
            runCatching { locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull(),
        )
        val best = candidates.filter { it.isRecentAccurateFix(maxAcceptedAccuracyMeters) }
            .maxByOrNull { it.elapsedRealtimeNanos }
        if (best != null) {
            val stable = filterWithDiagnostics(stabilizer, best.toLocationSample(), maxAcceptedAccuracyMeters)
            if (stable != null) onResult(stable.point)
            return
        }

        fusedClient.lastLocation
            .addOnSuccessListener { location ->
                val stable = location?.toLocationSample()
                    ?.let { filterWithDiagnostics(stabilizer, it, maxAcceptedAccuracyMeters) }
                onResult(stable?.point)
            }
            .addOnFailureListener { onResult(null) }
    }

    private fun hasFineLocationPermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun filterWithDiagnostics(
        stabilizer: LocationStabilizer,
        sample: LocationSample,
        maxAcceptedAccuracyMeters: Double,
        deviceType: String = "driver",
    ): LocationSample? {
        GpsDiagnosticLog.recordRawSample(context, sample, deviceType, stabilizer.diagnosticInstanceId)
        val filterStartedElapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        val rejection = sample.rejectionReason(maxAcceptedAccuracyMeters)
        if (rejection != null) {
            val decision = stabilizer.rejectedBeforeFilter(sample, rejection)
            val filterCompletedElapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            GpsDiagnosticLog.recordFilterDecision(context, decision, sample, deviceType, filterStartedElapsedRealtimeNanos, filterCompletedElapsedRealtimeNanos)
            return null
        }
        val (result, decision) = stabilizer.filterWithDecision(sample)
        val filterCompletedElapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        GpsDiagnosticLog.recordFilterDecision(context, decision, sample, deviceType, filterStartedElapsedRealtimeNanos, filterCompletedElapsedRealtimeNanos)
        return result?.copy(
            diagnosticInputSampleId = decision.rawSampleId,
            diagnosticFilterDecisionId = decision.filterDecisionId,
            diagnosticFilterInstanceId = decision.filterInstanceId,
            diagnosticFilterKind = decision.filterKind,
            diagnosticCoordinateSourceSampleId = decision.coordinateSourceSampleId,
            diagnosticInputGpsElapsedRealtimeNanos = sample.gpsElapsedRealtimeNanos,
            diagnosticInputReceivedElapsedRealtimeNanos = sample.receivedElapsedRealtimeNanos,
        )
    }

    private fun hasCoarseLocationPermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun displayFixAccuracyLimit(): Double = DISPLAY_MAX_ACCURACY_METERS

    private companion object {
        const val TAG = "SafarGPS"
        // Damp compass wobble from vehicle vibration before sending a heading
        // to passengers. The display still interpolates between these updates.
        const val HEADING_SMOOTHING_ALPHA = 0.18f
        const val MIN_HEADING_EMIT_DELTA_DEGREES = 5f
        const val SOURCE_UNDECIDED = 0
        const val SOURCE_FUSED = 1
        const val SOURCE_PLATFORM = 2
        const val TRACKING_MAX_ACCURACY_METERS = 20.0
        const val SHARED_MIN_UPDATE_DISTANCE_METERS = 1f
        // Raw source ceiling must include Android approximate-location fixes;
        // individual consumers still enforce their own stricter limits.
        const val MAX_RAW_ACCURACY_METERS = 2_000.0
        const val DISPLAY_MAX_ACCURACY_METERS = 2_000.0
        const val TRAVEL_DIRECTION_MAX_ACCURACY_METERS = 25.0
        val diagnosticSampleIds = AtomicLong()
        private val diagnosticProcessId = java.util.UUID.randomUUID().toString()
        private val sampleIdsByFix = object : LinkedHashMap<String, String>(512, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 4096
        }
    }

    private fun Location.stableDiagnosticSampleId(): String {
        val elapsed = elapsedRealtimeNanos
        if (elapsed <= 0L) return "gps-$diagnosticProcessId-${diagnosticSampleIds.incrementAndGet()}"
        val identity = "${provider.orEmpty()}|$elapsed|$time"
        return synchronized(sampleIdsByFix) {
            sampleIdsByFix[identity] ?: "gps-$diagnosticProcessId-${diagnosticSampleIds.incrementAndGet()}".also {
                sampleIdsByFix[identity] = it
            }
        }
    }

    private fun Location.isRecentAccurateFix(maxAccuracyMeters: Double): Boolean {
        return rejectionReason(maxAccuracyMeters) == null
    }

    private fun LocationSample.isRecentAccurateFix(maxAccuracyMeters: Double): Boolean {
        return rejectionReason(maxAccuracyMeters) == null
    }

    private fun Location.rejectionReason(maxAccuracyMeters: Double): String? {
        if (!latitude.isFinite() || !longitude.isFinite()) return "invalid_coordinates"
        if (!hasAccuracy()) return "missing_accuracy"
        if (!accuracy.isFinite() || accuracy < 0f) return "invalid_accuracy"
        if (accuracy.toDouble() > maxAccuracyMeters) return "accuracy_over_limit"
        val ageMs = System.currentTimeMillis() - time
        if (time <= 0L) return "missing_timestamp"
        if (ageMs !in -5_000L..15_000L) return "stale_or_future_timestamp(age_ms=$ageMs)"
        return null
    }

    private fun LocationSample.rejectionReason(maxAccuracyMeters: Double): String? {
        if (!point.latitude.isFinite() || !point.longitude.isFinite()) return "invalid_coordinates"
        val accuracy = accuracyMeters ?: return "missing_accuracy"
        if (!accuracy.isFinite() || accuracy < 0.0) return "invalid_accuracy"
        if (accuracy > maxAccuracyMeters) return "accuracy_over_limit"
        val ageMs = System.currentTimeMillis() - timestampEpochMs
        if (timestampEpochMs <= 0L) return "missing_timestamp"
        if (ageMs !in -5_000L..15_000L) return "stale_or_future_timestamp(age_ms=$ageMs)"
        return null
    }

    private fun Location.toGeoPoint() = GeoPoint(latitude, longitude)
    private fun Location.toLocationSample() = LocationSample(
        point = toGeoPoint(),
        timestampEpochMs = time,
        accuracyMeters = if (hasAccuracy()) accuracy.toDouble() else null,
        speedMetersPerSecond = if (hasSpeed() && speed.isFinite() && speed >= 0f) speed.toDouble() else null,
        speedAccuracyMetersPerSecond = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && hasSpeedAccuracy() && speedAccuracyMetersPerSecond.isFinite()
        ) speedAccuracyMetersPerSecond.toDouble() else null,
        provider = provider,
        sampleId = stableDiagnosticSampleId(),
        receivedElapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos(),
        gpsElapsedRealtimeNanos = elapsedRealtimeNanos,
        bearingDegrees = if (hasBearing() && bearing.isFinite()) bearing.toDouble() else null,
    )

}

/** Detects repeated walking-like accelerometer pulses without a runtime permission. */
private class MotionActivityTracker {
    private val pulseTimes = java.util.ArrayDeque<Long>()
    private var gravityX = 0.0
    private var gravityY = 0.0
    private var gravityZ = 0.0
    private var initialized = false
    private var abovePulseThreshold = false
    private var lastPulseAtMs = 0L

    @Synchronized
    fun onAcceleration(event: SensorEvent) {
        val now = SystemClock.elapsedRealtime()
        val x = event.values[0].toDouble()
        val y = event.values[1].toDouble()
        val z = event.values[2].toDouble()
        if (!initialized) {
            gravityX = x
            gravityY = y
            gravityZ = z
            initialized = true
            return
        }

        // Smooth gravity out; periodic body motion remains in the linear component.
        val gravityAlpha = 0.9
        gravityX = gravityAlpha * gravityX + (1.0 - gravityAlpha) * x
        gravityY = gravityAlpha * gravityY + (1.0 - gravityAlpha) * y
        gravityZ = gravityAlpha * gravityZ + (1.0 - gravityAlpha) * z
        val linearMagnitude = kotlin.math.sqrt(
            (x - gravityX) * (x - gravityX) +
                (y - gravityY) * (y - gravityY) +
                (z - gravityZ) * (z - gravityZ)
        )

        if (linearMagnitude < MOTION_PULSE_RESET_THRESHOLD) abovePulseThreshold = false
        if (linearMagnitude >= MOTION_PULSE_THRESHOLD && !abovePulseThreshold) {
            abovePulseThreshold = true
            if (now - lastPulseAtMs >= MIN_MOTION_PULSE_INTERVAL_MS) {
                pulseTimes.addLast(now)
                lastPulseAtMs = now
            }
        }
        while (pulseTimes.isNotEmpty() && now - pulseTimes.peekFirst() > MOTION_PULSE_WINDOW_MS) {
            pulseTimes.removeFirst()
        }
    }

    @Synchronized
    fun isMotionRecent(nowElapsedMs: Long): Boolean {
        if (pulseTimes.size < REQUIRED_MOTION_PULSES) return false
        val pulses = pulseTimes.toList()
        if (nowElapsedMs - pulses.last() > MOTION_PULSE_WINDOW_MS) return false
        return pulses.zipWithNext().all { (first, second) ->
            second - first in MIN_MOTION_PULSE_INTERVAL_MS..MAX_MOTION_PULSE_INTERVAL_MS
        }
    }

    private companion object {
        const val MOTION_PULSE_THRESHOLD = 0.9
        const val MOTION_PULSE_RESET_THRESHOLD = 0.3
        const val MIN_MOTION_PULSE_INTERVAL_MS = 280L
        const val MAX_MOTION_PULSE_INTERVAL_MS = 1_500L
        const val MOTION_PULSE_WINDOW_MS = 2_500L
        const val REQUIRED_MOTION_PULSES = 3
    }
}

/** Shares one Android location callback between driver display and publishing flows. */
private object SharedAndroidLocationFeed {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var sharedLocations: SharedFlow<LocationSample>? = null
    @Volatile private var sharedHeadings: SharedFlow<Float>? = null

    fun locations(context: Context): SharedFlow<LocationSample> {
        sharedLocations?.let { return it }
        return synchronized(this) {
            sharedLocations ?: AndroidLocationProvider(context.applicationContext)
                .rawLocationSamples()
                .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L), replay = 1)
                .also { sharedLocations = it }
        }
    }

    fun headings(context: Context): SharedFlow<Float> {
        sharedHeadings?.let { return it }
        return synchronized(this) {
            sharedHeadings ?: AndroidLocationProvider(context.applicationContext)
                .rawHeadingDegrees()
                .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L), replay = 1)
                .also { sharedHeadings = it }
        }
    }
}
