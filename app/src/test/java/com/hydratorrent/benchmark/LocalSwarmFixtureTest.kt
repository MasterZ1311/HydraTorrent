package com.hydratorrent.benchmark

import com.hydratorrent.core.diagnostics.DiagnosticMilestone
import com.hydratorrent.core.diagnostics.DiagnosticRecorder
import com.hydratorrent.core.model.FilePriority
import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.TorrentFile
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.torrent.piece.PieceManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Random

/**
 * Deterministic local swarm fixture runner (Stage 03).
 * Generates reproducible files with fixed seeds and validates SHA-1 / SHA-256 digests,
 * scheduler invariants, partial file boundary pieces, and endgame completion timing.
 */
class LocalSwarmFixtureTest {

    private fun deterministicBytes(seed: Long, size: Int): ByteArray {
        val out = ByteArray(size)
        Random(seed).nextBytes(out)
        return out
    }

    private fun makeFixture(seed: Long, fileSizes: List<Int>, pieceLength: Int): Pair<TorrentMetadata, ByteArray> {
        val total = fileSizes.sum()
        val payload = deterministicBytes(seed, total)
        val piecesCount = (total + pieceLength - 1) / pieceLength
        val sha1 = MessageDigest.getInstance("SHA-1")
        val hashes = ArrayList<ByteArray>(piecesCount)
        for (i in 0 until piecesCount) {
            val start = i * pieceLength
            val end = minOf(total, start + pieceLength)
            sha1.reset()
            sha1.update(payload, start, end - start)
            hashes.add(sha1.digest())
        }
        val files = mutableListOf<TorrentFile>()
        var offset = 0L
        fileSizes.forEachIndexed { idx, sz ->
            files.add(TorrentFile(idx, "fixture_$idx.bin", sz.toLong(), offset, offset + sz))
            offset += sz
        }
        val meta = TorrentMetadata(
            torrentId = TorrentId(sha1.digest(payload)),
            name = "fixture_$seed",
            pieceLength = pieceLength.toLong(),
            totalLength = total.toLong(),
            piecesCount = piecesCount,
            pieceHashes = hashes,
            files = files,
            announceList = emptyList()
        )
        return meta to payload
    }

    @Test
    fun `deterministic fixture verifies full multi-file transfer and writes baseline json`() {
        val recorder = DiagnosticRecorder()
        recorder.isEnabled = true
        recorder.recordMilestone(DiagnosticMilestone.IMPORT)

        val pieceLength = 32 * 1024
        val fileSizes = listOf(50_000, 100_000, 12_345, 250_000)
        val (meta, payload) = makeFixture(seed = 20270101L, fileSizes = fileSizes, pieceLength = pieceLength)
        val expectedSha256 = MessageDigest.getInstance("SHA-256").digest(payload)

        val pm = PieceManager(meta)
        val seedBf = PeerBitfield(meta.piecesCount).apply { setAll(true) }
        pm.onPeerConnected(seedBf)

        val reconstructed = ByteArray(payload.size)
        val startNs = System.nanoTime()
        while (!pm.isComplete()) {
            val req = pm.requestNextBlockForPeer(seedBf)
            assertNotNull("Expected next block before completion", req)
            req!!
            recorder.recordMilestone(DiagnosticMilestone.FIRST_REQUEST)
            val globalOffset = meta.getPieceOffset(req.pieceIndex).toInt() + req.beginOffset
            val block = payload.copyOfRange(globalOffset, globalOffset + req.length)
            recorder.recordMilestone(DiagnosticMilestone.FIRST_VALID_BLOCK)
            recorder.incrementCounter("blocks_valid")
            val verified = pm.onBlockReceived(req.pieceIndex, req.beginOffset, block)
            if (verified != null) {
                System.arraycopy(verified.verifiedData, 0, reconstructed, verified.globalOffset.toInt(), verified.verifiedData.size)
                pm.onPieceWritten(verified.pieceIndex, verified.verifiedData.size)
                recorder.recordMilestone(DiagnosticMilestone.FIRST_VERIFIED_WRITE)
                val pct = (pm.completedPiecesCount * 100) / meta.piecesCount
                if (pct >= 50) recorder.recordMilestone(DiagnosticMilestone.PROGRESS_50)
                if (pct >= 95) recorder.recordMilestone(DiagnosticMilestone.PROGRESS_95)
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        recorder.recordMilestone(DiagnosticMilestone.PROGRESS_100)
        recorder.setGauge("fixture_elapsed_ms", elapsedMs)
        recorder.setGauge("verified_bytes", pm.verifiedBytes)

        assertTrue(pm.isComplete())
        assertEquals(payload.size.toLong(), pm.verifiedBytes)
        assertArrayEquals(expectedSha256, MessageDigest.getInstance("SHA-256").digest(reconstructed))

        val outFile = File("build/reports/benchmark-fixture.json")
        outFile.parentFile?.mkdirs()
        outFile.writeText(recorder.exportRedactedJson())
    }

    @Test
    fun `partial selection with shared boundary piece reaches endgame and completes cleanly`() {
        val pieceLength = 32 * 1024
        val (meta, payload) = makeFixture(seed = 42L, fileSizes = listOf(40_000, 40_000, 40_000), pieceLength = pieceLength)
        val pm = PieceManager(meta)
        // Only select middle file (overlaps piece 1 and piece 2)
        pm.setFilePriority(0, FilePriority.DO_NOT_DOWNLOAD)
        pm.setFilePriority(2, FilePriority.DO_NOT_DOWNLOAD)

        val seedBf = PeerBitfield(meta.piecesCount).apply { setAll(true) }
        pm.onPeerConnected(seedBf)

        var safety = 0
        while (!pm.isComplete() && safety++ < 100) {
            val req = pm.requestNextBlockForPeer(seedBf) ?: break
            val globalOffset = meta.getPieceOffset(req.pieceIndex).toInt() + req.beginOffset
            val block = payload.copyOfRange(globalOffset, globalOffset + req.length)
            val verified = pm.onBlockReceived(req.pieceIndex, req.beginOffset, block)
            if (verified != null) {
                pm.onPieceWritten(verified.pieceIndex, verified.verifiedData.size)
            }
        }
        assertTrue("Selected subset must complete without downloading unselected pieces", pm.isComplete())
        assertEquals(2, pm.completedPiecesCount)
    }

    @Test
    fun `many small files fixture preserves exact boundaries`() {
        val sizes = List(64) { 1024 + (it * 73) }
        val (meta, payload) = makeFixture(seed = 99L, fileSizes = sizes, pieceLength = 16 * 1024)
        assertEquals(64, meta.files.size)
        assertEquals(payload.size.toLong(), meta.totalLength)
        var cursor = 0L
        for (f in meta.files) {
            assertEquals(cursor, f.startByte)
            cursor += f.length
            assertEquals(cursor, f.endByte)
        }
    }
}
