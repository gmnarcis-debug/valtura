package com.example.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

@Immutable
data class VaultExtraColors(
    val isDark: Boolean,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val gold: Color,
    val goldContainer: Color,
    val surfaceElevated: Color,
    val borderSubtle: Color,
    val mediaTheaterBg: Color,
    val mediaTheaterSurface: Color
)

private val DarkExtraColors = VaultExtraColors(
    isDark = true,
    success = VaultDarkSuccess,
    successContainer = VaultDarkSuccessContainer,
    warning = VaultDarkWarning,
    warningContainer = VaultDarkWarningContainer,
    gold = VaultDarkGold,
    goldContainer = VaultDarkGoldContainer,
    surfaceElevated = VaultDarkSurfaceElevated,
    borderSubtle = VaultDarkOutlineVariant,
    mediaTheaterBg = VaultMediaTheaterBg,
    mediaTheaterSurface = VaultMediaTheaterSurface
)

private val LightExtraColors = VaultExtraColors(
    isDark = false,
    success = VaultLightSuccess,
    successContainer = VaultLightSuccessContainer,
    warning = VaultLightWarning,
    warningContainer = VaultLightWarningContainer,
    gold = VaultLightGold,
    goldContainer = VaultLightGoldContainer,
    surfaceElevated = VaultLightSurfaceElevated,
    borderSubtle = VaultLightOutlineVariant,
    mediaTheaterBg = VaultMediaTheaterBg,
    mediaTheaterSurface = VaultMediaTheaterSurface
)

val LocalVaultExtraColors = staticCompositionLocalOf { DarkExtraColors }

object VaultTheme {
    val extra: VaultExtraColors
        @Composable
        @ReadOnlyComposable
        get() = LocalVaultExtraColors.current
}

private val VaultLuxuryDarkColorScheme = darkColorScheme(
    primary = VaultDarkPrimary,
    onPrimary = VaultDarkOnPrimary,
    primaryContainer = VaultDarkPrimaryContainer,
    onPrimaryContainer = VaultDarkOnPrimaryContainer,
    secondary = VaultDarkSecondary,
    onSecondary = VaultDarkOnSecondary,
    secondaryContainer = VaultDarkSecondaryContainer,
    onSecondaryContainer = VaultDarkOnSecondaryContainer,
    tertiary = VaultDarkGold,
    onTertiary = VaultDarkOnGold,
    tertiaryContainer = VaultDarkGoldContainer,
    onTertiaryContainer = VaultDarkOnGoldContainer,
    background = VaultDarkBackground,
    onBackground = VaultDarkTextPrimary,
    surface = VaultDarkSurface,
    onSurface = VaultDarkTextPrimary,
    surfaceVariant = VaultDarkSurfaceElevated,
    onSurfaceVariant = VaultDarkTextSecondary,
    surfaceContainerLowest = VaultDarkSurfaceLowest,
    surfaceContainerLow = VaultDarkSurface,
    surfaceContainer = VaultDarkSurface,
    surfaceContainerHigh = VaultDarkSurfaceElevated,
    surfaceContainerHighest = VaultDarkSurfaceHighest,
    outline = VaultDarkOutline,
    outlineVariant = VaultDarkOutlineVariant,
    error = VaultDarkError,
    onError = VaultDarkOnError,
    errorContainer = VaultDarkErrorContainer,
    onErrorContainer = VaultDarkOnErrorContainer
)

private val VaultRefinedLightColorScheme = lightColorScheme(
    primary = VaultLightPrimary,
    onPrimary = VaultLightOnPrimary,
    primaryContainer = VaultLightPrimaryContainer,
    onPrimaryContainer = VaultLightOnPrimaryContainer,
    secondary = VaultLightSecondary,
    onSecondary = VaultLightOnSecondary,
    secondaryContainer = VaultLightSecondaryContainer,
    onSecondaryContainer = VaultLightOnSecondaryContainer,
    tertiary = VaultLightGold,
    onTertiary = VaultLightOnGold,
    tertiaryContainer = VaultLightGoldContainer,
    onTertiaryContainer = VaultLightOnGoldContainer,
    background = VaultLightBackground,
    onBackground = VaultLightTextPrimary,
    surface = VaultLightSurface,
    onSurface = VaultLightTextPrimary,
    surfaceVariant = VaultLightSurfaceElevated,
    onSurfaceVariant = VaultLightTextSecondary,
    surfaceContainerLowest = VaultLightSurfaceLowest,
    surfaceContainerLow = VaultLightSurface,
    surfaceContainer = VaultLightSurface,
    surfaceContainerHigh = VaultLightSurfaceElevated,
    surfaceContainerHighest = VaultLightSurfaceHighest,
    outline = VaultLightOutline,
    outlineVariant = VaultLightOutlineVariant,
    error = VaultLightError,
    onError = VaultLightOnError,
    errorContainer = VaultLightErrorContainer,
    onErrorContainer = VaultLightOnErrorContainer
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun VaultoraTheme(
    darkTheme: Boolean? = null,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    VaultThemeController.hydrateIfNeeded(context)
    val systemDark = isSystemInDarkTheme()
    val useDark = darkTheme ?: when (VaultThemeController.currentMode) {
        VaultThemeMode.DARK -> true
        VaultThemeMode.LIGHT -> false
        VaultThemeMode.SYSTEM -> systemDark
    }

    val colorScheme = if (useDark) VaultLuxuryDarkColorScheme else VaultRefinedLightColorScheme
    val extraColors = if (useDark) DarkExtraColors else LightExtraColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    CompositionLocalProvider(LocalVaultExtraColors provides extraColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = VaultShapes,
            content = content
        )
    }
}
