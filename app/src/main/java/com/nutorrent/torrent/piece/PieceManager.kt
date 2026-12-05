package com.nutorrent.torrent.piece

import com.nutorrent.core.model.BlockRequest
import com.nutorrent.core.model.FilePriority
import com.nutorrent.core.model.PeerBitfield
import com.nutorrent.core.model.PieceState
import com.nutorrent.core.model.TorrentMetadata
import com.nutorrent.core.util.Lg
import com.nutorrent.core.util.LogCategory
import java.util.concurrent.ConcurrentHashMap

data class VerifiedPieceResult(
    val pieceIndex: Int,
    val globalOffset: Long,
    val verifiedData: ByteArray
)

data class PendingPieceVerification(
    val pieceIndex: Int,
    val globalOffset: Long,
    val pieceData: ByteArray,
    val expectedHash: ByteArray
)

class PieceManager(
    val metadata: TorrentMetadata,
    val scheduler: PieceScheduler = RarestFirstPieceScheduler()
) {
    val totalPieces: Int = metadata.piecesCount
    val totalBytes: Long = metadata.totalLength

    private val pieceStates = Array(totalPieces) { PieceState.MISSING }
    private val pieceAvailability = IntArray(totalPieces) { 0 }
    val maxConcurrentPieces: Int = when {
        metadata.pieceLength >= 16L * 1024 * 1024 -> 8   // 128 MB max buffer
        metadata.pieceLength >= 8L * 1024 * 1024 -> 16   // 128 MB max buffer
        metadata.pieceLength >= 4L * 1024 * 1024 -> 24   // 96 MB max buffer
        metadata.pieceLength >= 2L * 1024 * 1024 -> 40   // 80 MB max buffer
        metadata.pieceLength >= 1L * 1024 * 1024 -> 64   // 64 MB max buffer
        metadata.pieceLength >= 512L * 1024 -> 96        // 48 MB max buffer
        else -> 128                                      // <= 32 MB max buffer
    }
    private val activeDownloaders = ConcurrentHashMap<Int, PieceDownloader>()
    private val filePriorities = Array(metadata.files.size) { FilePriority.NORMAL }
    private var cachedPiecePriorities: List<FilePriority> = calculatePiecePriorities()
    val ourBitfield = PeerBitfield(totalPieces)

    var completedPiecesCount: Int = 0
        private set

    var verifiedBytes: Long = 0L
        private set

    private fun calculatePiecePriorities(): List<FilePriority> {
        val result = ArrayList<FilePriority>(totalPieces)
        for (i in 0 until totalPieces) {
            val pieceStart = metadata.getPieceOffset(i)
            val pieceEnd = pieceStart + metadata.getPieceLength(i)
            var maxPriority = FilePriority.DO_NOT_DOWNLOAD

            for (fIdx in metadata.files.indices) {
                val file = metadata.files[fIdx]
                if (file.overlaps(pieceStart, pieceEnd)) {
                    val p = filePriorities[fIdx]
                    if (p.weight > maxPriority.weight) {
                        maxPriority = p
                    }
                }
            }
            result.add(maxPriority)
        }
        return result
    }

    @Synchronized
    fun setFilePriority(fileIndex: Int, priority: FilePriority) {
        if (fileIndex in filePriorities.indices) {
            filePriorities[fileIndex] = priority
            cachedPiecePriorities = calculatePiecePriorities()
        }
    }

    @Synchronized
    fun getFilePriorities(): List<FilePriority> = filePriorities.toList()

    @Synchronized
    fun getPieceStates(): List<PieceState> = pieceStates.toList()

    @Synchronized
    fun computePiecePriorities(): List<FilePriority> = cachedPiecePriorities

    @Synchronized
    fun isEndGame(): Boolean {
        val hasPendingNewPieces = pieceStates.any { it == PieceState.MISSING || it == PieceState.FAILED }
        if (hasPendingNewPieces) return false
        val remainingBlocks = activeDownloaders.values.sumOf { it.remainingBlocksCount() }
        return remainingBlocks in 1..100
    }

    @Synchronized
    fun getPieceState(index: Int): PieceState {
        return pieceStates[index]
    }

    @Synchronized
    fun getPieceStatesList(): List<PieceState> = pieceStates.asList()

    @Synchronized
    fun isComplete(): Boolean {
        val priorities = cachedPiecePriorities
        for (i in 0 until totalPieces) {
            if (priorities[i] != FilePriority.DO_NOT_DOWNLOAD && pieceStates[i] != PieceState.COMPLETE) {
                return false
            }
        }
        return true
    }

    @Synchronized
    fun hasPiece(index: Int): Boolean = index in 0 until totalPieces && ourBitfield.hasPiece(index)

    @Synchronized
    fun onPeerConnected(bitfield: PeerBitfield) {
        for (i in 0 until totalPieces) {
            if (bitfield.hasPiece(i)) {
                pieceAvailability[i]++
            }
        }
    }

    @Synchronized
    fun onPeerHave(pieceIndex: Int) {
        if (pieceIndex in 0 until totalPieces) {
            pieceAvailability[pieceIndex]++
        }
    }

    @Synchronized
    fun onPeerDisconnected(bitfield: PeerBitfield?, cancelledRequests: List<BlockRequest> = emptyList()) {
        if (bitfield != null) {
            for (i in 0 until totalPieces) {
                if (bitfield.hasPiece(i)) {
                    pieceAvailability[i] = maxOf(0, pieceAvailability[i] - 1)
                }
            }
        }
        for (req in cancelledRequests) {
            onBlockRequestFailed(req.pieceIndex, req.beginOffset)
        }
    }

    @Synchronized
    fun hasPiecesWeNeed(peerBitfield: PeerBitfield): Boolean {
        val priorities = cachedPiecePriorities
        for (i in 0 until totalPieces) {
            if (peerBitfield.hasPiece(i) && pieceStates[i] != PieceState.COMPLETE && priorities[i] != FilePriority.DO_NOT_DOWNLOAD) {
                return true
            }
        }
        return false
    }

    @Synchronized
    fun requestNextBlockForPeer(peerBitfield: PeerBitfield): BlockRequest? {
        val inEndGame = isEndGame()
        // 1. Try to find a block in existing active downloaders that this peer has
        for ((pieceIndex, downloader) in activeDownloaders) {
            if (peerBitfield.hasPiece(pieceIndex) && !downloader.isAllBlocksDownloaded()) {
                val block = scheduler.selectNextBlock(downloader, isEndGame = inEndGame)
                if (block != null) return block
            }
        }

        // 1b. Trailing block racing: if an active piece has blocks pending > 4s, race them to prevent pipelined stall
        for ((pieceIndex, downloader) in activeDownloaders) {
            if (peerBitfield.hasPiece(pieceIndex) && !downloader.isAllBlocksDownloaded()) {
                val stalled = downloader.getStalledPendingBlock(4000L)
                if (stalled != null) return stalled
            }
        }

        // 2. Select a new piece to download using the scheduler (budgeted)
        if (activeDownloaders.size >= maxConcurrentPieces) return null
        val piecePriorities = cachedPiecePriorities
        val nextPieceIndex = scheduler.selectNextPiece(peerBitfield, pieceStates.asList(), pieceAvailability, piecePriorities)
            ?: return null

        val pieceLength = metadata.getPieceLength(nextPieceIndex)
        val expectedHash = metadata.pieceHashes[nextPieceIndex]
        val downloader = PieceDownloader(nextPieceIndex, pieceLength, expectedHash)

        activeDownloaders[nextPieceIndex] = downloader
        pieceStates[nextPieceIndex] = PieceState.DOWNLOADING

        return scheduler.selectNextBlock(downloader, isEndGame = false)
    }

    @Synchronized
    fun requestNextBlockForAllowedFast(peerBitfield: PeerBitfield, allowedPieces: Set<Int>): BlockRequest? {
        if (allowedPieces.isEmpty()) return null
        val inEndGame = isEndGame()

        // 1. Check existing active downloaders for allowed fast pieces
        for (pieceIndex in allowedPieces) {
            val downloader = activeDownloaders[pieceIndex]
            if (downloader != null && peerBitfield.hasPiece(pieceIndex) && !downloader.isAllBlocksDownloaded()) {
                val block = scheduler.selectNextBlock(downloader, isEndGame = inEndGame)
                if (block != null) return block
            }
        }

        // 1b. Trailing block racing for allowed fast pieces
        for (pieceIndex in allowedPieces) {
            val downloader = activeDownloaders[pieceIndex]
            if (downloader != null && peerBitfield.hasPiece(pieceIndex) && !downloader.isAllBlocksDownloaded()) {
                val stalled = downloader.getStalledPendingBlock(4000L)
                if (stalled != null) return stalled
            }
        }

        // 2. Pick a new piece from allowed pieces that this peer has and we still need (budgeted)
        if (activeDownloaders.size >= maxConcurrentPieces) return null
        val piecePriorities = cachedPiecePriorities
        val candidate = allowedPieces
            .filter { idx ->
                idx in 0 until totalPieces &&
                    peerBitfield.hasPiece(idx) &&
                    (pieceStates[idx] == PieceState.MISSING || pieceStates[idx] == PieceState.FAILED) &&
                    piecePriorities[idx] != FilePriority.DO_NOT_DOWNLOAD
            }
            .minByOrNull { pieceAvailability[it] } ?: return null

        val pieceLength = metadata.getPieceLength(candidate)
        val expectedHash = metadata.pieceHashes[candidate]
        val downloader = PieceDownloader(candidate, pieceLength, expectedHash)

        activeDownloaders[candidate] = downloader
        pieceStates[candidate] = PieceState.DOWNLOADING

        return scheduler.selectNextBlock(downloader, isEndGame = false)
    }

    @Synchronized
    fun onBlockReceived(pieceIndex: Int, beginOffset: Int, blockData: ByteArray): VerifiedPieceResult? {
        val downloader = activeDownloaders[pieceIndex] ?: return null
        val added = downloader.addBlock(beginOffset, blockData)
        if (!added) return null

        if (downloader.isAllBlocksDownloaded()) {
            pieceStates[pieceIndex] = PieceState.VERIFYING
            val verifiedData = downloader.assembleAndVerify()
            if (verifiedData != null) {
                activeDownloaders.remove(pieceIndex)
                val globalOffset = metadata.getPieceOffset(pieceIndex)
                return VerifiedPieceResult(
                    pieceIndex = pieceIndex,
                    globalOffset = globalOffset,
                    verifiedData = verifiedData
                )
            } else {
                pieceStates[pieceIndex] = PieceState.FAILED
                activeDownloaders.remove(pieceIndex)
                return null
            }
        }
        return null
    }

    /**
     * Fast locked step that records a block and, when the piece is full, removes it for off-lock
     * SHA-1 verification so peer reader threads never stall behind MessageDigest hashing.
     */
    @Synchronized
    fun onBlockReceivedForAsyncVerify(
        pieceIndex: Int,
        beginOffset: Int,
        blockData: ByteArray
    ): PendingPieceVerification? {
        val downloader = activeDownloaders[pieceIndex] ?: return null
        val added = downloader.addBlock(beginOffset, blockData)
        if (!added) return null
        if (!downloader.isAllBlocksDownloaded()) return null

        pieceStates[pieceIndex] = PieceState.VERIFYING
        activeDownloaders.remove(pieceIndex)
        return PendingPieceVerification(
            pieceIndex = pieceIndex,
            globalOffset = metadata.getPieceOffset(pieceIndex),
            pieceData = downloader.pieceData,
            expectedHash = downloader.expectedHash
        )
    }

    @Synchronized
    fun onPieceVerificationFailed(pieceIndex: Int) {
        if (pieceIndex in 0 until totalPieces && pieceStates[pieceIndex] != PieceState.COMPLETE) {
            pieceStates[pieceIndex] = PieceState.FAILED
            activeDownloaders.remove(pieceIndex)
        }
    }

    @Synchronized
    fun onPieceWritten(pieceIndex: Int, byteCount: Int) {
        if (pieceIndex in 0 until totalPieces && pieceStates[pieceIndex] != PieceState.COMPLETE) {
            pieceStates[pieceIndex] = PieceState.COMPLETE
            ourBitfield.setPiece(pieceIndex, true)
            completedPiecesCount++
            verifiedBytes += byteCount
        }
    }

    @Synchronized
    fun onPieceWriteFailed(pieceIndex: Int) {
        if (pieceIndex in 0 until totalPieces && pieceStates[pieceIndex] != PieceState.COMPLETE) {
            pieceStates[pieceIndex] = PieceState.FAILED
            activeDownloaders.remove(pieceIndex)
        }
    }

    @Synchronized
    fun onBlockRequestFailed(pieceIndex: Int, offset: Int) {
        val downloader = activeDownloaders[pieceIndex]
        if (downloader != null) {
            downloader.markBlockRequestFailed(offset)
        }
    }

    @Synchronized
    fun markPieceCompleteFromStorage(pieceIndex: Int) {
        if (pieceIndex in 0 until totalPieces && pieceStates[pieceIndex] != PieceState.COMPLETE) {
            pieceStates[pieceIndex] = PieceState.COMPLETE
            ourBitfield.setPiece(pieceIndex, true)
            completedPiecesCount++
            verifiedBytes += metadata.getPieceLength(pieceIndex)
        }
    }

    @Synchronized
    fun markPieceIncomplete(pieceIndex: Int) {
        if (pieceIndex in 0 until totalPieces) {
            if (pieceStates[pieceIndex] == PieceState.COMPLETE || ourBitfield.hasPiece(pieceIndex)) {
                completedPiecesCount = maxOf(0, completedPiecesCount - 1)
                verifiedBytes = maxOf(0L, verifiedBytes - metadata.getPieceLength(pieceIndex))
            }
            pieceStates[pieceIndex] = PieceState.MISSING
            ourBitfield.setPiece(pieceIndex, false)
            activeDownloaders.remove(pieceIndex)
        }
    }

    @Synchronized
    fun resetAllPieces() {
        for (i in 0 until totalPieces) {
            pieceStates[i] = PieceState.MISSING
            ourBitfield.setPiece(i, false)
        }
        completedPiecesCount = 0
        verifiedBytes = 0L
        activeDownloaders.clear()
    }

    @Synchronized
    fun markAllPiecesComplete() {
        for (i in 0 until totalPieces) {
            pieceStates[i] = PieceState.COMPLETE
        }
        ourBitfield.setAll(true)
        completedPiecesCount = totalPieces
        verifiedBytes = metadata.totalLength
        activeDownloaders.clear()
    }

    @Synchronized
    fun restoreFromBitfield(bitfieldBytes: ByteArray) {
        resetAllPieces()
        val copyLen = minOf(ourBitfield.bytes.size, bitfieldBytes.size)
        System.arraycopy(bitfieldBytes, 0, ourBitfield.bytes, 0, copyLen)
        for (i in 0 until totalPieces) {
            if (ourBitfield.hasPiece(i)) {
                pieceStates[i] = PieceState.COMPLETE
                completedPiecesCount++
                verifiedBytes += metadata.getPieceLength(i)
            }
        }
    }

    var isSequential: Boolean
        get() = (scheduler as? RarestFirstPieceScheduler)?.isSequential == true
        set(value) {
            (scheduler as? RarestFirstPieceScheduler)?.isSequential = value
        }

    /**
     * Returns the contiguous length in bytes verified from the start (offset 0) of the specified file.
     * Useful for streaming playback buffers and sequential media read-ahead verification.
     */
    @Synchronized
    fun availableVerifiedRange(fileIndex: Int): Long {
        if (fileIndex !in metadata.files.indices) return 0L
        val file = metadata.files[fileIndex]
        if (file.length == 0L) return 0L

        var currentOffset = file.startByte
        while (currentOffset < file.endByte) {
            val pieceIdx = (currentOffset / metadata.pieceLength).toInt().coerceIn(0, totalPieces - 1)
            if (!ourBitfield.hasPiece(pieceIdx)) {
                break
            }
            val pieceEnd = metadata.getPieceOffset(pieceIdx) + metadata.getPieceLength(pieceIdx)
            currentOffset = minOf(file.endByte, pieceEnd)
        }
        return currentOffset - file.startByte
    }
}
