package com.safar.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.app.Activity
import android.content.Context

val LocalSafarDarkMode = compositionLocalOf { false }
val LocalSetSafarDarkMode = compositionLocalOf<(Boolean) -> Unit> { {} }

private val SafarLightColors = lightColorScheme(
    primary = SafarBlue,
    onPrimary = SafarWhite,
    background = SafarWhite,
    surface = SafarWhite,
    onBackground = SafarNavy,
    onSurface = SafarNavy,
)

private val SafarDarkColors = darkColorScheme(
    primary = Color(0xFF8AB4FF),
    onPrimary = Color(0xFF09234A),
    background = Color(0xFF101318),
    surface = Color(0xFF1B2028),
    onBackground = Color(0xFFE8EDF5),
    onSurface = Color(0xFFE8EDF5),
    secondary = Color(0xFFB6C8E5),
)

@Suppress("DEPRECATION")
@Composable
fun SafarTheme(content: @Composable () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val preferences = remember(appContext) {
        appContext.getSharedPreferences("safar_profile_settings", Context.MODE_PRIVATE)
    }
    var darkMode by remember(preferences) {
        mutableStateOf(preferences.getBoolean("dark_mode", false))
    }
    val view = LocalView.current
    androidx.compose.runtime.SideEffect {
        val activity = view.context.findSafarActivity()
        val window = activity?.window ?: return@SideEffect
        val barColor = (if (darkMode) Color(0xFF101318) else SafarWhite).toArgb()
        window.statusBarColor = barColor
        window.navigationBarColor = barColor
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkMode
            isAppearanceLightNavigationBars = !darkMode
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
    }
    CompositionLocalProvider(
        LocalSafarDarkMode provides darkMode,
        LocalSetSafarDarkMode provides { enabled ->
            darkMode = enabled
            preferences.edit().putBoolean("dark_mode", enabled).apply()
        },
    ) {
        MaterialTheme(
            colorScheme = if (darkMode) SafarDarkColors else SafarLightColors,
            content = content,
        )
    }
}

private tailrec fun android.content.Context.findSafarActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findSafarActivity()
    else -> null
}
