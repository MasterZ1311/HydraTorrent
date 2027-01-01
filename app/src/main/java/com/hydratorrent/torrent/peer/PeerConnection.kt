package com.hydratorrent.torrent.peer

import com.hydratorrent.core.model.BlockRequest
import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.PeerEndpoint
import com.hydratorrent.core.model.PeerStateInfo
import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

interface PeerConnectionListener {
    fun onHandshakeCompleted(peer: PeerConnection)
    fun onBitfield(peer: PeerConnection, bitfield: PeerBitfield)
    fun onHave(peer: PeerConnection, pieceIndex: Int)
    fun onAllowedFast(peer: PeerConnection, pieceIndex: Int) {}
    fun onBlockRejected(peer: PeerConnection, request: BlockRequest) {}
    fun onChokeStateChanged(peer: PeerConnection, isChokingUs: Boolean) {}
    fun onChokeStateChanged(peer: PeerConnection, isChokingUs: Boolean, cancelledRequests: List<BlockRequest>) {
        onChokeStateChanged(peer, isChokingUs)
    }
    fun onPieceBlock(peer: PeerConnection, pieceIndex: Int, begin: Int, block: ByteArray)
    fun onDisconnected(peer: PeerConnection, error: Throwable?) {}
    fun onDisconnected(peer: PeerConnection, error: Throwable?, cancelledRequests: List<BlockRequest>) {
        onDisconnected(peer, error)
    }
    fun onExtensionHandshake(peer: PeerConnection, handshake: ExtensionHandshake) {}
    fun onMetadataMessage(peer: PeerConnection, message: MetadataMessage) {}
    fun onPexMessage(peer: PeerConnection, payload: ByteArray) {}
    fun onUploadRequest(peer: PeerConnection, pieceIndex: Int, begin: Int, length: Int) {}
}

