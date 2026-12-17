package com.safar.app.ui.screens

import com.safar.app.R
import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.safar.app.domain.model.GeoPoint
import com.safar.app.domain.model.PassengerLocation
import com.safar.app.domain.model.Route
import com.safar.app.domain.model.Vehicle
import com.safar.app.domain.model.VehicleLocation
import com.safar.app.data.location.GpsDiagnosticLog
import com.safar.app.ui.theme.LocalSafarDarkMode
import androidx.compose.foundation.BorderStroke
import com.safar.app.ui.theme.SafarBlue
import com.safar.app.ui.theme.SafarNavy
import com.safar.app.ui.theme.SafarWhite
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

private const val OPEN_FREE_MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val OPEN_FREE_MAP_DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"
private const val ROUTE_SOURCE_ID = "safar-route-source"
private const val ROUTE_LAYER_ID = "safar-route-layer"
private const val ROUTE_CASING_LAYER_ID = "safar-route-casing-layer"
private const val ROUTE_STATION_SOURCE_ID = "safar-route-station-source"
private const val ROUTE_STATION_CIRCLE_LAYER_ID = "safar-route-station-circle-layer"
private const val ROUTE_STATION_LABEL_LAYER_ID = "safar-route-station-label-layer"
private const val USER_HEADING_SOURCE_ID = "safar-user-heading-source"
private const val USER_HEADING_LAYER_ID = "safar-user-heading-layer"
private const val USER_ACCURACY_SOURCE_ID = "safar-user-accuracy-source"
private const val USER_ACCURACY_FILL_LAYER_ID = "safar-user-accuracy-fill-layer"
private const val USER_ACCURACY_OUTLINE_LAYER_ID = "safar-user-accuracy-outline-layer"
private const val USER_LOCATION_SOURCE_ID = "safar-user-location-source"
private const val VEHICLE_HEADING_SOURCE_ID = "safar-vehicle-heading-source"
private const val VEHICLE_HEADING_LAYER_ID = "safar-vehicle-heading-layer"
private const val USER_LOCATION_CIRCLE_LAYER_ID = "safar-user-location-circle-layer"
private const val USER_LOCATION_PULSE_LAYER_ID = "safar-user-location-pulse-layer"
private const val VEHICLES_SOURCE_ID = "safar-vehicles-source"
private const val PASSENGERS_SOURCE_ID = "safar-passengers-source"
private const val PASSENGERS_LAYER_ID = "safar-passengers-layer"
private const val PASSENGER_MARKER_IMAGE_ID = "safar-passenger-marker-image"
private const val VEHICLES_LAYER_ID = "safar-vehicles-layer"
private const val VEHICLE_MARKER_IMAGE_ID = "safar-bus-marker-image"
private const val BOARDED_MARKER_IMAGE_ID = "safar-boarded-marker-image"
private const val VEHICLE_HEADING_PROPERTY = "heading_degrees"
private const val VEHICLE_MARKER_SCALE_PROPERTY = "marker_scale"
private const val VEHICLE_LABEL_LAYER_ID = "safar-vehicle-label-layer"

private const val DEFAULT_LATITUDE = 40.2829
private const val DEFAULT_LONGITUDE = 69.6228
private const val DEFAULT_ZOOM = 12.0
private const val USER_FOCUS_ZOOM = 16.0
private const val FOLLOW_CAMERA_ANIMATION_MS = 650
private const val USER_ACCURACY_RADIUS_METERS = 30.0
private const val USER_MARKER_OUTER_RADIUS_PIXELS = 8.25f
private const val MAX_MAP_ZOOM = 20.5
private const val MARKER_TWEEN_DURATION_MS = 500L
private const val USER_MARKER_TWEEN_DURATION_MS = 650L
private const val VEHICLE_MARKER_DEFAULT_TWEEN_DURATION_MS = 850L
private const val VEHICLE_MARKER_MAX_TWEEN_DURATION_MS = 1_800L
private const val VEHICLE_MARKER_TWEEN_CADENCE_FACTOR = 0.9
private const val VEHICLE_MARKER_FRAME_MS = 33L
private const val HEADING_TWEEN_DURATION_MS = 300L
private const val MARKER_TWEEN_FRAME_MS = 50L
private const val USER_MARKER_TWEEN_FRAME_MS = 16L
private const val MAX_MARKER_TWEEN_DISTANCE_METERS = 250.0
private const val MAX_VEHICLE_MARKER_TWEEN_DISTANCE_METERS = 1_000.0

private class MapMarkerRenderCache {
    var userPoint: GeoPoint? = null
    var userHeading: Float? = null
    var boardedPoint: GeoPoint? = null
    val vehicles = mutableMapOf<String, VehicleLocation>()
    val passengers = mutableMapOf<String, GeoPoint>()
}

private data class UserMarkerTraceSnapshot(
    val deviceType: String,
    val rawSampleId: String?,
    val filterDecisionId: String?,
    val filterInstanceId: String?,
    val filterKind: String?,
    val coordinateSourceSampleId: String?,
    val animationId: String,
    val startedElapsedRealtimeNanos: Long,
    val target: GeoPoint,
    val frameIntervalNanos: Long?,
    val markerSpeedMetersPerSecond: Double?,
    val distanceToTargetMeters: Double?,
)

/** Thread-safe bridge from the Compose tween to MapLibre's completed-frame callback. */
private class UserMarkerRenderTrace {
    private data class Active(
        val deviceType: String,
        val rawSampleId: String?,
        val filterDecisionId: String?,
        val filterInstanceId: String?,
        val filterKind: String?,
        val coordinateSourceSampleId: String?,
        val animationId: String,
        val startedElapsedRealtimeNanos: Long,
        val target: GeoPoint,
        var lastFrameElapsedRealtimeNanos: Long? = null,
        var lastPosition: GeoPoint? = null,
        var lastPositionElapsedRealtimeNanos: Long? = null,
        var ended: Boolean = false,
    )

    private var active: Active? = null

    @Synchronized
    fun start(
        deviceType: String, rawSampleId: String?, filterDecisionId: String?, filterInstanceId: String?,
        filterKind: String?, coordinateSourceSampleId: String?, animationId: String,
        startedElapsedRealtimeNanos: Long, target: GeoPoint,
    ) {
        active = Active(
            deviceType, rawSampleId, filterDecisionId, filterInstanceId, filterKind,
            coordinateSourceSampleId, animationId, startedElapsedRealtimeNanos, target,
        )
    }

    @Synchronized
    fun finish(animationId: String) {
        active?.takeIf { it.animationId == animationId }?.ended = true
    }

    @Synchronized
    fun cancel(animationId: String) {
        if (active?.animationId == animationId) active = null
    }

    @Synchronized
    fun activeAnimationId(): String? = active?.animationId

    @Synchronized
    fun onRenderedFrame(elapsedRealtimeNanos: Long, position: GeoPoint?, expectedAnimationId: String): UserMarkerTraceSnapshot? {
        val trace = active ?: return null
        if (trace.animationId != expectedAnimationId) return null
        val interval = trace.lastFrameElapsedRealtimeNanos?.let { (elapsedRealtimeNanos - it).coerceAtLeast(0L) }
        val speed = if (position != null && trace.lastPosition != null) {
            val deltaNs = (elapsedRealtimeNanos - (trace.lastPositionElapsedRealtimeNanos ?: elapsedRealtimeNanos)).coerceAtLeast(0L)
            if (deltaNs > 0L) distanceMeters(
                trace.lastPosition!!.latitude, trace.lastPosition!!.longitude,
                position.latitude, position.longitude,
            ) / (deltaNs / 1_000_000_000.0) else null
        } else null
        if (position != null) {
            trace.lastPosition = position
            trace.lastPositionElapsedRealtimeNanos = elapsedRealtimeNanos
        }
        trace.lastFrameElapsedRealtimeNanos = elapsedRealtimeNanos
        val snapshot = UserMarkerTraceSnapshot(
            trace.deviceType, trace.rawSampleId, trace.filterDecisionId, trace.filterInstanceId,
            trace.filterKind, trace.coordinateSourceSampleId, trace.animationId,
            trace.startedElapsedRealtimeNanos, trace.target, interval, speed,
            position?.let { distanceMeters(it.latitude, it.longitude, trace.target.latitude, trace.target.longitude) },
        )
        if (trace.ended) active = null
        return snapshot
    }

    @Synchronized
    fun clear() { active = null }
}

private fun interpolateGeoPoint(from: GeoPoint, to: GeoPoint, progress: Float): GeoPoint = GeoPoint(
    latitude = from.latitude + (to.latitude - from.latitude) * progress,
    longitude = from.longitude + (to.longitude - from.longitude) * progress,
)

private fun interpolateHeading(from: Float?, to: Float?, progress: Float): Float? {
    if (to == null) return from
    if (from == null) return to
    val delta = ((to - from + 540f) % 360f) - 180f
    return (from + delta * progress + 360f) % 360f
}

private fun headingDifference(first: Float?, second: Float?): Float {
    if (first == null || second == null) return 0f
    return kotlin.math.abs(((second - first + 540f) % 360f) - 180f)
}

private fun mapDistanceMeters(from: GeoPoint, to: GeoPoint): Double {
    val result = FloatArray(1)
    android.location.Location.distanceBetween(from.latitude, from.longitude, to.latitude, to.longitude, result)
    return result[0].toDouble()
}

