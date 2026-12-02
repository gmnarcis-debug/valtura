package com.example

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.core.common.VaultServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point wiring ProcessLifecycleOwner and screen-off events
 * to VaultAutoLockManager so backgrounding, Home, app-switching, and screen-off
 * reliably enforce auto-lock without Activity leaks or rotation false-positives.
 */
class VaultoraApplication : Application(), DefaultLifecycleObserver {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                VaultServiceLocator.autoLockManager.onScreenOff()
            }
        }
    }

    override fun onCreate() {
        super<Application>.onCreate()
        VaultServiceLocator.cleanupTransientArtifactsOnStartup(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop(owner: LifecycleOwner) {
        VaultServiceLocator.autoLockManager.onAppBackgrounded()
    }

    override fun onStart(owner: LifecycleOwner) {
        VaultServiceLocator.onAppForegroundedCleanup(this)
        appScope.launch {
            VaultServiceLocator.autoLockManager.onAppForegrounded()
        }
    }
}