class PeerConnection(
    val endpoint: PeerEndpoint,
    val infoHash: ByteArray,
    val ourPeerId: ByteArray,
    val totalPieces: Int,
    val ourBitfield: PeerBitfield? = null,
    val listener: PeerConnectionListener,
    private val scope: CoroutineScope,
    val connectTimeoutMs: Int = 3000,
    val readTimeoutMs: Int = 30000,
    val bandwidthManager: com.hydratorrent.torrent.network.BandwidthManager? = null,
    private val incomingSocket: Socket? = null,
    private val incomingHandshake: PeerHandshake? = null,
    val enableDht: Boolean = true,
    val enablePex: Boolean = true,
    val localMetadataSize: Int? = null
) {
    val infoHashHex: String = infoHash.joinToString("") { "%02x".format(it) }
    var successfulBlocksCount: Int = 0
    var failedBlocksCount: Int = 0
    val performanceScore: Int get() = successfulBlocksCount - (failedBlocksCount * 3)

    fun isStale(): Boolean = System.currentTimeMillis() - lastActivityTime > 120_000L

    private var socket: Socket? = null
    private var inputStream: BufferedInputStream? = null
    private var outputStream: BufferedOutputStream? = null

    private val isRunning = AtomicBoolean(false)
    private var readerJob: Job? = null

    @Volatile
    var peerId: ByteArray? = null
        private set
    @Volatile
    var isChokingUs: Boolean = true
        private set
    @Volatile
    var chokeReceivedAt: Long = 0L
        private set
    @Volatile
    var isInterestedInUs: Boolean = false
        private set
    @Volatile
    var weAreChoking: Boolean = true
        private set
    @Volatile
    var weAreInterested: Boolean = false
        private set

    val peerBitfield: PeerBitfield = PeerBitfield(totalPieces)
    val allowedFastPieces = ConcurrentHashMap.newKeySet<Int>()
    val downloadedBytes = AtomicLong(0L)
    val uploadedBytes = AtomicLong(0L)
    val pendingRequests = ConcurrentHashMap<BlockRequest, Long>()
    @Volatile
    var lastActivityTime: Long = System.currentTimeMillis()
        private set
    @Volatile
    var isHandshakeComplete: Boolean = false
        private set
    @Volatile
    var peerSupportsFastExtension: Boolean = false
        private set
    @Volatile
    var peerSupportsExtensionProtocol: Boolean = false
        private set

    private var speedWindowStart: Long = System.currentTimeMillis()
    private var bytesInWindow: Long = 0L
    @Volatile
    var currentDownloadRateBps: Long = 0L
        private set

    private val requestWireBuffer = ByteArray(17).apply {
        this[0] = 0
        this[1] = 0
        this[2] = 0
        this[3] = 13 // Length = 13
        this[4] = 6  // ID = 6 (Request)
    }

    private fun writeIntToBuffer(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value ushr 24).toByte()
        buf[offset + 1] = (value ushr 16).toByte()
        buf[offset + 2] = (value ushr 8).toByte()
        buf[offset + 3] = value.toByte()
    }

    val stateInfo: PeerStateInfo
        get() = PeerStateInfo(
            endpoint = endpoint,
            isConnected = isRunning.get() && socket?.isConnected == true,
            isHandshakeComplete = isHandshakeComplete,
            isChokingUs = isChokingUs,
            isInterestedInUs = isInterestedInUs,
            isWeChoking = weAreChoking,
            isWeInterested = weAreInterested,
            downloadedBytes = downloadedBytes.get(),
            uploadedBytes = uploadedBytes.get(),
            pendingRequestsCount = pendingRequests.size,
            piecesCount = peerBitfield.countPieces()
        )

    fun start() {
        if (!isRunning.compareAndSet(false, true)) return

        readerJob = scope.launch(Dispatchers.IO) {
            var disconnectError: Throwable? = null
            try {
                if (incomingSocket != null) {
                    handleIncomingConnection(incomingSocket, incomingHandshake)
                } else {
                    connectAndPerformHandshake()
                }
                listener.onHandshakeCompleted(this@PeerConnection)
                readLoop()
            } catch (e: Throwable) {
                if (isActive) {
                    Lg.d(LogCategory.PEER, "Peer $endpoint disconnected: ${e.message}")
                    disconnectError = e
                }
            } finally {
                closeInternal(disconnectError)
            }
        }
    }

    @Volatile
    var peerExtensions: Map<String, Int> = emptyMap()
        private set

    /** BEP 10 advertised request queue depth (`reqq`), validated to 1..2048, or null if absent. */
    @Volatile
    var peerRequestQueueSize: Int? = null
        private set

    /** Configurable per-direction socket buffer size (64 KiB default; reduces 50-peer overhead from 25 MiB to 6.25 MiB). */
    private val streamBufferBytes: Int = 64 * 1024

    private suspend fun connectAndPerformHandshake() = withContext(Dispatchers.IO) {
        val s = Socket()
        socket = s
        s.tcpNoDelay = true
        s.receiveBufferSize = 2097152
        s.sendBufferSize = 524288
        try {
            s.trafficClass = 0x08 // IPTOS_THROUGHPUT
        } catch (_: Exception) {}
        // Set responsive 3.5-second timeout for handshake to avoid stalling connection pool
        s.soTimeout = 3500
        s.connect(InetSocketAddress(endpoint.ip, endpoint.port), connectTimeoutMs)
        s.tcpNoDelay = true
        s.receiveBufferSize = 2097152
        s.sendBufferSize = 524288
        try {
            s.trafficClass = 0x08 // IPTOS_THROUGHPUT
        } catch (_: Exception) {}
        Lg.d(LogCategory.PEER, "[PEER] connected to $endpoint")

        val out = BufferedOutputStream(s.getOutputStream(), streamBufferBytes)
        val inp = BufferedInputStream(s.getInputStream(), streamBufferBytes)
        outputStream = out
        inputStream = inp

        // Send our handshake with BEP 6, BEP 10, and BEP 5 (when not private)
        val ourHandshake = PeerHandshake(
            infoHash = infoHash,
            peerId = ourPeerId,
            reserved = PeerHandshake.createDefaultReserved(enableDht = enableDht)
        )
        PeerWireCodec.writeHandshake(out, ourHandshake)

        // Read peer handshake
        val peerHandshake = PeerWireCodec.readHandshake(inp)

        // Validate info hash matches
        if (!MessageDigest.isEqual(peerHandshake.infoHash, infoHash)) {
            throw IllegalStateException("Peer info hash mismatch")
        }
        peerId = peerHandshake.peerId
        peerSupportsFastExtension = peerHandshake.supportsFastExtension
        peerSupportsExtensionProtocol = peerHandshake.supportsExtensionProtocol
        isHandshakeComplete = true
        chokeReceivedAt = System.currentTimeMillis()
        lastActivityTime = System.currentTimeMillis()
        s.soTimeout = readTimeoutMs
        Lg.d(LogCategory.PEER, "[HANDSHAKE] success with $endpoint (FastExtension=$peerSupportsFastExtension)")

        // If peer supports BEP 10 Extension Protocol, send our extension handshake
        if (peerHandshake.supportsExtensionProtocol) {
            val extMap = buildMap {
                put(ExtensionHandshake.EXTENSION_UT_METADATA, ExtensionHandshake.ID_UT_METADATA)
                if (enablePex) put(ExtensionHandshake.EXTENSION_UT_PEX, ExtensionHandshake.ID_UT_PEX)
            }
            val extHandshake = ExtensionHandshake(extensions = extMap, metadataSize = localMetadataSize)
            PeerWireCodec.writeMessage(out, PeerMessage.Extended(ExtensionHandshake.ID_HANDSHAKE, extHandshake.toBencodeBytes()))
        }

        // If we have pieces, send our bitfield
        if (ourBitfield != null && ourBitfield.countPieces() > 0) {
            PeerWireCodec.writeMessage(out, PeerMessage.Bitfield(ourBitfield.bytes))
        }
    }

    private suspend fun handleIncomingConnection(s: Socket, preReadHandshake: PeerHandshake?) = withContext(Dispatchers.IO) {
        socket = s
        s.tcpNoDelay = true
        s.receiveBufferSize = 2097152
        s.sendBufferSize = 524288
        try {
            s.trafficClass = 0x08 // IPTOS_THROUGHPUT
        } catch (_: Exception) {}
        s.soTimeout = 3500
        val inp = BufferedInputStream(s.getInputStream(), streamBufferBytes)
        val out = BufferedOutputStream(s.getOutputStream(), streamBufferBytes)
        inputStream = inp
        outputStream = out

        val peerHs = preReadHandshake ?: PeerWireCodec.readHandshake(inp)
        if (!MessageDigest.isEqual(peerHs.infoHash, infoHash)) {
            throw IllegalStateException("Peer info hash mismatch")
        }

        // Send our handshake back
        val ourHandshake = PeerHandshake(
            infoHash = infoHash,
            peerId = ourPeerId,
            reserved = PeerHandshake.createDefaultReserved(enableDht = enableDht)
        )
        PeerWireCodec.writeHandshake(out, ourHandshake)

        peerId = peerHs.peerId
        peerSupportsFastExtension = peerHs.supportsFastExtension
        peerSupportsExtensionProtocol = peerHs.supportsExtensionProtocol
        isHandshakeComplete = true
        chokeReceivedAt = System.currentTimeMillis()
        lastActivityTime = System.currentTimeMillis()
        s.soTimeout = readTimeoutMs
        Lg.d(LogCategory.PEER, "[INCOMING_HANDSHAKE] success with $endpoint (FastExtension=$peerSupportsFastExtension)")

        if (peerHs.supportsExtensionProtocol) {
            val extMap = buildMap {
                put(ExtensionHandshake.EXTENSION_UT_METADATA, ExtensionHandshake.ID_UT_METADATA)
                if (enablePex) put(ExtensionHandshake.EXTENSION_UT_PEX, ExtensionHandshake.ID_UT_PEX)
            }
            val extHandshake = ExtensionHandshake(extensions = extMap, metadataSize = localMetadataSize)
            PeerWireCodec.writeMessage(out, PeerMessage.Extended(ExtensionHandshake.ID_HANDSHAKE, extHandshake.toBencodeBytes()))
        }

        if (ourBitfield != null && ourBitfield.countPieces() > 0) {
            PeerWireCodec.writeMessage(out, PeerMessage.Bitfield(ourBitfield.bytes))
        }
    }

    private suspend fun readLoop() = withContext(Dispatchers.IO) {
        val inp = inputStream ?: return@withContext
        val maxFrameLen = maxOf(
            PeerMessage.MAX_MESSAGE_LENGTH,
            if (totalPieces > 0) 1 + ((totalPieces + 7) / 8) else PeerMessage.MAX_MESSAGE_LENGTH
        )

        while (isActive && isRunning.get()) {
            val message = try {
                PeerWireCodec.readMessage(inp, maxFrameLen)
            } catch (e: SocketTimeoutException) {
                // Read timeout: send keep-alive or check liveness
                sendKeepAlive()
                continue
            }

            lastActivityTime = System.currentTimeMillis()

            when (message) {
                is PeerMessage.KeepAlive -> {
                    // Liveness confirmed
                }
                is PeerMessage.Choke -> {
                    isChokingUs = true
                    chokeReceivedAt = System.currentTimeMillis()
                    val chokedRequests = pendingRequests.keys.toList()
                    pendingRequests.clear()
                    listener.onChokeStateChanged(this@PeerConnection, true, chokedRequests)
                }
                is PeerMessage.Unchoke -> {
                    isChokingUs = false
                    chokeReceivedAt = 0L
                    Lg.d(LogCategory.PEER, "[UNCHOKE] received from $endpoint")
                    listener.onChokeStateChanged(this@PeerConnection, false, emptyList())
                }
                is PeerMessage.Interested -> {
                    isInterestedInUs = true
                }
                is PeerMessage.NotInterested -> {
                    isInterestedInUs = false
                }
                is PeerMessage.Have -> {
                    peerBitfield.setPiece(message.pieceIndex, true)
                    listener.onHave(this@PeerConnection, message.pieceIndex)
                }
                is PeerMessage.HaveAll -> {
                    Lg.d(LogCategory.PEER, "[HAVE_ALL] received from $endpoint")
                    peerBitfield.setAll(true)
                    listener.onBitfield(this@PeerConnection, peerBitfield)
                    sendInterested()
                }
                is PeerMessage.HaveNone -> {
                    Lg.d(LogCategory.PEER, "[HAVE_NONE] received from $endpoint")
                    peerBitfield.setAll(false)
                    listener.onBitfield(this@PeerConnection, peerBitfield)
                }
                is PeerMessage.AllowedFast -> {
                    Lg.d(LogCategory.PEER, "[ALLOWED_FAST] piece=${message.pieceIndex} from $endpoint")
                    allowedFastPieces.add(message.pieceIndex)
                    listener.onAllowedFast(this@PeerConnection, message.pieceIndex)
                }
                is PeerMessage.RejectRequest -> {
                    Lg.d(LogCategory.PEER, "[REJECT] piece=${message.index} offset=${message.begin} from $endpoint")
                    val req = BlockRequest(message.index, message.begin, message.length)
                    pendingRequests.remove(req)
                    listener.onBlockRejected(this@PeerConnection, req)
                }
                is PeerMessage.SuggestPiece -> {
                    Lg.d(LogCategory.PEER, "[SUGGEST_PIECE] piece=${message.pieceIndex} from $endpoint")
                }
                is PeerMessage.Bitfield -> {
                    // Update peer bitfield
                    System.arraycopy(
                        message.bitfield,
                        0,
                        peerBitfield.bytes,
                        0,
                        minOf(peerBitfield.bytes.size, message.bitfield.size)
                    )
                    Lg.d(LogCategory.PEER, "[BITFIELD] received from $endpoint")
                    listener.onBitfield(this@PeerConnection, peerBitfield)
                }
                is PeerMessage.Piece -> {
                    bandwidthManager?.acquireDownload(infoHashHex, message.block.size)
                    successfulBlocksCount++
                    val blockSize = message.block.size
                    downloadedBytes.addAndGet(blockSize.toLong())

                    // Track rolling download speed for pipeline scaling
                    val now = System.currentTimeMillis()
                    bytesInWindow += blockSize
                    val dt = now - speedWindowStart
                    if (dt >= 1000L) {
                        currentDownloadRateBps = (bytesInWindow * 1000L) / dt
                        speedWindowStart = now
                        bytesInWindow = 0L
                    }

                    val req = BlockRequest(message.index, message.begin, blockSize)
                    pendingRequests.remove(req)
                    listener.onPieceBlock(this@PeerConnection, message.index, message.begin, message.block)
                }
                is PeerMessage.Extended -> {
                    if (message.extendedId == ExtensionHandshake.ID_HANDSHAKE) {
                        val handshake = ExtensionHandshake.parse(message.payload)
                        peerExtensions = handshake.extensions
                        peerRequestQueueSize = handshake.requestQueueSize
                        listener.onExtensionHandshake(this@PeerConnection, handshake)
                    } else if (message.extendedId == ExtensionHandshake.ID_UT_METADATA) {
                        val metadataMsg = MetadataMessage.parse(message.payload)
                        if (metadataMsg != null) {
                            listener.onMetadataMessage(this@PeerConnection, metadataMsg)
                        }
                    } else if (enablePex && message.extendedId == ExtensionHandshake.ID_UT_PEX) {
                        listener.onPexMessage(this@PeerConnection, message.payload)
                    }
                }
                is PeerMessage.Request -> {
                    listener.onUploadRequest(this@PeerConnection, message.index, message.begin, message.length)
                }
                is PeerMessage.Cancel -> {
                    // Handled if pending upload
                }
            }
        }
    }

    data class BatchSendResult(
        val sent: List<BlockRequest>,
        val skipped: List<BlockRequest>
    )

    @Synchronized
    fun sendRequestsWithResults(requests: List<BlockRequest>): BatchSendResult {
        if (!isRunning.get() || requests.isEmpty()) {
            return BatchSendResult(emptyList(), requests)
        }
        val out = outputStream ?: return BatchSendResult(emptyList(), requests)
        val sent = ArrayList<BlockRequest>(requests.size)
        val skipped = ArrayList<BlockRequest>()
        var writeFailed = false
        try {
            val now = System.currentTimeMillis()
            for (i in requests.indices) {
                val request = requests[i]
                if (pendingRequests.containsKey(request)) {
                    skipped.add(request)
                    continue
                }
                val isAllowedFast = peerSupportsFastExtension && allowedFastPieces.contains(request.pieceIndex)
                if (isChokingUs && !isAllowedFast) {
                    skipped.add(request)
                    continue
                }

                pendingRequests[request] = now
                writeIntToBuffer(requestWireBuffer, 5, request.pieceIndex)
                writeIntToBuffer(requestWireBuffer, 9, request.beginOffset)
                writeIntToBuffer(requestWireBuffer, 13, request.length)
                out.write(requestWireBuffer, 0, 17)
                sent.add(request)
            }
            if (sent.isNotEmpty()) {
                out.flush()
            }
        } catch (e: Exception) {
            writeFailed = true
            closeInternal()
        }
        if (writeFailed) {
            return BatchSendResult(emptyList(), requests)
        }
        return BatchSendResult(sent, skipped)
    }

    @Synchronized
    fun sendRequests(requests: List<BlockRequest>): Int {
        return sendRequestsWithResults(requests).sent.size
    }

    @Synchronized
    fun sendRequest(request: BlockRequest): Boolean {
        return sendRequests(listOf(request)) > 0
    }

    @Synchronized
    fun sweepStalledRequests(timeoutMs: Long = 15_000L): List<BlockRequest> {
        val now = System.currentTimeMillis()
        val stalled = mutableListOf<BlockRequest>()
        val it = pendingRequests.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now - entry.value > timeoutMs) {
                stalled.add(entry.key)
                it.remove()
            }
        }
        return stalled
    }

    @Synchronized
    fun sendInterested() {
        if (!isRunning.get()) return
        val out = outputStream ?: return
        try {
            weAreInterested = true
            Lg.d(LogCategory.PEER, "[INTEREST] sent to $endpoint")
            PeerWireCodec.writeMessage(out, PeerMessage.Interested)
        } catch (e: Exception) {
            closeInternal()
        }
    }

    @Synchronized
    fun sendHave(pieceIndex: Int) {
        if (!isRunning.get()) return
        val out = outputStream ?: return
        try {
            PeerWireCodec.writeMessage(out, PeerMessage.Have(pieceIndex))
        } catch (e: Exception) {
            closeInternal()
        }
    }

    @Synchronized
    fun sendCancel(request: BlockRequest): Boolean {
        val removed = pendingRequests.remove(request) != null
        if (!removed && !isRunning.get()) return false
        val out = outputStream ?: return false
        return try {
            PeerWireCodec.writeMessage(out, PeerMessage.Cancel(request.pieceIndex, request.beginOffset, request.length))
            true
        } catch (e: Exception) {
            closeInternal()
            false
        }
    }

    @Synchronized
    fun sendKeepAlive() {
        if (!isRunning.get()) return
        val out = outputStream ?: return
        try {
            PeerWireCodec.writeMessage(out, PeerMessage.KeepAlive)
        } catch (e: Exception) {
            closeInternal()
        }
    }

    @Synchronized
    fun sendMetadataRequest(piece: Int): Boolean {
        val peerUtMetadataId = peerExtensions["ut_metadata"] ?: return false
        val out = outputStream ?: return false
        return try {
            val payload = MetadataMessage.createRequestBytes(piece)
            PeerWireCodec.writeMessage(out, PeerMessage.Extended(peerUtMetadataId, payload))
            true
        } catch (e: Exception) {
            closeInternal()
            false
        }
    }

    @Synchronized
    fun sendMetadataData(piece: Int, totalSize: Int, data: ByteArray): Boolean {
        val peerUtMetadataId = peerExtensions["ut_metadata"] ?: return false
        val out = outputStream ?: return false
        return try {
            val payload = MetadataMessage.createDataBytes(piece, totalSize, data)
            PeerWireCodec.writeMessage(out, PeerMessage.Extended(peerUtMetadataId, payload))
            true
        } catch (e: Exception) {
            closeInternal()
            false
        }
    }

    @Synchronized
    fun sendMetadataReject(piece: Int): Boolean {
        val peerUtMetadataId = peerExtensions["ut_metadata"] ?: return false
        val out = outputStream ?: return false
        return try {
            val payload = MetadataMessage.createRejectBytes(piece)
            PeerWireCodec.writeMessage(out, PeerMessage.Extended(peerUtMetadataId, payload))
            true
        } catch (e: Exception) {
            closeInternal()
            false
        }
    }

    @Synchronized
    fun sendPex(payload: ByteArray): Boolean {
        val peerPexId = peerExtensions["ut_pex"] ?: return false
        val out = outputStream ?: return false
        return try {
            PeerWireCodec.writeMessage(out, PeerMessage.Extended(peerPexId, payload))
            true
        } catch (e: Exception) {
            closeInternal()
            false
        }
    }

    @Synchronized
    fun sendPiece(index: Int, begin: Int, block: ByteArray): Boolean {
        if (!isRunning.get() || weAreChoking) return false
        val out = outputStream ?: return false
        return try {
            PeerWireCodec.writeMessage(out, PeerMessage.Piece(index, begin, block))
            uploadedBytes.addAndGet(block.size.toLong())
            true
        } catch (e: Exception) {
            closeInternal()
            false
        }
    }

    @Synchronized
    fun sendChoke(choke: Boolean): Boolean {
        if (!isRunning.get()) return false
        val out = outputStream ?: return false
        return try {
            weAreChoking = choke
            val msg = if (choke) PeerMessage.Choke else PeerMessage.Unchoke
            PeerWireCodec.writeMessage(out, msg)
            true
        } catch (e: Exception) {
            closeInternal()
            false
        }
    }

    fun disconnect() {
        closeInternal()
    }

    fun close() {
        closeInternal()
    }

    private fun closeInternal(error: Throwable? = null) {
        if (isRunning.compareAndSet(true, false)) {
            val unfulfilled = pendingRequests.keys.toList()
            readerJob?.cancel()
            try {
                inputStream?.close()
                outputStream?.close()
                socket?.close()
            } catch (e: Exception) {
                // Ignore socket close exception
            }
            pendingRequests.clear()
            listener.onDisconnected(this@PeerConnection, error, unfulfilled)
        }
    }
}
