package com.example.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class VaultThemeMode(val labelFa: String, val subtitleFa: String) {
    DARK("پوسته تاریک لوکس", "گرافیت تیره و فیروزه‌ای، مناسب استفاده طولانی"),
    LIGHT("پوسته روشن مینیمال", "مرمر روشن و سبزآبی عمیق، وضوح بالا در نور روز"),
    SYSTEM("هماهنگ با سیستم", "پیروی خودکار از تنظیمات نمایشگر اندروید")
}

/**
 * UI-only presentation theme state controller.
 * Persists strictly non-sensitive visual preference in dedicated UI preferences.
 */
object VaultThemeController {
    private const val PREFS_NAME = "vaultora_ui_appearance"
    private const val KEY_THEME_MODE = "theme_mode"

    var currentMode by mutableStateOf(VaultThemeMode.DARK)
        private set

    private var hydrated = false

    fun hydrateIfNeeded(context: Context) {
        if (hydrated) return
        hydrated = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedName = prefs.getString(KEY_THEME_MODE, null)
        currentMode = VaultThemeMode.entries.firstOrNull { it.name == savedName } ?: VaultThemeMode.DARK
    }

    fun setThemeMode(context: Context, mode: VaultThemeMode) {
        currentMode = mode
        hydrated = true
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.name)
            .apply()
    }
}