@Composable
internal fun PassengerMapView(
    route: Route?,
    passengerLocation: GeoPoint?,
    locationAccuracyMeters: Double? = null,
    locationDeviceType: String = "passenger",
    locationRawSampleId: String? = null,
    locationFilterDecisionId: String? = null,
    locationFilterInstanceId: String? = null,
    locationFilterKind: String? = null,
    locationCoordinateSourceSampleId: String? = null,
    headingDegrees: Float?,
    locationPermissionGranted: Boolean,
    locateRequestId: Long = 0L,
    onMapCenterChanged: (GeoPoint) -> Unit = {},
    vehicleLocations: List<Pair<Vehicle, VehicleLocation>>,
    onVehicleClick: (Vehicle) -> Unit = {},
    boardedVehicleId: String? = null,
    passengerLocations: List<PassengerLocation> = emptyList(),
    onLocateUser: () -> Unit = {},
    onManualMapGesture: (Boolean) -> Unit = {},
    locateControlSymbol: String = "arrow",
    nearestVehicle: Pair<Vehicle, VehicleLocation>? = null,
    nearestVehicleRequestId: Long = 0L,
    focusPoint: GeoPoint? = null,
    focusPointRequestId: Long = 0L,
    routeOpacity: Float = 0.78f,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var mapStarted by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        GpsDiagnosticLog.recordEvent(context, "map", "map_composable_entered", "map_started=false")
        delay(250L)
        mapStarted = true
    }

    if (!mapStarted) {
        Box(modifier = modifier)
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var initialCameraSet by remember { mutableStateOf(false) }
    var cameraIdleRevision by remember { mutableLongStateOf(0L) }
    var accuracyCircleNeeded by remember { mutableStateOf(false) }
    val latestPassengerLocation by rememberUpdatedState(passengerLocation)
    val latestLocationAccuracy by rememberUpdatedState(locationAccuracyMeters)
    val latestManualMapGesture by rememberUpdatedState(onManualMapGesture)
    val latestVehicleLocations by rememberUpdatedState(vehicleLocations)
    val latestVehicleClick by rememberUpdatedState(onVehicleClick)
    val accuracyCircleProgress by animateFloatAsState(
        targetValue = if (accuracyCircleNeeded) 1f else 0f,
        animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        label = "user-accuracy-circle-growth",
    )
    val darkMode = LocalSafarDarkMode.current
    var centeredOnUser by remember { mutableStateOf(false) }
    var userMovedMap by remember { mutableStateOf(false) }
    var initialCameraAccuracyMeters by remember { mutableStateOf<Double?>(null) }
    var followingUser by remember { mutableStateOf(false) }
    var lastCameraRouteId by remember { mutableStateOf<String?>(null) }
    val vehicleLocationStabilizer = remember(route?.id) { VehicleLocationStabilizer() }
    val markerRenderCache = remember(route?.id) { MapMarkerRenderCache() }
    val stabilizedVehicleLocations = vehicleLocationStabilizer.stabilize(vehicleLocations)
    val mapReady = rememberMapLibre(context)
    if (!mapReady) {
        Box(
            modifier = modifier.background(SafarWhite),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Text(
                text = "Карта временно недоступна",
                color = SafarNavy,
            )
        }
        return
    }

    val mapView = remember(context) {
        // Use the OpenGL-only MapLibre artifact on physical devices.
        // The multi-backend artifact defaults to Vulkan in MapLibre 13.x, and
        // Vulkan has known device-specific native crashes. The OpenGL artifact
        // keeps the map on the stable renderer path.
        MapLibre.getInstance(context.applicationContext)
        GpsDiagnosticLog.recordEvent(context, "map", "map_view_created", "renderer=maplibre_opengl")
        MapView(context)
    }
    val userMarkerRenderTrace = remember(mapView) { UserMarkerRenderTrace() }

    DisposableEffect(mapView, map, styleReady, userMarkerRenderTrace) {
        val loadedMap = map
        if (loadedMap == null || !styleReady) return@DisposableEffect onDispose { }
        val frameListener = MapView.OnDidFinishRenderingFrameListener { fully, _, _ ->
            val frameElapsedNanos = android.os.SystemClock.elapsedRealtimeNanos()
            val animationIdForFrame = userMarkerRenderTrace.activeAnimationId() ?: return@OnDidFinishRenderingFrameListener
            if (!GpsDiagnosticLog.isEnabled(context)) {
                userMarkerRenderTrace.clear()
                return@OnDidFinishRenderingFrameListener
            }
            val query = runCatching {
                if (mapView.width <= 0 || mapView.height <= 0) emptyList()
                else loadedMap.queryRenderedFeatures(
                    RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat()),
                    USER_LOCATION_CIRCLE_LAYER_ID,
                )
            }
            val features = query.getOrNull().orEmpty()
            val renderedPoint = features.asSequence()
                .mapNotNull { it.geometry() as? Point }
                .firstOrNull()
                ?.let { GeoPoint(it.latitude(), it.longitude()) }
            val measured = userMarkerRenderTrace.onRenderedFrame(frameElapsedNanos, renderedPoint, animationIdForFrame) ?: return@OnDidFinishRenderingFrameListener
            val queryStatus = when {
                query.isFailure -> "failed:${query.exceptionOrNull()?.javaClass?.simpleName}"
                renderedPoint == null -> "no_own_marker_feature"
                else -> "feature_geometry_from_completed_frame"
            }
            GpsDiagnosticLog.recordMapTelemetryEvent(
                context = context,
                deviceType = measured.deviceType,
                event = "rendered_frame",
                details = "query=$queryStatus;fully_rendered=$fully;position_source=rendered_feature_geometry;pixel_center_sampled=false;animation_started_elapsed_realtime_ns=${measured.startedElapsedRealtimeNanos}",
                point = renderedPoint,
                rawSampleId = measured.rawSampleId,
                filterDecisionId = measured.filterDecisionId,
                filterInstanceId = measured.filterInstanceId,
                filterKind = measured.filterKind,
                coordinateSourceSampleId = measured.coordinateSourceSampleId,
                animationId = measured.animationId,
                animationStartedElapsedRealtimeNanos = measured.startedElapsedRealtimeNanos,
                renderedFeatureCount = features.size,
                frameIntervalNanos = measured.frameIntervalNanos,
                markerSpeedMetersPerSecond = measured.markerSpeedMetersPerSecond,
                distanceToTargetMeters = measured.distanceToTargetMeters,
                frameElapsedRealtimeNanos = frameElapsedNanos,
                targetPoint = measured.target,
            )
        }
        mapView.addOnDidFinishRenderingFrameListener(frameListener)
        onDispose {
            mapView.removeOnDidFinishRenderingFrameListener(frameListener)
            userMarkerRenderTrace.clear()
        }
    }

    LaunchedEffect(map, darkMode) {
        val loadedMap = map ?: run {
            GpsDiagnosticLog.recordEvent(context, "map", "style_load_skipped", "reason=map_not_ready", throttleKey = "style_load_skipped", throttleMs = 1_000L)
            return@LaunchedEffect
        }
        styleReady = false
        val styleUri = if (darkMode) OPEN_FREE_MAP_DARK_STYLE else OPEN_FREE_MAP_STYLE
        GpsDiagnosticLog.recordEvent(context, "map", "style_load_started", "style_uri=$styleUri; dark_mode=$darkMode")
        runCatching {
            loadedMap.setStyle(Style.Builder().fromUri(styleUri)) { style ->
                GpsDiagnosticLog.recordEvent(context, "map", "style_loaded", "style_uri=$styleUri")
                runCatching { setupMapLayers(style, context) }
                    .onSuccess {
                        GpsDiagnosticLog.recordEvent(context, "map", "style_layers_ready", "user_location_source=${style.getSource(USER_LOCATION_SOURCE_ID) != null}; user_location_layer=${style.getLayer(USER_LOCATION_CIRCLE_LAYER_ID) != null}")
                        styleReady = true
                        if (!initialCameraSet) {
                            loadedMap.cameraPosition = CameraPosition.Builder()
                                .target(LatLng(DEFAULT_LATITUDE, DEFAULT_LONGITUDE))
                                .zoom(DEFAULT_ZOOM)
                                .build()
                            onMapCenterChanged(GeoPoint(DEFAULT_LATITUDE, DEFAULT_LONGITUDE))
                            initialCameraSet = true
                        }
                    }
                    .onFailure { error ->
                        GpsDiagnosticLog.recordEvent(context, "map", "style_layer_setup_failed", "class=${error.javaClass.name}; message=${error.message}")
                        Log.e("SafarMap", "Map layer setup failed", error)
                    }
            }
        }.onFailure { error ->
            GpsDiagnosticLog.recordEvent(context, "map", "style_load_request_failed", "style_uri=$styleUri; class=${error.javaClass.name}; message=${error.message}")
            Log.e("SafarMap", "Map style request failed", error)
        }
        delay(15_000L)
        if (map === loadedMap && !styleReady) {
            GpsDiagnosticLog.recordEvent(context, "map", "style_load_timeout", "style_uri=$styleUri; timeout_ms=15000; loaded=false")
        }
    }

    // Show MapLibre's native blue puck while Safar is still waiting for its own
    // filtered GPS stream. This independent fallback prevents a blank user
    // location on cold starts; the animated Safar marker takes over on first fix.
    LaunchedEffect(map, styleReady, locationPermissionGranted, passengerLocation, boardedVehicleId) {
        val loadedMap = map ?: return@LaunchedEffect
        if (!styleReady) {
            GpsDiagnosticLog.recordEvent(context, "map", "location_component_skipped", "reason=style_not_ready", throttleKey = "location_component_skipped", throttleMs = 1_000L)
            return@LaunchedEffect
        }
        val locationComponent = loadedMap.locationComponent
        val componentActivated = locationComponent.isLocationComponentActivated
        // MapLibre throws LocationComponentNotInitializedException if the
        // enabled state is read before activation (common on a cold map start).
        val componentEnabled = componentActivated && locationComponent.isLocationComponentEnabled
        val shouldShowFallback = locationPermissionGranted &&
            passengerLocation == null && boardedVehicleId == null
        GpsDiagnosticLog.recordEvent(
            context, "map", "location_component_state",
            "permission_granted=$locationPermissionGranted; fallback_requested=$shouldShowFallback; activated=$componentActivated; enabled=$componentEnabled; boarded=${boardedVehicleId != null}",
            point = passengerLocation, accuracyMeters = locationAccuracyMeters,
            throttleKey = "location_component_state", throttleMs = 1_000L,
        )
        runCatching {
            if (shouldShowFallback) {
                val style = loadedMap.style ?: return@runCatching
                if (!locationComponent.isLocationComponentActivated) {
                    locationComponent.activateLocationComponent(
                        LocationComponentActivationOptions.builder(context, style).build()
                    )
                }
                locationComponent.renderMode = RenderMode.NORMAL
                locationComponent.isLocationComponentEnabled = true
                GpsDiagnosticLog.recordEvent(context, "map", "location_component_enabled", "fallback=true; render_mode=normal")
            } else if (componentActivated) {
                locationComponent.isLocationComponentEnabled = false
                GpsDiagnosticLog.recordEvent(context, "map", "location_component_disabled", "reason=custom_marker_or_no_permission")
            }
        }.onFailure { error ->
            GpsDiagnosticLog.recordEvent(context, "map", "location_component_failed", "class=${error.javaClass.name}; message=${error.message}")
            Log.e("SafarMap", "Native location marker fallback failed", error)
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        var started = false
        var resumed = false

        fun syncLifecycle() {
            // MapLibre's native renderer must not be started before the MapView
            // is attached to a window. Starting it too early can produce a
            // device-specific native render-thread crash on some physical phones.
            if (!mapView.isAttachedToWindow) return
            val state = lifecycleOwner.lifecycle.currentState
            if (state.isAtLeast(Lifecycle.State.STARTED) && !started) {
                mapView.onStart()
                started = true
                        GpsDiagnosticLog.recordEvent(context, "map", "map_view_lifecycle", "event=start")
            }
            if (state.isAtLeast(Lifecycle.State.RESUMED) && !resumed) {
                mapView.onResume()
                resumed = true
                        GpsDiagnosticLog.recordEvent(context, "map", "map_view_lifecycle", "event=resume")
            }
        }

        val attachListener = object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) {
                syncLifecycle()
            }

            override fun onViewDetachedFromWindow(v: android.view.View) {
                if (resumed) {
                    mapView.onPause()
                    resumed = false
                }
                if (started) {
                    mapView.onStop()
                    started = false
                }
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            if (mapView.isAttachedToWindow) {
                when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!started) {
                        mapView.onStart()
                        started = true
                        GpsDiagnosticLog.recordEvent(context, "map", "map_view_lifecycle", "event=start")
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!resumed) {
                        mapView.onResume()
                        resumed = true
                        GpsDiagnosticLog.recordEvent(context, "map", "map_view_lifecycle", "event=resume")
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (resumed) {
                        mapView.onPause()
                        resumed = false
                        GpsDiagnosticLog.recordEvent(context, "map", "map_view_lifecycle", "event=pause")
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    if (started) {
                        mapView.onStop()
                        started = false
                        GpsDiagnosticLog.recordEvent(context, "map", "map_view_lifecycle", "event=stop")
                    }
                }
                    else -> Unit
                }
            }
        }

        mapView.addOnAttachStateChangeListener(attachListener)
        lifecycleOwner.lifecycle.addObserver(observer)
        syncLifecycle()

        onDispose {
            GpsDiagnosticLog.recordEvent(context, "map", "map_view_disposed", "resumed=$resumed; started=$started")
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.removeOnAttachStateChangeListener(attachListener)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = {
                mapView.apply {
                    // Create the MapView lifecycle only after Compose has created
                    // the view instance. Lifecycle start/resume is handled below
                    // after the view is actually attached to the window.
                    onCreate(Bundle())
                    val gestureSlop = ViewConfiguration.get(context).scaledTouchSlop
                    var gestureStartX = 0f
                    var gestureStartY = 0f
                    var manualGesture = false
                    var endGestureCallback: Runnable? = null
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                gestureStartX = event.x
                                gestureStartY = event.y
                                manualGesture = false
                                endGestureCallback?.let(view::removeCallbacks)
                            }
                            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount > 1) {
                                manualGesture = true
                                userMovedMap = true
                                latestManualMapGesture(true)
                            }
                            MotionEvent.ACTION_MOVE -> if (!manualGesture &&
                                (event.pointerCount > 1 ||
                                    kotlin.math.hypot((event.x - gestureStartX).toDouble(), (event.y - gestureStartY).toDouble()) > gestureSlop)
                            ) {
                                manualGesture = true
                                userMovedMap = true
                                latestManualMapGesture(true)
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (manualGesture) {
                                endGestureCallback?.let(view::removeCallbacks)
                                val finishGesture = Runnable { latestManualMapGesture(false) }
                                endGestureCallback = finishGesture
                                view.postDelayed(finishGesture, 260L)
                            }
                        }
                        false
                    }
                    getMapAsync { loadedMap ->
                        map = loadedMap
                        GpsDiagnosticLog.recordEvent(context, "map", "map_ready", "width_px=$width; height_px=$height; style_ready=${loadedMap.style != null}")
                        loadedMap.addOnCameraIdleListener {
                            accuracyCircleNeeded = shouldShowAccuracyCircle(
                                map = loadedMap,
                                mapView = this,
                                point = latestPassengerLocation,
                                accuracyMeters = latestLocationAccuracy,
                            )
                            cameraIdleRevision += 1L
                            loadedMap.cameraPosition.target?.let { target ->
                                onMapCenterChanged(GeoPoint(target.latitude, target.longitude))
                                GpsDiagnosticLog.recordEvent(
                                    context, "map", "camera_idle",
                                    "zoom=${loadedMap.cameraPosition.zoom}; bearing=${loadedMap.cameraPosition.bearing}; tilt=${loadedMap.cameraPosition.tilt}",
                                    point = GeoPoint(target.latitude, target.longitude),
                                    throttleKey = "map_camera_idle", throttleMs = 1_000L,
                                )
                            }
                        }
                        loadedMap.addOnCameraMoveStartedListener { reason ->
                            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                                followingUser = false
                            }
                        }
                        loadedMap.setMaxZoomPreference(MAX_MAP_ZOOM)
                        loadedMap.uiSettings.isCompassEnabled = false
                        loadedMap.uiSettings.isScrollGesturesEnabled = true
                        loadedMap.uiSettings.isZoomGesturesEnabled = true
                        loadedMap.uiSettings.isRotateGesturesEnabled = true
                        loadedMap.uiSettings.isTiltGesturesEnabled = true
                        // Style loading is handled by the darkMode-aware effect below.
                    }
                }
            },
            // MapLibre sources are updated by narrowly-scoped effects below.
            // Updating every GeoJSON source in AndroidView.update on every Compose
            // recomposition caused route/vehicle layers to be rebuilt for each
            // compass tick and GPS sample, producing severe UI jank.
            update = {},
            modifier = Modifier.matchParentSize(),
        )

        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MapControlButton(locateControlSymbol, active = followingUser) {
                if (followingUser) {
                    followingUser = false
                } else {
                    followingUser = true
                    onLocateUser()
                    passengerLocation?.let { point ->
                        val zoom = maxOf(map?.cameraPosition?.zoom ?: DEFAULT_ZOOM, USER_FOCUS_ZOOM)
                        map?.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), zoom),
                            FOLLOW_CAMERA_ANIMATION_MS,
                        )
                    }
                }
            }
            MapControlButton("+") {
                map?.animateCamera(CameraUpdateFactory.zoomIn())
            }
            MapControlButton("−") {
                map?.animateCamera(CameraUpdateFactory.zoomOut())
            }
        }
    }

    LaunchedEffect(styleReady, route, routeOpacity) {
        if (!styleReady) {
            GpsDiagnosticLog.recordEvent(context, "map", "route_draw_skipped", "reason=style_not_ready", throttleKey = "route_draw_skipped", throttleMs = 1_000L)
            return@LaunchedEffect
        }
        map?.style?.let { style ->
            updateRoute(style, route, routeOpacity)
            updateRouteStation(style, route)
        }
    }

    LaunchedEffect(styleReady, passengerLocation, locationAccuracyMeters, boardedVehicleId) {
        if (!styleReady) {
            GpsDiagnosticLog.recordMapTelemetryEvent(
                context, locationDeviceType, "geojson_update",
                "result=skipped; reason=style_not_ready",
                passengerLocation, locationRawSampleId, locationFilterDecisionId,
                locationFilterInstanceId, locationFilterKind, locationCoordinateSourceSampleId,
            )
            return@LaunchedEffect
        }
        val style = map?.style ?: run {
            GpsDiagnosticLog.recordMapTelemetryEvent(
                context, locationDeviceType, "geojson_update",
                "result=skipped; reason=map_or_style_missing",
                passengerLocation, locationRawSampleId, locationFilterDecisionId,
                locationFilterInstanceId, locationFilterKind, locationCoordinateSourceSampleId,
            )
            return@LaunchedEffect
        }
        val visiblePoint = passengerLocation.takeIf { boardedVehicleId == null }
        val fromPoint = markerRenderCache.userPoint
        val animationId = if (visiblePoint != null && fromPoint != null) java.util.UUID.randomUUID().toString() else null
        GpsDiagnosticLog.recordMapTelemetryEvent(
            context, locationDeviceType, "geojson_update",
            "result=started; source=$USER_LOCATION_SOURCE_ID; phase=target; boarded=${boardedVehicleId != null}",
            visiblePoint, locationRawSampleId, locationFilterDecisionId, locationFilterInstanceId,
            locationFilterKind, locationCoordinateSourceSampleId, animationId,
        )
        if (visiblePoint == null || fromPoint == null) {
            markerRenderCache.userPoint = visiblePoint
            val sourceUpdated = updateUserLocation(style, visiblePoint)
            if (sourceUpdated) {
                GpsDiagnosticLog.recordMapTelemetryEvent(
                    context, locationDeviceType, "geojson_applied",
                    "source=$USER_LOCATION_SOURCE_ID; phase=immediate; setGeoJson_returned=true; accuracy_m=$locationAccuracyMeters",
                    visiblePoint, locationRawSampleId, locationFilterDecisionId, locationFilterInstanceId,
                    locationFilterKind, locationCoordinateSourceSampleId,
                )
                if (visiblePoint != null) scheduleUserMarkerRenderCheck(
                    context, mapView, map, visiblePoint, locationDeviceType, locationRawSampleId,
                    locationFilterDecisionId, locationFilterInstanceId, locationFilterKind,
                    locationCoordinateSourceSampleId, animationId = null,
                )
            }
            accuracyCircleNeeded = shouldShowAccuracyCircle(
                map = map ?: return@LaunchedEffect,
                mapView = mapView,
                point = visiblePoint,
                accuracyMeters = locationAccuracyMeters,
            )
            updateUserAccuracy(
                style = style,
                map = map,
                mapView = mapView,
                point = visiblePoint,
                accuracyMeters = locationAccuracyMeters,
                expansion = accuracyCircleProgress,
            )
            return@LaunchedEffect
        }
        val startTime = android.os.SystemClock.elapsedRealtime()
        val durationMs = USER_MARKER_TWEEN_DURATION_MS
        val activeAnimationId = requireNotNull(animationId)
        val animationStartedAtNs = android.os.SystemClock.elapsedRealtimeNanos()
        if (GpsDiagnosticLog.isEnabled(context)) {
            userMarkerRenderTrace.start(
                deviceType = locationDeviceType,
                rawSampleId = locationRawSampleId,
                filterDecisionId = locationFilterDecisionId,
                filterInstanceId = locationFilterInstanceId,
                filterKind = locationFilterKind,
                coordinateSourceSampleId = locationCoordinateSourceSampleId,
                animationId = activeAnimationId,
                startedElapsedRealtimeNanos = animationStartedAtNs,
                target = visiblePoint,
            )
        }
        GpsDiagnosticLog.recordMapTelemetryEvent(
            context, locationDeviceType, "animation_start",
            "from=${fromPoint.latitude},${fromPoint.longitude}; target=${visiblePoint.latitude},${visiblePoint.longitude}; duration_ms=$durationMs",
            visiblePoint, locationRawSampleId, locationFilterDecisionId, locationFilterInstanceId,
            locationFilterKind, locationCoordinateSourceSampleId, activeAnimationId, animationStartedAtNs,
        )
        var animationCompleted = false
        try {
            while (true) {
                val progress = ((android.os.SystemClock.elapsedRealtime() - startTime).toFloat() / durationMs).coerceIn(0f, 1f)
                val point = interpolateGeoPoint(fromPoint, visiblePoint, progress)
                markerRenderCache.userPoint = point
                val sourceUpdated = updateUserLocation(style, point)
                if (progress >= 1f) {
                    val endedAtNs = android.os.SystemClock.elapsedRealtimeNanos()
                    val animationDurationNs = (endedAtNs - animationStartedAtNs).coerceAtLeast(0L)
                    if (sourceUpdated) {
                        GpsDiagnosticLog.recordMapTelemetryEvent(
                            context, locationDeviceType, "geojson_applied",
                            "source=$USER_LOCATION_SOURCE_ID; phase=target; setGeoJson_returned=true; accuracy_m=$locationAccuracyMeters",
                            visiblePoint, locationRawSampleId, locationFilterDecisionId, locationFilterInstanceId,
                            locationFilterKind, locationCoordinateSourceSampleId, activeAnimationId,
                            animationStartedAtNs, animationDurationNs,
                        )
                        scheduleUserMarkerRenderCheck(
                            context, mapView, map, visiblePoint, locationDeviceType, locationRawSampleId,
                            locationFilterDecisionId, locationFilterInstanceId, locationFilterKind,
                            locationCoordinateSourceSampleId, activeAnimationId,
                        )
                    }
                    GpsDiagnosticLog.recordMapTelemetryEvent(
                        context, locationDeviceType, "animation_end",
                        "target_reached=true; setGeoJson_returned=$sourceUpdated",
                        point, locationRawSampleId, locationFilterDecisionId, locationFilterInstanceId,
                        locationFilterKind, locationCoordinateSourceSampleId, activeAnimationId,
                        animationStartedAtNs, animationDurationNs,
                    )
                    userMarkerRenderTrace.finish(activeAnimationId)
                    animationCompleted = true
                }
                val loadedMap = map
                accuracyCircleNeeded = loadedMap != null && shouldShowAccuracyCircle(
                    map = loadedMap,
                    mapView = mapView,
                    point = point,
                    accuracyMeters = locationAccuracyMeters,
                )
                updateUserAccuracy(
                    style = style,
                    map = loadedMap,
                    mapView = mapView,
                    point = point,
                    accuracyMeters = locationAccuracyMeters,
                    expansion = accuracyCircleProgress,
                )
                updateHeadingSector(style, point, markerRenderCache.userHeading)
                if (progress >= 1f) break
                delay(USER_MARKER_TWEEN_FRAME_MS)
            }
        } finally {
            if (!animationCompleted) {
                userMarkerRenderTrace.cancel(activeAnimationId)
                val cancelledAtNs = android.os.SystemClock.elapsedRealtimeNanos()
                GpsDiagnosticLog.recordMapTelemetryEvent(
                    context, locationDeviceType, "animation_cancel",
                    "reason=effect_cancelled_or_restarted; target_reached=false",
                    markerRenderCache.userPoint, locationRawSampleId, locationFilterDecisionId,
                    locationFilterInstanceId, locationFilterKind, locationCoordinateSourceSampleId,
                    activeAnimationId, animationStartedAtNs, (cancelledAtNs - animationStartedAtNs).coerceAtLeast(0L),
                )
            }
        }
    }

    LaunchedEffect(styleReady, passengerLocation, headingDegrees, boardedVehicleId) {
        if (!styleReady) return@LaunchedEffect
        val style = map?.style ?: return@LaunchedEffect
        val center = markerRenderCache.userPoint ?: passengerLocation
        if (boardedVehicleId != null || center == null || headingDegrees == null) {
            markerRenderCache.userHeading = headingDegrees
            updateHeadingSector(style, center.takeIf { boardedVehicleId == null }, headingDegrees.takeIf { boardedVehicleId == null })
            return@LaunchedEffect
        }
        val fromHeading = markerRenderCache.userHeading
        if (fromHeading == null || headingDifference(fromHeading, headingDegrees) < 0.5f) {
            markerRenderCache.userHeading = headingDegrees
            updateHeadingSector(style, center, headingDegrees)
            return@LaunchedEffect
        }
        val startTime = android.os.SystemClock.elapsedRealtime()
        while (true) {
            val progress = ((android.os.SystemClock.elapsedRealtime() - startTime).toFloat() / HEADING_TWEEN_DURATION_MS).coerceIn(0f, 1f)
            val heading = interpolateHeading(fromHeading, headingDegrees, progress)
            markerRenderCache.userHeading = heading
            updateHeadingSector(style, markerRenderCache.userPoint ?: passengerLocation, heading)
            if (progress >= 1f) break
            delay(MARKER_TWEEN_FRAME_MS)
        }
    }

    LaunchedEffect(map, passengerLocation, locationAccuracyMeters) {
        val loadedMap = map ?: return@LaunchedEffect
        accuracyCircleNeeded = shouldShowAccuracyCircle(
            map = loadedMap,
            mapView = mapView,
            point = passengerLocation,
            accuracyMeters = locationAccuracyMeters,
        )
    }

    LaunchedEffect(
        styleReady,
        passengerLocation,
        locationAccuracyMeters,
        accuracyCircleProgress,
        cameraIdleRevision,
    ) {
        if (!styleReady) return@LaunchedEffect
        val renderedPoint = markerRenderCache.userPoint ?: passengerLocation
        map?.style?.let { style ->
            updateUserAccuracy(
                style = style,
                map = map,
                mapView = mapView,
                point = renderedPoint,
                accuracyMeters = locationAccuracyMeters,
                expansion = accuracyCircleProgress,
            )
        }
    }

    LaunchedEffect(styleReady, accuracyCircleProgress) {
        if (!styleReady) return@LaunchedEffect
        map?.style?.let { style ->
            style.getLayerAs<FillLayer>(USER_ACCURACY_FILL_LAYER_ID)
                ?.setProperties(fillOpacity(accuracyCircleProgress * 0.18f))
            style.getLayerAs<LineLayer>(USER_ACCURACY_OUTLINE_LAYER_ID)
                ?.setProperties(lineOpacity(accuracyCircleProgress * 0.72f))
        }
    }

    LaunchedEffect(styleReady, passengerLocations, route?.id) {
        if (!styleReady) return@LaunchedEffect
        val style = map?.style ?: return@LaunchedEffect
        val targets = PassengerLocationVisibility.visibleOnRoute(passengerLocations, route?.id).associateBy { it.passengerId }
        val starts = targets.mapValues { (id, target) -> markerRenderCache.passengers[id] ?: GeoPoint(target.latitude, target.longitude) }
        val animate = targets.any { (id, target) ->
            val start = starts[id] ?: return@any false
            mapDistanceMeters(start, GeoPoint(target.latitude, target.longitude)) in 0.5..MAX_MARKER_TWEEN_DISTANCE_METERS
        }
        if (!animate) {
            markerRenderCache.passengers.clear()
            targets.forEach { (id, p) -> markerRenderCache.passengers[id] = GeoPoint(p.latitude, p.longitude) }
            updatePassengerLocations(style, targets.values.toList(), route?.id)
            return@LaunchedEffect
        }
        val startTime = android.os.SystemClock.elapsedRealtime()
        while (true) {
            val progress = ((android.os.SystemClock.elapsedRealtime() - startTime).toFloat() / MARKER_TWEEN_DURATION_MS).coerceIn(0f, 1f)
            val rendered = targets.map { (id, target) ->
                val targetPoint = GeoPoint(target.latitude, target.longitude)
                val start = starts[id] ?: targetPoint
                val point = if (mapDistanceMeters(start, targetPoint) <= MAX_MARKER_TWEEN_DISTANCE_METERS) interpolateGeoPoint(start, targetPoint, progress) else targetPoint
                markerRenderCache.passengers[id] = point
                target.copy(latitude = point.latitude, longitude = point.longitude)
            }
            updatePassengerLocations(style, rendered, route?.id)
            if (progress >= 1f) break
            delay(MARKER_TWEEN_FRAME_MS)
        }
        markerRenderCache.passengers.keys.retainAll(targets.keys)
    }

    val boardedMarkerLocation = passengerLocation.takeIf { boardedVehicleId != null }
    LaunchedEffect(styleReady, stabilizedVehicleLocations, nearestVehicle, boardedVehicleId, boardedMarkerLocation) {
        if (!styleReady) return@LaunchedEffect
        val style = map?.style ?: return@LaunchedEffect
            val targets = displayVehicleLocations(stabilizedVehicleLocations, nearestVehicle)
                .filterNot { (vehicle, _) -> vehicle.id == boardedVehicleId }
            val boardedTarget = boardedMarkerLocation
            val boardedStart = markerRenderCache.boardedPoint ?: boardedTarget
            val starts = targets.associate { (vehicle, location) ->
                vehicle.id to (markerRenderCache.vehicles[vehicle.id] ?: location)
            }
            val animateVehicles = targets.any { (vehicle, target) ->
                val start = starts[vehicle.id] ?: return@any false
                mapDistanceMeters(GeoPoint(start.latitude, start.longitude), GeoPoint(target.latitude, target.longitude)) in 0.5..MAX_VEHICLE_MARKER_TWEEN_DISTANCE_METERS ||
                    headingDifference(start.headingDegrees, target.headingDegrees) >= 0.5f
            }
            val animateBoardedMarker = boardedStart != null && boardedTarget != null &&
                mapDistanceMeters(boardedStart, boardedTarget) in 0.5..MAX_MARKER_TWEEN_DISTANCE_METERS
            val vehicleTweenDurationMs = targets.mapNotNull { (vehicle, target) ->
                val start = starts[vehicle.id] ?: return@mapNotNull null
                val fixIntervalMs = (target.timestampEpochMs - start.timestampEpochMs)
                    .takeIf { it > 0L }
                    ?: VEHICLE_MARKER_DEFAULT_TWEEN_DURATION_MS
                (fixIntervalMs * VEHICLE_MARKER_TWEEN_CADENCE_FACTOR)
                    .toLong()
                    .coerceIn(450L, VEHICLE_MARKER_MAX_TWEEN_DURATION_MS)
            }.maxOrNull() ?: VEHICLE_MARKER_DEFAULT_TWEEN_DURATION_MS
            val animationDurationMs = maxOf(
                if (animateVehicles) vehicleTweenDurationMs else 0L,
                if (animateBoardedMarker) VEHICLE_MARKER_DEFAULT_TWEEN_DURATION_MS else 0L,
            )
            val animate = animationDurationMs > 0L
            val startedAt = android.os.SystemClock.elapsedRealtime()
            while (true) {
                val elapsedMs = android.os.SystemClock.elapsedRealtime() - startedAt
                val vehicleProgress = if (animateVehicles) {
                    (elapsedMs.toFloat() / vehicleTweenDurationMs).coerceIn(0f, 1f)
                } else 1f
                val boardedProgress = if (animateBoardedMarker) {
                    (elapsedMs.toFloat() / VEHICLE_MARKER_DEFAULT_TWEEN_DURATION_MS).coerceIn(0f, 1f)
                } else 1f
                val visibleVehicles = targets.map { (vehicle, target) ->
                    val start = starts[vehicle.id] ?: target
                    val startPoint = GeoPoint(start.latitude, start.longitude)
                    val targetPoint = GeoPoint(target.latitude, target.longitude)
                    val canTween = mapDistanceMeters(startPoint, targetPoint) <= MAX_VEHICLE_MARKER_TWEEN_DISTANCE_METERS
                    val point = if (canTween) interpolateGeoPoint(startPoint, targetPoint, vehicleProgress) else targetPoint
                    val heading = interpolateHeading(start.headingDegrees, target.headingDegrees, vehicleProgress)
                    val rendered = target.copy(latitude = point.latitude, longitude = point.longitude, headingDegrees = heading)
                    markerRenderCache.vehicles[vehicle.id] = rendered
                    vehicle to rendered
                }
                val boarded = boardedVehicleId?.let { id ->
                    val vehicle = stabilizedVehicleLocations.firstOrNull { it.first.id == id }?.first
                    val location = if (boardedStart != null && boardedTarget != null && animateBoardedMarker) {
                        interpolateGeoPoint(boardedStart, boardedTarget, boardedProgress)
                    } else boardedTarget
                    markerRenderCache.boardedPoint = location
                    if (vehicle != null && location != null) vehicle to location else null
                }
                if (boardedVehicleId == null) markerRenderCache.boardedPoint = null
                updateVehicles(style, visibleVehicles, boarded)
                updateVehicleHeadingSectors(style, visibleVehicles)
                if (!animate || elapsedMs >= animationDurationMs) break
                delay(VEHICLE_MARKER_FRAME_MS)
            }
            markerRenderCache.vehicles.keys.retainAll(targets.mapTo(mutableSetOf()) { it.first.id })
    }

    DisposableEffect(map, styleReady) {
        val loadedMap = map
        if (loadedMap == null || !styleReady) return@DisposableEffect onDispose { }
        val listener = MapLibreMap.OnMapClickListener { latLng ->
            val hit = loadedMap.queryRenderedFeatures(
                loadedMap.projection.toScreenLocation(latLng),
                VEHICLES_LAYER_ID,
            ).firstOrNull()
            val vehicleId = hit?.getStringProperty("vehicle_id")
            val vehicle = latestVehicleLocations.firstOrNull { it.first.id == vehicleId }?.first
            if (vehicle != null) {
                latestVehicleClick(vehicle)
                true
            } else false
        }
        loadedMap.addOnMapClickListener(listener)
        onDispose { loadedMap.removeOnMapClickListener(listener) }
    }

    // Initial centering happens once, when the first usable passenger/driver
    // location becomes available. Subsequent GPS updates must never move the
    // camera: the user is free to pan and zoom the map.
    LaunchedEffect(styleReady, passengerLocation, locationAccuracyMeters) {
        if (!styleReady || passengerLocation == null) return@LaunchedEffect
        val accuracy = locationAccuracyMeters
        val shouldCenterInitially = !centeredOnUser
        val shouldCorrectInitialCenter = centeredOnUser && !userMovedMap &&
            accuracy != null && accuracy <= 15.0 &&
            (initialCameraAccuracyMeters == null ||
                initialCameraAccuracyMeters!! - accuracy >= 8.0 &&
                initialCameraAccuracyMeters!! >= accuracy * 2.0)
        if (!shouldCenterInitially && !shouldCorrectInitialCenter) return@LaunchedEffect
        map?.animateCamera(
            CameraUpdateFactory.newLatLngZoom(
                LatLng(passengerLocation.latitude, passengerLocation.longitude),
                USER_FOCUS_ZOOM,
            ),
            FOLLOW_CAMERA_ANIMATION_MS,
        )
        centeredOnUser = true
        if (shouldCenterInitially || shouldCorrectInitialCenter) initialCameraAccuracyMeters = accuracy
    }

    LaunchedEffect(styleReady, followingUser, passengerLocation) {
        if (!styleReady || !followingUser) return@LaunchedEffect
        val point = passengerLocation ?: return@LaunchedEffect
        val loadedMap = map ?: return@LaunchedEffect
        loadedMap.animateCamera(
            CameraUpdateFactory.newLatLng(LatLng(point.latitude, point.longitude)),
            FOLLOW_CAMERA_ANIMATION_MS,
        )
        centeredOnUser = true
    }

    // Route selection only draws the route overlay. It must never take
    // camera priority over the user's actual location or their manual map view.
    // The map is centered on the user once when a real GPS fix first arrives;
    // the locate button remains the explicit way to recenter later.

    // The nearest-vehicle camera move is a one-shot action. Do NOT key this
    // effect by nearestVehicle itself: its coordinates are refreshed by realtime
    // polling, and doing so would silently re-center the map every few seconds.
    LaunchedEffect(styleReady, nearestVehicleRequestId) {
        if (!styleReady || nearestVehicleRequestId <= 0L || nearestVehicle == null) return@LaunchedEffect

        followingUser = false
        val target = LatLng(
            nearestVehicle.second.latitude,
            nearestVehicle.second.longitude,
        )
        map?.let { loadedMap ->
            // Explicit nearest-vehicle focus: move immediately so no animation
            // can be interrupted by another camera effect.
            loadedMap.cancelTransitions()
            loadedMap.moveCamera(
                CameraUpdateFactory.newLatLngZoom(
                    target,
                    USER_FOCUS_ZOOM,
                )
            )
            android.util.Log.d(
                "SafarNearest",
                "CAMERA moved to ${target.latitude},${target.longitude}",
            )
        }
        centeredOnUser = true
    }

    LaunchedEffect(styleReady, focusPointRequestId) {
        if (!styleReady || focusPointRequestId <= 0L) return@LaunchedEffect
        val target = focusPoint ?: return@LaunchedEffect
        followingUser = false
        map?.cancelTransitions()
        map?.animateCamera(
            CameraUpdateFactory.newLatLngZoom(
                LatLng(target.latitude, target.longitude),
                USER_FOCUS_ZOOM,
            )
        )
        // Keep the map in user-controlled mode after focusing a passenger.
        // Otherwise the initial-location effect can run again on the next GPS
        // update and pull the camera back to the driver's own position.
        centeredOnUser = true
    }

    LaunchedEffect(locateRequestId) {
        if (!styleReady || locateRequestId <= 0L) return@LaunchedEffect

        val target = passengerLocation ?: return@LaunchedEffect
        map?.cancelTransitions()
        map?.moveCamera(
            CameraUpdateFactory.newLatLngZoom(
                LatLng(target.latitude, target.longitude),
                USER_FOCUS_ZOOM,
            )
        )
        centeredOnUser = true
    }
}

