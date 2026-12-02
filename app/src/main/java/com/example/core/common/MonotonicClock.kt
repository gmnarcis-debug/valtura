package com.example.core.common

import android.os.SystemClock

/**
 * Monotonic elapsed-time clock abstraction.
 * Immune to wall-clock adjustments and directly injectable in deterministic unit tests.
 */
interface MonotonicClock {
    fun elapsedRealtimeMs(): Long
}

object SystemMonotonicClock : MonotonicClock {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
}
