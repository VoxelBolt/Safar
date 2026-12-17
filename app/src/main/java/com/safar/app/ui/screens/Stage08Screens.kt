package com.safar.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safar.app.R
import com.safar.app.domain.model.Route
import com.safar.app.domain.model.UserRole
import com.safar.app.domain.model.Vehicle
import com.safar.app.ui.onboarding.OnboardingState
import com.safar.app.ui.theme.SafarBlue
import com.safar.app.ui.theme.LocalSafarDarkMode
import com.safar.app.ui.theme.LocalSetSafarDarkMode
import com.safar.app.ui.theme.SafarNavy
import com.safar.app.ui.theme.SafarWhite
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.safar.app.data.location.GpsDiagnosticLog

@Composable
fun PassengerFavoritesRealScreen(
    viewModel: FavoriteViewModel,
    onVehicleSelected: (Vehicle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by viewModel.uiState.collectAsState()
    LaunchedEffect(Unit) { viewModel.load() }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(18.dp))
        Text(
            stringResource(R.string.favorites_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.favorites_subtitle), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Color(0xFFE9EDF2), thickness = 1.dp)
        Spacer(Modifier.height(16.dp))

        when {
            ui.loading && ui.vehicles.isEmpty() -> Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) { LoadingMessage() }
            ui.error != null && ui.vehicles.isEmpty() -> Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) { ErrorMessage(onRetry = viewModel::retry) }
            ui.vehicles.isEmpty() -> Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    glyph = Glyph.STAR,
                    title = stringResource(R.string.favorites_empty_title),
                    subtitle = stringResource(R.string.favorites_empty_subtitle),
                )
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(ui.vehicles, key = { it.id }) { vehicle ->
                    FavoriteVehicleRealCard(
                        vehicle = vehicle,
                        routeNumber = ui.routeNumbers[vehicle.routeId] ?: stringResource(R.string.route_not_selected),
                        onToggle = { viewModel.toggle(vehicle) },
                        onOpen = { onVehicleSelected(vehicle) },
                    )
                }
                if (ui.error != null) {
                    item {
                        Text(
                            ui.error.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (ui.hasMore || ui.loadingMore) {
                    item {
                        TextButton(
                            onClick = viewModel::loadNextPage,
                            enabled = !ui.loadingMore,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (ui.loadingMore) CircularProgressIndicator()
                            else Text(stringResource(R.string.favorites_load_more))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PassengerProfileRealScreen(
    isDriver: Boolean,
    currentLanguageTag: String,
    onLanguageSelected: (String) -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: ProfileViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val ui by viewModel.uiState.collectAsState()
    var editOpen by remember { mutableStateOf(false) }
    var languageOpen by remember { mutableStateOf(false) }
    var themeOpen by remember { mutableStateOf(false) }
    var notificationsOpen by remember { mutableStateOf(false) }
    var notificationPermissionHelpOpen by remember { mutableStateOf(false) }
    var infoTitle by remember { mutableStateOf<String?>(null) }
    val helpInfo = stringResource(R.string.help_info)
    val aboutInfo = stringResource(R.string.about_info)
    val helpTitle = stringResource(R.string.help)
    val aboutTitle = stringResource(R.string.about_app)
    val notificationTitle = stringResource(R.string.notifications)
    val notificationsEnabledLabel = stringResource(R.string.notifications_enabled)
    val notificationsDisabledLabel = stringResource(R.string.notifications_disabled)
    val themeTitle = stringResource(R.string.theme_selection_title)
    val lightThemeLabel = stringResource(R.string.theme_light)
    val darkThemeLabel = stringResource(R.string.theme_dark)
    val languageTitle = stringResource(R.string.language_label)
    val russianLanguageLabel = stringResource(R.string.language_russian)
    val englishLanguageLabel = stringResource(R.string.language_english)
    val tajikLanguageLabel = stringResource(R.string.language_tajik)
    val cancelLabel = stringResource(R.string.cancel)
    val okLabel = stringResource(R.string.ok)
    val editProfileTitle = stringResource(R.string.edit_profile)
    val nameFieldLabel = stringResource(R.string.name_label)
    val phoneFieldLabel = stringResource(R.string.phone_label)
    val saveLabel = stringResource(R.string.save)
    val savingLabel = stringResource(R.string.saving)
    val permissionTitle = stringResource(R.string.notification_permission_title)
    val permissionMessage = stringResource(R.string.notification_permission_message)
    val openSettingsLabel = stringResource(R.string.open_settings)
    val darkMode = LocalSafarDarkMode.current
    val setDarkMode = LocalSetSafarDarkMode.current
    val context = LocalContext.current
    val profilePreferences = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences("safar_profile_settings", android.content.Context.MODE_PRIVATE)
    }
    var notificationsEnabled by remember(profilePreferences) {
        mutableStateOf(profilePreferences.getBoolean("notifications_enabled", false))
    }
    var notificationsPermissionGranted by remember(context) {
        mutableStateOf(hasNotificationPermission(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsPermissionGranted = hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsPermissionGranted = hasNotificationPermission(context)
        if (granted && notificationsPermissionGranted) {
            notificationsEnabled = true
            profilePreferences.edit().putBoolean("notifications_enabled", true).apply()
            notificationsOpen = false
        } else {
            notificationPermissionHelpOpen = true
        }
    }
    val selectNotifications: (Boolean) -> Unit = { enabled ->
        if (!enabled) {
            notificationsEnabled = false
            profilePreferences.edit().putBoolean("notifications_enabled", false).apply()
            notificationsOpen = false
        } else if (!hasNotificationPermission(context)) {
            notificationsOpen = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                notificationPermissionHelpOpen = true
            }
        } else {
            notificationsEnabled = true
            profilePreferences.edit().putBoolean("notifications_enabled", true).apply()
            notificationsOpen = false
        }
    }
    val openNotifications = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission(context)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            notificationsOpen = true
        }
    }
    val notificationsValue = stringResource(
        if (notificationsEnabled && notificationsPermissionGranted) R.string.notifications_enabled
        else R.string.notifications_disabled,
    )
    var diagnosticEnabled by remember { mutableStateOf(GpsDiagnosticLog.isEnabled(context)) }
    val diagnosticDeviceType = if (isDriver) "driver" else "passenger"
    var stationaryTestActive by remember {
        mutableStateOf(GpsDiagnosticLog.isStationaryTestSectionActive(context, diagnosticDeviceType))
    }
    val exportDiagnostics = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { output -> GpsDiagnosticLog.copyTo(context, output) }
        }
    }
    val exportLocationEvents = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { output -> GpsDiagnosticLog.copyEventsTo(context, output) }
        }
    }
    val exportDiagnosticReport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { output -> GpsDiagnosticLog.copyLatestReportTo(context, output) }
        }
    }

    LaunchedEffect(isDriver) { viewModel.load(isDriver) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.profile_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(stringResource(R.string.profile_subtitle), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))

        when {
            ui.loading && ui.user == null -> LoadingMessage()
            ui.error != null && ui.user == null -> {
                val missingProfile = ui.error.orEmpty().contains("Не найдена запись пользователя")
                ErrorMessage(
                    message = if (missingProfile) "Локальная сессия устарела. Создайте новую сессию и войдите снова." else ui.error,
                    buttonText = if (missingProfile) "Обновить сессию" else stringResource(R.string.retry),
                    onRetry = { if (missingProfile) onLogout() else viewModel.retry(isDriver) },
                )
            }
            else -> {
                val profileName = ui.user?.name ?: stringResource(R.string.user_default_name)
                val profilePhone = ui.user?.phone.orEmpty()
                val profileBorder = if (darkMode) Color(0xFF454F5C) else Color(0xFF9CAAC0)
                if (!isDriver) {
                    PassengerProfileLayout(
                        name = profileName,
                        phone = profilePhone,
                        language = languageName(currentLanguageTag),
                        darkMode = darkMode,
                        notificationsEnabled = notificationsValue,
                        saveError = ui.error != null,
                        onEdit = { editOpen = true },
                        onNotifications = openNotifications,
                        onLanguage = { languageOpen = true },
                        onTheme = { themeOpen = true },
                        onHelp = { infoTitle = helpInfo },
                        onAbout = { infoTitle = aboutInfo },
                        onLogout = onLogout,
                    )
                } else {
                    ProfileHeaderReal(
                        name = profileName,
                        phone = profilePhone,
                        onClick = { editOpen = true },
                    )
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, profileBorder),
                    ) {
                        Column {
                            ProfileSettingsRow(
                                stringResource(R.string.vehicle_label),
                                ui.vehicle?.identifier ?: "—",
                                onClick = {},
                                borderColor = profileBorder,
                                enabled = false,
                                showChevron = false,
                            )
                            ProfileSettingsRow(
                                stringResource(R.string.route_label),
                                ui.route?.number ?: stringResource(R.string.route_not_selected),
                                onClick = {},
                                borderColor = profileBorder,
                                enabled = false,
                                showChevron = false,
                            )
                            ProfileSettingsRow(
                                stringResource(R.string.theme_label),
                                stringResource(if (darkMode) R.string.theme_dark else R.string.theme_light),
                                onClick = { themeOpen = true },
                                borderColor = profileBorder,
                            )
                            ProfileSettingsRow(
                                stringResource(R.string.language_label),
                                languageName(currentLanguageTag),
                                onClick = { languageOpen = true },
                                borderColor = profileBorder,
                            )
                            ProfileSettingsRow(
                                stringResource(R.string.notifications),
                                notificationsValue,
                                onClick = openNotifications,
                                borderColor = profileBorder,
                            )
                            ProfileSettingsRow(
                                stringResource(R.string.help),
                                onClick = { infoTitle = helpInfo },
                                borderColor = profileBorder,
                            )
                            ProfileSettingsRow(
                                stringResource(R.string.about_app),
                                "v0.1.0",
                                onClick = { infoTitle = aboutInfo },
                                borderColor = profileBorder,
                                last = true,
                                showChevron = false,
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onLogout,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(stringResource(R.string.logout))
                    }
                    ui.error?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.generic_save_error), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                }
                Spacer(Modifier.height(14.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, profileBorder),
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text("Диагностика GPS", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (diagnosticEnabled) "Запись включена. GPS и карта записываются локально на этом телефоне."
                            else "Включите запись перед тестом GPS или карты, даже если метка не отображается.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            val nextEnabled = !diagnosticEnabled
                            if (!nextEnabled && stationaryTestActive) {
                                GpsDiagnosticLog.setStationaryTestSection(context, diagnosticDeviceType, active = false)
                                stationaryTestActive = false
                            }
                            diagnosticEnabled = nextEnabled
                            GpsDiagnosticLog.setEnabled(context, diagnosticEnabled)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (diagnosticEnabled) "Остановить запись" else "Начать запись GPS")
                        }
                        OutlinedButton(
                            onClick = {
                                val next = !stationaryTestActive
                                GpsDiagnosticLog.setStationaryTestSection(context, diagnosticDeviceType, next)
                                stationaryTestActive = next
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = diagnosticEnabled,
                        ) {
                            Text(if (stationaryTestActive) "Завершить участок неподвижного телефона" else "Начать участок неподвижного телефона")
                        }
                        OutlinedButton(
                            onClick = { exportDiagnostics.launch("safar-gps-diagnostics.csv") },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Экспортировать CSV") }
                        OutlinedButton(
                            onClick = { exportLocationEvents.launch("safar-location-diagnostics.csv") },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Экспортировать полный лог GPS и карты") }
                        OutlinedButton(
                            onClick = { exportDiagnosticReport.launch("safar-diagnostic-report.zip") },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !diagnosticEnabled,
                        ) { Text("Экспортировать отчёт и графики") }
                    }
                }
            }
        }
    }

    val currentUser = ui.user
    if (editOpen && currentUser != null) {
        ProfileEditDialog(
            initialName = currentUser.name,
            initialPhone = currentUser.phone,
            saving = ui.saving,
            title = editProfileTitle,
            nameLabel = nameFieldLabel,
            phoneLabel = phoneFieldLabel,
            saveLabel = saveLabel,
            savingLabel = savingLabel,
            cancelLabel = cancelLabel,
            onDismiss = { editOpen = false },
            onSave = { name, phone ->
                viewModel.save(name, phone)
                editOpen = false
            },
        )
    }

    if (languageOpen) {
        LanguageDialog(
            current = currentLanguageTag,
            title = languageTitle,
            russianLabel = russianLanguageLabel,
            englishLabel = englishLanguageLabel,
            tajikLabel = tajikLanguageLabel,
            cancelLabel = cancelLabel,
            onDismiss = { languageOpen = false },
            onSelect = {
                onLanguageSelected(it)
                languageOpen = false
            },
        )
    }

    if (themeOpen) {
        ThemeDialog(
            currentDarkMode = darkMode,
            title = themeTitle,
            lightLabel = lightThemeLabel,
            darkLabel = darkThemeLabel,
            cancelLabel = cancelLabel,
            onDismiss = { themeOpen = false },
            onSelect = { selectedDarkMode ->
                setDarkMode(selectedDarkMode)
                themeOpen = false
            },
        )
    }

    if (notificationsOpen) {
        NotificationsDialog(
            currentEnabled = notificationsEnabled && notificationsPermissionGranted,
            title = notificationTitle,
            enabledLabel = notificationsEnabledLabel,
            disabledLabel = notificationsDisabledLabel,
            cancelLabel = cancelLabel,
            onDismiss = { notificationsOpen = false },
            onSelect = selectNotifications,
        )
    }

    if (notificationPermissionHelpOpen) {
        AlertDialog(
            onDismissRequest = { notificationPermissionHelpOpen = false },
            title = { Text(permissionTitle) },
            text = { Text(permissionMessage) },
            confirmButton = {
                TextButton(onClick = {
                    notificationPermissionHelpOpen = false
                    openNotificationSettings(context)
                }) { Text(openSettingsLabel) }
            },
            dismissButton = {
                TextButton(onClick = { notificationPermissionHelpOpen = false }) {
                    Text(cancelLabel)
                }
            },
        )
    }

    infoTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { infoTitle = null },
            confirmButton = { TextButton(onClick = { infoTitle = null }) { Text(okLabel) } },
            title = { Text(if (title == helpInfo) helpTitle else aboutTitle) },
            text = { Text(title) },
        )
    }
}