@Composable
private fun MapControlButton(symbol: String, active: Boolean = false, onClick: () -> Unit) {
    val darkMode = LocalSafarDarkMode.current
    val activeBackground = if (darkMode) Color(0xFF25354B) else androidx.compose.material3.MaterialTheme.colorScheme.primary
    val activeTint = if (darkMode) androidx.compose.material3.MaterialTheme.colorScheme.primary else Color.White
    androidx.compose.material3.Surface(
        modifier = Modifier.size(42.dp).clickable(onClick = onClick),
        shape = androidx.compose.foundation.shape.CircleShape,
        color = if (active) activeBackground
            else androidx.compose.material3.MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (darkMode) Color(0xFF343B48) else Color(0xFFE3E9F2),
        ),
        shadowElevation = 1.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            when (symbol) {
                "plane" -> SafarGlyph(
                    Glyph.LOCATE_AIRCRAFT,
                    if (active) activeTint else androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    20.dp,
                )
                "arrow" -> SafarGlyph(
                    Glyph.NAVIGATION_ARROW,
                    if (active) activeTint else androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    20.dp,
                )
                "locate" -> SafarGlyph(
                    Glyph.LOCATE,
                    if (active) activeTint else androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    20.dp,
                )
                else -> androidx.compose.material3.Text(
                    text = symbol,
                    color = if (active) activeTint else androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun rememberMapLibre(context: Context): Boolean {
    return remember(context.applicationContext) {
        runCatching {
            if (!MapLibre.hasInstance()) {
                MapLibre.getInstance(context.applicationContext)
            }
            GpsDiagnosticLog.recordEvent(context, "map", "maplibre_initialized", "result=true")
            true
        }.onFailure { error ->
            GpsDiagnosticLog.recordEvent(context, "map", "maplibre_initialized", "result=false; class=${error.javaClass.name}; message=${error.message}")
            Log.e("SafarMap", "MapLibre initialization failed", error)
        }.getOrDefault(false)
    }
}

private fun setupMapLayers(style: Style, context: Context) {
    if (style.getSource(ROUTE_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }
    if (style.getSource(USER_HEADING_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(USER_HEADING_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }
    if (style.getSource(USER_ACCURACY_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(USER_ACCURACY_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }
    if (style.getSource(USER_LOCATION_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(USER_LOCATION_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }
    if (style.getSource(VEHICLES_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(VEHICLES_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }
    if (style.getSource(VEHICLE_HEADING_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(VEHICLE_HEADING_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }
    if (style.getSource(PASSENGERS_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(PASSENGERS_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }
    if (style.getSource(ROUTE_STATION_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_STATION_SOURCE_ID, FeatureCollection.fromFeatures(emptyArray<Feature>())))
    }

    if (style.getLayer(ROUTE_CASING_LAYER_ID) == null) {
        style.addLayer(
            LineLayer(ROUTE_CASING_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                lineColor(Color.White.toArgb()), lineWidth(9f), lineCap("round"), lineJoin("round")
            )
        )
    }
    if (style.getLayer(ROUTE_LAYER_ID) == null) {
        style.addLayer(
            LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                lineColor(SafarBlue.toArgb()), lineWidth(5f), lineCap("round"), lineJoin("round"), lineOpacity(0.78f)
            )
        )
    }
    if (style.getLayer(ROUTE_STATION_CIRCLE_LAYER_ID) == null) {
        style.addLayer(
            CircleLayer(ROUTE_STATION_CIRCLE_LAYER_ID, ROUTE_STATION_SOURCE_ID).withProperties(
                circleColor(SafarBlue.toArgb()),
                circleRadius(11f),
                circleStrokeColor(Color.White.toArgb()),
                circleStrokeWidth(2.5f),
            )
        )
    }
    if (style.getLayer(USER_HEADING_LAYER_ID) == null) {
        style.addLayer(
            FillLayer(USER_HEADING_LAYER_ID, USER_HEADING_SOURCE_ID).withProperties(
                fillColor(SafarBlue.toArgb()), fillOpacity(0.20f)
            )
        )
    }
    // Separate live heading sectors for route vehicles. These polygons use the
    // same compass heading as the driver's phone, not the direction of travel.
    if (style.getLayer(VEHICLE_HEADING_LAYER_ID) == null) {
        style.addLayer(
            FillLayer(VEHICLE_HEADING_LAYER_ID, VEHICLE_HEADING_SOURCE_ID).withProperties(
                fillColor(SafarBlue.toArgb()),
                fillOpacity(0f), // Heading is conveyed by vehicle icon rotation, not a visible blue sector.
            )
        )
    }
    // Use the Android PNG resource for the vehicle marker instead of drawing a substitute in code.
    if (style.getImage(VEHICLE_MARKER_IMAGE_ID) == null) {
        val markerBitmap = BitmapFactory.decodeResource(context.resources, R.drawable.safar_vehicle_marker)
            ?: error("Cannot decode vehicle marker resource: safar_vehicle_marker.png")
        // The feature's compass azimuth rotates this transparent PNG on the map.
        style.addImage(VEHICLE_MARKER_IMAGE_ID, markerBitmap)
        style.addImage(BOARDED_MARKER_IMAGE_ID, createBoardedMarkerBitmap())
    }
    // Passenger marker inspired by the generated Safar-style blue pin and white person glyph.
    if (style.getImage(PASSENGER_MARKER_IMAGE_ID) == null) {
        style.addImage(PASSENGER_MARKER_IMAGE_ID, createPassengerMarkerBitmap())
    }
    style.getLayer(VEHICLES_LAYER_ID)?.let { style.removeLayer(VEHICLES_LAYER_ID) }
    style.addLayer(
        SymbolLayer(VEHICLES_LAYER_ID, VEHICLES_SOURCE_ID).withProperties(
            iconImage(Expression.get("marker_image")),
            iconSize(Expression.get(VEHICLE_MARKER_SCALE_PROPERTY)),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            // The bus PNG is portrait-shaped and its front points to the top
            // edge. Compass azimuth is clockwise from north. Rotate the icon in
            // screen space so the phone's compass bearing remains visually aligned
            // regardless of the map camera's own rotation.
            iconRotate(Expression.get(VEHICLE_HEADING_PROPERTY)),
            iconRotationAlignment("viewport"),
        )
    )

    if (style.getLayer(PASSENGERS_LAYER_ID) == null) {
        style.addLayer(
            SymbolLayer(PASSENGERS_LAYER_ID, PASSENGERS_SOURCE_ID).withProperties(
                iconImage(PASSENGER_MARKER_IMAGE_ID),
                iconSize(0.47f),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
                iconRotationAlignment("viewport"),
            )
        )
    }

    if (style.getLayer(USER_LOCATION_PULSE_LAYER_ID) == null) {
        style.addLayer(
            CircleLayer(USER_LOCATION_PULSE_LAYER_ID, USER_LOCATION_SOURCE_ID).withProperties(
                circleColor(SafarBlue.toArgb()),
                circleRadius(11f),
                circleOpacity(0.12f),
            )
        )
    }
    if (style.getLayer(USER_LOCATION_CIRCLE_LAYER_ID) == null) {
        style.addLayer(
            CircleLayer(USER_LOCATION_CIRCLE_LAYER_ID, USER_LOCATION_SOURCE_ID).withProperties(
                circleColor(SafarBlue.toArgb()),
                circleRadius(7f),
                circleStrokeColor(Color.White.toArgb()),
                circleStrokeWidth(2.5f),
            )
        )
    }

    // Rebuild the user-direction layers in a deterministic order on every
    // style load: pulse -> compass sector -> location dot. Do not rely on relative
    // insertion order left over from the initial style setup.
    style.getLayer(USER_HEADING_LAYER_ID)?.let { style.removeLayer(it) }
    style.getLayer(USER_ACCURACY_OUTLINE_LAYER_ID)?.let { style.removeLayer(it) }
    style.getLayer(USER_ACCURACY_FILL_LAYER_ID)?.let { style.removeLayer(it) }
    style.getLayer(USER_LOCATION_CIRCLE_LAYER_ID)?.let { style.removeLayer(it) }
    style.getLayer(USER_LOCATION_PULSE_LAYER_ID)?.let { style.removeLayer(it) }

    style.addLayer(
        FillLayer(USER_ACCURACY_FILL_LAYER_ID, USER_ACCURACY_SOURCE_ID).withProperties(
            fillColor(SafarBlue.toArgb()),
            fillOpacity(0f),
        )
    )
    style.addLayer(
        LineLayer(USER_ACCURACY_OUTLINE_LAYER_ID, USER_ACCURACY_SOURCE_ID).withProperties(
            lineColor(Color.White.toArgb()),
            lineWidth(1.5f),
            lineOpacity(0f),
        )
    )
    style.addLayer(
        CircleLayer(USER_LOCATION_PULSE_LAYER_ID, USER_LOCATION_SOURCE_ID).withProperties(
            circleColor(SafarBlue.toArgb()),
            circleRadius(11f),
            circleOpacity(0.12f),
        )
    )
    style.addLayer(
        FillLayer(USER_HEADING_LAYER_ID, USER_HEADING_SOURCE_ID).withProperties(
            fillColor(SafarBlue.toArgb()),
            fillOpacity(0.20f),
        )
    )
    style.addLayer(
        CircleLayer(USER_LOCATION_CIRCLE_LAYER_ID, USER_LOCATION_SOURCE_ID).withProperties(
            circleColor(SafarBlue.toArgb()),
            circleRadius(7f),
            circleStrokeColor(Color.White.toArgb()),
            circleStrokeWidth(2.5f),
        )
    )

    // Keep route vehicles above the passenger's own blue location dot so a
    // nearby bus marker remains visible when both coordinates overlap.
    style.getLayer(VEHICLES_LAYER_ID)?.let { style.removeLayer(it) }
    style.addLayer(
        SymbolLayer(VEHICLES_LAYER_ID, VEHICLES_SOURCE_ID).withProperties(
            iconImage(Expression.get("marker_image")),
            iconSize(Expression.get(VEHICLE_MARKER_SCALE_PROPERTY)),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            iconRotate(Expression.get(VEHICLE_HEADING_PROPERTY)),
            iconRotationAlignment("viewport"),
        )
    )
}


private fun createPassengerMarkerBitmap(): Bitmap {
    val bitmap = Bitmap.createBitmap(96, 120, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    val pin = android.graphics.Path().apply {
        moveTo(48f, 116f)
        cubicTo(40f, 103f, 8f, 70f, 8f, 44f)
        cubicTo(8f, 21f, 26f, 4f, 48f, 4f)
        cubicTo(70f, 4f, 88f, 21f, 88f, 44f)
        cubicTo(88f, 70f, 56f, 103f, 48f, 116f)
        close()
    }
    paint.color = SafarBlue.toArgb()
    canvas.drawPath(pin, paint)

    // White ring and person silhouette echo the generated marker design.
    paint.style = android.graphics.Paint.Style.STROKE
    paint.strokeWidth = 3.5f
    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(48f, 42f, 29f, paint)
    paint.style = android.graphics.Paint.Style.FILL
    canvas.drawCircle(48f, 33f, 9.5f, paint)
    val shoulders = android.graphics.Path().apply {
        moveTo(28f, 63f)
        cubicTo(30f, 51f, 38f, 47f, 48f, 47f)
        cubicTo(58f, 47f, 66f, 51f, 68f, 63f)
        cubicTo(61f, 70f, 35f, 70f, 28f, 63f)
        close()
    }
    canvas.drawPath(shoulders, paint)
    return bitmap
}

private fun createBoardedMarkerBitmap(): Bitmap {
    val bitmap = Bitmap.createBitmap(104, 104, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val center = 52f
    val blue = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = SafarBlue.toArgb()
        style = android.graphics.Paint.Style.FILL
    }
    val white = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = android.graphics.Paint.Style.FILL
    }
    val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = SafarBlue.toArgb()
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 5f
    }
    canvas.drawCircle(center, center, 43f, white)
    canvas.drawCircle(center, center, 39f, stroke)
    canvas.drawRoundRect(24f, 28f, 80f, 72f, 9f, 9f, blue)
    canvas.drawRoundRect(30f, 34f, 74f, 51f, 4f, 4f, white)
    canvas.drawCircle(36f, 74f, 6f, blue)
    canvas.drawCircle(68f, 74f, 6f, blue)
    val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 13f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textAlign = android.graphics.Paint.Align.CENTER
    }
    canvas.drawText("ВНУТРИ", center, 91f, labelPaint)
    return bitmap
}

private fun updatePassengerLocations(
    style: Style,
    locations: List<PassengerLocation>,
    routeId: String?,
) {
    val source = style.getSourceAs<GeoJsonSource>(PASSENGERS_SOURCE_ID) ?: return
    val features = PassengerLocationVisibility.visibleOnRoute(locations, routeId).map { passenger ->
            Feature.fromGeometry(Point.fromLngLat(passenger.longitude, passenger.latitude)).apply {
                addStringProperty("passenger_id", passenger.passengerId)
                addStringProperty("route_id", passenger.routeId)
            }
        }
        .toList()
    source.setGeoJson(FeatureCollection.fromFeatures(features.toTypedArray()))
}

private fun scheduleUserMarkerRenderCheck(
    context: Context,
    mapView: MapView,
    map: MapLibreMap?,
    point: GeoPoint,
    deviceType: String,
    rawSampleId: String?,
    filterDecisionId: String?,
    filterInstanceId: String?,
    filterKind: String?,
    coordinateSourceSampleId: String?,
    animationId: String?,
) {
    val loadedMap = map ?: return
    mapView.postDelayed({
        runCatching {
            val screenPoint = loadedMap.projection.toScreenLocation(LatLng(point.latitude, point.longitude))
            loadedMap.queryRenderedFeatures(screenPoint, USER_LOCATION_CIRCLE_LAYER_ID).size
        }.onSuccess { featureCount ->
            GpsDiagnosticLog.recordMapTelemetryEvent(
                context, deviceType, "render_check",
                "result=queried; layer=$USER_LOCATION_CIRCLE_LAYER_ID; point_is_query_target=true",
                point, rawSampleId, filterDecisionId, filterInstanceId, filterKind,
                coordinateSourceSampleId, animationId, renderedFeatureCount = featureCount,
            )
        }.onFailure { error ->
            GpsDiagnosticLog.recordMapTelemetryEvent(
                context, deviceType, "render_check",
                "result=failed; class=${error.javaClass.name}; message=${error.message}",
                point, rawSampleId, filterDecisionId, filterInstanceId, filterKind,
                coordinateSourceSampleId, animationId,
            )
        }
    }, 250L)
}

private fun updateUserLocation(style: Style, point: GeoPoint?): Boolean {
    val source = style.getSourceAs<GeoJsonSource>(USER_LOCATION_SOURCE_ID) ?: return false

    if (point == null) {
        source.setGeoJson(FeatureCollection.fromFeatures(emptyArray<Feature>()))
        return true
    }

    source.setGeoJson(
        FeatureCollection.fromFeature(
            Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude))
        )
    )
    return true
}

private fun updateUserAccuracy(
    style: Style,
    map: MapLibreMap?,
    mapView: MapView,
    point: GeoPoint?,
    accuracyMeters: Double?,
    expansion: Float,
) {
    val source = style.getSourceAs<GeoJsonSource>(USER_ACCURACY_SOURCE_ID) ?: return
    val loadedMap = map
    if (point == null || loadedMap == null || expansion <= 0f) {
        source.setGeoJson(FeatureCollection.fromFeatures(emptyArray<Feature>()))
        return
    }

    val radiusMeters = accuracyRegionRadiusMeters(accuracyMeters)
    val markerGroundRadius = markerGroundRadiusMeters(loadedMap, point, mapView)
        ?.coerceAtMost(radiusMeters)
        ?: radiusMeters
    // Animate outward from the visible blue dot to Android's reported accuracy
    // radius. This polygon follows the dot's interpolated position every frame.
    val animatedRadiusMeters = markerGroundRadius + (radiusMeters - markerGroundRadius) * expansion
    val earthRadiusMeters = 6_371_000.0
    val latitudeRadians = Math.toRadians(point.latitude)
    val angularRadius = animatedRadiusMeters / earthRadiusMeters
    val ring = (0..48).map { step ->
        val bearing = 2.0 * Math.PI * step / 48.0
        val latitude = Math.asin(
            Math.sin(latitudeRadians) * Math.cos(angularRadius) +
                Math.cos(latitudeRadians) * Math.sin(angularRadius) * Math.cos(bearing)
        )
        val longitude = Math.toRadians(point.longitude) + Math.atan2(
            Math.sin(bearing) * Math.sin(angularRadius) * Math.cos(latitudeRadians),
            Math.cos(angularRadius) - Math.sin(latitudeRadians) * Math.sin(latitude),
        )
        Point.fromLngLat(Math.toDegrees(longitude), Math.toDegrees(latitude))
    }
    source.setGeoJson(
        FeatureCollection.fromFeature(
            Feature.fromGeometry(Polygon.fromLngLats(listOf(ring)))
        )
    )
}

private fun shouldShowAccuracyCircle(
    map: MapLibreMap,
    mapView: MapView,
    point: GeoPoint?,
    accuracyMeters: Double?,
): Boolean {
    if (point == null) return false
    val markerGroundRadius = markerGroundRadiusMeters(map, point, mapView) ?: return false
    return markerGroundRadius < accuracyRegionRadiusMeters(accuracyMeters)
}

private fun markerGroundRadiusMeters(map: MapLibreMap, point: GeoPoint, mapView: MapView): Double? {
    if (mapView.width <= 0 || mapView.height <= 0) return null
    return runCatching {
        val markerCenter = map.projection.toScreenLocation(LatLng(point.latitude, point.longitude))
        val markerEdge = map.projection.fromScreenLocation(
            PointF(
                markerCenter.x + USER_MARKER_OUTER_RADIUS_PIXELS * mapView.resources.displayMetrics.density,
                markerCenter.y,
            )
        )
        distanceMeters(point.latitude, point.longitude, markerEdge.latitude, markerEdge.longitude)
    }.getOrNull()
}

private fun accuracyRegionRadiusMeters(accuracyMeters: Double?): Double =
    accuracyMeters?.takeIf { it.isFinite() && it > 0.0 }
        ?.coerceIn(28.0, 34.0)
        ?: USER_ACCURACY_RADIUS_METERS

private fun distanceMeters(startLatitude: Double, startLongitude: Double, endLatitude: Double, endLongitude: Double): Double {
    val earthRadiusMeters = 6_371_000.0
    val latitudeDelta = Math.toRadians(endLatitude - startLatitude)
    val longitudeDelta = Math.toRadians(endLongitude - startLongitude)
    val startLatitudeRadians = Math.toRadians(startLatitude)
    val endLatitudeRadians = Math.toRadians(endLatitude)
    val haversine = kotlin.math.sin(latitudeDelta / 2.0) * kotlin.math.sin(latitudeDelta / 2.0) +
        kotlin.math.cos(startLatitudeRadians) * kotlin.math.cos(endLatitudeRadians) *
        kotlin.math.sin(longitudeDelta / 2.0) * kotlin.math.sin(longitudeDelta / 2.0)
    return 2.0 * earthRadiusMeters * kotlin.math.asin(kotlin.math.sqrt(haversine.coerceIn(0.0, 1.0)))
}

private fun updateRoute(style: Style, route: Route?, opacity: Float) {
    val source = style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID) ?: return
    val path = route?.path.orEmpty()
    if (path.size < 2) {
        source.setGeoJson(FeatureCollection.fromFeatures(emptyArray<Feature>()))
        return
    }

    val coordinates = path.map { Point.fromLngLat(it.longitude, it.latitude) }
    source.setGeoJson(
        FeatureCollection.fromFeature(
            Feature.fromGeometry(LineString.fromLngLats(coordinates))
        )
    )
    style.getLayerAs<LineLayer>(ROUTE_LAYER_ID)?.setProperties(lineOpacity(opacity))
}

private fun updateRouteStation(style: Style, route: Route?) {
    val source = style.getSourceAs<GeoJsonSource>(ROUTE_STATION_SOURCE_ID) ?: return
    val path = route?.path.orEmpty()
    if (path.isEmpty()) {
        source.setGeoJson(FeatureCollection.fromFeatures(emptyArray<Feature>()))
        return
    }

    // A small station/start marker placed along the route rather than at the endpoint.
    val point = path[path.size / 3.coerceAtMost(path.lastIndex)]
    source.setGeoJson(
        FeatureCollection.fromFeature(
            Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude))
        )
    )
}

private fun updateHeadingSector(style: Style, center: GeoPoint?, headingDegrees: Float?) {
    val source = style.getSourceAs<GeoJsonSource>(USER_HEADING_SOURCE_ID) ?: return
    if (center == null) {
        source.setGeoJson(FeatureCollection.fromFeatures(emptyArray<Feature>()))
        return
    }
    // Keep the passenger's blue direction cone visible even when the compass
    // has not supplied a heading yet; use north as the temporary fallback.
    val visibleHeading = headingDegrees?.takeIf { it.isFinite() } ?: 0f
    val radius = 0.00065
    val halfAngle = 24.0
    val points = mutableListOf<Point>()
    points += Point.fromLngLat(center.longitude, center.latitude)
    for (step in 0..12) {
        val angle = Math.toRadians((visibleHeading - halfAngle) + (2 * halfAngle * step / 12.0))
        val lat = center.latitude + radius * Math.cos(angle)
        val lon = center.longitude + radius * Math.sin(angle) / Math.cos(Math.toRadians(center.latitude))
        points += Point.fromLngLat(lon, lat)
    }
    points += Point.fromLngLat(center.longitude, center.latitude)
    val polygon = Polygon.fromLngLats(listOf(points))
    source.setGeoJson(FeatureCollection.fromFeature(Feature.fromGeometry(polygon)))
}


private fun displayVehicleLocations(
    locations: List<Pair<Vehicle, VehicleLocation>>,
    nearest: Pair<Vehicle, VehicleLocation>?,
): List<Pair<Vehicle, VehicleLocation>> {
    if (nearest == null || locations.any { it.first.id == nearest.first.id }) return locations
    return locations + nearest
}

private fun updateVehicleHeadingSectors(
    style: Style,
    locations: List<Pair<Vehicle, VehicleLocation>>,
) {
    val source = style.getSourceAs<GeoJsonSource>(VEHICLE_HEADING_SOURCE_ID) ?: return
    val features = locations.mapNotNull { (vehicle, location) ->
        val heading = location.headingDegrees?.takeIf { it.isFinite() } ?: return@mapNotNull null
        val normalized = ((heading % 360f) + 360f) % 360f
        val center = GeoPoint(location.latitude, location.longitude)
        val radiusMeters = 42.0
        val halfAngleDegrees = 28.0
        val points = mutableListOf<Point>()
        points += Point.fromLngLat(center.longitude, center.latitude)
        for (step in 0..16) {
            val angle = Math.toRadians(
                normalized.toDouble() - halfAngleDegrees +
                    (2.0 * halfAngleDegrees * step / 16.0)
            )
            val northMeters = radiusMeters * kotlin.math.cos(angle)
            val eastMeters = radiusMeters * kotlin.math.sin(angle)
            val latitude = center.latitude + northMeters / 111_320.0
            val longitude = center.longitude +
                eastMeters / (111_320.0 * kotlin.math.cos(Math.toRadians(center.latitude)).coerceAtLeast(0.01))
            points += Point.fromLngLat(longitude, latitude)
        }
        points += Point.fromLngLat(center.longitude, center.latitude)
        Feature.fromGeometry(Polygon.fromLngLats(listOf(points))).apply {
            addStringProperty("vehicle_id", vehicle.id)
            addNumberProperty(VEHICLE_HEADING_PROPERTY, normalized.toDouble())
        }
    }
    source.setGeoJson(FeatureCollection.fromFeatures(features.toTypedArray()))
}

private fun updateVehicles(
    style: Style,
    locations: List<Pair<Vehicle, VehicleLocation>>,
    boardedVehicle: Pair<Vehicle, GeoPoint>? = null,
) {
    val source = style.getSourceAs<GeoJsonSource>(VEHICLES_SOURCE_ID) ?: return
    val features = locations.map { (vehicle, location) ->
        Feature.fromGeometry(
            Point.fromLngLat(location.longitude, location.latitude)
        ).apply {
            addStringProperty("vehicle_id", vehicle.id)
            addStringProperty("identifier", vehicle.identifier)
            addStringProperty("marker_image", VEHICLE_MARKER_IMAGE_ID)
            addNumberProperty(VEHICLE_MARKER_SCALE_PROPERTY, 0.46)
            val heading = location.headingDegrees
                ?.takeIf { it.isFinite() }
                ?.let { ((it % 360f) + 360f) % 360f }
                ?.toDouble() ?: 0.0
            addNumberProperty(VEHICLE_HEADING_PROPERTY, heading)
        }
    }
    val boardedFeature = boardedVehicle?.let { (vehicle, location) ->
        Feature.fromGeometry(Point.fromLngLat(location.longitude, location.latitude)).apply {
            addStringProperty("vehicle_id", vehicle.id)
            addStringProperty("identifier", vehicle.identifier)
            addStringProperty("marker_image", BOARDED_MARKER_IMAGE_ID)
            addNumberProperty(VEHICLE_MARKER_SCALE_PROPERTY, 0.53)
        }
    }
    source.setGeoJson(FeatureCollection.fromFeatures((features + listOfNotNull(boardedFeature)).toTypedArray()))
}
