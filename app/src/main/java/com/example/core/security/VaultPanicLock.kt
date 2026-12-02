package com.example.core.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Emergency lock coordinator (Panic Lock).
 *
 * Responsibilities:
 * - Immediately locks VaultSessionManager (cancelling running crypto tasks and wiping Master Key)
 * - Clears all registered sensitive UI/staging state holders
 * - Emits a monotonic panic sequence event so Navigation clears the backstack
 *   to AuthScreen and blocks Back navigation into previously unlocked views.
 */
class VaultPanicLock(
    private val sessionManager: VaultSessionManager
) {
    private val cleaners = CopyOnWriteArrayList<() -> Unit>()
    private val _panicEpoch = MutableStateFlow(0L)
    val panicEpoch: StateFlow<Long> = _panicEpoch.asStateFlow()

    fun registerSensitiveStateCleaner(cleaner: () -> Unit): () -> Unit {
        cleaners.add(cleaner)
        return { cleaners.remove(cleaner) }
    }

    suspend fun triggerPanicLock() {
        // 1. Immediately abort active crypto operations and wipe Master Key from RAM
        sessionManager.lock()
        // 2. Wipe all transient sensitive UI / ViewModel buffers
        for (cleaner in cleaners) {
            runCatching { cleaner() }
        }
        // 3. Notify UI navigation root to reset backstack cleanly
        _panicEpoch.value = _panicEpoch.value + 1L
    }
}
