package com.example

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.fragment.app.FragmentActivity
import com.example.feature.navigation.VaultAppRoot
import com.example.ui.theme.VaultoraTheme
import java.util.Locale

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Enforce FLAG_SECURE in all release builds and on all physical devices.
        // Skip only in debug emulator environments so streaming preview displays can capture frames.
        if (!BuildConfig.DEBUG || !isEmulatorEnvironment()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VaultoraTheme {
                    VaultAppRoot(activity = this@MainActivity)
                }
            }
        }
    }

    private fun isEmulatorEnvironment(): Boolean {
        val fingerprint = Build.FINGERPRINT.lowercase(Locale.US)
        val hardware = Build.HARDWARE.lowercase(Locale.US)
        val product = Build.PRODUCT.lowercase(Locale.US)
        val model = Build.MODEL.lowercase(Locale.US)
        val device = Build.DEVICE.lowercase(Locale.US)
        val brand = Build.BRAND.lowercase(Locale.US)
        return fingerprint.startsWith("generic") ||
            fingerprint.contains("emulator") ||
            fingerprint.contains("sdk_gphone") ||
            fingerprint.contains("aosp_cf") ||
            fingerprint.contains("vsoc") ||
            hardware.contains("goldfish") ||
            hardware.contains("ranchu") ||
            hardware.contains("cuttlefish") ||
            hardware.contains("vsoc") ||
            product == "sdk" ||
            product == "google_sdk" ||
            product.startsWith("sdk_") ||
            product.contains("_sdk") ||
            product.contains("emulator") ||
            product.contains("simulator") ||
            product.contains("cuttlefish") ||
            product.contains("aosp_cf") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            model.contains("cuttlefish") ||
            device.startsWith("emu") ||
            device.startsWith("generic") ||
            device.startsWith("vsoc") ||
            brand.startsWith("generic")
    }
}
