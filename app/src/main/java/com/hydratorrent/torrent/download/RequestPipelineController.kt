package com.hydratorrent.torrent.download

import kotlin.math.ceil

/**
 * Reversible adaptive request pipeline controller (Stage 08).
 * Replaces permanent cumulative block thresholds with bandwidth-delay product sizing
 * clamped by BEP 10 `reqq`, conservative startup, and explicit upper/lower bounds.
 */
object RequestPipelineController {
    const val MIN_PIPELINE = 4
    const val DEFAULT_FALLBACK_PIPELINE = 32
    const val MAX_PIPELINE = 256
    const val BLOCK_BYTES = 16_384.0

    fun computeTargetPipeline(
        smoothedRateBps: Long,
        estimatedResponseSeconds: Double = 0.25,
        peerReqq: Int? = null,
        isUnderMemoryPressure: Boolean = false,
        recentRejections: Int = 0
    ): Int {
        val maxAllowed = minOf(MAX_PIPELINE, peerReqq?.coerceIn(MIN_PIPELINE, MAX_PIPELINE) ?: MAX_PIPELINE)
        if (isUnderMemoryPressure) {
            return MIN_PIPELINE.coerceAtMost(maxAllowed)
        }
        val bdpBlocks = if (smoothedRateBps > 0L) {
            val clampedRtt = estimatedResponseSeconds.coerceIn(0.05, 1.5)
            ceil((smoothedRateBps.toDouble() * clampedRtt * 1.2) / BLOCK_BYTES).toInt()
        } else {
            DEFAULT_FALLBACK_PIPELINE
        }
        val base = bdpBlocks.coerceIn(MIN_PIPELINE, maxAllowed)
        return if (recentRejections > 0) {
            (base / (1 + recentRejections.coerceAtMost(3))).coerceAtLeast(MIN_PIPELINE)
        } else {
            base
        }
    }
}
