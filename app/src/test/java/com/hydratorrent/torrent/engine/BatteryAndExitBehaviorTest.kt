package com.hydratorrent.torrent.engine

import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.TorrentFile
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.core.model.TorrentProgress
import com.hydratorrent.core.model.TorrentState
import com.hydratorrent.data.storage.FastResumeData
import com.hydratorrent.data.storage.FastResumeManager
import com.hydratorrent.data.storage.TorrentStorage
import com.hydratorrent.service.NotificationFormatter
import com.hydratorrent.torrent.metadata.MagnetMetadataFetcher
import com.hydratorrent.torrent.tracker.TrackerAnnounceRequest
import com.hydratorrent.torrent.tracker.TrackerAnnounceResponse
import com.hydratorrent.torrent.tracker.TrackerClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket

class BatteryAndExitBehaviorTest {

    private class FakeStorage : TorrentStorage {
        override var selectedFileIndices: Set<Int>? = null
        override suspend fun prepare() {}
        override suspend fun writePiece(globalOffset: Long, data: ByteArray) {}
        override suspend fun readBytes(globalOffset: Long, length: Int): ByteArray = ByteArray(length)
        override suspend fun verifyStoredPieces(onPieceResult: (Int, Boolean) -> Unit) {}
        override suspend fun areFilesComplete(): Boolean = true
        override suspend fun hasExistingDiskData(): Boolean = false
        override fun close() {}
    }

    private fun makeMeta(seed: Byte, name: String = "sample"): TorrentMetadata = TorrentMetadata(
        torrentId = TorrentId(ByteArray(20) { seed }),
        name = name,
        pieceLength = 16_384L,
        totalLength = 32_768L,
        piecesCount = 2,
        pieceHashes = listOf(ByteArray(20), ByteArray(20)),
        files = listOf(
            TorrentFile(0, "a.bin", 16_384L, 0L, 16_384L),
            TorrentFile(1, "b.bin", 16_384L, 16_384L, 32_768L)
        ),
        announceList = emptyList()
    )

    @Test
    fun `partial download uses wanted bytes for progress so completed subset reads 100 percent`() {
        val progress = TorrentProgress(
            verifiedBytes = 16_384L,
            totalBytes = 32_768L,
            wantedBytesTotal = 16_384L,
            wantedBytesComplete = 16_384L
        )
        assertEquals(1.0f, progress.progressFraction, 0.0001f)
        assertEquals(100, progress.progressPercent)
    }

    @Test
    fun `engine autoStopOnComplete defaults to true and pauseAllForExit stops sessions cleanly`() = runBlocking {
        val engine = TorrentEngine()
        try {
            assertTrue(engine.autoStopOnComplete)
            val meta = makeMeta(0x71)
            val session = engine.createSession(meta, FakeStorage())
            engine.startOrQueue(meta.torrentId)
            assertTrue(session.state.value.isActive)

            engine.pauseAllForExit()
            assertEquals(TorrentState.PAUSED, session.state.value)
            assertEquals(0L, engine.totalDownloadSpeedBps.value)
            assertEquals(0L, engine.totalUploadSpeedBps.value)
            assertTrue(engine.metadataFetchersFlow.value.isEmpty())
        } finally {
            engine.shutdown()
        }
    }

    @Test
    fun `completed fast-resumed session stays COMPLETED when autoStopOnComplete is true`() = runBlocking {
        val meta = makeMeta(0x72, "done_torrent")
        FastResumeManager.remove(meta.torrentId.hex)
        val bf = PeerBitfield(2).apply { setAll(true) }
        FastResumeManager.save(
            FastResumeData(
                infoHash = meta.torrentId.hex,
                isComplete = true,
                completedPieces = 2,
                totalPieces = 2,
                verifiedBytes = 32_768L,
                totalBytes = 32_768L,
                bitfield = bf.bytes.clone()
            )
        )
        val engine = TorrentEngine()
        try {
            engine.setAutoStopOnComplete(true)
            val session = engine.createSession(meta, FakeStorage())
            session.start()
            assertEquals(TorrentState.COMPLETED, session.state.value)
            assertFalse(session.state.value.isActive)
        } finally {
            FastResumeManager.remove(meta.torrentId.hex)
            engine.shutdown()
        }
    }

    @Test
    fun `magnet metadata fetcher times out even when a peer connects without metadata`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val server = ServerSocket(0)
        var accepted: Socket? = null
        try {
            // Accept and hold open a silent TCP connection (never sends BEP 9 metadata)
            val acceptThread = Thread {
                try {
                    accepted = server.accept()
                    Thread.sleep(4000L)
                } catch (_: Throwable) {}
            }.apply { isDaemon = true; start() }

            var failedReason: String? = null
            val emptyTracker = object : TrackerClient {
                override suspend fun announce(request: TrackerAnnounceRequest): TrackerAnnounceResponse {
                    return TrackerAnnounceResponse(60, 60, 0, 0, emptyList())
                }
            }
            val fetcher = MagnetMetadataFetcher(
                torrentId = TorrentId(ByteArray(20) { 0x73 }),
                initialTrackers = emptyList(),
                trackerClient = emptyTracker,
                scope = scope,
                peerHints = listOf("127.0.0.1:${server.localPort}"),
                metadataTimeoutMs = 1000L,
                onFailed = { reason -> failedReason = reason },
                onResolved = { _, _, _ -> }
            )
            fetcher.start()
            val deadline = System.currentTimeMillis() + 6000L
            while (failedReason == null && System.currentTimeMillis() < deadline) {
                delay(100L)
            }
            assertNotNull("Expected metadata fetch to time out despite connected silent peer", failedReason)
            fetcher.stop()
            assertNull(NotificationFormatter.buildTransferState(emptyList()))
            acceptThread.interrupt()
        } finally {
            try { accepted?.close() } catch (_: Throwable) {}
            try { server.close() } catch (_: Throwable) {}
            scope.cancel()
        }
    }
}
