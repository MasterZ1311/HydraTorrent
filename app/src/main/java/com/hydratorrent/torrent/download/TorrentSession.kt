package com.hydratorrent.torrent.download

import com.hydratorrent.core.model.AppError
import com.hydratorrent.core.model.BlockRequest
import com.hydratorrent.core.model.FilePriority
import com.hydratorrent.core.model.PauseReason
import com.hydratorrent.core.model.PeerBitfield
import com.hydratorrent.core.model.PeerStateInfo
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.core.model.TorrentProgress
import com.hydratorrent.core.model.TorrentState
import com.hydratorrent.core.model.TrackerInfo
import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import com.hydratorrent.data.storage.FastResumeData
import com.hydratorrent.data.storage.FastResumeManager
import com.hydratorrent.data.storage.TorrentStorage
import com.hydratorrent.torrent.peer.MetadataMessage
import com.hydratorrent.torrent.peer.PeerConnection
import com.hydratorrent.torrent.peer.PeerConnectionListener
import com.hydratorrent.torrent.peer.PeerConnectionManager
import com.hydratorrent.torrent.peer.PexMessage
import com.hydratorrent.torrent.piece.PieceManager
import com.hydratorrent.torrent.tracker.DefaultTrackerClient
import com.hydratorrent.torrent.tracker.PeerIdGenerator
import com.hydratorrent.torrent.tracker.TrackerAnnounceRequest
import com.hydratorrent.torrent.tracker.TrackerClient
import com.hydratorrent.torrent.tracker.TrackerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class TorrentSession(
    val metadata: TorrentMetadata,
    var storage: TorrentStorage,
    val trackerClient: TrackerClient = DefaultTrackerClient(),
    private val scope: CoroutineScope,
    maxPeerConnections: Int = 60,
    val bandwidthManager: com.hydratorrent.torrent.network.BandwidthManager? = null,
    val dhtNode: com.hydratorrent.torrent.dht.DhtNode? = null,
    val listenPort: Int = 6881,
    val initialPeers: Collection<com.hydratorrent.core.model.PeerEndpoint> = emptyList(),
    val rawInfoBytes: ByteArray? = null,
    @Volatile var autoStopOnComplete: Boolean = true
) {
    companion object {
        const val MAX_PIECE_FAILURES = 5
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val trackerDispatcher = Dispatchers.IO.limitedParallelism(8)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val verifyDispatcher = Dispatchers.Default.limitedParallelism(2)
    private val inFlightIoJobs = ConcurrentHashMap.newKeySet<Job>()
    private val pieceFailureCounts = ConcurrentHashMap<Int, Int>()
    private val completionFired = java.util.concurrent.atomic.AtomicBoolean(false)
    private val isDisposed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val nextAnnounceDueMs = ConcurrentHashMap<String, Long>()
    private val trackerFailures = ConcurrentHashMap<String, Int>()
    private val ourPeerId = PeerIdGenerator.generate()
    val pieceManager = PieceManager(metadata)
    val uploadManager = UploadManager(metadata, storage, pieceManager, bandwidthManager = bandwidthManager)
    private val speedCalculator = SpeedCalculator()
    private val usefulSpeedCalculator = SpeedCalculator()
    private val uploadSpeedCalculator = SpeedCalculator()
    private var lastCheckpointTimeMs: Long = System.currentTimeMillis()
    private var lastCheckpointVerifiedBytes: Long = 0L
    private val checkpointIntervalMs: Long = 15_000L
    private val checkpointDirtyBytes: Long = 16L * 1024L * 1024L

    var isSequentialDownload: Boolean
        get() = pieceManager.isSequential
        set(value) {
            pieceManager.isSequential = value
        }

    fun availableVerifiedRange(fileIndex: Int): Long = pieceManager.availableVerifiedRange(fileIndex)

    fun applySelectedFiles(selectedIndices: Set<Int>?) {
        if (selectedIndices == null) {
            for (file in metadata.files) {
                pieceManager.setFilePriority(file.index, FilePriority.NORMAL)
            }
            storage.selectedFileIndices = null
            return
        }
        for (file in metadata.files) {
            val priority = if (selectedIndices.contains(file.index)) FilePriority.NORMAL else FilePriority.DO_NOT_DOWNLOAD
            pieceManager.setFilePriority(file.index, priority)
        }
        storage.selectedFileIndices = selectedIndices
    }

    fun setFilePriority(fileIndex: Int, priority: FilePriority) {
        pieceManager.setFilePriority(fileIndex, priority)
        val priorities = pieceManager.getFilePriorities()
        val selected = priorities.mapIndexedNotNull { idx, p ->
            if (p != FilePriority.DO_NOT_DOWNLOAD) idx else null
        }.toSet()
        storage.selectedFileIndices = if (selected.size >= metadata.files.size) null else selected
    }

    private val _state = MutableStateFlow(TorrentState.QUEUED)
    val state: StateFlow<TorrentState> = _state.asStateFlow()

    private val _pauseReason = MutableStateFlow(PauseReason.NONE)
    val pauseReason: StateFlow<PauseReason> = _pauseReason.asStateFlow()

    var onStateChanged: ((TorrentState) -> Unit)? = null

    private fun setState(newState: TorrentState) {
        val changed = synchronized(this) {
            if ((_state.value == TorrentState.PAUSED || _state.value == TorrentState.QUEUED || _state.value == TorrentState.ERROR || !_state.value.isActive) &&
                newState != TorrentState.PAUSED && newState != TorrentState.ERROR) {
                return
            }
            if (_state.value != newState) {
                Lg.i(LogCategory.ENGINE, "[TORRENT_STATE] ${metadata.name} -> $newState")
                _state.value = newState
                true
            } else {
                false
            }
        }
        if (changed) {
            onStateChanged?.invoke(newState)
        }
    }

    private val _progress = MutableStateFlow(
        TorrentProgress(
            totalBytes = metadata.totalLength,
            totalPieces = metadata.piecesCount
        )
    )
    val progress: StateFlow<TorrentProgress> = _progress.asStateFlow()

    private val _peers = MutableStateFlow<List<PeerStateInfo>>(emptyList())
    val peers: StateFlow<List<PeerStateInfo>> = _peers.asStateFlow()

    private val _trackers = MutableStateFlow<List<TrackerInfo>>(
        if (metadata.isPrivate) {
            metadata.announceList.distinct().map { TrackerInfo(url = it) }
        } else {
            (
                metadata.announceList +
                com.hydratorrent.torrent.metadata.MagnetMetadataFetcher.FALLBACK_TRACKERS +
                com.hydratorrent.torrent.tracker.CommunityTrackersSync.getCachedTrackers()
                    .filterNot { it.startsWith("wss://", ignoreCase = true) }
            ).distinct().map { TrackerInfo(url = it) }
        }
    )
    val trackers: StateFlow<List<TrackerInfo>> = _trackers.asStateFlow()

    private val _verificationProgress = MutableStateFlow(0f)
    val verificationProgress: StateFlow<Float> = _verificationProgress.asStateFlow()

    private val _lastError = MutableStateFlow<AppError?>(null)
    val lastError: StateFlow<AppError?> = _lastError.asStateFlow()

    internal var trackerReportedSeeds: Int? = null

    fun setLastError(error: AppError?) {
        _lastError.value = error
    }

    fun setError(error: AppError) {
        val changed = synchronized(this) {
            activeJob?.cancel()
            statsJob?.cancel()
            announceJob?.cancel()
            dhtJob?.cancel()
            peerManager.disconnectAll()
            storage.close()
            _lastError.value = error
            _pauseReason.value = PauseReason.NONE
            val stateChanged = (_state.value != TorrentState.ERROR)
            _state.value = TorrentState.ERROR
            _progress.value = _progress.value.copy(downloadSpeedBps = 0L, etaSeconds = null, connectedPeers = 0)
            stateChanged
        }
        if (changed) {
            onStateChanged?.invoke(TorrentState.ERROR)
        }
    }

    private var activeJob: Job? = null
    private var statsJob: Job? = null
    private var announceJob: Job? = null
    private var dhtJob: Job? = null
    private val totalRawDownloadedBytes = AtomicLong(0L)

    private val peerListener = object : PeerConnectionListener {
        override fun onHandshakeCompleted(peer: PeerConnection) {
            Lg.d(LogCategory.PEER, "Handshake completed with peer ${peer.endpoint}")
            if (pieceManager.hasPiecesWeNeed(peer.peerBitfield) && !peer.weAreInterested) {
                peer.sendInterested()
            }
            requestWorkForPeer(peer)
        }

        override fun onBitfield(peer: PeerConnection, bitfield: PeerBitfield) {
            pieceManager.onPeerConnected(bitfield)
            if (pieceManager.hasPiecesWeNeed(bitfield) && !peer.weAreInterested) {
                peer.sendInterested()
            }
            requestWorkForPeer(peer)
        }

        override fun onHave(peer: PeerConnection, pieceIndex: Int) {
            pieceManager.onPeerHave(pieceIndex)
            if (pieceManager.hasPiecesWeNeed(peer.peerBitfield) && !peer.weAreInterested) {
                peer.sendInterested()
            }
            requestWorkForPeer(peer)
        }

        override fun onAllowedFast(peer: PeerConnection, pieceIndex: Int) {
            Lg.d(LogCategory.PEER, "Peer ${peer.endpoint} allowed fast piece $pieceIndex")
            if (pieceManager.hasPiecesWeNeed(peer.peerBitfield) && !peer.weAreInterested) {
                peer.sendInterested()
            }
            requestWorkForPeer(peer)
        }

        override fun onBlockRejected(peer: PeerConnection, request: BlockRequest) {
            Lg.d(LogCategory.PEER, "Peer ${peer.endpoint} rejected request $request")
            pieceManager.onBlockRequestFailed(request.pieceIndex, request.beginOffset)
            requestWorkForPeer(peer)
        }

        override fun onChokeStateChanged(peer: PeerConnection, isChokingUs: Boolean, cancelledRequests: List<BlockRequest>) {
            if (isChokingUs) {
                for (req in cancelledRequests) {
                    pieceManager.onBlockRequestFailed(req.pieceIndex, req.beginOffset)
                }
                if (peer.allowedFastPieces.isNotEmpty()) {
                    requestWorkForPeer(peer)
                }
            } else {
                if (pieceManager.hasPiecesWeNeed(peer.peerBitfield) && !peer.weAreInterested) {
                    peer.sendInterested()
                }
                requestWorkForPeer(peer)
            }
        }

        override fun onPieceBlock(peer: PeerConnection, pieceIndex: Int, begin: Int, block: ByteArray) {
            if (isDisposed.get() || !_state.value.isActive) return
            totalRawDownloadedBytes.addAndGet(block.size.toLong())
            if (pieceManager.isEndGame()) {
                peerManager.broadcastCancel(BlockRequest(pieceIndex, begin, block.size), exceptEndpoint = peer.endpoint)
            }
            val pendingVerification = pieceManager.onBlockReceivedForAsyncVerify(pieceIndex, begin, block)

            if (pendingVerification != null) {
                // Verify SHA-1 off the synchronized PieceManager lock with bounded concurrency
                val job = scope.launch(verifyDispatcher) {
                    if (isDisposed.get() || !_state.value.isActive) {
                        pieceManager.onPieceVerificationFailed(pendingVerification.pieceIndex)
                        return@launch
                    }
                    val computedHash = try {
                        MessageDigest.getInstance("SHA-1").digest(pendingVerification.pieceData)
                    } catch (e: Throwable) {
                        pieceManager.onPieceVerificationFailed(pendingVerification.pieceIndex)
                        return@launch
                    }
                    if (!MessageDigest.isEqual(computedHash, pendingVerification.expectedHash)) {
                        val fails = (pieceFailureCounts[pendingVerification.pieceIndex] ?: 0) + 1
                        pieceFailureCounts[pendingVerification.pieceIndex] = fails
                        Lg.w(LogCategory.PIECE, "[VERIFY] piece=${pendingVerification.pieceIndex} FAIL ($fails/$MAX_PIECE_FAILURES)")
                        pieceManager.onPieceVerificationFailed(pendingVerification.pieceIndex)
                        if (fails >= MAX_PIECE_FAILURES) {
                            setError(AppError.CorruptPiece(pendingVerification.pieceIndex))
                            return@launch
                        }
                        for (activePeer in peerManager.getActiveConnections()) {
                            requestWorkForPeer(activePeer)
                        }
                        return@launch
                    }
                    pieceFailureCounts.remove(pendingVerification.pieceIndex)
                    if (isDisposed.get() || !_state.value.isActive) {
                        pieceManager.onPieceVerificationFailed(pendingVerification.pieceIndex)
                        return@launch
                    }
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        if (isDisposed.get() || !_state.value.isActive) {
                            pieceManager.onPieceVerificationFailed(pendingVerification.pieceIndex)
                            return@withContext
                        }
                        try {
                            storage.writePiece(pendingVerification.globalOffset, pendingVerification.pieceData)
                            if (isDisposed.get() || !_state.value.isActive) {
                                return@withContext
                            }
                            pieceManager.onPieceWritten(pendingVerification.pieceIndex, pendingVerification.pieceData.size)
                            Lg.i(LogCategory.STORAGE, "[STORAGE] piece=${pendingVerification.pieceIndex} written")
                            updateProgressSnapshot()
                            peerManager.broadcastHave(pendingVerification.pieceIndex)

                            if (pieceManager.isComplete()) {
                                onDownloadCompleted()
                            } else {
                                val nowMs = System.currentTimeMillis()
                                val dirtyBytes = (pieceManager.verifiedBytes - lastCheckpointVerifiedBytes).coerceAtLeast(0L)
                                if (nowMs - lastCheckpointTimeMs >= checkpointIntervalMs || dirtyBytes >= checkpointDirtyBytes) {
                                    lastCheckpointTimeMs = nowMs
                                    lastCheckpointVerifiedBytes = pieceManager.verifiedBytes
                                    FastResumeManager.save(
                                        FastResumeData(
                                            infoHash = metadata.torrentId.hex,
                                            isComplete = false,
                                            completedPieces = pieceManager.completedPiecesCount,
                                            totalPieces = metadata.piecesCount,
                                            verifiedBytes = pieceManager.verifiedBytes,
                                            totalBytes = metadata.totalLength,
                                            bitfield = pieceManager.ourBitfield.bytes.clone()
                                        )
                                    )
                                }
                            }
                        } catch (_: java.nio.channels.ClosedChannelException) {
                            pieceManager.onPieceWriteFailed(pendingVerification.pieceIndex)
                        } catch (e: AppError) {
                            pieceManager.onPieceWriteFailed(pendingVerification.pieceIndex)
                            if (!isDisposed.get() && _state.value.isActive) {
                                Lg.e(LogCategory.STORAGE, "Storage error writing piece ${pendingVerification.pieceIndex}: ${e.userMessage}", e)
                                setError(e)
                            }
                        } catch (e: Throwable) {
                            pieceManager.onPieceWriteFailed(pendingVerification.pieceIndex)
                            if (!isDisposed.get() && _state.value.isActive) {
                                Lg.e(LogCategory.STORAGE, "Failed writing piece ${pendingVerification.pieceIndex}", e)
                                val appError = AppError.fromThrowable(e, storage.getAvailableSpace(), metadata.totalLength)
                                setError(appError)
                            }
                        }
                    }
                }
                inFlightIoJobs.add(job)
                job.invokeOnCompletion { inFlightIoJobs.remove(job) }
            }

            requestWorkForPeer(peer)
        }

        override fun onPexMessage(peer: PeerConnection, payload: ByteArray) {
            if (metadata.isPrivate) return
            val pex = PexMessage.parse(payload) ?: return
            if (pex.allAdded.isNotEmpty()) {
                peerManager.addPeers(pex.allAdded)
            }
        }

        override fun onMetadataMessage(peer: PeerConnection, message: MetadataMessage) {
            if (message is MetadataMessage.Request) {
                val info = rawInfoBytes
                if (info == null) {
                    peer.sendMetadataReject(message.piece)
                    return
                }
                val start = message.piece * MetadataMessage.BLOCK_SIZE
                if (message.piece < 0 || start >= info.size) {
                    peer.sendMetadataReject(message.piece)
                    return
                }
                val end = minOf(info.size, start + MetadataMessage.BLOCK_SIZE)
                val slice = info.copyOfRange(start, end)
                peer.sendMetadataData(message.piece, info.size, slice)
            }
        }

        override fun onUploadRequest(peer: PeerConnection, pieceIndex: Int, begin: Int, length: Int) {
            if (isDisposed.get() || !_state.value.isActive) return
            val job = scope.launch(Dispatchers.IO) {
                if (isDisposed.get() || !_state.value.isActive) return@launch
                try {
                    uploadManager.handleBlockRequest(peer, pieceIndex, begin, length)
                } catch (_: java.nio.channels.ClosedChannelException) {
                } catch (e: Throwable) {
                    if (!isDisposed.get() && _state.value.isActive) {
                        Lg.d(LogCategory.PEER, "Upload request failed for piece $pieceIndex: ${e.message}")
                    }
                }
            }
            inFlightIoJobs.add(job)
            job.invokeOnCompletion { inFlightIoJobs.remove(job) }
        }

        override fun onDisconnected(peer: PeerConnection, error: Throwable?, cancelledRequests: List<BlockRequest>) {
            pieceManager.onPeerDisconnected(peer.peerBitfield, cancelledRequests)
        }
    }

    val peerManager: PeerConnectionManager

    init {
        peerManager = PeerConnectionManager(
            infoHash = metadata.torrentId.bytes,
            ourPeerId = ourPeerId,
            totalPieces = metadata.piecesCount,
            ourBitfield = pieceManager.ourBitfield,
            scope = scope,
            maxConnections = maxPeerConnections,
            listener = peerListener,
            bandwidthManager = bandwidthManager,
            isPrivate = metadata.isPrivate,
            localMetadataSize = rawInfoBytes?.size
        )
        if (initialPeers.isNotEmpty()) {
            peerManager.addPeers(initialPeers.toList())
        }
    }

    /**
     * Instantly sets the session to completed/seeding state from cached data without disk verification.
     */
    @Synchronized
    fun fastResumeSeeding() {
        pieceManager.markAllPiecesComplete()
        _verificationProgress.value = 1f
        _progress.value = _progress.value.copy(
            verifiedBytes = metadata.totalLength,
            completedPieces = metadata.piecesCount,
            downloadSpeedBps = 0L,
            etaSeconds = null
        )
        _state.value = TorrentState.SEEDING
    }

    /**
     * Restores state from cached fast-resume data.
     */
    @Synchronized
    fun restoreFastResume(resumeData: FastResumeData) {
        if (resumeData.isComplete) {
            fastResumeSeeding()
        } else {
            pieceManager.restoreFromBitfield(resumeData.bitfield)
            _verificationProgress.value = 1f
            _progress.value = _progress.value.copy(
                verifiedBytes = pieceManager.verifiedBytes,
                completedPieces = pieceManager.completedPiecesCount
            )
        }
    }

    fun start() {
        data class StartPlan(
            val targetState: TorrentState,
            val cachedResume: FastResumeData?,
            val isAlreadyComplete: Boolean
        )

        val plan: StartPlan? = synchronized(this) {
            if (_state.value.isActive) return
            isDisposed.set(false)
            _pauseReason.value = PauseReason.NONE
            _lastError.value = null
            activeJob?.cancel()

            // Synchronously determine and set the active state so the UI and engine immediately reflect it without delay
            val rawResume = FastResumeManager.load(metadata.torrentId.hex)
            val cachedResume = rawResume?.takeIf {
                it.totalPieces == metadata.piecesCount &&
                    it.totalBytes == metadata.totalLength &&
                    it.completedPieces in 0..metadata.piecesCount
            }
            val isFullyCompleted = (cachedResume?.isComplete == true && cachedResume.completedPieces == metadata.piecesCount) ||
                (pieceManager.isComplete() && pieceManager.completedPiecesCount == metadata.piecesCount) ||
                _state.value == TorrentState.SEEDING ||
                _state.value == TorrentState.COMPLETED

            val targetState = if (isFullyCompleted) {
                completionFired.set(true)
                fastResumeSeeding()
                if (autoStopOnComplete) TorrentState.COMPLETED else TorrentState.SEEDING
            } else if (pieceManager.isComplete() && pieceManager.completedPiecesCount > 0) {
                completionFired.set(true)
                if (autoStopOnComplete) TorrentState.COMPLETED else TorrentState.SEEDING
            } else if (cachedResume != null && (cachedResume.completedPieces > 0 || pieceManager.completedPiecesCount > 0)) {
                if (pieceManager.completedPiecesCount == 0 && cachedResume.bitfield.isNotEmpty()) {
                    pieceManager.restoreFromBitfield(cachedResume.bitfield)
                }
                _verificationProgress.value = 1f
                _progress.value = _progress.value.copy(
                    verifiedBytes = pieceManager.verifiedBytes,
                    completedPieces = pieceManager.completedPiecesCount,
                    wantedBytesTotal = pieceManager.getWantedBytesTotal(),
                    wantedBytesComplete = pieceManager.getWantedBytesComplete()
                )
                if (pieceManager.isComplete()) {
                    if (autoStopOnComplete) TorrentState.COMPLETED else TorrentState.SEEDING
                } else {
                    TorrentState.DISCOVERING_PEERS
                }
            } else {
                // New torrent or uncached: start directly in DISCOVERING_PEERS without flashing VERIFYING
                completionFired.set(false)
                _verificationProgress.value = 1f
                TorrentState.DISCOVERING_PEERS
            }

            _state.value = targetState
            StartPlan(targetState, cachedResume, isFullyCompleted)
        }

        if (plan == null) return

        Lg.i(LogCategory.ENGINE, "[TORRENT_STATE] ${metadata.name} -> ${plan.targetState}")
        onStateChanged?.invoke(plan.targetState)

        // If already finished and autoStopOnComplete is enabled, stay stopped without starting loops/peers.
        if (plan.targetState == TorrentState.COMPLETED) {
            return
        }

        val cachedResume = plan.cachedResume
        val isAlreadyComplete = plan.isAlreadyComplete

        val job = synchronized(this) {
            if (_state.value != plan.targetState) return
            val launched = scope.launch(Dispatchers.IO) {
            try {
                storage.prepare()
                ensureActive()

                if (isAlreadyComplete) {
                    if (storage.areFilesComplete()) {
                        Lg.i(LogCategory.STORAGE, "Instant fast-resuming completed torrent ${metadata.name} from verified snapshot!")
                        FastResumeManager.save(
                            FastResumeData(
                                infoHash = metadata.torrentId.hex,
                                isComplete = true,
                                completedPieces = metadata.piecesCount,
                                totalPieces = metadata.piecesCount,
                                verifiedBytes = metadata.totalLength,
                                totalBytes = metadata.totalLength,
                                bitfield = pieceManager.ourBitfield.bytes.clone()
                            )
                        )
                    } else {
                        Lg.w(LogCategory.STORAGE, "Files missing/truncated for completed torrent ${metadata.name}; re-verifying from disk.")
                        completionFired.set(false)
                        pieceManager.resetAllPieces()
                        FastResumeManager.remove(metadata.torrentId.hex)
                        _verificationProgress.value = 0f
                        setState(TorrentState.VERIFYING)
                        storage.verifyStoredPieces(
                            onProgress = { _, _, pct -> _verificationProgress.value = pct / 100f },
                            onPieceResult = { index, isComplete ->
                                if (isComplete) pieceManager.markPieceCompleteFromStorage(index)
                                else pieceManager.markPieceIncomplete(index)
                            }
                        )
                        ensureActive()
                        _verificationProgress.value = 1f
                        updateProgressSnapshot()
                    }
                } else if (cachedResume != null && !cachedResume.isComplete && pieceManager.completedPiecesCount > 0) {
                    Lg.i(LogCategory.STORAGE, "Fast-resuming partial torrent ${metadata.name} from cached bitfield")
                    _verificationProgress.value = 1f
                } else if (!storage.hasExistingDiskData()) {
                    Lg.i(LogCategory.STORAGE, "New/empty torrent ${metadata.name}: beginning download immediately without disk scan")
                    _verificationProgress.value = 1f
                } else {
                    // Never trust file length alone without a matching FastResume snapshot: verify SHA-1!
                    _verificationProgress.value = 0f
                    setState(TorrentState.VERIFYING)

                    storage.verifyStoredPieces(
                        onProgress = { _, _, pct ->
                            _verificationProgress.value = pct / 100f
                        },
                        onPieceResult = { index, isComplete ->
                            if (isComplete) {
                                pieceManager.markPieceCompleteFromStorage(index)
                            } else {
                                pieceManager.markPieceIncomplete(index)
                            }
                        }
                    )
                    ensureActive()
                    if (!isActive || _state.value == TorrentState.PAUSED || _state.value == TorrentState.QUEUED) return@launch

                    _verificationProgress.value = 1f
                    updateProgressSnapshot()

                    // Save fast-resume immediately so subsequent startups are instant
                    FastResumeManager.save(
                        FastResumeData(
                            infoHash = metadata.torrentId.hex,
                            isComplete = pieceManager.isComplete(),
                            completedPieces = pieceManager.completedPiecesCount,
                            totalPieces = metadata.piecesCount,
                            verifiedBytes = pieceManager.verifiedBytes,
                            totalBytes = metadata.totalLength,
                            bitfield = pieceManager.ourBitfield.bytes.clone()
                        )
                    )
                }

                ensureActive()
                if (!isActive || _state.value == TorrentState.PAUSED || _state.value == TorrentState.QUEUED || _state.value == TorrentState.ERROR) return@launch

                if (pieceManager.isComplete()) {
                    if (autoStopOnComplete) {
                        onDownloadCompleted()
                        return@launch
                    }
                    setState(TorrentState.SEEDING)
                } else if (_state.value == TorrentState.DISCOVERING_PEERS || _state.value == TorrentState.VERIFYING) {
                    setState(TorrentState.DOWNLOADING)
                }

                ensureActive()
                if (!isActive || _state.value == TorrentState.PAUSED || _state.value == TorrentState.QUEUED || _state.value == TorrentState.ERROR || _state.value == TorrentState.COMPLETED) return@launch

                startStatsTicker()
                launch { announceToTrackers(TrackerEvent.STARTED) }
                if (_state.value != TorrentState.SEEDING) {
                    queryDhtForPeers()
                    peerManager.reconnectIfNeeded()
                    for (peer in peerManager.getActiveConnections()) {
                        requestWorkForPeer(peer)
                    }
                }

                // Periodic maintenance loop: gentle when seeding (no outbound dial storm), responsive when downloading
                var loopCounter = 0
                while (isActive && (_state.value == TorrentState.DOWNLOADING || _state.value == TorrentState.SEEDING || _state.value == TorrentState.DISCOVERING_PEERS)) {
                    val isSeedingNow = _state.value == TorrentState.SEEDING
                    val isLowPeers = peerManager.activeCount < 8
                    val delayMs = when {
                        isSeedingNow -> 15_000L
                        isLowPeers -> 2500L
                        else -> 5000L
                    }
                    delay(delayMs)
                    loopCounter++
                    uploadManager.updateChoking(peerManager.getActiveConnections(), isSeeding = isSeedingNow)

                    if (!isSeedingNow) {
                        peerManager.reconnectIfNeeded()
                    }

                    // Stalled Request Recovery:
                    // Sweep requests that have stalled (> 7s) so blocks can be reassigned immediately to fast seeders
                    val now = System.currentTimeMillis()
                    val active = peerManager.getActiveConnections()
                    if (!isSeedingNow) {
                        for (p in active) {
                            val stalled = p.sweepStalledRequests(7_000L)
                            if (stalled.isNotEmpty()) {
                                for (req in stalled) {
                                    pieceManager.onBlockRequestFailed(req.pieceIndex, req.beginOffset)
                                }
                            }
                        }

                        // Feed any peers with spare pipeline capacity or newly freed blocks
                        for (p in active) {
                            if (!p.isChokingUs || p.allowedFastPieces.isNotEmpty()) {
                                requestWorkForPeer(p)
                            }
                        }

                        // Aggressive Peer Cycling:
                        // Disconnect peers that have kept us choked for > 25s with no in-flight requests,
                        // so that fresh peer candidates can be rotated in.
                        val hasQueuedCandidates = peerManager.totalKnownCount > peerManager.activeCount
                        for (peer in active) {
                            if (peer.isChokingUs &&
                                peer.pendingRequests.isEmpty() &&
                                peer.chokeReceivedAt > 0L &&
                                (now - peer.chokeReceivedAt) > 25_000L &&
                                peer.allowedFastPieces.isEmpty() &&
                                hasQueuedCandidates
                            ) {
                                Lg.d(LogCategory.PEER, "[CYCLE] Cycling choked peer ${peer.endpoint} (choked for ${(now - peer.chokeReceivedAt)/1000}s)")
                                peer.disconnect()
                            }
                        }
                    }

                    val isDownloading = _state.value == TorrentState.DOWNLOADING || _state.value == TorrentState.DISCOVERING_PEERS
                    val isStalledOrLow = isDownloading && (_progress.value.downloadSpeedBps == 0L || peerManager.activeCount < 8)

                    // Respect tracker intervalSeconds / minIntervalSeconds instead of spamming
                    if (isStalledOrLow && loopCounter % 12 == 0) {
                        launch { announceToTrackers(TrackerEvent.REGULAR, forceAll = false) }
                        if (!metadata.isPrivate) queryDhtForPeers()
                    } else if (isSeedingNow && loopCounter % 8 == 0) {
                        launch { announceToTrackers(TrackerEvent.REGULAR, forceAll = false) }
                    }
                    if (!metadata.isPrivate && !isSeedingNow && loopCounter % 20 == 0) {
                        val endpoints = peerManager.getConnectedEndpoints()
                        peerManager.broadcastPex(
                            PexMessage(
                                added = endpoints.filterNot { it.isIpv6 },
                                added6 = endpoints.filter { it.isIpv6 }
                            )
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (isActive) {
                    Lg.e(LogCategory.ENGINE, "Session error", e)
                    val appError = if (e is AppError) e else AppError.fromThrowable(e, storage.getAvailableSpace(), metadata.totalLength)
                    setError(appError)
                }
            }
        }

            activeJob = launched
            launched
        }
    }

    private fun calculateOptimalPipeline(peer: PeerConnection): Int {
        return RequestPipelineController.computeTargetPipeline(
            smoothedRateBps = peer.currentDownloadRateBps,
            peerReqq = peer.peerRequestQueueSize
        )
    }

    private fun requestWorkForPeer(peer: PeerConnection) {
        if (_state.value != TorrentState.DOWNLOADING && _state.value != TorrentState.DISCOVERING_PEERS) return
        if (_state.value == TorrentState.DISCOVERING_PEERS) {
            setState(TorrentState.DOWNLOADING)
        }

        // Check cheap boolean guard before scanning all pieces for interest.
        if (!peer.weAreInterested && pieceManager.hasPiecesWeNeed(peer.peerBitfield)) {
            peer.sendInterested()
        }

        if (peer.isChokingUs) {
            if (peer.allowedFastPieces.isNotEmpty()) {
                val targetAllowedFast = RequestPipelineController.computeTargetPipeline(
                    smoothedRateBps = peer.currentDownloadRateBps,
                    peerReqq = minOf(peer.peerRequestQueueSize ?: 32, 32)
                )
                val toRequest = mutableListOf<BlockRequest>()
                while (peer.pendingRequests.size + toRequest.size < targetAllowedFast) {
                    val req = pieceManager.requestNextBlockForAllowedFast(peer.peerBitfield, peer.allowedFastPieces) ?: break
                    if (peer.pendingRequests.containsKey(req) || toRequest.contains(req)) break
                    toRequest.add(req)
                }
                if (toRequest.isNotEmpty()) {
                    val result = peer.sendRequestsWithResults(toRequest)
                    for (failed in result.skipped) {
                        pieceManager.onBlockRequestFailed(failed.pieceIndex, failed.beginOffset)
                    }
                }
            }
            return
        }

        // Active unchoked peer: adaptive request pipeline clamped by BEP 10 reqq
        val targetPipeline = calculateOptimalPipeline(peer)
        val toRequest = mutableListOf<BlockRequest>()
        while (peer.pendingRequests.size + toRequest.size < targetPipeline) {
            val req = pieceManager.requestNextBlockForPeer(peer.peerBitfield) ?: break
            if (peer.pendingRequests.containsKey(req) || toRequest.contains(req)) break
            toRequest.add(req)
        }
        if (toRequest.isNotEmpty()) {
            val result = peer.sendRequestsWithResults(toRequest)
            for (failed in result.skipped) {
                pieceManager.onBlockRequestFailed(failed.pieceIndex, failed.beginOffset)
            }
        }
    }

    internal suspend fun announceToTrackers(event: TrackerEvent, forceAll: Boolean = event != TrackerEvent.REGULAR) {
        val currentTrackers = _trackers.value
        val updatedTrackers = currentTrackers.toMutableList()
        val now = System.currentTimeMillis()

        kotlinx.coroutines.coroutineScope {
            currentTrackers.forEachIndexed { idx, trackerInfo ->
                val url = trackerInfo.url
                if (!forceAll) {
                    val dueAt = nextAnnounceDueMs[url] ?: 0L
                    if (now < dueAt) return@forEachIndexed
                }

                if (url.startsWith("http://", ignoreCase = true) ||
                    url.startsWith("https://", ignoreCase = true) ||
                    url.startsWith("udp://", ignoreCase = true)
                ) {
                    launch(trackerDispatcher) {
                        try {
                            val req = TrackerAnnounceRequest(
                                trackerUrl = url,
                                infoHash = metadata.torrentId.bytes,
                                peerId = ourPeerId,
                                port = listenPort,
                                uploaded = uploadManager.totalUploadedBytes.get(),
                                downloaded = totalRawDownloadedBytes.get(),
                                left = (metadata.totalLength - pieceManager.verifiedBytes).coerceAtLeast(0L),
                                compact = true,
                                event = event
                            )
                            val resp = trackerClient.announce(req)
                            trackerFailures.remove(url)
                            val minIntervalSec = maxOf(
                                resp.minIntervalSeconds ?: 60,
                                resp.intervalSeconds.coerceAtLeast(60)
                            ).coerceAtMost(3600)
                            nextAnnounceDueMs[url] = System.currentTimeMillis() + minIntervalSec * 1000L

                            if (resp.seeders != null && resp.seeders >= 0) {
                                trackerReportedSeeds = resp.seeders
                            }
                            synchronized(updatedTrackers) {
                                updatedTrackers[idx] = trackerInfo.copy(
                                    status = "Online",
                                    peersCount = resp.peers.size,
                                    seedsCount = resp.seeders,
                                    intervalSeconds = resp.intervalSeconds,
                                    lastError = null
                                )
                                _trackers.value = updatedTrackers.toList()
                            }
                            if (resp.peers.isNotEmpty()) {
                                Lg.i(LogCategory.TRACKER, "Tracker $url returned ${resp.peers.size} peers for ${metadata.name}")
                                peerManager.addPeers(resp.peers)
                            }
                        } catch (e: Exception) {
                            val failCount = (trackerFailures[url] ?: 0) + 1
                            trackerFailures[url] = failCount
                            val backoffMs = minOf(600_000L, 60_000L * (1L shl minOf(failCount - 1, 3)))
                            nextAnnounceDueMs[url] = System.currentTimeMillis() + backoffMs
                            Lg.w(LogCategory.TRACKER, "Announce failed to $url: ${e.message}")
                            synchronized(updatedTrackers) {
                                updatedTrackers[idx] = trackerInfo.copy(
                                    status = "Failed",
                                    lastError = e.message
                                )
                                _trackers.value = updatedTrackers.toList()
                            }
                        }
                    }
                } else {
                    synchronized(updatedTrackers) {
                        updatedTrackers[idx] = trackerInfo.copy(
                            status = "Unsupported protocol",
                            lastError = "Unsupported tracker protocol scheme"
                        )
                        _trackers.value = updatedTrackers.toList()
                    }
                }
            }
        }
        synchronized(updatedTrackers) {
            _trackers.value = updatedTrackers.toList()
        }
    }

    fun reannounce() {
        scope.launch(Dispatchers.IO) {
            launch { announceToTrackers(TrackerEvent.REGULAR, forceAll = true) }
            queryDhtForPeers()
            peerManager.reconnectIfNeeded()
        }
    }

    private fun queryDhtForPeers() {
        if (metadata.isPrivate) return
        dhtNode?.let { dht ->
            scope.launch(Dispatchers.IO) {
                try {
                    Lg.d(LogCategory.DHT, "[DHT] querying for ${metadata.torrentId.hex}")
                    dht.findPeers(metadata.torrentId.bytes).collect { endpoint ->
                        Lg.d(LogCategory.DHT, "[DHT] peer found $endpoint")
                        peerManager.addPeers(listOf(endpoint))
                    }
                } catch (e: Exception) {
                    Lg.d(LogCategory.DHT, "[DHT] lookup failed for ${metadata.name}: ${e.message}")
                }
            }
        }
    }

    fun updateProgressSnapshot() {
        val currentProgress = _progress.value
        val remaining = pieceManager.getRemainingWantedBytes()
        val effectiveSpeed = if (currentProgress.usefulDownloadSpeedBps > 0L) currentProgress.usefulDownloadSpeedBps else currentProgress.downloadSpeedBps
        val eta = speedCalculator.calculateEta(remaining, effectiveSpeed)

        _progress.value = currentProgress.copy(
            downloadedBytes = totalRawDownloadedBytes.get(),
            uploadedBytes = uploadManager.totalUploadedBytes.get(),
            verifiedBytes = pieceManager.verifiedBytes,
            completedPieces = pieceManager.completedPiecesCount,
            etaSeconds = eta,
            connectedPeers = peerManager.activeCount,
            totalPeers = peerManager.totalKnownCount,
            wantedBytesTotal = pieceManager.getWantedBytesTotal(),
            wantedBytesComplete = pieceManager.getWantedBytesComplete()
        )
    }

    private fun startStatsTicker() {
        statsJob?.cancel()
        statsJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val isSeeding = _state.value == TorrentState.SEEDING
                val activePeers = peerManager.activeCount
                delay(if (isSeeding && activePeers == 0) 5000L else 1000L)

                val rawSpeed = if (isSeeding) 0L else speedCalculator.addSample(totalRawDownloadedBytes.get())
                val usefulSpeed = if (isSeeding) 0L else usefulSpeedCalculator.addSample(pieceManager.getWantedBytesComplete())
                val uploadSpeed = uploadSpeedCalculator.addSample(uploadManager.totalUploadedBytes.get())
                val remaining = pieceManager.getRemainingWantedBytes()
                val etaSpeed = if (usefulSpeed > 0L) usefulSpeed else rawSpeed
                val eta = if (isSeeding || remaining == 0L) null else speedCalculator.calculateEta(remaining, etaSpeed)

                val connSeeds = peerManager.connectedSeedsCount
                val availSeeds = trackerReportedSeeds ?: if (connSeeds > 0) connSeeds else null

                _progress.value = TorrentProgress(
                    downloadedBytes = totalRawDownloadedBytes.get(),
                    uploadedBytes = uploadManager.totalUploadedBytes.get(),
                    verifiedBytes = pieceManager.verifiedBytes,
                    totalBytes = metadata.totalLength,
                    completedPieces = pieceManager.completedPiecesCount,
                    totalPieces = metadata.piecesCount,
                    downloadSpeedBps = rawSpeed,
                    uploadSpeedBps = uploadSpeed,
                    etaSeconds = eta,
                    connectedPeers = peerManager.activeCount,
                    totalPeers = peerManager.totalKnownCount,
                    connectedSeeds = connSeeds,
                    availableSeeds = availSeeds,
                    usefulDownloadSpeedBps = usefulSpeed,
                    wantedBytesTotal = pieceManager.getWantedBytesTotal(),
                    wantedBytesComplete = pieceManager.getWantedBytesComplete()
                )

                _peers.value = peerManager.getPeerStateInfos()
            }
        }
    }

    private suspend fun onDownloadCompleted() {
        if (!completionFired.compareAndSet(false, true)) return
        val allPiecesComplete = pieceManager.completedPiecesCount == metadata.piecesCount
        val wantedTotal = pieceManager.getWantedBytesTotal()
        val wantedDone = pieceManager.getWantedBytesComplete()
        val targetState = if (autoStopOnComplete) TorrentState.COMPLETED else TorrentState.SEEDING

        _lastError.value = null
        FastResumeManager.save(
            FastResumeData(
                infoHash = metadata.torrentId.hex,
                isComplete = allPiecesComplete,
                completedPieces = pieceManager.completedPiecesCount,
                totalPieces = metadata.piecesCount,
                verifiedBytes = if (allPiecesComplete) metadata.totalLength else pieceManager.verifiedBytes,
                totalBytes = metadata.totalLength,
                bitfield = pieceManager.ourBitfield.bytes.clone()
            )
        )

        if (autoStopOnComplete) {
            try {
                kotlinx.coroutines.withTimeoutOrNull(3000L) {
                    announceToTrackers(TrackerEvent.COMPLETED)
                }
            } catch (_: Throwable) {}
            synchronized(this) {
                isDisposed.set(true)
                activeJob?.cancel()
                statsJob?.cancel()
                announceJob?.cancel()
                dhtJob?.cancel()
                peerManager.disconnectAll()
                storage.close()
                _pauseReason.value = PauseReason.NONE
                _state.value = TorrentState.COMPLETED
                _progress.value = _progress.value.copy(
                    verifiedBytes = if (allPiecesComplete) metadata.totalLength else pieceManager.verifiedBytes,
                    completedPieces = pieceManager.completedPiecesCount,
                    downloadSpeedBps = 0L,
                    usefulDownloadSpeedBps = 0L,
                    uploadSpeedBps = 0L,
                    etaSeconds = null,
                    connectedPeers = 0,
                    wantedBytesTotal = wantedTotal,
                    wantedBytesComplete = wantedDone
                )
                _peers.value = emptyList()
            }
            Lg.i(LogCategory.ENGINE, "Torrent ${metadata.name} completed selected download (pieces=${pieceManager.completedPiecesCount}/${metadata.piecesCount}). Stopped cleanly (autoStopOnComplete=true).")
            onStateChanged?.invoke(TorrentState.COMPLETED)
        } else {
            setState(targetState)
            _progress.value = _progress.value.copy(
                verifiedBytes = if (allPiecesComplete) metadata.totalLength else pieceManager.verifiedBytes,
                completedPieces = pieceManager.completedPiecesCount,
                downloadSpeedBps = 0L,
                usefulDownloadSpeedBps = 0L,
                etaSeconds = null,
                wantedBytesTotal = wantedTotal,
                wantedBytesComplete = wantedDone
            )
            Lg.i(LogCategory.ENGINE, "Torrent ${metadata.name} completed selected download (pieces=${pieceManager.completedPiecesCount}/${metadata.piecesCount}). Now SEEDING!")
            announceToTrackers(TrackerEvent.COMPLETED)
        }
    }

    fun pause(reason: PauseReason = PauseReason.USER_MANUAL) {
        val changed = synchronized(this) {
            if (_state.value == TorrentState.PAUSED && _pauseReason.value == reason) return
            isDisposed.set(true)
            activeJob?.cancel()
            statsJob?.cancel()
            announceJob?.cancel()
            dhtJob?.cancel()
            for (job in inFlightIoJobs) {
                job.cancel()
            }
            peerManager.disconnectAll()
            storage.close()
            _pauseReason.value = reason
            val wasNotPaused = (_state.value != TorrentState.PAUSED)
            _state.value = TorrentState.PAUSED
            _progress.value = _progress.value.copy(downloadSpeedBps = 0L, etaSeconds = null, connectedPeers = 0)
            wasNotPaused
        }
        if (changed) {
            onStateChanged?.invoke(TorrentState.PAUSED)
        }
    }

    fun setQueued() {
        val changed = synchronized(this) {
            if (_state.value == TorrentState.QUEUED) return
            isDisposed.set(true)
            activeJob?.cancel()
            statsJob?.cancel()
            announceJob?.cancel()
            dhtJob?.cancel()
            for (job in inFlightIoJobs) {
                job.cancel()
            }
            peerManager.disconnectAll()
            storage.close()
            _pauseReason.value = PauseReason.QUEUED
            _state.value = TorrentState.QUEUED
            _progress.value = _progress.value.copy(downloadSpeedBps = 0L, etaSeconds = null, connectedPeers = 0)
            true
        }
        if (changed) {
            onStateChanged?.invoke(TorrentState.QUEUED)
        }
    }

    fun resume() {
        if (_state.value == TorrentState.PAUSED || _state.value == TorrentState.ERROR || _state.value == TorrentState.QUEUED || _state.value == TorrentState.COMPLETED) {
            pieceFailureCounts.clear()
            _lastError.value = null
            _pauseReason.value = PauseReason.NONE
            start()
        }
    }

    fun forceRecheck(): Job {
        val wasActive = synchronized(this) {
            val active = _state.value.isActive
            isDisposed.set(false)
            completionFired.set(false)
            activeJob?.cancel()
            statsJob?.cancel()
            announceJob?.cancel()
            dhtJob?.cancel()
            for (job in inFlightIoJobs) {
                job.cancel()
            }
            peerManager.disconnectAll()
            FastResumeManager.remove(metadata.torrentId.hex)
            _state.value = TorrentState.VERIFYING
            _verificationProgress.value = 0f
            pieceManager.resetAllPieces()
            active
        }
        onStateChanged?.invoke(TorrentState.VERIFYING)

        val job = scope.launch(Dispatchers.IO) {
            try {
                storage.prepare()
                storage.verifyStoredPieces(
                    onProgress = { _, _, pct ->
                        _verificationProgress.value = pct / 100f
                    },
                    onPieceResult = { index, isComplete ->
                        if (isComplete) {
                            pieceManager.markPieceCompleteFromStorage(index)
                        } else {
                            pieceManager.markPieceIncomplete(index)
                        }
                    }
                )
                _verificationProgress.value = 1f
                _progress.value = _progress.value.copy(
                    verifiedBytes = pieceManager.verifiedBytes,
                    completedPieces = pieceManager.completedPiecesCount
                )

                if (pieceManager.isComplete()) {
                    FastResumeManager.save(
                        FastResumeData(
                            infoHash = metadata.torrentId.hex,
                            isComplete = pieceManager.completedPiecesCount == metadata.piecesCount,
                            completedPieces = pieceManager.completedPiecesCount,
                            totalPieces = metadata.piecesCount,
                            verifiedBytes = pieceManager.verifiedBytes,
                            totalBytes = metadata.totalLength,
                            bitfield = pieceManager.ourBitfield.bytes.clone()
                        )
                    )
                    setState(TorrentState.SEEDING)
                    startStatsTicker()
                    announceJob = launch { announceToTrackers(TrackerEvent.STARTED, forceAll = true) }
                    peerManager.reconnectIfNeeded()
                } else if (wasActive) {
                    setState(TorrentState.DOWNLOADING)
                    startStatsTicker()
                    announceJob = launch { announceToTrackers(TrackerEvent.STARTED, forceAll = true) }
                    queryDhtForPeers()
                    peerManager.reconnectIfNeeded()
                } else {
                    setState(TorrentState.PAUSED)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                setState(TorrentState.PAUSED)
                throw e
            } catch (e: Exception) {
                Lg.e(LogCategory.STORAGE, "Force recheck failed for ${metadata.name}", e)
                val appError = if (e is AppError) e else AppError.fromThrowable(e, storage.getAvailableSpace(), metadata.totalLength)
                setError(appError)
            }
        }
        synchronized(this) {
            activeJob = job
        }
        return job
    }

    fun stop() {
        val changed = synchronized(this) {
            isDisposed.set(true)
            if (pieceManager.completedPiecesCount > 0) {
                FastResumeManager.save(
                    FastResumeData(
                        infoHash = metadata.torrentId.hex,
                        isComplete = pieceManager.isComplete(),
                        completedPieces = pieceManager.completedPiecesCount,
                        totalPieces = metadata.piecesCount,
                        verifiedBytes = pieceManager.verifiedBytes,
                        totalBytes = metadata.totalLength,
                        bitfield = pieceManager.ourBitfield.bytes.clone()
                    )
                )
            }
            activeJob?.cancel()
            statsJob?.cancel()
            announceJob?.cancel()
            dhtJob?.cancel()
            for (job in inFlightIoJobs) {
                job.cancel()
            }
            peerManager.disconnectAll()
            storage.close()
            _pauseReason.value = PauseReason.NONE
            val wasNotQueued = (_state.value != TorrentState.QUEUED)
            _state.value = TorrentState.QUEUED
            wasNotQueued
        }
        if (changed) {
            onStateChanged?.invoke(TorrentState.QUEUED)
        }
    }

    suspend fun stopAndJoin() {
        val jobsToWait = synchronized(this) {
            isDisposed.set(true)
            val list = buildList {
                activeJob?.let { add(it) }
                statsJob?.let { add(it) }
                announceJob?.let { add(it) }
                dhtJob?.let { add(it) }
                addAll(inFlightIoJobs)
            }
            activeJob?.cancel()
            statsJob?.cancel()
            announceJob?.cancel()
            dhtJob?.cancel()
            for (job in inFlightIoJobs) {
                job.cancel()
            }
            peerManager.disconnectAll()
            storage.close()
            _pauseReason.value = PauseReason.NONE
            _state.value = TorrentState.QUEUED
            list
        }
        for (job in jobsToWait) {
            try {
                job.join()
            } catch (_: Throwable) {}
        }
        storage.close()
    }

    fun updateMaxPeerConnections(limit: Int) {
        peerManager.updateMaxConnections(limit)
    }
}