@Composable
fun DriverProfileRealScreen(
    currentLanguageTag: String,
    onLanguageSelected: (String) -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PassengerProfileRealScreen(
        isDriver = true,
        currentLanguageTag = currentLanguageTag,
        onLanguageSelected = onLanguageSelected,
        onLogout = onLogout,
        modifier = modifier,
    )
}

@Composable
fun DriverStatisticsRealScreen(modifier: Modifier = Modifier) {
    val viewModel: StatisticsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val ui by viewModel.uiState.collectAsState()
    val darkMode = LocalSafarDarkMode.current
    val statisticsBorder = if (darkMode) Color(0xFF465264) else Color(0xFF9CAAC0)
    LaunchedEffect(Unit) { viewModel.load() }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.statistics_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(14.dp))
        SegmentedControl(
            labels = listOf(
                stringResource(R.string.period_7_days),
                stringResource(R.string.period_30_days),
                stringResource(R.string.period_all),
            ),
            selected = ui.period.ordinal,
            onSelected = { viewModel.selectPeriod(StatisticsPeriod.entries[it]) },
        )
        Spacer(Modifier.height(14.dp))

        when {
            ui.loading -> LoadingMessage()
            ui.error != null && ui.sessions.isEmpty() -> ErrorMessage(onRetry = viewModel::retry)
            ui.sessions.isEmpty() -> EmptyState(
                glyph = Glyph.STATS,
                title = stringResource(R.string.statistics_empty_title),
                subtitle = stringResource(R.string.statistics_empty_subtitle),
            )
            else -> {
                SummaryCard(
                    title = stringResource(R.string.work_time),
                    value = formatWorkDuration(ui.totalWorkSeconds),
                    borderColor = statisticsBorder,
                )
                Spacer(Modifier.height(10.dp))
                SummaryCard(
                    title = stringResource(R.string.distance_travelled),
                    value = formatDistance(ui.totalDistanceMeters),
                    borderColor = statisticsBorder,
                )
                Spacer(Modifier.height(18.dp))
                Text(
                    stringResource(R.string.statistics_sessions_count, ui.sessionCount),
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        items = ui.days,
                        key = { index, day -> "$index-${day.dateLabel}" },
                    ) { index, day ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, statisticsBorder),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    day.dateLabel,
                                    Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                                Text(
                                    formatWorkDuration(day.workSeconds),
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    formatDistance(day.distanceMeters),
                                    color = SafarBlue,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (ui.loadMoreError != null) {
                        item {
                            Text(
                                ui.loadMoreError.orEmpty(),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    if (ui.hasMore || ui.loadingMore) {
                        item {
                            TextButton(
                                onClick = viewModel::loadMore,
                                enabled = !ui.loadingMore,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (ui.loadingMore) CircularProgressIndicator()
                                else Text(stringResource(R.string.statistics_load_more))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PassengerProfileLayout(
    name: String,
    phone: String,
    language: String,
    darkMode: Boolean,
    notificationsEnabled: String,
    saveError: Boolean,
    onEdit: () -> Unit,
    onNotifications: () -> Unit,
    onLanguage: () -> Unit,
    onTheme: () -> Unit,
    onHelp: () -> Unit,
    onAbout: () -> Unit,
    onLogout: () -> Unit,
) {
    val borderColor = if (darkMode) Color(0xFF454F5C) else Color(0xFF9CAAC0)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
        onClick = onEdit,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (darkMode) Color(0xFF25354B) else Color(0xFFEAF2FF),
            ) {
                Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                    SafarGlyph(Glyph.PERSON, SafarBlue, 31.dp)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(phone.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(8.dp))
            SafarGlyph(Glyph.CHEVRON, MaterialTheme.colorScheme.onSurfaceVariant, 22.dp)
        }
    }

    Spacer(Modifier.height(12.dp))
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column {
            ProfileSettingsRow(
                stringResource(R.string.theme_label),
                stringResource(if (darkMode) R.string.theme_dark else R.string.theme_light),
                onTheme,
                borderColor,
            )
            ProfileSettingsRow(stringResource(R.string.language_label), language, onLanguage, borderColor)
            ProfileSettingsRow(stringResource(R.string.notifications), notificationsEnabled, onNotifications, borderColor)
            ProfileSettingsRow(stringResource(R.string.help), onClick = onHelp, borderColor = borderColor)
            ProfileSettingsRow(stringResource(R.string.about_app), "0.1.0v", onAbout, borderColor = borderColor, last = true, showChevron = false)
        }
    }

    Spacer(Modifier.height(10.dp))
    Button(
        onClick = onLogout,
        modifier = Modifier.fillMaxWidth().height(58.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Text(stringResource(R.string.logout), fontWeight = FontWeight.SemiBold)
    }
    if (saveError) {
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.generic_save_error),
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ProfileSettingsRow(
    title: String,
    value: String? = null,
    onClick: () -> Unit,
    borderColor: Color,
    last: Boolean = false,
    showChevron: Boolean = true,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth()
            .height(49.dp)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
        value?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (showChevron) {
            Spacer(Modifier.width(6.dp))
            SafarGlyph(Glyph.CHEVRON, MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
        }
    }
    if (!last) HorizontalDivider(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        color = borderColor,
        thickness = 1.dp,
    )
}

@Composable
private fun ProfileHeaderReal(name: String, phone: String, onClick: () -> Unit) {
    val darkMode = LocalSafarDarkMode.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (darkMode) Color(0xFF454F5C) else Color(0xFF9CAAC0)),
        onClick = onClick,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (darkMode) Color(0xFF25354B) else Color(0xFFEAF2FF),
            ) {
                Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                    SafarGlyph(Glyph.PERSON, SafarBlue, 31.dp)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(phone.ifBlank { "—" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            SafarGlyph(Glyph.CHEVRON, MaterialTheme.colorScheme.onSurfaceVariant, 22.dp)
        }
    }
}

@Composable
private fun ProfileValueRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProfileEditDialog(
    initialName: String,
    initialPhone: String,
    saving: Boolean,
    title: String,
    nameLabel: String,
    phoneLabel: String,
    saveLabel: String,
    savingLabel: String,
    cancelLabel: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var phone by remember(initialPhone) { mutableStateOf(initialPhone) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(nameLabel) }, singleLine = true)
                OutlinedTextField(phone, { phone = it }, label = { Text(phoneLabel) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = { onSave(name, phone) }) {
                Text(if (saving) savingLabel else saveLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(cancelLabel) } },
    )
}

@Composable
private fun LanguageDialog(
    current: String,
    title: String,
    russianLabel: String,
    englishLabel: String,
    tajikLabel: String,
    cancelLabel: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                listOf("ru" to russianLabel, "en" to englishLabel, "tg" to tajikLabel)
                    .forEach { (tag, label) ->
                        TextButton(onClick = { onSelect(tag) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (tag == current) "✓ $label" else label)
                        }
                    }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(cancelLabel) } },
    )
}

@Composable
private fun ThemeDialog(
    currentDarkMode: Boolean,
    title: String,
    lightLabel: String,
    darkLabel: String,
    cancelLabel: String,
    onDismiss: () -> Unit,
    onSelect: (Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                ThemeChoiceRow(
                    title = lightLabel,
                    selected = !currentDarkMode,
                    onClick = { onSelect(false) },
                )
                ThemeChoiceRow(
                    title = darkLabel,
                    selected = currentDarkMode,
                    onClick = { onSelect(true) },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(cancelLabel) } },
    )
}

@Composable
private fun NotificationsDialog(
    currentEnabled: Boolean,
    title: String,
    enabledLabel: String,
    disabledLabel: String,
    cancelLabel: String,
    onDismiss: () -> Unit,
    onSelect: (Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                ThemeChoiceRow(
                    title = enabledLabel,
                    selected = currentEnabled,
                    onClick = { onSelect(true) },
                )
                ThemeChoiceRow(
                    title = disabledLabel,
                    selected = !currentEnabled,
                    onClick = { onSelect(false) },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(cancelLabel) } },
    )
}

@Composable
private fun ThemeChoiceRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(title, Modifier.padding(start = 8.dp), color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun hasNotificationPermission(context: android.content.Context): Boolean =
    (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

private fun openNotificationSettings(context: android.content.Context) {
    context.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

@Composable
private fun FavoriteVehicleRealCard(
    vehicle: Vehicle,
    routeNumber: String,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val canOpen = vehicle.active && vehicle.currentLocation != null
    Surface(
        onClick = onOpen,
        enabled = canOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (LocalSafarDarkMode.current) Color(0xFF343B48) else Color(0xFFE5EAF1),
        ),
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(108.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    routeNumber,
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 30.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    vehicle.identifier,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (vehicle.active) stringResource(R.string.favorite_vehicle_active) else stringResource(R.string.favorite_vehicle_inactive),
                    color = if (vehicle.active) Color(0xFF22A447) else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (canOpen) {
                SafarGlyph(Glyph.CHEVRON, MaterialTheme.colorScheme.onSurface, 30.dp)
            } else {
                Surface(
                    onClick = onToggle,
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape,
                    color = Color.Transparent,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        SafarGlyph(Glyph.STAR_FILLED, SafarBlue, 30.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(title: String, value: String, borderColor: Color) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 1.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun LoadingMessage() {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = SafarBlue)
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ErrorMessage(message: String? = null, buttonText: String? = null, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            message?.takeIf { it.isNotBlank() } ?: stringResource(R.string.generic_load_error),
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onRetry) { Text(buttonText ?: stringResource(R.string.retry)) }
    }
}

@Composable
private fun formatWorkDuration(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val h = safe / 3600
    val m = (safe % 3600) / 60
    return stringResource(R.string.work_duration_format, h, m)
}

@Composable
private fun formatDistance(meters: Double): String =
    "%,d м".format(java.util.Locale("ru", "RU"), meters.coerceAtLeast(0.0).toLong())

private fun languageName(tag: String): String = when (tag.lowercase()) {
    "en" -> "English"
    "tg" -> "Тоҷикӣ"
    else -> "Русский"
}
