package com.safar.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safar.app.R
import com.safar.app.data.location.AndroidLocationProvider
import com.safar.app.data.location.GpsDiagnosticLog
import com.safar.app.data.location.DriverLocationService
import com.safar.app.data.location.LocationSample
import com.safar.app.domain.model.GeoPoint
import com.safar.app.domain.model.PassengerLocation
import com.safar.app.domain.model.Route
import com.safar.app.domain.model.UserRole
import com.safar.app.domain.model.Vehicle
import com.safar.app.domain.model.VehicleLocation
import com.safar.app.domain.model.WorkSessionStatus
import com.safar.app.domain.model.WorkSessionTimer
import com.safar.app.ui.onboarding.OnboardingState
import com.safar.app.ui.theme.LocalSafarDarkMode
import com.safar.app.ui.theme.SafarBlue
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect

private val SoftBlue = Color(0xFFEAF2FF)
private val Border = Color(0xFFE3E9F2)
private val Muted = Color(0xFF71809A)
private val Success = Color(0xFF22A447)
private val SuccessSoft = Color(0xFFEAF8EF)
private val Danger = Color(0xFFE44949)
private val DangerSoft = Color(0xFFFFF0F0)

@Composable
fun PassengerMainScreen(state: OnboardingState, onLanguageSelected: (String) -> Unit, onLogout: () -> Unit) {
    var tab by remember { mutableStateOf(PassengerTab.MAP) }
    val mapViewModel: PassengerMapViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val favoriteViewModel: FavoriteViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val favoriteUi by favoriteViewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        mapViewModel.onLocationPermissionResult(
            result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        )
    }

    LaunchedEffect(Unit) {
        mapViewModel.loadRoutes()
        mapViewModel.refreshLocationPermissionState()
        favoriteViewModel.load()
    }

    LaunchedEffect(tab, mapViewModel) {
        if (tab == PassengerTab.MAP) mapViewModel.refreshSelectedRoute()
    }

    androidx.compose.runtime.DisposableEffect(lifecycleOwner, mapViewModel, tab) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                // Location permission can change in Android Settings while the
                // map remains in the back stack. Reconcile the GPS stream on return.
                mapViewModel.refreshLocationPermissionState()
                if (tab == PassengerTab.MAP) mapViewModel.refreshSelectedRoute()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            PassengerBottomBar(
                selected = tab.ordinal,
                labels = listOf(
                    stringResource(R.string.nav_map),
                    stringResource(R.string.nav_favorites),
                    stringResource(R.string.nav_profile),
                ),
                glyphs = listOf(Glyph.MAP, Glyph.STAR, Glyph.PERSON),
                onSelected = { tab = PassengerTab.entries[it] },
            )
        },
    ) { padding ->
        when (tab) {
            PassengerTab.MAP -> PassengerMapScreen(
                viewModel = mapViewModel,
                isFavorite = { vehicleId -> vehicleId in favoriteUi.favoriteIds },
                onToggleFavorite = favoriteViewModel::toggle,
                onRequestLocationPermission = {
                    permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        )
                    )
                },
                modifier = Modifier.padding(padding),
            )
            PassengerTab.FAVORITES -> PassengerFavoritesRealScreen(
                viewModel = favoriteViewModel,
                onVehicleSelected = { vehicle ->
                    val route = mapViewModel.uiState.value.routes.firstOrNull { it.id == vehicle.routeId }
                    if (route != null && vehicle.active && vehicle.currentLocation != null) {
                        mapViewModel.selectFavoriteVehicle(route, vehicle)
                        tab = PassengerTab.MAP
                    }
                },
                modifier = Modifier.padding(padding),
            )
            PassengerTab.PROFILE -> PassengerProfileRealScreen(
                isDriver = false,
                currentLanguageTag = state.languageTag,
                onLanguageSelected = onLanguageSelected,
                onLogout = onLogout,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

private enum class PassengerTab { MAP, FAVORITES, PROFILE }

@Composable
private fun PassengerBottomBar(
    selected: Int,
    labels: List<String>,
    glyphs: List<Glyph>,
    onSelected: (Int) -> Unit,
) {
    val darkMode = LocalSafarDarkMode.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { index, label ->
                val isSelected = selected == index
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(52.dp)
                            .height(28.dp)
                            .background(
                                color = if (isSelected) {
                                    if (darkMode) Color(0xFF29364A) else SoftBlue
                                } else Color.Transparent,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelected(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        SafarGlyph(
                            glyphs[index],
                            if (isSelected) MaterialTheme.colorScheme.primary else Color(0xFF8B98AD),
                            20.dp,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color(0xFF8B98AD),
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PassengerMapScreen(
    viewModel: PassengerMapViewModel,
    isFavorite: (String) -> Boolean,
    onToggleFavorite: (Vehicle) -> Unit,
    onRequestLocationPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by viewModel.uiState.collectAsState()
    var pickerOpen by remember { mutableStateOf(false) }
    var mapGestureActive by remember { mutableStateOf(false) }
    var selectedMapVehicle by remember { mutableStateOf<Vehicle?>(null) }

    // Keep the native MapLibre view composed while route search is open.
    // Disposing and immediately recreating MapView on every route selection can
    // race its native renderer/style lifecycle and leave a blank map until the
    // user triggers another recomposition by changing tabs or selecting again.
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                PassengerMapView(
                    route = ui.selectedRoute,
                    passengerLocation = ui.passengerLocation,
                    locationAccuracyMeters = ui.passengerLocationAccuracyMeters,
                    locationDeviceType = "passenger",
                    locationRawSampleId = ui.passengerLocationRawSampleId,
                    locationFilterDecisionId = ui.passengerLocationFilterDecisionId,
                    locationFilterInstanceId = ui.passengerLocationFilterInstanceId,
                    locationFilterKind = ui.passengerLocationFilterKind,
                    locationCoordinateSourceSampleId = ui.passengerLocationCoordinateSourceSampleId,
                    headingDegrees = ui.headingDegrees,
                    locationPermissionGranted = !ui.locationPermissionRequired,
                    locateRequestId = ui.locateRequestId,
                    onLocateUser = viewModel::refreshPassengerLocation,
                    locateControlSymbol = "arrow",
                    onMapCenterChanged = viewModel::onMapCenterChanged,
                    onManualMapGesture = { mapGestureActive = it },
                    nearestVehicle = ui.nearestVehicle?.let { vehicle ->
                        vehicle.currentLocation?.let { location -> vehicle to location }
                    },
                    nearestVehicleRequestId = ui.nearestVehicleRequestId,
                    vehicleLocations = ui.activeVehicles.mapNotNull { vehicle ->
                        vehicle.currentLocation?.let { vehicle to it }
                    },
                    onVehicleClick = { selectedMapVehicle = it },
                    boardedVehicleId = ui.boardedVehicleId,
                    passengerLocations = emptyList(),
                    routeOpacity = 0.78f,
                    modifier = Modifier.fillMaxSize(),
                )

                if (ui.locationPermissionRequired) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 16.dp, top = 76.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable { onRequestLocationPermission() }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SafarGlyph(Glyph.PIN, MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
                            Spacer(Modifier.width(7.dp))
                            Text(
                                stringResource(R.string.location_permission_needed),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                if (!mapGestureActive) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .height(180.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 9.dp,
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().wrapContentHeight().padding(horizontal = 8.dp, vertical = 4.dp)) {
                            val selectedRoute = ui.selectedRoute
                            val activeVehicle = if (selectedRoute != null) {
                                ui.activeVehicles.firstOrNull { it.id == ui.boardedVehicleId && it.active }
                                    ?: ui.nearestVehicle?.takeIf { it.active && it.currentLocation != null }
                                    ?: ui.activeVehicles.firstOrNull { it.active && it.currentLocation != null }
                            } else {
                                null
                            }
                            val referencePoint = ui.passengerLocation ?: ui.mapCenterLocation
                            val etaCandidates = (ui.activeVehicles + listOfNotNull(ui.nearestVehicle))
                                .distinctBy { it.id }
                                .filter { it.active && it.currentLocation != null }
                            val etaMinutes = referencePoint?.let {
                                NearestVehicleCalculator.findNearest(it, etaCandidates)?.etaMinutes
                            }
                                ?: ui.nearestVehicleEtaMinutes
                                ?: ui.nearestVehicleDistanceMeters?.let(NearestVehicleCalculator::etaMinutes)

                            Row(
                                modifier = Modifier.fillMaxWidth().height(56.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (selectedRoute == null) {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(56.dp)
                                            .clickable { pickerOpen = true },
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(
                                            1.dp,
                                            if (LocalSafarDarkMode.current) Color(0xFF343B48) else Color(0xFFE5EAF1),
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = if (LocalSafarDarkMode.current) Color(0xFF25354B) else SoftBlue,
                                            ) {
                                                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                                    SafarGlyph(Glyph.SEARCH, SafarBlue, 19.dp)
                                                }
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f).widthIn(min = 0.dp)) {
                                                Text(
                                                    "Поиск маршрута",
                                                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 12.sp),
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                )
                                                Text(
                                                    stringResource(R.string.no_route_selected),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                )
                                            }
                                            if (ui.loadingRoutes) Text("…", color = SafarBlue)
                                            else SafarGlyph(Glyph.CHEVRON, SafarBlue, 21.dp)
                                        }
                                    }
                                } else {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(56.dp)
                                            .clickable { pickerOpen = true },
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(
                                            1.dp,
                                            if (LocalSafarDarkMode.current) Color(0xFF343B48) else Color(0xFFE5EAF1),
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (LocalSafarDarkMode.current) Color(0xFF25354B) else SoftBlue,
                                            ) {
                                                Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                                    SafarGlyph(Glyph.BUS, SafarBlue, 20.dp)
                                                }
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Column(Modifier.weight(1f).widthIn(min = 0.dp)) {
                                                Text(
                                                    stringResource(R.string.selected_route_label, selectedRoute.number),
                                                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.sp),
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                )
                                                Text(
                                                    stringResource(R.string.active_vehicles_count, ui.activeVehicles.size),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                )
                                            }
                                            if (activeVehicle == null) {
                                                SafarGlyph(Glyph.CHEVRON, Muted, 20.dp)
                                            } else {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Surface(
                                                        onClick = { onToggleFavorite(activeVehicle) },
                                                        modifier = Modifier.size(36.dp),
                                                        shape = CircleShape,
                                                        color = if (LocalSafarDarkMode.current) Color(0xFF25354B) else SoftBlue,
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            SafarGlyph(
                                                                if (isFavorite(activeVehicle.id)) Glyph.STAR_FILLED else Glyph.STAR,
                                                                SafarBlue,
                                                                18.dp,
                                                            )
                                                        }
                                                    }
                                                    if (ui.boardedVehicleId == null) {
                                                        Surface(
                                                            onClick = viewModel::showNearestVehicleOnMap,
                                                            enabled = !ui.findingNearestVehicle,
                                                            modifier = Modifier.size(36.dp),
                                                            shape = CircleShape,
                                                            color = if (LocalSafarDarkMode.current) Color(0xFF25354B) else SoftBlue,
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                SafarGlyph(Glyph.LOCATE, SafarBlue, 18.dp)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider(color = Color(0xFFF0F2F5), thickness = 0.75.dp)
                            Spacer(Modifier.height(6.dp))
                            if (ui.boardedVehicleId != null) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(54.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "Приятной поездки",
                                        color = SafarBlue,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.nearest_transport),
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 8.dp).height(16.dp),
                                )
                                Spacer(Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (activeVehicle != null && selectedRoute != null) {
                                    Surface(shape = CircleShape, color = Success) {
                                        Box(Modifier.size(9.dp))
                                    }
                                    Spacer(Modifier.width(7.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = SafarBlue,
                                    ) {
                                        Text(
                                            activeVehicle.identifier,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 12.sp),
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1,
                                        )
                                    }
                                    } else if (activeVehicle == null) {
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
                                        Box(Modifier.size(9.dp))
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f).widthIn(min = 0.dp).padding(vertical = 4.dp)) {
                                        Text(
                                            stringResource(R.string.no_active_transport),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 11.sp),
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                        )
                                        Text(
                                            stringResource(R.string.no_active_transport_detail),
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                        )
                                    }
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                                if (activeVehicle != null && selectedRoute != null) {
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "Приблизительное время прибытия",
                                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                        color = SafarBlue,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                    )
                                    Text(
                                        if (ui.findingNearestVehicle) "…"
                                        else etaMinutes?.let { stringResource(R.string.nearest_vehicle_eta, it) } ?: "—",
                                        color = SafarBlue,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                        textAlign = TextAlign.End,
                                        maxLines = 1,
                                    )
                                }
                                } else {
                                // Reserve the same footer slot in all three panel states
                                // so the panel content keeps a consistent vertical rhythm.
                                    Spacer(Modifier.height(28.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        selectedMapVehicle?.let { vehicle ->
            val routeNumber = ui.routes.firstOrNull { it.id == vehicle.routeId }?.number ?: "—"
            AlertDialog(
                onDismissRequest = { selectedMapVehicle = null },
                title = { Text("Маршрутка ${vehicle.identifier}") },
                text = {
                    Text("Маршрут: $routeNumber\nСтатус: ${if (vehicle.active) "активна" else "неактивна"}")
                },
                confirmButton = {
                    TextButton(onClick = {
                        onToggleFavorite(vehicle)
                        selectedMapVehicle = null
                    }) {
                        Text(if (isFavorite(vehicle.id)) "Убрать из избранного" else "Добавить в избранное")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { selectedMapVehicle = null }) { Text("Закрыть") }
                },
            )
        }

        if (pickerOpen) {
            RoutePickerScreen(
                routes = ui.routes,
                loading = ui.loadingRoutes,
                error = ui.error,
                onBack = { pickerOpen = false },
                onRouteSelected = {
                    viewModel.selectRoute(it)
                    pickerOpen = false
                },
                onRetry = viewModel::loadRoutes,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun RoutePickerScreen(
    routes: List<Route>,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRouteSelected: (Route) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    val filtered = routes.filter {
        query.isBlank() || it.number.contains(query, true)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 10.dp, bottom = 22.dp),
        ) {
            Surface(
                onClick = onBack,
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (LocalSafarDarkMode.current) Color(0xFF444B58) else Color(0xFFD2D2D2),
                ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SafarGlyph(Glyph.BACK, MaterialTheme.colorScheme.onSurface, 21.dp)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.route_picker_title),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                1.dp,
                if (LocalSafarDarkMode.current) Color(0xFF444B58) else Color(0xFFD2D2D2),
            ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SafarGlyph(Glyph.SEARCH, MaterialTheme.colorScheme.onSurfaceVariant, 22.dp)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).padding(start = 12.dp, end = 8.dp),
                    singleLine = true,
                    textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    stringResource(R.string.route_picker_search_hint),
                                    color = if (LocalSafarDarkMode.current) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFB7B7B7),
                                    fontSize = 15.sp,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
        }

        Spacer(Modifier.height(22.dp))
        Text(
            stringResource(R.string.all_routes),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(12.dp))

        if (loading) {
            Text(
                stringResource(R.string.routes_loading),
                modifier = Modifier.padding(bottom = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        error?.let {
            Text(stringResource(R.string.routes_load_error), modifier = Modifier.padding(bottom = 8.dp), color = Danger)
            Spacer(Modifier.height(8.dp))
            OutlinedRetryButton(onRetry)
            Spacer(Modifier.height(12.dp))
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(filtered, key = { it.id }) { route ->
                RouteRow(route = route, onClick = { onRouteSelected(route) })
            }
            item(key = "route_picker_footer") {
                Column {
                    Spacer(Modifier.height(100.dp))
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        color = if (LocalSafarDarkMode.current) Color(0xFF2B3442) else Color(0xFFE9EDF2),
                        thickness = 1.dp,
                    )
                    Spacer(Modifier.height(100.dp))
                }
            }
        }
    }
}

@Composable
private fun RouteRow(route: Route, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (LocalSafarDarkMode.current) Color(0xFF343B48) else Color(0xFFD8D8D8),
        ),
        shadowElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = if (LocalSafarDarkMode.current) Color(0xFF25354B) else SoftBlue,
            ) {
                Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                    Text(
                        route.number,
                        color = SafarBlue,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.route_vehicle_count, 0),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (route.path.size >= 2) stringResource(R.string.route_ready)
                    else stringResource(R.string.route_path_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                )
            }
        }
    }
}

@Composable
private fun OutlinedRetryButton(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Text(stringResource(R.string.retry), modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = SafarBlue, fontWeight = FontWeight.SemiBold)
    }
}

private data class VehicleMock(val identifier: String, val route: String, val direction: String, val eta: String, val distance: String, val active: Boolean)

@Composable
private fun PassengerFavoritesScreen(modifier: Modifier = Modifier) {
    var favorites by remember { mutableStateOf(emptyList<VehicleMock>()) }

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.favorites_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            RoundIconButton(Glyph.PLUS, onClick = {}, tint = SafarBlue)
        }
        Text(stringResource(R.string.favorites_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(18.dp))

        if (favorites.isEmpty()) {
            EmptyState(
                glyph = Glyph.STAR,
                title = stringResource(R.string.favorites_empty_title),
                subtitle = stringResource(R.string.favorites_empty_subtitle),
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
            ) {
                items(favorites, key = { it.identifier }) { vehicle ->
                    FavoriteVehicleCard(
                        vehicle = vehicle,
                        onRemove = { favorites = favorites.filterNot { it.identifier == vehicle.identifier } },
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoriteVehicleCard(vehicle: VehicleMock, onRemove: () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(14.dp), color = if (LocalSafarDarkMode.current) Color(0xFF25354B) else Color(0xFFF0F4FA)) {
                    Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                        SafarGlyph(Glyph.BUS, MaterialTheme.colorScheme.onSurface, 38.dp)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(vehicle.route, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text(vehicle.identifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(vehicle.direction, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RoundIconButton(Glyph.STAR_FILLED, onRemove, tint = SafarBlue)
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = if (vehicle.active) Success else Color(0xFFB8C0CC)) { Box(Modifier.size(9.dp)) }
                Spacer(Modifier.width(7.dp))
                Text(
                    if (vehicle.active) stringResource(R.string.transport_on_route) else stringResource(R.string.transport_offline),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (vehicle.active) Success else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                if (vehicle.active) {
                    Text(vehicle.eta, color = SafarBlue, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PassengerProfileScreen(state: OnboardingState, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.profile_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.profile_subtitle), color = Muted, style = MaterialTheme.typography.bodyMedium)
            }
            Surface(shape = RoundedCornerShape(14.dp), color = SoftBlue) {
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { SafarGlyph(Glyph.SETTINGS, SafarBlue, 23.dp) }
            }
        }
        Spacer(Modifier.height(18.dp))
        ProfileHeader(name = state.name.ifBlank { stringResource(R.string.user_default_name) }, phone = state.phone)
        Spacer(Modifier.height(12.dp))
        ProfileMenuCard(
            rows = listOf(
                ProfileRow(Glyph.PERSON, stringResource(R.string.edit_profile)),
                ProfileRow(Glyph.BELL, stringResource(R.string.notifications)),
                ProfileRow(Glyph.LANGUAGE, stringResource(R.string.language_label), state.languageTag.uppercase()),
                ProfileRow(Glyph.HELP, stringResource(R.string.help)),
                ProfileRow(Glyph.INFO, stringResource(R.string.about_app), "v0.1.0"),
            ),
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {},
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = DangerSoft, contentColor = Danger),
        ) {
            SafarGlyph(Glyph.LOGOUT, Danger, 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.logout), fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ProfileHeader(name: String, phone: String) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = SoftBlue) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) { SafarGlyph(Glyph.PERSON, SafarBlue, 34.dp) }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(phone.ifBlank { "—" }, color = Muted, style = MaterialTheme.typography.bodyMedium)
            }
            SafarGlyph(Glyph.CHEVRON, Muted, 22.dp)
        }
    }
}

private data class ProfileRow(val glyph: Glyph, val title: String, val trailing: String? = null)

@Composable
private fun ProfileMenuCard(rows: List<ProfileRow>) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Column {
            rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SafarGlyph(row.glyph, SafarBlue, 22.dp)
                    Spacer(Modifier.width(16.dp))
                    Text(row.title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                    row.trailing?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
                    Spacer(Modifier.width(8.dp))
                    SafarGlyph(Glyph.CHEVRON, Muted, 20.dp)
                }
                if (index != rows.lastIndex) HorizontalDivider(color = Border)
            }
        }
    }
}

@Composable
fun DriverMainScreen(state: OnboardingState, onLanguageSelected: (String) -> Unit, onLogout: () -> Unit) {
    var tab by remember { mutableStateOf(DriverTab.HOME) }
    val driverViewModel: DriverViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val ui by driverViewModel.uiState.collectAsState()
    val context = LocalContext.current
    // Keep the driver's last map fix alive while Home is removed from the
    // composition on Statistics/Profile tabs.
    val driverLocationProvider = remember(context) { AndroidLocationProvider(context.applicationContext) }
    val driverLocation = ui.ownDisplayLocation
    val driverLocationAccuracyMeters = ui.ownDisplayLocationAccuracyMeters
    val lifecycleOwner = LocalLifecycleOwner.current
    var foregroundLocationGranted by remember { mutableStateOf(hasForegroundLocationPermission(context)) }
    // Driver GPS tracking is independent from the Work Session timer. A driver
    // with location permission and an assigned route stays visible to passengers
    // even after Pause/Finish.
    val trackingReady = foregroundLocationGranted &&
        ui.driver?.routeId != null

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        foregroundLocationGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasForegroundLocationPermission(context)
        // GPS publishing starts as soon as the driver has permission and an assigned route; it is not tied to the timer.
    }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, trackingReady) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                foregroundLocationGranted = hasForegroundLocationPermission(context)
                // Re-issue the start command every time the driver screen becomes
                // visible. If Android restarted/killed the FGS while the Compose
                // state stayed unchanged, the old LaunchedEffect would not fire
                // again. This keeps driver GPS publishing self-healing.
                if (trackingReady && hasForegroundLocationPermission(context)) {
                    runCatching { DriverLocationService.start(context, ui.driver?.userId, ui.driver?.routeId) }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestDriverTrackingPermission() {
        if (!foregroundLocationGranted) {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
        }
    }

    LaunchedEffect(trackingReady) {
        if (trackingReady) {
            runCatching { DriverLocationService.start(context, ui.driver?.userId, ui.driver?.routeId) }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            SafarBottomBar(
                selected = tab.ordinal,
                labels = listOf(
                    stringResource(R.string.nav_home),
                    stringResource(R.string.nav_statistics),
                    stringResource(R.string.nav_profile),
                ),
                glyphs = listOf(Glyph.HOME, Glyph.STATS, Glyph.PERSON),
                onSelected = { tab = DriverTab.entries[it] },
            )
        },
    ) { padding ->
        when (tab) {
            DriverTab.HOME -> DriverHomeScreen(
                ui = ui,
                onStartWork = driverViewModel::startWork,
                onPauseWork = driverViewModel::pauseWork,
                onResumeWork = driverViewModel::resumeWork,
                onFinishWork = driverViewModel::finishWork,
                foregroundLocationGranted = foregroundLocationGranted,
                onRequestTrackingPermission = ::requestDriverTrackingPermission,
                onLocateDriver = { onLocationFound ->
                    if (!foregroundLocationGranted) {
                        GpsDiagnosticLog.recordEvent(context, "gps", "driver_locate_pressed", "permission=false; requesting_permission=true")
                        requestDriverTrackingPermission()
                    } else {
                        GpsDiagnosticLog.recordEvent(context, "gps", "driver_locate_pressed", "permission=true; requesting_fresh_fix=true")
                        driverLocationProvider.currentDisplayLocationSample { sample ->
                            GpsDiagnosticLog.recordEvent(context, "gps", "driver_locate_result", "fix_present=${sample != null}; provider=${sample?.provider}")
                            if (sample != null) {
                                driverViewModel.updateOwnDisplayLocation(sample.point, sample.accuracyMeters, sample)
                                onLocationFound()
                            }
                        }
                    }
                },
                driverLocationProvider = driverLocationProvider,
                driverLocation = driverLocation,
                onDriverLocationChanged = { driverViewModel.updateOwnDisplayLocation(it, ui.ownDisplayLocationAccuracyMeters) },
                onDriverLocationSample = { sample ->
                    driverViewModel.updateOwnDisplayLocation(sample.point, sample.accuracyMeters, sample)
                },
                driverLocationAccuracyMeters = driverLocationAccuracyMeters,
                onDriverLocationAccuracyChanged = driverViewModel::updateOwnDisplayLocationAccuracy,
                modifier = Modifier.padding(padding),
            )
            DriverTab.STATS -> DriverStatisticsRealScreen(modifier = Modifier.padding(padding))
            DriverTab.PROFILE -> DriverProfileRealScreen(
                currentLanguageTag = state.languageTag,
                onLanguageSelected = onLanguageSelected,
                onLogout = onLogout,
                modifier = Modifier.padding(padding),
            )
        }
    }
}


