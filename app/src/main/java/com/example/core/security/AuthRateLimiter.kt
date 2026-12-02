package com.example.core.security

import com.example.core.common.MonotonicClock
import com.example.core.common.SecurityError
import com.example.core.common.SecurityResult
import com.example.core.common.SystemMonotonicClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.ceil

/**
 * Monotonic-clock authentication rate limiter.
 *
 * Security invariants:
 * - Uses MonotonicClock (SystemClock.elapsedRealtime()) so wall-clock changes cannot bypass or freeze it.
 * - Never causes permanent lockout of user data (maximum cooldown capped at 180 seconds).
 * - Cleared upon successful authentication or process restart.
 */
class AuthRateLimiter(
    private val clock: MonotonicClock = SystemMonotonicClock
) {
    data class RateLimitState(
        val failedAttempts: Int = 0,
        val lockoutUntilElapsedMs: Long = 0L
    )

    private val mutex = Mutex()
    private var state = RateLimitState()

    suspend fun checkAllowed(): SecurityResult<Unit> = mutex.withLock {
        val now = clock.elapsedRealtimeMs()
        if (now < state.lockoutUntilElapsedMs) {
            val remainingMs = state.lockoutUntilElapsedMs - now
            val remainingSec = ceil(remainingMs / 1000.0).toLong().coerceAtLeast(1L)
            SecurityResult.Error(SecurityError.RateLimited(remainingSec))
        } else {
            SecurityResult.Success(Unit)
        }
    }

    suspend fun recordFailure(): RateLimitState = mutex.withLock {
        val now = clock.elapsedRealtimeMs()
        val nextFailures = state.failedAttempts + 1
        val cooldownMs = when {
            nextFailures < FREE_ATTEMPTS -> 0L
            nextFailures == FREE_ATTEMPTS -> 15_000L
            nextFailures == FREE_ATTEMPTS + 1 -> 30_000L
            nextFailures == FREE_ATTEMPTS + 2 -> 60_000L
            else -> MAX_COOLDOWN_MS
        }
        val until = if (cooldownMs > 0L) now + cooldownMs else 0L
        state = RateLimitState(
            failedAttempts = nextFailures,
            lockoutUntilElapsedMs = until
        )
        state
    }

    suspend fun recordSuccess() = mutex.withLock {
        state = RateLimitState()
    }

    suspend fun getRemainingLockoutSeconds(): Long = mutex.withLock {
        val now = clock.elapsedRealtimeMs()
        if (now >= state.lockoutUntilElapsedMs) 0L
        else ceil((state.lockoutUntilElapsedMs - now) / 1000.0).toLong().coerceAtLeast(1L)
    }

    companion object {
        const val FREE_ATTEMPTS = 3
        const val MAX_COOLDOWN_MS = 180_000L // 3 minutes max, never permanent
    }
}
