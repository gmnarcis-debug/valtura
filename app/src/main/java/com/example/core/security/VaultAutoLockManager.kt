package com.example.core.security

import com.example.core.common.MonotonicClock
import com.example.core.common.SystemMonotonicClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AutoLockTimeout(val durationMs: Long, val labelFa: String) {
    IMMEDIATE(0L, "بلافاصله هنگام خروج"),
    SECONDS_15(15_000L, "پس از ۱۵ ثانیه"),
    SECONDS_30(30_000L, "پس از ۳۰ ثانیه"),
    MINUTE_1(60_000L, "پس از ۱ دقیقه"),
    MINUTES_5(300_000L, "پس از ۵ دقیقه");

    companion object {
        fun fromDurationMs(ms: Long): AutoLockTimeout {
            return entries.firstOrNull { it.durationMs == ms } ?: IMMEDIATE
        }
    }
}

/**
 * Manages lifecycle-driven Automatic Lock using a monotonic clock and structured coroutines.
 *
 * Handles:
 * - Immediate lock on background/Home/app-switch when set to IMMEDIATE
 * - Timed lock on background/screen-off (checked via elapsedRealtime() on resume as well,
 *   so OS Doze cannot defeat timeout enforcement)
 * - No java.util.Timer allocations or Activity context leaks
 */
class VaultAutoLockManager(
    private val sessionManager: VaultSessionManager,
    private val clock: MonotonicClock = SystemMonotonicClock,
    private val scope: CoroutineScope
) {
    private val _selectedTimeout = MutableStateFlow(AutoLockTimeout.IMMEDIATE)
    val selectedTimeout: StateFlow<AutoLockTimeout> = _selectedTimeout.asStateFlow()

    private var backgroundedAtElapsedMs: Long? = null
    private var scheduledLockJob: Job? = null
    private var onAutoLockedCallback: (() -> Unit)? = null

    fun setOnAutoLockedListener(listener: (() -> Unit)?) {
        onAutoLockedCallback = listener
    }

    fun updateTimeoutPolicy(timeout: AutoLockTimeout) {
        _selectedTimeout.value = timeout
    }

    fun onAppBackgrounded() {
        if (!sessionManager.isUnlocked()) return
        val timeout = _selectedTimeout.value
        val now = clock.elapsedRealtimeMs()
        backgroundedAtElapsedMs = now

        scheduledLockJob?.cancel()
        if (timeout.durationMs <= 0L) {
            scheduledLockJob = scope.launch {
                triggerLock()
            }
        } else {
            scheduledLockJob = scope.launch {
                delay(timeout.durationMs)
                triggerLock()
            }
        }
    }

    fun onScreenOff() {
        if (!sessionManager.isUnlocked()) return
        val timeout = _selectedTimeout.value
        if (timeout.durationMs <= 0L) {
            scheduledLockJob?.cancel()
            scheduledLockJob = scope.launch {
                triggerLock()
            }
        } else if (backgroundedAtElapsedMs == null) {
            onAppBackgrounded()
        }
    }

    suspend fun onAppForegrounded(): Boolean {
        scheduledLockJob?.cancel()
        scheduledLockJob = null
        val bgTime = backgroundedAtElapsedMs
        backgroundedAtElapsedMs = null

        if (!sessionManager.isUnlocked()) return false
        if (!sessionManager.checkExpiration()) {
            onAutoLockedCallback?.invoke()
            return true
        }

        val timeout = _selectedTimeout.value
        if (bgTime != null) {
            val elapsed = clock.elapsedRealtimeMs() - bgTime
            if (elapsed >= timeout.durationMs) {
                triggerLock()
                return true
            }
        }
        sessionManager.touchActivity()
        return false
    }

    private suspend fun triggerLock() {
        if (sessionManager.isUnlocked()) {
            sessionManager.lock()
            onAutoLockedCallback?.invoke()
        }
    }
}
