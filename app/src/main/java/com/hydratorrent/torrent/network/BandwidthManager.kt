package com.hydratorrent.torrent.network

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Monotonic Token Bucket rate limiter preserving fractional sub-token credit.
 * Avoids free refill on redundant [setRate] calls and handles low rates (< 1 block/sec) cleanly.
 */
class TokenBucket(
    @Volatile private var rateBytesPerSec: Long = 0L, // 0 = unlimited
    private val nanoClock: () -> Long = System::nanoTime
) {
    private val mutex = Mutex()
    private fun maxTokens(): Double = if (rateBytesPerSec > 0L) rateBytesPerSec.toDouble() else Double.MAX_VALUE

    private var tokens: Double = maxTokens()
    private var lastRefillNano: Long = nanoClock()

    suspend fun setRate(newRate: Long) {
        mutex.withLock {
            val sanitized = newRate.coerceAtLeast(0L)
            val oldRate = rateBytesPerSec
            if (sanitized == oldRate) return // Do not grant free refill on repeated emissions
            refillLocked(nanoClock())
            rateBytesPerSec = sanitized
            tokens = when {
                sanitized == 0L -> Double.MAX_VALUE
                oldRate == 0L -> sanitized.toDouble()
                else -> minOf(tokens, sanitized.toDouble())
            }
            lastRefillNano = nanoClock()
        }
    }

    fun getRate(): Long = rateBytesPerSec

    private fun refillLocked(nowNano: Long) {
        val elapsedNano = nowNano - lastRefillNano
        if (elapsedNano > 0L && rateBytesPerSec > 0L) {
            val added = (elapsedNano.toDouble() * rateBytesPerSec.toDouble()) / 1_000_000_000.0
            tokens = minOf(maxTokens(), tokens + added)
            lastRefillNano = nowNano
        } else if (elapsedNano > 0L) {
            lastRefillNano = nowNano
        }
    }

    suspend fun acquire(bytes: Int) {
        if (bytes <= 0 || rateBytesPerSec <= 0L) return
        var remaining = bytes.toDouble()
        while (remaining > 0.0) {
            val waitMs = mutex.withLock {
                val rate = rateBytesPerSec
                if (rate <= 0L) return
                refillLocked(nanoClock())
                if (tokens >= remaining) {
                    tokens -= remaining
                    return
                }
                if (tokens >= 1.0 && remaining > rate.toDouble()) {
                    // Drain available whole credit for oversized blocks under low rates (< 1 block/sec)
                    remaining -= tokens
                    tokens = 0.0
                }
                val target = minOf(remaining, rate.toDouble())
                val needed = (target - tokens).coerceAtLeast(0.0)
                if (needed <= 0.0) {
                    tokens = (tokens - target).coerceAtLeast(0.0)
                    remaining -= target
                    0L
                } else {
                    ((needed * 1000.0) / rate.toDouble()).toLong().coerceIn(5L, 500L)
                }
            }
            if (waitMs > 0L) delay(waitMs)
        }
    }
}

/**
 * Central bandwidth manager maintaining global and per-torrent rate limits.
 */
class BandwidthManager {
    val globalDownloadBucket = TokenBucket()
    val globalUploadBucket = TokenBucket()

    private val torrentDownloadBuckets = ConcurrentHashMap<String, TokenBucket>()
    private val torrentUploadBuckets = ConcurrentHashMap<String, TokenBucket>()

    suspend fun setGlobalDownloadLimit(limitBps: Long) {
        globalDownloadBucket.setRate(limitBps)
    }

    suspend fun setGlobalUploadLimit(limitBps: Long) {
        globalUploadBucket.setRate(limitBps)
    }

    suspend fun setTorrentDownloadLimit(infoHashHex: String, limitBps: Long) {
        torrentDownloadBuckets.getOrPut(infoHashHex) { TokenBucket() }.setRate(limitBps)
    }

    suspend fun setTorrentUploadLimit(infoHashHex: String, limitBps: Long) {
        torrentUploadBuckets.getOrPut(infoHashHex) { TokenBucket() }.setRate(limitBps)
    }

    fun removeTorrent(infoHashHex: String) {
        torrentDownloadBuckets.remove(infoHashHex)
        torrentUploadBuckets.remove(infoHashHex)
    }

    suspend fun acquireDownload(infoHashHex: String?, bytes: Int) {
        if (bytes <= 0) return
        globalDownloadBucket.acquire(bytes)
        if (infoHashHex != null) {
            torrentDownloadBuckets[infoHashHex]?.acquire(bytes)
        }
    }

    suspend fun acquireUpload(infoHashHex: String?, bytes: Int) {
        if (bytes <= 0) return
        globalUploadBucket.acquire(bytes)
        if (infoHashHex != null) {
            torrentUploadBuckets[infoHashHex]?.acquire(bytes)
        }
    }
}
