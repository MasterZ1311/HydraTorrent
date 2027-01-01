package com.hydratorrent.torrent.peer

import com.hydratorrent.core.model.BlockRequest
import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.PeerEndpoint
import com.hydratorrent.core.model.PeerStateInfo
import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class PeerConnectionManager(
    val infoHash: ByteArray,
    val ourPeerId: ByteArray,
    val totalPieces: Int,
    val ourBitfield: PeerBitfield,
    private val scope: CoroutineScope,
    var maxConnections: Int = 60,
    val listener: PeerConnectionListener,
    val bandwidthManager: com.hydratorrent.torrent.network.BandwidthManager? = null,
    val isPrivate: Boolean = false,
    val localMetadataSize: Int? = null
) {
    companion object {
        const val MAX_KNOWN_PEERS = 2000
    }

    private val mutex = Mutex()
    private val knownPeersSet = ConcurrentHashMap.newKeySet<PeerEndpoint>()
    private val knownPeersOrder = java.util.concurrent.ConcurrentLinkedQueue<PeerEndpoint>()
    private val activeConnections = ConcurrentHashMap<PeerEndpoint, PeerConnection>()
    private val pendingConnections = ConcurrentHashMap<PeerEndpoint, PeerConnection>()
    private val failedPeers = ConcurrentHashMap<PeerEndpoint, Long>()
    private val failureCounts = ConcurrentHashMap<PeerEndpoint, Int>()

    val activeCount: Int
        get() = activeConnections.size

    val totalKnownCount: Int
        get() = knownPeersSet.size

    val connectedSeedsCount: Int
        get() = activeConnections.values.count { totalPieces > 0 && it.peerBitfield.countPieces() >= totalPieces }

    private fun recordKnownPeer(ep: PeerEndpoint): Boolean {
        if (!knownPeersSet.add(ep)) return false
        knownPeersOrder.add(ep)
        while (knownPeersSet.size > MAX_KNOWN_PEERS) {
            val evicted = knownPeersOrder.poll() ?: break
            if (!activeConnections.containsKey(evicted) && !pendingConnections.containsKey(evicted)) {
                knownPeersSet.remove(evicted)
            }
        }
        return true
    }

    fun addPeers(endpoints: List<PeerEndpoint>) {
        var addedAny = false
        for (ep in endpoints) {
            if (recordKnownPeer(ep)) {
                addedAny = true
            }
        }
        if (addedAny) {
            reconnectIfNeeded()
        }
    }

    fun reconnectIfNeeded() {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val now = System.currentTimeMillis()
                // Sweep stale connections (> 120s inactivity) with proper backoff
                val staleList = activeConnections.values.filter { it.isStale() }
                for (stale in staleList) {
                    stale.close()
                    activeConnections.remove(stale.endpoint)
                    val count = (failureCounts[stale.endpoint] ?: 0) + 1
                    failureCounts[stale.endpoint] = count
                    val backoffMs = minOf(180_000L, 15_000L * (1L shl minOf(count - 1, 3)))
                    failedPeers[stale.endpoint] = now + backoffMs
                }

                val needed = maxConnections - (activeConnections.size + pendingConnections.size)
                if (needed <= 0) return@withLock

                failedPeers.entries.removeIf { it.value <= now }

                val candidates = knownPeersSet.filter { ep ->
                    !activeConnections.containsKey(ep) &&
                    !pendingConnections.containsKey(ep) &&
                    !failedPeers.containsKey(ep)
                }.take(needed)

                for (ep in candidates) {
                    connectToPeer(ep)
                }
            }
        }
    }

    private fun createWrappedListener(): PeerConnectionListener = object : PeerConnectionListener {
        override fun onHandshakeCompleted(peer: PeerConnection) {
            pendingConnections.remove(peer.endpoint)
            failureCounts.remove(peer.endpoint)
            activeConnections[peer.endpoint] = peer
            listener.onHandshakeCompleted(peer)
            if (activeConnections.size < maxConnections) {
                reconnectIfNeeded()
            }
        }

        override fun onBitfield(peer: PeerConnection, bitfield: PeerBitfield) {
            listener.onBitfield(peer, bitfield)
        }

        override fun onHave(peer: PeerConnection, pieceIndex: Int) {
            listener.onHave(peer, pieceIndex)
        }

        override fun onAllowedFast(peer: PeerConnection, pieceIndex: Int) {
            listener.onAllowedFast(peer, pieceIndex)
        }

        override fun onBlockRejected(peer: PeerConnection, request: BlockRequest) {
            listener.onBlockRejected(peer, request)
        }

        override fun onChokeStateChanged(peer: PeerConnection, isChokingUs: Boolean, cancelledRequests: List<BlockRequest>) {
            listener.onChokeStateChanged(peer, isChokingUs, cancelledRequests)
        }

        override fun onPieceBlock(peer: PeerConnection, pieceIndex: Int, begin: Int, block: ByteArray) {
            listener.onPieceBlock(peer, pieceIndex, begin, block)
        }

        override fun onExtensionHandshake(peer: PeerConnection, handshake: ExtensionHandshake) {
            listener.onExtensionHandshake(peer, handshake)
        }

        override fun onMetadataMessage(peer: PeerConnection, message: MetadataMessage) {
            listener.onMetadataMessage(peer, message)
        }

        override fun onPexMessage(peer: PeerConnection, payload: ByteArray) {
            listener.onPexMessage(peer, payload)
        }

        override fun onUploadRequest(peer: PeerConnection, pieceIndex: Int, begin: Int, length: Int) {
            listener.onUploadRequest(peer, pieceIndex, begin, length)
        }

        override fun onDisconnected(peer: PeerConnection, error: Throwable?, cancelledRequests: List<BlockRequest>) {
            pendingConnections.remove(peer.endpoint)
            activeConnections.remove(peer.endpoint)
            if (error != null) {
                val count = (failureCounts[peer.endpoint] ?: 0) + 1
                failureCounts[peer.endpoint] = count
                val backoffMs = minOf(180_000L, 15_000L * (1L shl minOf(count - 1, 3)))
                failedPeers[peer.endpoint] = System.currentTimeMillis() + backoffMs
            }
            listener.onDisconnected(peer, error, cancelledRequests)
            reconnectIfNeeded()
        }
    }

    private fun connectToPeer(endpoint: PeerEndpoint) {
        val conn = PeerConnection(
            endpoint = endpoint,
            infoHash = infoHash,
            ourPeerId = ourPeerId,
            totalPieces = totalPieces,
            ourBitfield = ourBitfield,
            listener = createWrappedListener(),
            scope = scope,
            connectTimeoutMs = 3000,
            bandwidthManager = bandwidthManager,
            enableDht = !isPrivate,
            enablePex = !isPrivate,
            localMetadataSize = localMetadataSize
        )
        pendingConnections[endpoint] = conn
        conn.start()
    }

    fun acceptIncomingPeer(socket: java.net.Socket, handshake: PeerHandshake): Boolean {
        val remoteIp = socket.inetAddress?.hostAddress ?: return false
        val remotePort = socket.port
        val endpoint = PeerEndpoint(remoteIp, remotePort)

        if (activeConnections.containsKey(endpoint) || pendingConnections.containsKey(endpoint)) {
            try { socket.close() } catch (ignored: Exception) {}
            return false
        }

        if (activeConnections.size + pendingConnections.size >= maxConnections) {
            try { socket.close() } catch (ignored: Exception) {}
            return false
        }

        recordKnownPeer(endpoint)

        val conn = PeerConnection(
            endpoint = endpoint,
            infoHash = infoHash,
            ourPeerId = ourPeerId,
            totalPieces = totalPieces,
            ourBitfield = ourBitfield,
            listener = createWrappedListener(),
            scope = scope,
            connectTimeoutMs = 5000,
            bandwidthManager = bandwidthManager,
            incomingSocket = socket,
            incomingHandshake = handshake,
            enableDht = !isPrivate,
            enablePex = !isPrivate,
            localMetadataSize = localMetadataSize
        )
        pendingConnections[endpoint] = conn
        conn.start()
        return true
    }

    fun updateMaxConnections(newLimit: Int) {
        maxConnections = newLimit
        reconnectIfNeeded()
    }

    fun broadcastHave(pieceIndex: Int) {
        for (conn in activeConnections.values) {
            conn.sendHave(pieceIndex)
        }
    }

    fun broadcastCancel(request: BlockRequest, exceptEndpoint: PeerEndpoint? = null) {
        for (conn in activeConnections.values) {
            if (exceptEndpoint != null && conn.endpoint == exceptEndpoint) continue
            if (conn.pendingRequests.containsKey(request)) {
                conn.sendCancel(request)
            }
        }
    }

    fun broadcastPex(message: PexMessage) {
        if (isPrivate) return
        val payload = message.toBencodeBytes()
        for (conn in activeConnections.values) {
            conn.sendPex(payload)
        }
    }

    fun getConnectedEndpoints(): List<PeerEndpoint> = activeConnections.keys.toList()

    fun getActiveConnections(): List<PeerConnection> = activeConnections.values.toList()

    fun getPeerStateInfos(): List<PeerStateInfo> =
        (activeConnections.values + pendingConnections.values).map { it.stateInfo }

    fun disconnectAll() {
        for (conn in activeConnections.values) {
            conn.disconnect()
        }
        for (conn in pendingConnections.values) {
            conn.disconnect()
        }
        activeConnections.clear()
        pendingConnections.clear()
    }
}
