package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val VaultLuxuryDarkColorScheme = darkColorScheme(
    primary = VaultPremiumTealBright,
    onPrimary = VaultDeepCharcoal,
    primaryContainer = VaultTealContainer,
    onPrimaryContainer = VaultPremiumTealBright,
    secondary = VaultSoftSilver,
    onSecondary = VaultDeepCharcoal,
    secondaryContainer = VaultGraphiteElevated,
    onSecondaryContainer = VaultSoftSilver,
    tertiary = VaultPremiumTeal,
    onTertiary = VaultDeepCharcoal,
    background = VaultDeepCharcoal,
    onBackground = VaultTextWhite,
    surface = VaultGraphite,
    onSurface = VaultTextWhite,
    surfaceVariant = VaultGraphiteElevated,
    onSurfaceVariant = VaultSoftGray,
    outline = VaultGraphiteBorder,
    outlineVariant = VaultGraphiteBorder,
    error = VaultDangerRed,
    onError = VaultDeepCharcoal,
    errorContainer = VaultDangerContainer,
    onErrorContainer = VaultDangerRed
)

@Composable
fun VaultoraTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VaultLuxuryDarkColorScheme,
        typography = Typography,
        content = content
    )
}
