package com.safar.app.ui.onboarding

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.safar.app.BuildConfig
import com.safar.app.data.location.DriverLocationService
import com.safar.app.di.AppContainer
import com.safar.app.domain.model.Route
import com.safar.app.domain.model.UserRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

class OnboardingViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val registrationRepository by lazy { AppContainer.registrationRepository }
    private val driverRepository by lazy { AppContainer.driverRepository }
    private val routeRepository by lazy { AppContainer.routeRepository }

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    fun selectLanguage(languageTag: String) {
        val normalized = when (languageTag.lowercase()) {
            "en" -> "en"
            "tg" -> "tg"
            else -> "ru"
        }
        update { copy(languageTag = normalized) }
    }

    fun selectRole(role: UserRole) {
        update {
            copy(
                role = role,
                selectedRouteId = if (role == UserRole.DRIVER) selectedRouteId else null,
            )
        }
        if (role == UserRole.DRIVER && _state.value.driverRoutes.isEmpty()) {
            loadDriverRoutes()
        }
    }

    fun loadDriverRoutes() {
        if (_state.value.routesLoading) return
        viewModelScope.launch {
            update { copy(routesLoading = true, routesError = false) }
            runCatching {
                fetchDriverRoutes()
            }
                .map { routes ->
                    val preferredNumbers = listOf("3", "8", "15")
                    val preferred = preferredNumbers.mapNotNull { number ->
                        routes.firstOrNull { it.number == number }
                    }
                    val extras = routes
                        .filterNot { route -> preferred.any { it.id == route.id } }
                        .sortedWith(compareBy<Route> { it.number.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.number })
                    (preferred + extras).take(3)
                }
                .onSuccess { routes ->
                    val currentSelected = _state.value.selectedRouteId
                    val validSelected = currentSelected?.takeIf { id -> routes.any { it.id == id } }
                    update {
                        copy(
                            driverRoutes = routes,
                            selectedRouteId = validSelected,
                            routesLoading = false,
                            routesError = false,
                        )
                    }
                }
                .onFailure { error ->
                    update { copy(routesLoading = false, routesError = true) }
                    if (BuildConfig.DEBUG) {
                        Log.e(TAG, "Driver routes loading failed: ${error.message}", error)
                    }
                }
        }
    }

    private suspend fun fetchDriverRoutes(): List<Route> = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        repeat(ROUTE_LOAD_ATTEMPTS) { attempt ->
            try {
                val routes = withTimeoutOrNull(ROUTE_LOAD_TIMEOUT_MS) {
                    routeRepository.getRoutes()
                } ?: throw IOException("Loading routes timed out.")
                return@withContext routes
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastError = error
                if (attempt < ROUTE_LOAD_ATTEMPTS - 1) delay(ROUTE_RETRY_DELAY_MS)
            }
        }
        throw lastError ?: IOException("Could not load routes.")
    }

    fun setSelectedRoute(routeId: String) = update { copy(selectedRouteId = routeId) }

    fun setName(value: String) = update { copy(name = value) }

    fun setPhone(value: String) = update { copy(phone = value) }

    fun setVehicleIdentifier(value: String) = update { copy(vehicleIdentifier = value) }

    fun setLoginMode(enabled: Boolean) = update {
        copy(
            isLoginMode = enabled,
            registrationError = false,
            registrationErrorMessage = null,
        )
    }

    fun completeOnboarding() {
        val current = _state.value
        if (current.role == null || current.registrationInProgress) return

        val validationError = when {
            current.role == UserRole.PASSENGER && current.name.trim().isEmpty() -> "Введите имя."
            current.role == UserRole.DRIVER && !current.isLoginMode && current.name.trim().isEmpty() -> "Введите имя."
            current.phone.trim().isEmpty() -> "Введите номер телефона."
            current.role == UserRole.DRIVER && current.vehicleIdentifier.trim().isEmpty() ->
                "Введите номер транспорта."
            current.role == UserRole.DRIVER && !current.isLoginMode && current.selectedRouteId == null ->
                "Выберите номер маршрута."
            else -> null
        }
        if (validationError != null) {
            update {
                copy(
                    registrationError = true,
                    registrationErrorMessage = validationError,
                    registrationInProgress = false,
                )
            }
            return
        }

        if (!com.safar.app.data.remote.SupabaseClientProvider.isConfigured) {
            update {
                copy(
                    registrationError = true,
                    registrationErrorMessage = "Сервис регистрации не настроен. Обратитесь к команде Safar.",
                    registrationInProgress = false,
                )
            }
            return
        }

        update {
            copy(
                registrationInProgress = true,
                registrationError = false,
                registrationErrorMessage = null,
            )
        }

        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    withTimeout(BACKEND_TIMEOUT_MS) {
                        when (current.role) {
                            UserRole.PASSENGER -> if (current.isLoginMode) {
                                registrationRepository.loginPassenger(
                                    name = current.name.trim(),
                                    phone = current.phone.trim(),
                                )
                            } else registrationRepository.registerPassenger(
                                name = current.name.trim(),
                                phone = current.phone.trim(),
                            )
                            UserRole.DRIVER -> {
                                if (current.isLoginMode) {
                                    driverRepository.loginDriver(
                                        phone = current.phone.trim(),
                                        vehicleIdentifier = current.vehicleIdentifier.trim(),
                                    )
                                } else {
                                    val routeId = requireNotNull(current.selectedRouteId)
                                    driverRepository.registerDriver(
                                        name = current.name.trim(),
                                        phone = current.phone.trim(),
                                        vehicleIdentifier = current.vehicleIdentifier.trim(),
                                        routeId = routeId,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            result.onFailure { error ->
                update {
                    copy(
                        registrationInProgress = false,
                        registrationError = true,
                        registrationErrorMessage = registrationErrorMessage(error),
                    )
                }
                if (BuildConfig.DEBUG) {
                    Log.e(TAG, "Registration backend operation failed", error)
                }
            }.onSuccess {
                update {
                    copy(
                        completed = true,
                        registrationInProgress = false,
                        registrationError = false,
                        registrationErrorMessage = null,
                    )
                }
            }
        }
    }

    private fun registrationErrorMessage(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }
            .take(6)
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()

        return when {
            "safar_login_mismatch:name,vehicle" in chain ->
                "Имя и номер транспорта не совпадают с профилем."
            "safar_login_mismatch:name,phone" in chain ->
                "Имя и номер телефона не совпадают с профилем."
            "safar_login_mismatch:name" in chain ->
                "Имя не совпадает с зарегистрированным профилем."
            "safar_login_mismatch:phone" in chain ->
                "Номер телефона не совпадает с зарегистрированным профилем."
            "safar_login_mismatch:vehicle" in chain ->
                "Номер транспорта не совпадает с зарегистрированным профилем."
            "safar_login_role_mismatch" in chain ->
                "Выберите тип профиля, в котором вы регистрировались."
            "safar_login_not_found" in chain ->
                "Профиль с такими данными не найден. Проверьте введённые данные или зарегистрируйтесь."
            "safar_phone_taken" in chain ->
                "Аккаунт с этим номером телефона уже существует. Переключитесь на «Войти» и укажите данные аккаунта."
            "safar_vehicle_taken" in chain ->
                "Аккаунт с этим номером транспорта уже существует. Переключитесь на «Войти» и укажите данные аккаунта."
            "safar_profile_exists" in chain ->
                "Такой аккаунт уже существует. Переключитесь на «Войти» и введите данные профиля."
            "safar_session_has_profile" in chain ->
                "На этом устройстве уже открыт другой профиль. Выйдите из него и повторите вход."
            "vehicle number does not match" in chain ->
                "Номер транспорта не совпадает с зарегистрированным профилем."
            "name does not match" in chain ->
                "Имя не совпадает с зарегистрированным профилем."
            "phone does not match" in chain ->
                "Номер телефона не совпадает с зарегистрированным профилем."
            "phone number does not match" in chain ->
                "Номер телефона не совпадает с зарегистрированным профилем."
            "route does not match" in chain ->
                "Маршрут не совпадает с зарегистрированным профилем."
            "account role does not match" in chain ->
                "Выберите ветку приложения, в которой зарегистрирован профиль."
            "user role is already passenger" in chain ->
                "Эта сессия уже зарегистрирована как пассажир. Для регистрации водителем нужно изменить роль аккаунта."
            "users_phone_unique" in chain ||
                ("duplicate key value violates unique constraint" in chain && "phone" in chain) ->
                "Этот номер телефона уже зарегистрирован. Используйте другой номер."
            "phone matches multiple profiles" in chain ||
                "vehicle matches multiple profiles" in chain ->
                "Данные совпали с несколькими профилями. Проверьте номер телефона и транспорта."
            "current session already belongs to another profile" in chain ->
                "В этой сессии уже открыт другой профиль. Выйдите и попробуйте снова."
            "route must be selected" in chain ->
                "Выберите номер маршрута."
            "vehicle is already assigned" in chain ->
                "Этот номер транспорта уже закреплён за другим водителем."
            "vehicle could not be registered" in chain ->
                "Не удалось зарегистрировать номер транспорта."
            "authentication is required" in chain ||
                "authenticated user does not exist" in chain ||
                ("session" in chain && ("expired" in chain || "invalid" in chain)) ->
                "Не удалось подтвердить сессию. Попробуйте ещё раз."
            "pgrst202" in chain || "could not find the function" in chain ||
                "schema cache" in chain ->
                "На сервере не найдена процедура входа. Обновите миграции Safar и повторите попытку."
            "timeout" in chain || "timed out" in chain ->
                "Сервер отвечает слишком долго. Проверьте интернет и попробуйте ещё раз."
            "unknownhost" in chain || "unable to resolve host" in chain ||
                "no address associated with hostname" in chain || "failed to connect" in chain ||
                "network is unreachable" in chain ->
                "Нет соединения с сервером. Проверьте интернет."
            "permission denied" in chain || "row-level security" in chain ->
                "Сервер отклонил запрос. Проверьте настройки доступа Safar."
            else ->
                if (_state.value.isLoginMode) {
                    "Не удалось выполнить вход. Проверьте данные и доступность сервера Safar."
                } else {
                    "Не удалось завершить регистрацию. Проверьте доступность сервера Safar."
                }
        }
    }

    fun logout() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    withTimeout(BACKEND_TIMEOUT_MS) { AppContainer.userRepository.signOut() }
                }
            }
            AppContainer.realtimeTransport.disconnect()
            runCatching { DriverLocationService.stop(getApplication()) }
            preferences.edit().clear().apply()
            _state.value = OnboardingState()
        }
    }

    fun resetForTesting() {
        preferences.edit().clear().apply()
        _state.value = OnboardingState()
    }

    private fun update(transform: OnboardingState.() -> OnboardingState) {
        val next = _state.value.transform()
        _state.value = next
        persist(next)
    }

    private fun loadState(): OnboardingState {
        // A previous development build could leave completed=true in
        // SharedPreferences. On a real device that can immediately route into
        // the map screen during the first launch of a new APK, before the user
        // can even reach onboarding. Reset the old onboarding state once when
        // this state format changes. This is intentionally local-only and does
        // not touch Supabase data.
        val storedVersion = preferences.getInt(KEY_STATE_VERSION, 0)
        if (storedVersion < ONBOARDING_STATE_VERSION) {
            preferences.edit()
                .remove(KEY_ROLE)
                .remove(KEY_NAME)
                .remove(KEY_PHONE)
                .remove(KEY_VEHICLE)
                .remove(KEY_ROUTE_ID)
                .remove(KEY_COMPLETED)
                .putInt(KEY_STATE_VERSION, ONBOARDING_STATE_VERSION)
                .apply()
            return OnboardingState()
        }

        val role = preferences.getString(KEY_ROLE, null)?.let { value ->
            runCatching { UserRole.valueOf(value) }.getOrNull()
        }
        return OnboardingState(
            languageTag = preferences.getString(KEY_LANGUAGE, "ru") ?: "ru",
            role = role,
            name = preferences.getString(KEY_NAME, "") ?: "",
            phone = preferences.getString(KEY_PHONE, "") ?: "",
            vehicleIdentifier = preferences.getString(KEY_VEHICLE, "") ?: "",
            selectedRouteId = preferences.getString(KEY_ROUTE_ID, null),
            completed = preferences.getBoolean(KEY_COMPLETED, false),
        )
    }

    private fun persist(state: OnboardingState) {
        preferences.edit()
            .putString(KEY_LANGUAGE, state.languageTag)
            .putString(KEY_ROLE, state.role?.name)
            .putString(KEY_NAME, state.name)
            .putString(KEY_PHONE, state.phone)
            .putString(KEY_VEHICLE, state.vehicleIdentifier)
            .putString(KEY_ROUTE_ID, state.selectedRouteId)
            .putBoolean(KEY_COMPLETED, state.completed)
            .apply()
    }

    private companion object {
        const val TAG = "SafarStage03"
        const val PREFS_NAME = "safar_onboarding"
        const val KEY_LANGUAGE = "language"
        const val KEY_ROLE = "role"
        const val KEY_NAME = "name"
        const val KEY_PHONE = "phone"
        const val KEY_VEHICLE = "vehicle_identifier"
        const val KEY_ROUTE_ID = "route_id"
        const val KEY_COMPLETED = "completed"
        const val KEY_STATE_VERSION = "onboarding_state_version"
        const val ONBOARDING_STATE_VERSION = 1
        const val BACKEND_TIMEOUT_MS = 20_000L
        const val ROUTE_LOAD_TIMEOUT_MS = 11_000L
        const val ROUTE_LOAD_ATTEMPTS = 2
        const val ROUTE_RETRY_DELAY_MS = 700L
    }
}