private fun russianPeopleWord(count: Int): String {
    val lastTwo = count % 100
    val last = count % 10
    return when {
        lastTwo in 11..14 -> "человек"
        last == 1 -> "человек"
        last in 2..4 -> "человека"
        else -> "человек"
    }
}

private fun distanceBetweenMeters(a: GeoPoint, b: GeoPoint): Double {
    val earthRadius = 6_371_000.0
    val dLat = Math.toRadians(b.latitude - a.latitude)
    val dLon = Math.toRadians(b.longitude - a.longitude)
    val lat1 = Math.toRadians(a.latitude)
    val lat2 = Math.toRadians(b.latitude)
    val h = kotlin.math.sin(dLat / 2) * kotlin.math.sin(dLat / 2) +
        kotlin.math.cos(lat1) * kotlin.math.cos(lat2) *
        kotlin.math.sin(dLon / 2) * kotlin.math.sin(dLon / 2)
    return 2.0 * earthRadius * kotlin.math.asin(kotlin.math.sqrt(h.coerceIn(0.0, 1.0)))
}

private enum class DriverTab { HOME, STATS, PROFILE }

@Composable
private fun DriverHomeScreen(
    ui: DriverUiState,
    onStartWork: () -> Unit,
    onPauseWork: () -> Unit,
    onResumeWork: () -> Unit,
    onFinishWork: () -> Unit,
    foregroundLocationGranted: Boolean,
    onRequestTrackingPermission: () -> Unit,
    onLocateDriver: (onLocationFound: () -> Unit) -> Unit,
    driverLocationProvider: AndroidLocationProvider,
    driverLocation: GeoPoint?,
    onDriverLocationChanged: (GeoPoint?) -> Unit,
    onDriverLocationSample: (LocationSample) -> Unit,
    driverLocationAccuracyMeters: Double?,
    onDriverLocationAccuracyChanged: (Double?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val darkMode = LocalSafarDarkMode.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var timerPanelExpanded by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val timerPrefs = remember(context) { context.getSharedPreferences("safar_driver_trip_timer", android.content.Context.MODE_PRIVATE) }
    var tripTimerEnabled by rememberSaveable { mutableStateOf(timerPrefs.getBoolean("enabled", false)) }
    var tripTimerDurationMinutes by rememberSaveable { mutableStateOf(timerPrefs.getInt("duration_minutes", 50).coerceIn(1, 240)) }
    var tripTimerDeadlineMs by rememberSaveable { mutableLongStateOf(timerPrefs.getLong("deadline_ms", 0L)) }
    var tripTimerPausedRemainingMs by rememberSaveable { mutableLongStateOf(timerPrefs.getLong("paused_remaining_ms", 0L)) }
    var tripTimerDialogOpen by rememberSaveable { mutableStateOf(false) }
    var tripTimerInput by rememberSaveable { mutableStateOf(tripTimerDurationMinutes.toString()) }
    var tripTimerAlertedDeadline by rememberSaveable { mutableLongStateOf(0L) }

    LaunchedEffect(ui.workSession?.id, ui.workSession?.status) {
        // Start the trip countdown only after the backend confirms an active
        // work session. Starting it optimistically made the timer run while the
        // session request could fail, leaving the Start button visible.
        if (ui.workSession?.status == WorkSessionStatus.ACTIVE &&
            !tripTimerEnabled && tripTimerDeadlineMs <= 0L
        ) {
            tripTimerDeadlineMs = System.currentTimeMillis() + tripTimerDurationMinutes * 60_000L
            tripTimerEnabled = true
            tripTimerAlertedDeadline = 0L
            tripTimerPausedRemainingMs = 0L
            timerPrefs.edit()
                .putBoolean("enabled", true)
                .putLong("deadline_ms", tripTimerDeadlineMs)
                .putLong("paused_remaining_ms", 0L)
                .apply()
        }
        while (ui.workSession?.status == WorkSessionStatus.ACTIVE) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }

    LaunchedEffect(tripTimerEnabled, tripTimerDeadlineMs) {
        while (tripTimerEnabled && tripTimerDeadlineMs > 0L) {
            now = System.currentTimeMillis()
            val remaining = tripTimerDeadlineMs - now
            if (remaining <= 0L && tripTimerAlertedDeadline != tripTimerDeadlineMs) {
                tripTimerAlertedDeadline = tripTimerDeadlineMs
                tripTimerEnabled = false
                timerPrefs.edit().putBoolean("enabled", false).apply()
                runCatching {
                    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        (context.getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                    } else {
                        @Suppress("DEPRECATION")
                        context.getSystemService(android.content.Context.VIBRATOR_SERVICE) as Vibrator
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 250, 900), -1))
                    else @Suppress("DEPRECATION") vibrator.vibrate(longArrayOf(0, 500, 250, 500, 250, 900), -1)
                    val alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    alarm?.let { RingtoneManager.getRingtone(context, it)?.play() }
                }
            }
            delay(1000L)
        }
    }

    val session = ui.workSession
    val status = session?.status ?: WorkSessionStatus.NOT_STARTED
    val routeNumber = ui.selectedRoute?.number ?: stringResource(R.string.route_not_selected)
    val elapsed = session?.let { WorkSessionTimer.elapsedWorkSeconds(it, now) } ?: 0L

    // Null means the compass has not produced a measured angle yet. Keep this
    // nullable for publishing so a placeholder north angle is never sent to Supabase.
    var driverHeadingDegrees by remember { mutableStateOf<Float?>(null) }
    var driverLocateRequestId by remember { mutableLongStateOf(0L) }
    var passengerFocusPoint by remember { mutableStateOf<GeoPoint?>(null) }
    var passengerFocusRequestId by remember { mutableLongStateOf(0L) }

    // Compass sensors do not require location permission. Keep the driver's
    // direction sector alive independently from GPS permission/state so it cannot
    // silently disappear when Android refreshes the permission state.
    LaunchedEffect(driverLocationProvider) {
        while (true) {
            try {
                driverLocationProvider.headingDegrees().collect { degrees ->
                    driverHeadingDegrees = degrees
                }
                android.util.Log.w("SafarDriverHeading", "Compass stream ended; retrying")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("SafarDriverHeading", "Compass stream failed; retrying", error)
            }
            delay(1_000L)
        }
    }

    LaunchedEffect(foregroundLocationGranted) {
        GpsDiagnosticLog.recordEnvironment(context, "driver_permission_state_change")
        GpsDiagnosticLog.recordEvent(context, "gps", "driver_permission_state", "foreground_location_granted=$foregroundLocationGranted")
        if (!foregroundLocationGranted) {
            onDriverLocationChanged(null)
            onDriverLocationAccuracyChanged(null)
            return@LaunchedEffect
        }

        // DriverHomeScreen is removed from composition when the user opens
        // another tab. Re-seed from a cached fix, then actively request a fresh
        // one if Android has no recent cache; the shared stream may take a few
        // seconds to produce its next callback after the screen is restored.
        driverLocationProvider.lastKnownDisplayLocation { cachedPoint ->
            GpsDiagnosticLog.recordEvent(context, "gps", "driver_last_known_result", "fix_present=${cachedPoint != null}")
            if (cachedPoint != null) {
                onDriverLocationChanged(cachedPoint)
            } else {
                driverLocationProvider.currentDisplayLocationSample { freshSample ->
                    GpsDiagnosticLog.recordEvent(context, "gps", "driver_initial_one_shot_result", "fix_present=${freshSample != null}; provider=${freshSample?.provider}")
                    if (freshSample != null) {
                        onDriverLocationSample(freshSample)
                    }
                }
            }
        }

        while (true) {
            try {
                // The local blue dot has its own display filter. The foreground
                // service still publishes the stricter tracking stream.
                driverLocationProvider.displayLocationSamples().collect { sample ->
                    onDriverLocationSample(sample)
                }
                android.util.Log.w("SafarDriverLocation", "Location stream ended; retrying")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                GpsDiagnosticLog.recordEvent(context, "gps", "driver_location_collection_failed", "class=${error.javaClass.name}; message=${error.message}")
                android.util.Log.w("SafarDriverLocation", "Location stream failed; retrying", error)
            }
            delay(1_000L)
        }
    }

    // A callback stream can stay active without ever producing its first fix
    // on a fresh device (cold GPS, approximate-only permission, or Play Services
    // startup). Retry one-shot Android fixes until the local marker is seeded.
    LaunchedEffect(foregroundLocationGranted, driverLocation == null) {
        if (!foregroundLocationGranted || driverLocation != null) return@LaunchedEffect
        while (driverLocation == null && hasForegroundLocationPermission(context)) {
            driverLocationProvider.currentDisplayLocationSample { sample ->
                if (sample != null) {
                    onDriverLocationSample(sample)
                }
            }
            delay(15_000L)
        }
    }

    val statusText = when (status) {
        WorkSessionStatus.NOT_STARTED -> stringResource(R.string.work_not_started)
        WorkSessionStatus.ACTIVE -> stringResource(R.string.work_active)
        WorkSessionStatus.PAUSED -> stringResource(R.string.work_paused)
        WorkSessionStatus.COMPLETED -> stringResource(R.string.work_finished)
    }
    val statusColor = if (status == WorkSessionStatus.ACTIVE) Success else Muted
    val distanceMeters = (session?.distanceMeters ?: 0.0).toLong().coerceAtLeast(0L)
    val formattedDistanceMeters = "%,d м".format(java.util.Locale("ru", "RU"), distanceMeters)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // The map is the primary surface of the driver home screen. There is
        // intentionally no parent verticalScroll here, so drag gestures reach
        // MapLibre instead of scrolling the whole page.
        PassengerMapView(
            route = ui.selectedRoute,
            passengerLocation = driverLocation,
            locationAccuracyMeters = driverLocationAccuracyMeters,
            locationDeviceType = "driver",
            locationRawSampleId = ui.ownDisplayRawSampleId,
            locationFilterDecisionId = ui.ownDisplayFilterDecisionId,
            locationFilterInstanceId = ui.ownDisplayFilterInstanceId,
            locationFilterKind = ui.ownDisplayFilterKind,
            locationCoordinateSourceSampleId = ui.ownDisplayCoordinateSourceSampleId,
            // Keep the direction sector visible while the compass initializes.
            // Actual measured readings replace this temporary north fallback.
            headingDegrees = driverHeadingDegrees ?: 0f,
            locationPermissionGranted = foregroundLocationGranted,
            locateRequestId = driverLocateRequestId,
            onLocateUser = { onLocateDriver { driverLocateRequestId += 1L } },
            locateControlSymbol = "locate",
            vehicleLocations = ui.activeVehicles
                .filter { vehicle ->
                    vehicle.id != ui.driver?.vehicleId &&
                        // A driver's own database vehicle can also appear in the
                        // shared active-vehicle snapshot (especially with two devices).
                        // Never draw a bus icon over this phone's blue user marker.
                        (driverLocation?.let { userPoint ->
                            vehicle.currentLocation?.let { vehiclePoint ->
                                distanceBetweenMeters(
                                    userPoint,
                                    GeoPoint(vehiclePoint.latitude, vehiclePoint.longitude),
                                ) > 12.0
                            }
                        } ?: true)
                }
                .mapNotNull { vehicle -> vehicle.currentLocation?.let { vehicle to it } },
            passengerLocations = ui.passengerLocations,
            focusPoint = passengerFocusPoint,
            focusPointRequestId = passengerFocusRequestId,
            routeOpacity = 0.78f,
            modifier = Modifier.fillMaxSize(),
        )

        if (tripTimerDialogOpen) {
            AlertDialog(
                onDismissRequest = { tripTimerDialogOpen = false },
                title = { Text("Настройка таймера рейса") },
                text = {
                    OutlinedTextField(
                        value = tripTimerInput,
                        onValueChange = { value -> tripTimerInput = value.filter(Char::isDigit).take(3) },
                        label = { Text("Минуты (1–240)") },
                        singleLine = true,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val minutes = tripTimerInput.toIntOrNull()?.coerceIn(1, 240) ?: 50
                        tripTimerDurationMinutes = minutes
                        tripTimerInput = minutes.toString()
                        timerPrefs.edit().putInt("duration_minutes", minutes).apply()
                        tripTimerEnabled = false
                        tripTimerDeadlineMs = 0L
                        timerPrefs.edit().putBoolean("enabled", false).putLong("deadline_ms", 0L).apply()
                        tripTimerDialogOpen = false
                    }) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { tripTimerDialogOpen = false }) { Text("Отмена") } },
            )
        }

        if (ui.passengerLocations.isNotEmpty()) {
            Surface(
                onClick = {
                    val origin = driverLocation
                    val nearestPassenger = origin?.let { driverPoint ->
                        ui.passengerLocations.minByOrNull { passenger ->
                            distanceBetweenMeters(driverPoint, GeoPoint(passenger.latitude, passenger.longitude))
                        }
                    }
                    if (nearestPassenger != null) {
                        passengerFocusPoint = GeoPoint(nearestPassenger.latitude, nearestPassenger.longitude)
                        passengerFocusRequestId += 1L
                    }
                },
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Ожидают вас: ${ui.passengerLocations.size} ${russianPeopleWord(ui.passengerLocations.size)}",
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                    SafarGlyph(Glyph.LOCATE, SafarBlue, 18.dp)
                }
            }
        }

        if (!foregroundLocationGranted) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = if (ui.passengerLocations.isNotEmpty()) 56.dp else 8.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 3.dp,
            ) {
                Row(
                    modifier = Modifier
                        .clickable { onRequestTrackingPermission() }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SafarGlyph(Glyph.PIN, Muted, 20.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(
                        stringResource(R.string.location_permission_needed),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        // Collapsible work-session panel keeps the map usable on smaller screens.
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = if (timerPanelExpanded) 12.dp else 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = if (status == WorkSessionStatus.ACTIVE) Success else Muted,
                    ) {
                        Box(Modifier.size(9.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(statusText, color = statusColor, fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
                    Surface(onClick = { timerPanelExpanded = !timerPanelExpanded }, shape = CircleShape,
                        color = if (darkMode) Color(0xFF29364A) else SoftBlue) {
                        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                            Text(if (timerPanelExpanded) "↓" else "↑",
                                color = if (darkMode) Color(0xFFBBD2FF) else SafarBlue, fontSize = 18.sp,
                                lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                if (timerPanelExpanded) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = Border)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.35f)) {
                            Text("Таймер рейса", color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            val remainingMs = when {
                                tripTimerEnabled -> (tripTimerDeadlineMs - now).coerceAtLeast(0L)
                                tripTimerPausedRemainingMs > 0L -> tripTimerPausedRemainingMs
                                else -> tripTimerDurationMinutes * 60_000L
                            }
                            Text(
                                formatDuration(remainingMs / 1000L),
                                modifier = Modifier.clickable {
                                    tripTimerInput = tripTimerDurationMinutes.toString()
                                    tripTimerDialogOpen = true
                                },
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 30.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        Column(Modifier.weight(0.8f)) {
                            Text(stringResource(R.string.work_distance), color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            Text(formattedDistanceMeters, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        Column(Modifier.weight(0.65f)) {
                            Text(stringResource(R.string.work_route), color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            Text(routeNumber, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    when (status) {
                        WorkSessionStatus.NOT_STARTED, WorkSessionStatus.COMPLETED ->
                            PrimaryActionButton(if (status == WorkSessionStatus.COMPLETED) stringResource(R.string.start_new_work) else stringResource(R.string.start_work),
                                Glyph.PLAY, enabled = !ui.actionInProgress && ui.driver != null) {
                                // Backend session state controls the button and timer.
                                // Do not start a local countdown before startWork succeeds.
                                onStartWork()
                            }
                        WorkSessionStatus.ACTIVE -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryActionButton(stringResource(R.string.pause_work), Glyph.PAUSE, Modifier.weight(1f), enabled = !ui.actionInProgress && ui.driver != null) {
                                tripTimerPausedRemainingMs = (tripTimerDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
                                tripTimerEnabled = false
                                timerPrefs.edit().putBoolean("enabled", false).putLong("paused_remaining_ms", tripTimerPausedRemainingMs).apply()
                                onPauseWork()
                            }
                            PrimaryActionButton(stringResource(R.string.finish_work), Glyph.CHECK, Modifier.weight(1f), enabled = !ui.actionInProgress && ui.driver != null) {
                                tripTimerEnabled = false
                                tripTimerPausedRemainingMs = 0L
                                tripTimerDeadlineMs = 0L
                                timerPrefs.edit().putBoolean("enabled", false).putLong("deadline_ms", 0L).putLong("paused_remaining_ms", 0L).apply()
                                onFinishWork()
                            }
                        }
                        WorkSessionStatus.PAUSED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryActionButton(stringResource(R.string.continue_work), Glyph.PLAY, Modifier.weight(1f), enabled = !ui.actionInProgress && ui.driver != null) {
                                val remaining = tripTimerPausedRemainingMs.takeIf { it > 0L } ?: tripTimerDurationMinutes * 60_000L
                                tripTimerDeadlineMs = System.currentTimeMillis() + remaining
                                tripTimerEnabled = true
                                tripTimerPausedRemainingMs = 0L
                                timerPrefs.edit().putBoolean("enabled", true).putLong("deadline_ms", tripTimerDeadlineMs).putLong("paused_remaining_ms", 0L).apply()
                                onResumeWork()
                            }
                            SecondaryActionButton(stringResource(R.string.finish_work), Glyph.CHECK, Modifier.weight(1f), enabled = !ui.actionInProgress && ui.driver != null) {
                                tripTimerEnabled = false
                                tripTimerPausedRemainingMs = 0L
                                tripTimerDeadlineMs = 0L
                                timerPrefs.edit().putBoolean("enabled", false).putLong("deadline_ms", 0L).putLong("paused_remaining_ms", 0L).apply()
                                onFinishWork()
                            }
                        }
                    }
                    ui.error?.let { errorMessage ->
                        Spacer(Modifier.height(6.dp))
                        Text(errorMessage, color = Danger,
                            style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth(),
                            maxLines = 3, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatMini(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(value, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}


private fun hasForegroundLocationPermission(context: android.content.Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun formatDuration(totalSeconds: Long): String {
    val safeSeconds = totalSeconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3600
    val minutes = (safeSeconds % 3600) / 60
    val seconds = safeSeconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, seconds)
}


@Composable
private fun DriverStatisticsScreen(modifier: Modifier = Modifier) {
    var period by remember { mutableStateOf(0) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(18.dp))
        Text(
            stringResource(R.string.statistics_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Spacer(Modifier.height(14.dp))
        SegmentedControl(
            labels = listOf(
                stringResource(R.string.period_7_days),
                stringResource(R.string.period_30_days),
                stringResource(R.string.period_all),
            ),
            selected = period,
            onSelected = { period = it },
        )
        Spacer(Modifier.height(16.dp))

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 380.dp
            if (compact) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DriverSummaryCard(
                        title = "Время работы",
                        value = "28 ч 15 мин",
                        compact = true,
                    )
                    DriverSummaryCard(
                        title = "Пройденное расстояние",
                        value = "412 км",
                        compact = true,
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DriverSummaryCard(
                        title = "Время работы",
                        value = "28 ч 15 мин",
                        modifier = Modifier.weight(1f),
                        compact = false,
                    )
                    DriverSummaryCard(
                        title = "Пройденное расстояние",
                        value = "412 км",
                        modifier = Modifier.weight(1f),
                        compact = false,
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.by_days),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        val days = listOf(
            "Сегодня" to ("5 ч 20 мин" to "78 км"),
            "Вчера" to ("4 ч 10 мин" to "62 км"),
            "3 сент." to ("6 ч 45 мин" to "98 км"),
            "2 сент." to ("3 ч 30 мин" to "50 км"),
            "1 сент." to ("4 ч 30 мин" to "68 км"),
            "31 авг." to ("4 ч 00 мин" to "56 км"),
            "30 авг." to ("2 ч 55 мин" to "40 км"),
        )
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
            Column {
                days.forEachIndexed { index, (day, values) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            day,
                            Modifier.weight(1.05f),
                            color = Muted,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                        )
                        Row(
                            Modifier.weight(1.15f),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SafarGlyph(Glyph.CLOCK, SafarBlue, 18.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                values.first,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                            )
                        }
                        Row(
                            Modifier.weight(.8f),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SafarGlyph(Glyph.ROUTE, SafarBlue, 18.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                values.second,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                            )
                        }
                    }
                    if (index != days.lastIndex) HorizontalDivider(color = Border)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DriverSummaryCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    compact: Boolean,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFFF0ECF2),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 13.dp else 16.dp)) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                maxLines = if (compact) 1 else 2,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                value,
                color = MaterialTheme.colorScheme.onSurface,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun SegmentedControl(labels: List<String>, selected: Int, onSelected: (Int) -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = if (LocalSafarDarkMode.current) Color(0xFF252B35) else Color(0xFFEFF3F9)) {
        Row(Modifier.padding(3.dp)) {
            labels.forEachIndexed { index, label ->
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelected(index) },
                    shape = RoundedCornerShape(13.dp),
                    color = if (index == selected) SafarBlue else Color.Transparent,
                ) {
                    Text(
                        label,
                        Modifier.padding(horizontal = 2.dp, vertical = 10.dp),
                        textAlign = TextAlign.Center,
                        color = if (index == selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DriverProfileScreen(state: OnboardingState, route: Route?, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.profile_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.profile_subtitle), color = Muted)
            }
            Surface(shape = RoundedCornerShape(14.dp), color = SoftBlue) {
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { SafarGlyph(Glyph.SETTINGS, SafarBlue, 23.dp) }
            }
        }
        Spacer(Modifier.height(18.dp))
        ProfileHeader(name = state.name.ifBlank { stringResource(R.string.user_default_name) }, phone = state.phone)
        Spacer(Modifier.height(12.dp))
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
            Column {
                DriverProfileRow(Glyph.BUS, stringResource(R.string.vehicle_label), state.vehicleIdentifier.ifBlank { "—" })
                HorizontalDivider(color = Border)
                DriverProfileRow(Glyph.ROUTE, stringResource(R.string.route_label), route?.number ?: stringResource(R.string.route_not_selected))
            }
        }
        Spacer(Modifier.height(12.dp))
        ProfileMenuCard(
            listOf(
                ProfileRow(Glyph.PERSON, stringResource(R.string.edit_profile)),
                ProfileRow(Glyph.BELL, stringResource(R.string.notifications)),
                ProfileRow(Glyph.LANGUAGE, stringResource(R.string.language_label), state.languageTag.uppercase()),
                ProfileRow(Glyph.HELP, stringResource(R.string.help)),
                ProfileRow(Glyph.INFO, stringResource(R.string.about_app), "v0.1.0"),
            ),
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {},
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = DangerSoft, contentColor = Danger),
        ) {
            SafarGlyph(Glyph.LOGOUT, Danger, 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.logout), fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DriverProfileRow(glyph: Glyph, title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        SafarGlyph(glyph, SafarBlue, 22.dp)
        Spacer(Modifier.width(16.dp))
        Text(title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = Muted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(8.dp))
        SafarGlyph(Glyph.CHEVRON, Muted, 20.dp)
    }
}

@Composable
private fun PrimaryActionButton(
    text: String,
    glyph: Glyph,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = SafarBlue, contentColor = MaterialTheme.colorScheme.surface),
    ) {
        SafarGlyph(glyph, MaterialTheme.colorScheme.surface, 21.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SecondaryActionButton(
    text: String,
    glyph: Glyph,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = SafarBlue),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        SafarGlyph(glyph, SafarBlue, 21.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun EmptyState(glyph: Glyph, title: String, subtitle: String) {
    Column(
        Modifier.fillMaxSize().padding(bottom = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = if (LocalSafarDarkMode.current) Color(0xFF25354B) else SoftBlue,
        ) {
            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) { SafarGlyph(glyph, SafarBlue, 36.dp) }
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 30.dp))
    }
}

internal enum class Glyph { MAP, STAR, STAR_FILLED, PERSON, HOME, STATS, SEARCH, PIN, LOCATE, NAVIGATION_ARROW, LOCATE_AIRCRAFT, BUS, CHEVRON, BACK, PLUS, CLOCK, ROUTE, SETTINGS, BELL, LANGUAGE, HELP, INFO, LOGOUT, PLAY, PAUSE, CHECK, SHIELD, MOON, SUN }

@Composable
private fun SafarBottomBar(
    selected: Int,
    labels: List<String>,
    glyphs: List<Glyph>,
    onSelected: (Int) -> Unit,
) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        windowInsets = WindowInsets.navigationBars,
    ) {
        labels.forEachIndexed { index, label ->
            NavigationBarItem(
                selected = selected == index,
                onClick = { onSelected(index) },
                icon = { SafarGlyph(glyphs[index], if (selected == index) SafarBlue else Color(0xFF8B98AD), 24.dp) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = SafarBlue,
                    selectedTextColor = SafarBlue,
                    indicatorColor = if (LocalSafarDarkMode.current) Color(0xFF29364A) else SoftBlue,
                    unselectedIconColor = Color(0xFF8B98AD),
                    unselectedTextColor = Color(0xFF8B98AD),
                ),
            )
        }
    }
}

@Composable
private fun RoundIconButton(glyph: Glyph, onClick: () -> Unit, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Surface(
        modifier = Modifier.size(46.dp).clickable(onClick = onClick),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            SafarGlyph(glyph, tint, 23.dp)
        }
    }
}

@Composable
internal fun SafarGlyph(glyph: Glyph, tint: Color, size: androidx.compose.ui.unit.Dp) {
    val stroke = Stroke(width = with(LocalDensity.current) { 1.9.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2
        val cy = h / 2
        when (glyph) {
            Glyph.STAR, Glyph.STAR_FILLED -> {
                val path = Path()
                for (i in 0..9) {
                    val angle = (-90 + i * 36) * Math.PI / 180
                    val r = if (i % 2 == 0) w * .43f else w * .19f
                    val p = Offset(cx + (r * kotlin.math.cos(angle)).toFloat(), cy + (r * kotlin.math.sin(angle)).toFloat())
                    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                path.close()
                if (glyph == Glyph.STAR_FILLED) drawPath(path, tint) else drawPath(path, tint, style = stroke)
            }
            Glyph.PERSON -> {
                drawCircle(tint, w * .16f, Offset(cx, h * .30f))
                drawArc(tint, 200f, 140f, false, Offset(w*.20f,h*.48f), Size(w*.60f,h*.42f), style=stroke)
            }
            Glyph.HOME -> {
                val p = Path().apply { moveTo(w*.16f,h*.48f); lineTo(cx,h*.16f); lineTo(w*.84f,h*.48f); lineTo(w*.76f,h*.48f); lineTo(w*.76f,h*.84f); lineTo(w*.56f,h*.84f); lineTo(w*.56f,h*.62f); lineTo(w*.44f,h*.62f); lineTo(w*.44f,h*.84f); lineTo(w*.24f,h*.84f); lineTo(w*.24f,h*.48f); close() }
                drawPath(p, tint, style = stroke)
            }
            Glyph.MAP -> {
                drawRect(tint, Offset(w*.10f,h*.16f), Size(w*.26f,h*.68f), style=stroke)
                drawRect(tint, Offset(w*.37f,h*.16f), Size(w*.26f,h*.68f), style=stroke)
                drawRect(tint, Offset(w*.64f,h*.16f), Size(w*.26f,h*.68f), style=stroke)
            }
            Glyph.STATS -> {
                drawLine(tint, Offset(w*.18f,h*.82f), Offset(w*.82f,h*.82f), stroke.width)
                drawLine(tint, Offset(w*.25f,h*.68f), Offset(w*.25f,h*.40f), stroke.width)
                drawLine(tint, Offset(w*.48f,h*.68f), Offset(w*.48f,h*.26f), stroke.width)
                drawLine(tint, Offset(w*.71f,h*.68f), Offset(w*.71f,h*.50f), stroke.width)
            }
            Glyph.SEARCH -> {
                drawCircle(tint, w*.31f, Offset(w*.43f,h*.43f), style=stroke)
                drawLine(tint, Offset(w*.66f,h*.66f), Offset(w*.86f,h*.86f), stroke.width)
            }
            Glyph.PIN -> {
                val p = Path().apply { moveTo(cx,h*.88f); cubicTo(w*.12f,h*.55f,w*.24f,h*.18f,cx,h*.18f); cubicTo(w*.76f,h*.18f,w*.88f,h*.55f,cx,h*.88f); close() }
                drawPath(p, tint, style=stroke)
                drawCircle(tint,w*.10f,Offset(cx,h*.42f),style=stroke)
            }
            Glyph.LOCATE -> {
                drawCircle(tint,w*.25f,Offset(cx,cy),style=stroke)
                drawLine(tint,Offset(cx,0f),Offset(cx,h*.20f),stroke.width)
                drawLine(tint,Offset(cx,h*.80f),Offset(cx,h),stroke.width)
                drawLine(tint,Offset(0f,cy),Offset(w*.20f,cy),stroke.width)
                drawLine(tint,Offset(w*.80f,cy),Offset(w,cy),stroke.width)
            }
            Glyph.NAVIGATION_ARROW -> {
                val p = Path().apply {
                    moveTo(w * .82f, h * .12f)
                    lineTo(w * .60f, h * .86f)
                    lineTo(w * .49f, h * .59f)
                    lineTo(w * .14f, h * .48f)
                    close()
                }
                drawPath(p, tint)
            }
            Glyph.LOCATE_AIRCRAFT -> {
                val p = Path().apply {
                    moveTo(w * .88f, h * .10f)
                    lineTo(w * .18f, h * .40f)
                    quadraticTo(w * .10f, h * .44f, w * .20f, h * .49f)
                    lineTo(w * .48f, h * .55f)
                    lineTo(w * .55f, h * .83f)
                    quadraticTo(w * .58f, h * .93f, w * .64f, h * .84f)
                    close()
                }
                drawPath(p, tint)
            }
            Glyph.BUS -> {
                drawRoundRect(tint, Offset(w*.20f,h*.18f), Size(w*.60f,h*.62f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w*.10f, w*.10f), style=stroke)
                drawLine(tint,Offset(w*.24f,h*.52f),Offset(w*.76f,h*.52f),stroke.width)
                drawCircle(tint,w*.07f,Offset(w*.34f,h*.84f))
                drawCircle(tint,w*.07f,Offset(w*.66f,h*.84f))
                drawLine(tint,Offset(w*.34f,h*.28f),Offset(w*.34f,h*.42f),stroke.width)
                drawLine(tint,Offset(w*.66f,h*.28f),Offset(w*.66f,h*.42f),stroke.width)
            }
            Glyph.CHEVRON -> {
                drawLine(tint,Offset(w*.38f,h*.25f),Offset(w*.65f,cy),stroke.width)
                drawLine(tint,Offset(w*.65f,cy),Offset(w*.38f,h*.75f),stroke.width)
            }
            Glyph.BACK -> {
                drawLine(tint,Offset(w*.70f,cy),Offset(w*.30f,cy),stroke.width)
                drawLine(tint,Offset(w*.30f,cy),Offset(w*.50f,h*.30f),stroke.width)
                drawLine(tint,Offset(w*.30f,cy),Offset(w*.50f,h*.70f),stroke.width)
            }
            Glyph.PLUS -> {
                drawLine(tint, Offset(cx, h*.24f), Offset(cx, h*.76f), stroke.width)
                drawLine(tint, Offset(w*.24f, cy), Offset(w*.76f, cy), stroke.width)
            }
            Glyph.CLOCK -> {
                drawCircle(tint,w*.34f,Offset(cx,cy),style=stroke)
                drawLine(tint,Offset(cx,cy),Offset(cx,h*.30f),stroke.width)
                drawLine(tint,Offset(cx,cy),Offset(w*.67f,h*.58f),stroke.width)
            }
            Glyph.ROUTE -> {
                drawCircle(tint,w*.10f,Offset(w*.24f,h*.32f),style=stroke)
                drawCircle(tint,w*.10f,Offset(w*.74f,h*.68f),style=stroke)
                val p=Path().apply{moveTo(w*.31f,h*.35f);cubicTo(w*.45f,h*.05f,w*.55f,h*.95f,w*.67f,h*.66f)}
                drawPath(p,tint,style=stroke)
            }
            Glyph.SUN -> {
                drawCircle(tint, w * .24f, Offset(cx, cy), style = stroke)
                for (i in 0 until 8) {
                    val angle = i * Math.PI / 4
                    val inner = w * .34f
                    val outer = w * .46f
                    drawLine(
                        tint,
                        Offset(cx + (inner * kotlin.math.cos(angle)).toFloat(), cy + (inner * kotlin.math.sin(angle)).toFloat()),
                        Offset(cx + (outer * kotlin.math.cos(angle)).toFloat(), cy + (outer * kotlin.math.sin(angle)).toFloat()),
                        stroke.width,
                    )
                }
            }
            Glyph.MOON -> {
                // Draw a clean crescent using two smooth stroked curves.
                val outer = Path().apply {
                    moveTo(w * .72f, h * .16f)
                    cubicTo(w * .43f, h * .02f, w * .15f, h * .24f, w * .15f, h * .50f)
                    cubicTo(w * .15f, h * .77f, w * .43f, h * .98f, w * .72f, h * .84f)
                }
                val inner = Path().apply {
                    moveTo(w * .53f, h * .25f)
                    cubicTo(w * .39f, h * .34f, w * .39f, h * .64f, w * .59f, h * .75f)
                    cubicTo(w * .48f, h * .75f, w * .34f, h * .66f, w * .32f, h * .51f)
                    cubicTo(w * .30f, h * .38f, w * .39f, h * .27f, w * .53f, h * .25f)
                }
                drawPath(outer, tint, style = stroke)
                drawPath(inner, tint, style = stroke)
            }
            Glyph.SETTINGS -> {
                drawCircle(tint,w*.27f,Offset(cx,cy),style=stroke)
                for (i in 0 until 8) {
                    val a=i*Math.PI/4
                    val x1=cx+(w*.35f*kotlin.math.cos(a)).toFloat()
                    val y1=cy+(w*.35f*kotlin.math.sin(a)).toFloat()
                    val x2=cx+(w*.46f*kotlin.math.cos(a)).toFloat()
                    val y2=cy+(w*.46f*kotlin.math.sin(a)).toFloat()
                    drawLine(tint,Offset(x1,y1),Offset(x2,y2),stroke.width)
                }
            }
            Glyph.BELL -> {
                drawArc(tint,180f,180f,false,Offset(w*.24f,h*.15f),Size(w*.52f,h*.62f),style=stroke)
                drawLine(tint,Offset(w*.24f,h*.47f),Offset(w*.24f,h*.68f),stroke.width)
                drawLine(tint,Offset(w*.76f,h*.47f),Offset(w*.76f,h*.68f),stroke.width)
                drawLine(tint,Offset(w*.20f,h*.68f),Offset(w*.80f,h*.68f),stroke.width)
                drawCircle(tint,w*.05f,Offset(cx,h*.80f))
            }
            Glyph.LANGUAGE -> {
                drawCircle(tint,w*.35f,Offset(cx,cy),style=stroke)
                drawOval(tint,Offset(w*.32f,h*.15f),Size(w*.36f,h*.70f),style=stroke)
                drawLine(tint,Offset(w*.15f,cy),Offset(w*.85f,cy),stroke.width)
            }
            Glyph.HELP -> {
                drawCircle(tint,w*.37f,Offset(cx,cy),style=stroke)
                drawArc(tint,205f,125f,false,Offset(w*.35f,h*.28f),Size(w*.30f,h*.28f),style=stroke)
                drawCircle(tint,w*.04f,Offset(cx,h*.75f))
            }
            Glyph.INFO -> {
                drawCircle(tint,w*.37f,Offset(cx,cy),style=stroke)
                drawCircle(tint,w*.05f,Offset(cx,h*.32f))
                drawLine(tint,Offset(cx,h*.45f),Offset(cx,h*.72f),stroke.width)
            }
            Glyph.LOGOUT -> {
                drawLine(tint,Offset(w*.44f,h*.20f),Offset(w*.44f,h*.80f),stroke.width)
                drawLine(tint,Offset(w*.44f,h*.50f),Offset(w*.78f,h*.50f),stroke.width)
                drawLine(tint,Offset(w*.78f,h*.50f),Offset(w*.62f,h*.34f),stroke.width)
                drawLine(tint,Offset(w*.78f,h*.50f),Offset(w*.62f,h*.66f),stroke.width)
                drawArc(tint,90f,180f,false,Offset(w*.14f,h*.20f),Size(w*.48f,h*.60f),style=stroke)
            }
            Glyph.PLAY -> {
                val p=Path().apply{moveTo(w*.34f,h*.22f);lineTo(w*.74f,cy);lineTo(w*.34f,h*.78f);close()}
                drawPath(p,tint)
            }
            Glyph.PAUSE -> {
                drawRoundRect(tint,Offset(w*.28f,h*.22f),Size(w*.14f,h*.56f),cornerRadius = androidx.compose.ui.geometry.CornerRadius(w*.03f, w*.03f))
                drawRoundRect(tint,Offset(w*.58f,h*.22f),Size(w*.14f,h*.56f),cornerRadius = androidx.compose.ui.geometry.CornerRadius(w*.03f, w*.03f))
            }
            Glyph.CHECK -> {
                drawLine(tint,Offset(w*.22f,h*.52f),Offset(w*.42f,h*.72f),stroke.width)
                drawLine(tint,Offset(w*.42f,h*.72f),Offset(w*.78f,h*.30f),stroke.width)
            }
            Glyph.SHIELD -> {
                val p=Path().apply{moveTo(cx,h*.12f);lineTo(w*.78f,h*.25f);lineTo(w*.74f,h*.62f);cubicTo(w*.65f,h*.78f,w*.52f,h*.88f,cx,h*.90f);cubicTo(w*.48f,h*.88f,w*.35f,h*.78f,w*.26f,h*.62f);lineTo(w*.22f,h*.25f);close()}
                drawPath(p,tint,style=stroke)
            }
        }
    }
}
