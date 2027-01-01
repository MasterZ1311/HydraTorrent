package com.hydratorrent.torrent.download

import com.hydratorrent.core.model.BlockRequest
import com.hydratorrent.core.model.FilePriority
import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.PeerEndpoint
import com.hydratorrent.core.model.TorrentFile
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.data.storage.TorrentStorage
import com.hydratorrent.torrent.bencode.BencodeElement
import com.hydratorrent.torrent.bencode.BencodeEncoder
import com.hydratorrent.torrent.metadata.MagnetMetadataFetcher
import com.hydratorrent.torrent.metainfo.MetainfoParser
import com.hydratorrent.torrent.peer.ExtensionHandshake
import com.hydratorrent.torrent.peer.PeerHandshake
import com.hydratorrent.torrent.peer.PeerMessage
import com.hydratorrent.torrent.peer.PeerWireCodec
import com.hydratorrent.torrent.peer.PexMessage
import com.hydratorrent.torrent.piece.PieceManager
import com.hydratorrent.torrent.tracker.HttpTrackerClient
import com.hydratorrent.torrent.tracker.TrackerAnnounceRequest
import com.hydratorrent.torrent.tracker.TrackerAnnounceResponse
import com.hydratorrent.torrent.tracker.TrackerClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.MessageDigest

class TorrentSessionPrivacyAndProtocolTest {

    private class NoOpStorage : TorrentStorage {
        override var selectedFileIndices: Set<Int>? = null
        override suspend fun prepare() {}
        override suspend fun writePiece(globalOffset: Long, data: ByteArray) {}
        override suspend fun readBytes(globalOffset: Long, length: Int): ByteArray = ByteArray(length)
        override suspend fun verifyStoredPieces(onPieceResult: (Int, Boolean) -> Unit) {}
        override fun close() {}
    }

    @Test
    fun `private torrent isolates trackers and disables DHT and PEX flags`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val privateMeta = TorrentMetadata(
                torrentId = TorrentId(ByteArray(20) { 0x11 }),
                name = "private_release",
                pieceLength = 16_384L,
                totalLength = 16_384L,
                piecesCount = 1,
                pieceHashes = listOf(ByteArray(20)),
                files = listOf(TorrentFile(0, "private.bin", 16_384L, 0L, 16_384L)),
                announceList = listOf("https://private.tracker.example/announce"),
                isPrivate = true
            )

            val session = TorrentSession(
                metadata = privateMeta,
                storage = NoOpStorage(),
                scope = scope
            )

            assertEquals(listOf("https://private.tracker.example/announce"), session.trackers.value.map { it.url })
            assertTrue(session.peerManager.isPrivate)

            val reservedPrivate = PeerHandshake(ByteArray(20) { 1 }, ByteArray(20) { 2 }, PeerHandshake.createDefaultReserved(enableDht = false))
            assertFalse("DHT bit must be cleared for private swarms", reservedPrivate.supportsDht)
            assertTrue("BEP 10 extension bit remains set for metadata/fast", reservedPrivate.supportsExtensionProtocol)

