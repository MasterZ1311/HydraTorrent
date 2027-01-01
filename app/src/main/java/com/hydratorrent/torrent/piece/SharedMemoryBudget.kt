package com.hydratorrent.torrent.piece

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared byte budget across all active torrent sessions (Stage 06).
 * Reserves memory before allocation, enforces high/low watermark backpressure,
 * and always allows at least one piece to make forward progress even if it exceeds the budget.
 */
class SharedMemoryBudget(
    val capacityBytes: Long = DEFAULT_CAPACITY_BYTES,
    private val highWaterRatio: Double = 0.85,
    private val lowWaterRatio: Double = 0.65
) {
    init {
        require(capacityBytes > 0L) { "capacityBytes must be positive" }
    }

    private val reserved = AtomicLong(0L)
    private val pressured = AtomicBoolean(false)

    val reservedBytes: Long get() = reserved.get()
    val highWaterBytes: Long = (capacityBytes * highWaterRatio).toLong()
    val lowWaterBytes: Long = (capacityBytes * lowWaterRatio).toLong()
    val isUnderPressure: Boolean get() = pressured.get()

    inner class Reservation internal constructor(val bytes: Long) {
        private val released = AtomicBoolean(false)
        fun release() {
            if (released.compareAndSet(false, true)) {
                val after = reserved.addAndGet(-bytes).coerceAtLeast(0L)
                if (after <= lowWaterBytes) {
                    pressured.set(false)
                }
            }
        }
    }

    /**
     * Attempts to reserve [bytes]. If [allowSingleForwardProgress] is true and nothing is currently
     * reserved, grants the reservation so a single large piece cannot deadlock the session.
     */
    fun tryReserve(bytes: Long, allowSingleForwardProgress: Boolean = false): Reservation? {
        if (bytes <= 0L) return Reservation(0L)
        while (true) {
            val current = reserved.get()
            val canFit = current + bytes <= capacityBytes
            val forwardOverride = allowSingleForwardProgress && current == 0L
            if (!canFit && !forwardOverride) {
                pressured.set(true)
                return null
            }
            if (reserved.compareAndSet(current, current + bytes)) {
                if (current + bytes >= highWaterBytes) {
                    pressured.set(true)
                }
                return Reservation(bytes)
            }
        }
    }

    companion object {
        const val DEFAULT_CAPACITY_BYTES: Long = 64L * 1024L * 1024L // 64 MiB shared piece buffer budget
    }
}
