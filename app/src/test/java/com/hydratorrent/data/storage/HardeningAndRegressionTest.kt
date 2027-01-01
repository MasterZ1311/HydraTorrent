package com.hydratorrent.data.storage

import com.hydratorrent.core.model.AppError
import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.PeerEndpoint
import com.hydratorrent.core.model.TorrentFile
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.torrent.metainfo.MetainfoParser
import com.hydratorrent.torrent.peer.PeerConnection
import com.hydratorrent.torrent.peer.PeerConnectionListener
import com.hydratorrent.torrent.peer.PeerConnectionManager
import com.hydratorrent.torrent.peer.PeerWireCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

class HardeningAndRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `FastResumeManager persists binary format and rejects corrupt files`() {
        val cacheBase = tempFolder.newFolder("fr_hardening")
        FastResumeManager.clearAll()
        FastResumeManager.setBaseDirectory(cacheBase)

        val hash = "0123456789abcdef0123456789abcdef01234567"
        val bitfield = byteArrayOf(0xAA.toByte(), 0x55.toByte())
        val saved = FastResumeData(
            infoHash = hash,
            isComplete = false,
            completedPieces = 4,
            totalPieces = 16,
            verifiedBytes = 1024L,
            totalBytes = 4096L,
            bitfield = bitfield
        )
        FastResumeManager.save(saved)

        // Force disk read by pointing a clean cache reload
        val file = File(File(cacheBase, "fastresume"), "$hash.resume")
        assertTrue(file.exists())

        // Write corrupt magic header and verify load returns null after clearing memory
        FastResumeManager.clearAll()
        file.parentFile?.mkdirs()
        DataOutputStream(file.outputStream()).use { out ->
            out.writeInt(0xDEADBEEF.toInt())
            out.writeInt(999)
        }
        assertNull(FastResumeManager.load(hash))

        // Re-save valid snapshot and verify round-trip
        FastResumeManager.save(saved)
        val loaded = FastResumeManager.load(hash)
        assertNotNull(loaded)
        assertEquals(saved.infoHash, loaded?.infoHash)
        assertEquals(saved.completedPieces, loaded?.completedPieces)
        assertEquals(saved.totalPieces, loaded?.totalPieces)
        assertEquals(saved.verifiedBytes, loaded?.verifiedBytes)
        assertArrayEquals(bitfield, loaded?.bitfield)
    }

    @Test
    fun `FileTorrentStorage does not recreate file on writePiece after close`() = runBlocking {
        val dir = tempFolder.newFolder("ghost_test")
        val id = TorrentId.fromHex("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        val data = ByteArray(16) { 7 }
        val hash = java.security.MessageDigest.getInstance("SHA-1").digest(data)
        val meta = TorrentMetadata(
            torrentId = id,
            name = "sample.bin",
            pieceLength = 16L,
            totalLength = 16L,
            piecesCount = 1,
            pieceHashes = listOf(hash),
            files = listOf(TorrentFile(0, "sample.bin", 16L, 0L, 16L)),
            announceList = emptyList()
        )
        val storage = FileTorrentStorage(dir, meta)
        storage.prepare()
        storage.writePiece(0L, data)
        val target = File(dir, "sample.bin")
        assertTrue(target.exists())

        storage.close()
        assertTrue(target.delete())
        assertFalse(target.exists())

        // Late in-flight write after close() must NOT recreate a 0-byte ghost file
        storage.writePiece(0L, data)
        assertFalse(target.exists())
    }

    @Test
    fun `sanitizePathComponent allows double dots inside filename but blocks traversal`() {
        assertEquals("my..file.txt", MetainfoParser.sanitizePathComponent("my..file.txt"))
        assertEquals("episode...01.mkv", MetainfoParser.sanitizePathComponent("episode...01.mkv"))
        assertEquals("", MetainfoParser.sanitizePathComponent(".."))
        assertEquals("", MetainfoParser.sanitizePathComponent("."))
        assertEquals("", MetainfoParser.sanitizePathComponent("../secret"))
        assertEquals("", MetainfoParser.sanitizePathComponent("foo/../bar"))
        assertEquals("", MetainfoParser.sanitizePathComponent("foo/.."))
    }

    @Test(expected = AppError.InvalidTorrent::class)
    fun `PeerWireCodec rejects oversized Piece block even when bitfield limit is large`() {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            val blockLength = 512 * 1024 // Exceeds 256 KiB MAX_PIECE_BLOCK_LENGTH
            out.writeInt(9 + blockLength)
            out.writeByte(7) // ID 7 = Piece
            out.writeInt(0)
            out.writeInt(0)
            out.write(ByteArray(blockLength))
        }
        val input = ByteArrayInputStream(baos.toByteArray())
        PeerWireCodec.readMessage(input, maxMessageLength = 2 * 1024 * 1024)
    }

    @Test
    fun `PeerConnectionManager bounds knownPeers`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val dummyListener = object : PeerConnectionListener {
            override fun onHandshakeCompleted(peer: PeerConnection) {}
            override fun onBitfield(peer: PeerConnection, bitfield: PeerBitfield) {}
            override fun onHave(peer: PeerConnection, pieceIndex: Int) {}
            override fun onPieceBlock(peer: PeerConnection, pieceIndex: Int, begin: Int, block: ByteArray) {}
        }
        val manager = PeerConnectionManager(
            infoHash = ByteArray(20),
            ourPeerId = ByteArray(20),
            totalPieces = 10,
            ourBitfield = PeerBitfield(10),
            scope = scope,
            maxConnections = 0, // Prevent outbound socket attempts during test
            listener = dummyListener
        )
        val peers = (1..2500).map { PeerEndpoint("10.0.${it / 250}.${it % 250}", 6881) }
        manager.addPeers(peers)
        assertTrue("knownPeers should be bounded at ${PeerConnectionManager.MAX_KNOWN_PEERS}", manager.totalKnownCount <= PeerConnectionManager.MAX_KNOWN_PEERS)
    }
}
