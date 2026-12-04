package com.example.feature.common

import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.example.BuildConfig
import java.util.Locale

/**
 * Security helper enforcing WindowManager.LayoutParams.FLAG_SECURE on Compose Dialog/AlertDialog
 * windows (which do not automatically inherit Activity window flags on Android) and marking
 * sensitive clipboard items with EXTRA_IS_SENSITIVE on Android 13+.
 */
object VaultWindowSecurity {

    fun shouldEnforceFlagSecure(): Boolean {
        return !BuildConfig.DEBUG || !isEmulatorEnvironment()
    }

    fun isEmulatorEnvironment(): Boolean {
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

    fun createSensitiveClipData(label: String, secretText: String): ClipData {
        return ClipData.newPlainText(label, secretText).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
        }
    }
}

@Composable
fun SecureDialogWindowFlagEffect() {
    val view = LocalView.current
    DisposableEffect(view) {
        if (VaultWindowSecurity.shouldEnforceFlagSecure()) {
            val dialogWindow = (view.parent as? DialogWindowProvider)?.window
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {}
    }
}
