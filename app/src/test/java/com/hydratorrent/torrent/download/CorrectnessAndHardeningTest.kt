package com.hydratorrent.torrent.download

import com.hydratorrent.core.model.FilePriority
import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.TorrentFile
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.torrent.engine.DownloadScheduler
import com.hydratorrent.torrent.network.TokenBucket
import com.hydratorrent.torrent.peer.ExtensionHandshake
import com.hydratorrent.torrent.piece.PieceDownloader
import com.hydratorrent.torrent.piece.PieceManager
import com.hydratorrent.torrent.piece.SharedMemoryBudget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectnessAndHardeningTest {

    @Test
    fun `partial selection enters endgame ignoring DO_NOT_DOWNLOAD pieces`() {
        val meta = TorrentMetadata(
            torrentId = TorrentId(ByteArray(20) { 1 }),
            name = "selective",
            pieceLength = 32_768L,
            totalLength = 65_536L,
            piecesCount = 2,
            pieceHashes = listOf(ByteArray(20), ByteArray(20)),
            files = listOf(
                TorrentFile(0, "wanted.bin", 32_768L, 0L, 32_768L),
                TorrentFile(1, "skipped.bin", 32_768L, 32_768L, 65_536L)
            ),
            announceList = emptyList()
        )
        val pm = PieceManager(meta)
        pm.setFilePriority(1, FilePriority.DO_NOT_DOWNLOAD)
        assertEquals(32_768L, pm.getWantedBytesTotal())
        assertEquals(32_768L, pm.getRemainingWantedBytes())

        val bf = PeerBitfield(2).apply { setAll(true) }
        pm.onPeerConnected(bf)

        assertFalse(pm.isEndGame())
        val req = pm.requestNextBlockForPeer(bf)
        assertNotNull(req)
        assertEquals(0, req!!.pieceIndex)
        assertTrue("Selected subset must enter endgame once all wanted pieces are active", pm.isEndGame())
    }

    @Test
    fun `endgame selector rotates across distinct pending blocks`() {
        val dl = PieceDownloader(0, 3 * 16_384, ByteArray(20))
        val r1 = dl.getNextPendingBlockForEndGame()
        val r2 = dl.getNextPendingBlockForEndGame()
        val r3 = dl.getNextPendingBlockForEndGame()
        assertNotNull(r1)
        assertNotNull(r2)
        assertNotNull(r3)
        assertNotEquals(r1!!.beginOffset, r2!!.beginOffset)
        assertNotEquals(r2.beginOffset, r3!!.beginOffset)
    }

    @Test
    fun `extension handshake parses and bounds reqq`() {
        val encoded = ExtensionHandshake(requestQueueSize = 128).toBencodeBytes()
        val parsed = ExtensionHandshake.parse(encoded)
        assertEquals(128, parsed.requestQueueSize)

        val invalid = ExtensionHandshake(requestQueueSize = 99999).toBencodeBytes()
        val parsedInvalid = ExtensionHandshake.parse(invalid)
        assertNull(parsedInvalid.requestQueueSize)
    }

    @Test
    fun `token bucket uses monotonic clock and avoids free refill on same setRate`() = runBlocking {
        var fakeNano = 0L
        val bucket = TokenBucket(rateBytesPerSec = 10_000L, nanoClock = { fakeNano })
        // Consume entire initial burst
        bucket.acquire(10_000)
        // Redundant setRate with same value must NOT refill tokens
        bucket.setRate(10_000L)
        fakeNano += 100_000_000L // 100 ms -> 1,000 tokens
        // Requesting 1,000 bytes completes immediately with fractional monotonic credit
        bucket.acquire(1_000)
    }

    @Test
    fun `download scheduler reports next boundary and active rule across midnight`() {
        assertEquals(6, DownloadScheduler.nextBoundaryHour(enabled = true, currentHour = 23, startHour = 22, endHour = 6))
        assertEquals(22, DownloadScheduler.nextBoundaryHour(enabled = true, currentHour = 12, startHour = 22, endHour = 6))
        assertTrue(DownloadScheduler.describeActiveRule(true, 23, 22, 6).contains("06:00"))
        assertNull(DownloadScheduler.nextBoundaryHour(enabled = false, currentHour = 12, startHour = 22, endHour = 6))
    }

    @Test
    fun `shared memory budget enforces watermarks, double-release safety, and forward progress`() {
        val budget = SharedMemoryBudget(capacityBytes = 1000L, highWaterRatio = 0.8, lowWaterRatio = 0.5)
        val r1 = budget.tryReserve(600L)
        assertNotNull(r1)
        assertEquals(600L, budget.reservedBytes)
        assertFalse(budget.isUnderPressure)

        assertNull(budget.tryReserve(500L))
        assertTrue(budget.isUnderPressure)

        // Double release must only free once
        r1!!.release()
        r1.release()
        assertEquals(0L, budget.reservedBytes)
        assertFalse(budget.isUnderPressure)

        // Single oversized piece allowed when nothing else is reserved
        val giant = budget.tryReserve(2000L, allowSingleForwardProgress = true)
        assertNotNull(giant)
        giant!!.release()
        assertEquals(0L, budget.reservedBytes)
    }

    @Test
    fun `adaptive request pipeline clamps by reqq, memory pressure, and rejections`() {
        val highSpeed = RequestPipelineController.computeTargetPipeline(
            smoothedRateBps = 20_000_000L,
            estimatedResponseSeconds = 0.2,
            peerReqq = 64
        )
        assertEquals(64, highSpeed)

        val pressured = RequestPipelineController.computeTargetPipeline(
            smoothedRateBps = 20_000_000L,
            isUnderMemoryPressure = true
        )
        assertEquals(RequestPipelineController.MIN_PIPELINE, pressured)

        val backedOff = RequestPipelineController.computeTargetPipeline(
            smoothedRateBps = 5_000_000L,
            estimatedResponseSeconds = 0.25,
            recentRejections = 2
        )
        val normal = RequestPipelineController.computeTargetPipeline(
            smoothedRateBps = 5_000_000L,
            estimatedResponseSeconds = 0.25,
            recentRejections = 0
        )
        assertTrue("Rejections must shrink target pipeline ($backedOff < $normal)", backedOff < normal)
    }
}
