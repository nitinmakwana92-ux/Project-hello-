package com.example.mycompose.hello.viewmodel

import android.util.Log
import java.util.concurrent.atomic.AtomicLong

/**
 * Fail-closed Android/VPS execution coordination.
 *
 * A failed HTTP health check does NOT prove the VPS has stopped submitting
 * orders. With no independently verified exclusive lease/fencing token,
 * Android must never become an automatic live-order executor after an outage.
 *
 * This object is limited to the standby decision. It does not alter VPS
 * protection/reconciliation for already-existing positions.
 */
object VpsFailoverGate {
    private const val TAG = "VpsFailoverGate"
    // Retained for compatibility with existing UI references.
    const val STANDBY_THRESHOLD_MS: Long = 10 * 60 * 1000L

    private val firstFailureAtMs = AtomicLong(0L)

    fun onHealthCheckResult(healthy: Boolean) {
        val now = System.currentTimeMillis()
        if (healthy) {
            firstFailureAtMs.set(0L)
        } else {
            firstFailureAtMs.compareAndSet(0L, now)
        }
    }

    /**
     * Explicit fail-closed policy: do not use mere HTTP unreachability as
     * permission for new automatic real-money orders from Android.
     */
    fun isAndroidStandbyActive(): Boolean {
        Log.w(TAG, "Android automatic live-order standby unavailable: no verified exclusive lease")
        return false
    }

    fun currentOutageMs(): Long {
        val first = firstFailureAtMs.get()
        if (first <= 0L) return 0L
        return (System.currentTimeMillis() - first).coerceAtLeast(0L)
    }
}
