package com.example.core.security

import com.example.core.common.ByteArrayUtils
import com.example.core.common.MonotonicClock
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.common.SystemMonotonicClock
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.crypto.VaultHkdf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * Holds the decrypted Master Key strictly in volatile RAM during an unlocked session.
 *
 * Phase 02 Guarantees:
 * - Tracks sessionGeneration & sessionId to prevent stale/expired key reuse.
 * - Attaches each in-flight crypto operation to the session's SupervisorJob so lock()
 *   immediately cancels running file/crypto coroutines.
 * - Supports monotonic-clock session expiration checks.
 * - Zeroes Master Key buffer on lock() (best-effort on JVM; see KEY_MANAGEMENT.md).
 */
class VaultSessionManager(
    private val hkdf: VaultHkdf = VaultHkdf(),
    private val clock: MonotonicClock = SystemMonotonicClock,
    private val maxSessionLifetimeMs: Long = DEFAULT_MAX_SESSION_LIFETIME_MS
) {

    sealed interface SessionState {
        data object Locked : SessionState
        data class Unlocked(
            val vaultId: String,
            val unlockedAtEpochMs: Long,
            val sessionId: String = "",
            val sessionGeneration: Long = 0L
        ) : SessionState
    }

    private val mutex = Mutex()
    private val activeSessionJob = AtomicReference<CompletableJob?>(null)
    private var activeVaultId: String? = null
    private var activeMasterKey: ByteArray? = null
    private var sessionGenerationCounter: Long = 0L
    private var expiresAtElapsedMs: Long = 0L

    private val _sessionState = MutableStateFlow<SessionState>(SessionState.Locked)
    val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()
    private val onLockCleaners = CopyOnWriteArrayList<() -> Unit>()

    fun registerOnLockCleaner(cleaner: () -> Unit): () -> Unit {
        onLockCleaners.add(cleaner)
        return { onLockCleaners.remove(cleaner) }
    }

    private fun notifyLockCleaners() {
        for (cleaner in onLockCleaners) {
            runCatching { cleaner() }
        }
    }

    suspend fun openSession(
        vaultId: String,
        masterKey: ByteArray,
        wipeCallerCopy: Boolean = true
    ): SecurityResult<Unit> {
        if (masterKey.size != VaultCryptoEngine.KEY_SIZE_BYTES) {
            if (wipeCallerCopy) ByteArrayUtils.wipe(masterKey)
            return SecurityResult.Error(SecurityError.InvalidKeyLength)
        }
        // Cancel any previous lingering job first
        activeSessionJob.getAndSet(null)?.cancel(CancellationException("SESSION_REPLACED"))

        return mutex.withLock {
            ByteArrayUtils.wipe(activeMasterKey)
            activeMasterKey = masterKey.copyOf()
            activeVaultId = vaultId
            if (wipeCallerCopy) {
                ByteArrayUtils.wipe(masterKey)
            }
            sessionGenerationCounter++
            val newJob = SupervisorJob()
            activeSessionJob.set(newJob)
            expiresAtElapsedMs = clock.elapsedRealtimeMs() + maxSessionLifetimeMs
            _sessionState.value = SessionState.Unlocked(
                vaultId = vaultId,
                unlockedAtEpochMs = System.currentTimeMillis(),
                sessionId = UUID.randomUUID().toString(),
                sessionGeneration = sessionGenerationCounter
            )
            SecurityResult.Success(Unit)
        }
    }

    suspend fun <T> withMasterKey(
        block: suspend (vaultId: String, masterKey: ByteArray) -> SecurityResult<T>
    ): SecurityResult<T> {
        val captured = mutex.withLock {
            val mk = activeMasterKey ?: return@withLock null
            val vid = activeVaultId ?: return@withLock null
            val job = activeSessionJob.get() ?: return@withLock null
            if (!job.isActive) return@withLock null
            if (clock.elapsedRealtimeMs() >= expiresAtElapsedMs) {
                expireLockedInternal()
                return@withLock ExpiredSentinel
            }
            expiresAtElapsedMs = clock.elapsedRealtimeMs() + maxSessionLifetimeMs
            ActiveSessionSnapshot(vid, mk.copyOf(), job)
        } ?: return SecurityResult.Error(SecurityError.VaultLocked)

        if (captured === ExpiredSentinel) {
            notifyLockCleaners()
            return SecurityResult.Error(SecurityError.SessionExpired)
        }

        val snapshot = captured as ActiveSessionSnapshot
        val callerJob = currentCoroutineContext()[Job]
        val linkedJob = SupervisorJob(callerJob)
        val hook = snapshot.job.invokeOnCompletion { cause ->
            linkedJob.cancel(cause as? CancellationException ?: CancellationException("VAULT_LOCKED"))
        }
        return try {
            withContext(linkedJob) {
                block(snapshot.vaultId, snapshot.masterKeyCopy)
            }
        } finally {
            hook.dispose()
            linkedJob.cancel()
            ByteArrayUtils.wipe(snapshot.masterKeyCopy)
        }
    }

    suspend fun deriveSubkey(
        domain: VaultHkdf.KeyDomain,
        contextId: String = ""
    ): SecurityResult<ByteArray> {
        return withMasterKey { _, masterKey ->
            hkdf.deriveDomainKey(
                masterKey = masterKey,
                domain = domain,
                contextId = contextId
            )
        }
    }

    suspend fun checkExpiration(): Boolean {
        val expired = mutex.withLock {
            val unlocked = activeMasterKey != null
            if (unlocked && clock.elapsedRealtimeMs() >= expiresAtElapsedMs) {
                expireLockedInternal()
                true
            } else {
                false
            }
        }
        if (expired) {
            activeSessionJob.getAndSet(null)?.cancel(CancellationException("SESSION_EXPIRED"))
            notifyLockCleaners()
        }
        return !expired && isUnlocked()
    }

    suspend fun touchActivity() {
        mutex.withLock {
            if (activeMasterKey != null && clock.elapsedRealtimeMs() < expiresAtElapsedMs) {
                expiresAtElapsedMs = clock.elapsedRealtimeMs() + maxSessionLifetimeMs
            }
        }
    }

    suspend fun lock() {
        // Cancel active crypto/file jobs BEFORE acquiring mutex so running work aborts immediately
        activeSessionJob.getAndSet(null)?.cancel(CancellationException("VAULT_LOCKED"))
        mutex.withLock {
            expireLockedInternal()
        }
        notifyLockCleaners()
    }

    private fun expireLockedInternal() {
        ByteArrayUtils.wipe(activeMasterKey)
        activeMasterKey = null
        activeVaultId = null
        expiresAtElapsedMs = 0L
        _sessionState.value = SessionState.Locked
    }

    fun isUnlocked(): Boolean = _sessionState.value is SessionState.Unlocked

    fun currentGeneration(): Long = sessionGenerationCounter

    private data class ActiveSessionSnapshot(
        val vaultId: String,
        val masterKeyCopy: ByteArray,
        val job: CompletableJob
    )

    private object ExpiredSentinel

    companion object {
        const val DEFAULT_MAX_SESSION_LIFETIME_MS = 30 * 60 * 1000L // 30 minutes active ceiling
    }
}