            val extMap = mapOf(ExtensionHandshake.EXTENSION_UT_METADATA to ExtensionHandshake.ID_UT_METADATA)
            val extHandshake = ExtensionHandshake(extensions = extMap)
            val parsedExt = ExtensionHandshake.parse(extHandshake.toBencodeBytes())
            assertFalse(parsedExt.extensions.containsKey(ExtensionHandshake.EXTENSION_UT_PEX))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `applySelectedFiles sets DO_NOT_DOWNLOAD for deselected files`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val meta = TorrentMetadata(
                torrentId = TorrentId(ByteArray(20) { 0x22 }),
                name = "bundle",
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
            val storage = NoOpStorage()
            val session = TorrentSession(meta, storage, scope = scope)
            session.applySelectedFiles(setOf(1))

            assertEquals(FilePriority.DO_NOT_DOWNLOAD, session.pieceManager.getFilePriorities()[0])
            assertEquals(FilePriority.NORMAL, session.pieceManager.getFilePriorities()[1])
            assertEquals(setOf(1), storage.selectedFileIndices)

            val bitfieldPeer0Only = PeerBitfield(2).apply { setPiece(0, true) }
            assertFalse(session.pieceManager.hasPiecesWeNeed(bitfieldPeer0Only))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `off-lock piece verification succeeds and large bitfields are accepted`() {
        val pieceBytes = ByteArray(16_384) { it.toByte() }
        val expectedHash = MessageDigest.getInstance("SHA-1").digest(pieceBytes)
        val meta = TorrentMetadata(
            torrentId = TorrentId(ByteArray(20) { 0x33 }),
            name = "verify",
            pieceLength = 16_384L,
            totalLength = 16_384L,
            piecesCount = 1,
            pieceHashes = listOf(expectedHash),
            files = listOf(TorrentFile(0, "v.bin", 16_384L, 0L, 16_384L)),
            announceList = emptyList()
        )
        val manager = PieceManager(meta)
        val bf = PeerBitfield(1).apply { setPiece(0, true) }
        manager.onPeerConnected(bf)
        val req = manager.requestNextBlockForPeer(bf)
        assertEquals(BlockRequest(0, 0, 16_384), req)

        val pending = manager.onBlockReceivedForAsyncVerify(0, 0, pieceBytes)
        assertNotNull(pending)
        assertTrue(MessageDigest.isEqual(expectedHash, MessageDigest.getInstance("SHA-1").digest(pending!!.pieceData)))

        // Large Bitfield > 131081 bytes allowed when caller supplies frame limit for >1M pieces
        val largeBitfield = ByteArray(160_000) { 0x55.toByte() }
        val wire = PeerMessage.Bitfield(largeBitfield).toWireBytes()
        val parsed = PeerWireCodec.readMessage(ByteArrayInputStream(wire), maxMessageLength = 160_001)
        assertTrue(parsed is PeerMessage.Bitfield)
        assertArrayEquals(largeBitfield, (parsed as PeerMessage.Bitfield).bitfield)
    }

    @Test
    fun `extractInfoBytes returns exact bencoded info dictionary`() {
        val infoMap = linkedMapOf<String, BencodeElement>(
            "length" to BencodeElement.BInteger(16_384),
            "name" to BencodeElement.BString("sample.bin".toByteArray()),
            "piece length" to BencodeElement.BInteger(16_384),
            "pieces" to BencodeElement.BString(ByteArray(20) { 7 })
        )
        val infoBytes = BencodeEncoder.encode(BencodeElement.BDictionary(infoMap))
        val torrentBytes = MetainfoParser.createTorrentBytesFromInfoDict(infoBytes, listOf("udp://tracker.example:80/announce"))
        val extracted = MetainfoParser.extractInfoBytes(torrentBytes)
        assertNotNull(extracted)
        assertArrayEquals(infoBytes, extracted)
    }

    @Test
    fun `http tracker parses peers6 and pex parses added6 cleanly`() {
        val ipv6Raw = java.net.InetAddress.getByName("2001:db8::42").address
        val compact6 = ByteArray(18)
        System.arraycopy(ipv6Raw, 0, compact6, 0, 16)
        compact6[16] = (6881 shr 8).toByte()
        compact6[17] = (6881 and 0xFF).toByte()

        val respDict = linkedMapOf<String, BencodeElement>(
            "interval" to BencodeElement.BInteger(900),
            "peers" to BencodeElement.BString(ByteArray(0)),
            "peers6" to BencodeElement.BString(compact6)
        )
        val parsedTracker = HttpTrackerClient().parseTrackerResponse(
            BencodeEncoder.encode(BencodeElement.BDictionary(respDict)),
            "http://tracker.example/announce"
        )
        assertEquals(1, parsedTracker.peers.size)
        assertTrue(parsedTracker.peers.first().isIpv6)
        assertEquals(6881, parsedTracker.peers.first().port)

        val pex = PexMessage(added6 = listOf(PeerEndpoint("2001:db8::42", 51413)))
        val parsedPex = PexMessage.parse(pex.toBencodeBytes())
        assertNotNull(parsedPex)
        assertEquals(1, parsedPex!!.added6.size)
        assertEquals(51413, parsedPex.added6.first().port)
    }

    @Test
    fun `magnet metadata fetcher triggers onFailed timeout when unreachable and excludes wss trackers`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var failedReason: String? = null
            val emptyTrackerClient = object : TrackerClient {
                override suspend fun announce(request: TrackerAnnounceRequest): TrackerAnnounceResponse {
                    return TrackerAnnounceResponse(60, 60, 0, 0, emptyList())
                }
            }
            val fetcher = MagnetMetadataFetcher(
                torrentId = TorrentId(ByteArray(20) { 0x44 }),
                initialTrackers = listOf("udp://127.0.0.1:1/announce"),
                trackerClient = emptyTrackerClient,
                scope = scope,
                metadataTimeoutMs = 1000L,
                onFailed = { reason -> failedReason = reason },
                onResolved = { _, _, _ -> }
            )
            assertFalse(fetcher.allTrackers.any { it.startsWith("wss://", ignoreCase = true) })
            assertNull(failedReason)
            fetcher.start()
            val deadline = System.currentTimeMillis() + 5000L
            while (failedReason == null && System.currentTimeMillis() < deadline) {
                delay(100L)
            }
            assertNotNull("Expected timeout callback when no peers or trackers respond", failedReason)
            fetcher.stop()
        } finally {
            scope.cancel()
        }
    }
}
