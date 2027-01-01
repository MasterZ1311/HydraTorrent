package com.hydratorrent.torrent.engine

import com.hydratorrent.core.model.ResourceGovernor
import com.hydratorrent.core.model.ResourceGovernorConfig
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.core.model.TorrentState
import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import com.hydratorrent.data.storage.TorrentStorage
import com.hydratorrent.torrent.download.TorrentSession
import com.hydratorrent.torrent.tracker.TrackerClient
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class TorrentEngine(
    var defaultMaxPeerConnections: Int = 80,
    private val trackerClient: TrackerClient? = null,
    val governor: ResourceGovernor = ResourceGovernor(),
    val bandwidthManager: com.hydratorrent.torrent.network.BandwidthManager = com.hydratorrent.torrent.network.BandwidthManager(),
    val context: android.content.Context? = null
) {
    private val engineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Lg.e(LogCategory.ENGINE, "Uncaught engine coroutine exception: ${throwable.message}", throwable)
    }
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + engineExceptionHandler)
    private val sessions = ConcurrentHashMap<TorrentId, TorrentSession>()
    private val queueOrder = CopyOnWriteArrayList<TorrentId>()
    val engineStartTime: Long = System.currentTimeMillis()

    fun getSessionUptimeMs(): Long = System.currentTimeMillis() - engineStartTime

    val lpdSubsystem = com.hydratorrent.torrent.lpd.LpdSubsystem(engineScope)
    val dhtNode = com.hydratorrent.torrent.dht.DhtNode(scope = engineScope)
    val incomingPeerServer = com.hydratorrent.torrent.network.IncomingPeerServer(engineScope)

    private val metadataFetchers = ConcurrentHashMap<TorrentId, com.hydratorrent.torrent.metadata.MagnetMetadataFetcher>()
    private val _metadataFetchersFlow = MutableStateFlow<Map<TorrentId, com.hydratorrent.torrent.metadata.MagnetMetadataFetcher>>(emptyMap())
    val metadataFetchersFlow: StateFlow<Map<TorrentId, com.hydratorrent.torrent.metadata.MagnetMetadataFetcher>> = _metadataFetchersFlow.asStateFlow()

    private val _activeSessionsFlow = MutableStateFlow<List<TorrentSession>>(emptyList())
    val activeSessionsFlow: StateFlow<List<TorrentSession>> = _activeSessionsFlow.asStateFlow()

    private val _queueOrderFlow = MutableStateFlow<List<TorrentId>>(emptyList())
    val queueOrderFlow: StateFlow<List<TorrentId>> = _queueOrderFlow.asStateFlow()

    private val _totalDownloadSpeedBps = MutableStateFlow(0L)
    val totalDownloadSpeedBps: StateFlow<Long> = _totalDownloadSpeedBps.asStateFlow()

    private val _totalUploadSpeedBps = MutableStateFlow(0L)
    val totalUploadSpeedBps: StateFlow<Long> = _totalUploadSpeedBps.asStateFlow()

    private var statsJob: Job? = null

    @Volatile
    var autoStopOnComplete: Boolean = true
        private set

    @Volatile
    var isLpdEnabled: Boolean = true
        private set

    @Volatile
    private var networkSubsystemsStarted: Boolean = false

    var isWifiOnly: Boolean = false
        private set

    var isWifiConnected: Boolean = false
        private set

    var isNetworkConnected: Boolean = true
        private set

    init {
        lpdSubsystem.onPeerDiscovered = { infoHashHex, endpoint ->
            try {
                val id = TorrentId.fromHex(infoHashHex)
                val session = sessions[id]
                if (session != null && !session.metadata.isPrivate) {
                    session.peerManager.addPeers(listOf(endpoint))
                }
            } catch (e: Exception) {
                // Ignore invalid hex
            }
        }
        startStatsTicker()
    }

    @Synchronized
    fun ensureNetworkSubsystemsStarted() {
        if (networkSubsystemsStarted) return
        networkSubsystemsStarted = true
        if (isLpdEnabled) {
            lpdSubsystem.start()
        }
        dhtNode.start()
        val listenPort = incomingPeerServer.start()
        if (listenPort > 0) {
            engineScope.launch {
                com.hydratorrent.torrent.network.UpnpClient.forwardPort(listenPort, context)
            }
        }
    }

    @Synchronized
    fun stopNetworkSubsystemsIfIdle() {
        val anyActive = sessions.values.any { it.state.value.isActive } || metadataFetchers.isNotEmpty()
        if (anyActive || !networkSubsystemsStarted) return
        stopNetworkSubsystemsNow()
    }

    @Synchronized
    fun stopNetworkSubsystemsNow() {
        networkSubsystemsStarted = false
        lpdSubsystem.stop()
        dhtNode.stop()
        val portToRelease = incomingPeerServer.boundPort
        incomingPeerServer.stop()
        if (portToRelease > 0) {
            engineScope.launch {
                com.hydratorrent.torrent.network.UpnpClient.deletePortMapping(portToRelease)
            }
        }
    }

    fun setAutoStopOnComplete(enabled: Boolean) {
        autoStopOnComplete = enabled
        for (session in sessions.values) {
            session.autoStopOnComplete = enabled
        }
    }

    private fun startStatsTicker() {
        statsJob?.cancel()
        statsJob = engineScope.launch {
            while (isActive) {
                val anyActive = sessions.values.any { it.state.value.isActive }
                if (!anyActive) {
                    if (_totalDownloadSpeedBps.value != 0L) _totalDownloadSpeedBps.value = 0L
                    if (_totalUploadSpeedBps.value != 0L) _totalUploadSpeedBps.value = 0L
                    delay(5000L)
                    continue
                }
                delay(1000L)
                var sumDown = 0L
                var sumUp = 0L
                for (session in sessions.values) {
                    val progress = session.progress.value
                    sumDown += progress.downloadSpeedBps
                    sumUp += progress.uploadSpeedBps
                }
                _totalDownloadSpeedBps.value = sumDown
                _totalUploadSpeedBps.value = sumUp
            }
        }
    }

    fun createSession(
        metadata: TorrentMetadata,
        storage: TorrentStorage,
        initialPeers: Collection<com.hydratorrent.core.model.PeerEndpoint> = emptyList(),
        rawInfoBytes: ByteArray? = null
    ): TorrentSession {
        val allocatedPeerLimit = governor.allocatePeerLimit(defaultMaxPeerConnections, sessions.size + 1)
        val port = if (incomingPeerServer.boundPort > 0) incomingPeerServer.boundPort else 6881
        val session = if (trackerClient != null) {
            TorrentSession(metadata, storage, trackerClient, engineScope, allocatedPeerLimit, bandwidthManager, dhtNode = dhtNode, listenPort = port, initialPeers = initialPeers, rawInfoBytes = rawInfoBytes, autoStopOnComplete = autoStopOnComplete)
        } else {
            TorrentSession(metadata, storage, scope = engineScope, maxPeerConnections = allocatedPeerLimit, bandwidthManager = bandwidthManager, dhtNode = dhtNode, listenPort = port, initialPeers = initialPeers, rawInfoBytes = rawInfoBytes, autoStopOnComplete = autoStopOnComplete)
        }

        val id = metadata.torrentId
        sessions[id] = session
        if (!queueOrder.contains(id)) {
            queueOrder.add(id)
        }
        rebalancePeerLimits()

        incomingPeerServer.registerSession(id.bytes) { socket, handshake ->
            session.peerManager.acceptIncomingPeer(socket, handshake)
        }

        session.onStateChanged = { _ ->
            processQueue()
            stopNetworkSubsystemsIfIdle()
        }

        observeSessionState(session)
        syncState()
        if (!metadata.isPrivate && networkSubsystemsStarted && isLpdEnabled) {
            engineScope.launch {
                lpdSubsystem.announce(metadata.torrentId.hex)
            }
        }
        return session
    }

    fun replaceSession(metadata: TorrentMetadata, storage: TorrentStorage, rawInfoBytes: ByteArray? = null): TorrentSession {
        val id = metadata.torrentId
        sessions[id]?.stop()
        return createSession(metadata, storage, rawInfoBytes = rawInfoBytes)
    }

    suspend fun setGlobalDownloadLimit(limitBps: Long) {
        bandwidthManager.setGlobalDownloadLimit(limitBps)
    }

    suspend fun setGlobalUploadLimit(limitBps: Long) {
        bandwidthManager.setGlobalUploadLimit(limitBps)
    }

    suspend fun setTorrentDownloadLimit(infoHash: String, limitBps: Long) {
        bandwidthManager.setTorrentDownloadLimit(infoHash, limitBps)
    }

    suspend fun setTorrentUploadLimit(infoHash: String, limitBps: Long) {
        bandwidthManager.setTorrentUploadLimit(infoHash, limitBps)
    }

    private fun observeSessionState(session: TorrentSession) {
        engineScope.launch {
            session.state.collectLatest { _ ->
                processQueue()
            }
        }
    }

    private var isProcessingQueue = false

    @Synchronized
    fun processQueue() {
        if (isProcessingQueue) return
        isProcessingQueue = true
        try {
            if (isWifiOnly && !isWifiConnected) return
            if (batteryPaused) return

            val activeDownloads = sessions.values.count {
                val s = it.state.value
                s.isActive && s != TorrentState.SEEDING
            }

            var availableSlots = (governor.config.maxActiveDownloads - activeDownloads).coerceAtLeast(0)

            for (id in queueOrder) {
                if (availableSlots <= 0) break
                val session = sessions[id] ?: continue
                if (session.state.value == TorrentState.QUEUED) {
                    session.start()
                    availableSlots--
                }
            }
        } finally {
            isProcessingQueue = false
        }
    }

    fun startOrQueue(torrentId: TorrentId) {
        val session = sessions[torrentId] ?: return
        if (isWifiOnly && !isWifiConnected) {
            session.pause(com.hydratorrent.core.model.PauseReason.RULE_WIFI_ONLY)
            return
        }
        if (batteryPaused) {
            session.pause(currentBatteryPauseReason)
            return
        }
        val activeDownloads = sessions.values.count {
            val s = it.state.value
            s.isActive && s != TorrentState.SEEDING
        }
        if (governor.canStartDownload(activeDownloads)) {
            ensureNetworkSubsystemsStarted()
            session.start()
        } else {
            session.setQueued()
        }
    }

    fun getSession(torrentId: TorrentId): TorrentSession? = sessions[torrentId]

    fun pauseSession(torrentId: TorrentId) {
        sessions[torrentId]?.pause(com.hydratorrent.core.model.PauseReason.USER_MANUAL)
        processQueue()
    }

    fun resumeSession(torrentId: TorrentId) {
        startOrQueue(torrentId)
    }

    fun forceRecheck(torrentId: TorrentId): Job? = sessions[torrentId]?.forceRecheck()

    fun removeSession(torrentId: TorrentId) {
        sessions[torrentId]?.let { session ->
            incomingPeerServer.unregisterSession(session.metadata.torrentId.bytes)
            session.stop()
            sessions.remove(torrentId)
            queueOrder.remove(torrentId)
            rebalancePeerLimits()
            syncState()
            processQueue()
        }
    }

    suspend fun removeSessionAndJoin(torrentId: TorrentId) {
        val session = sessions.remove(torrentId) ?: return
        incomingPeerServer.unregisterSession(session.metadata.torrentId.bytes)
        queueOrder.remove(torrentId)
        rebalancePeerLimits()
        syncState()
        session.stopAndJoin()
        processQueue()
    }

    private fun rebalancePeerLimits() {
        val activeSessions = sessions.values.toList()
        if (activeSessions.isEmpty()) return
        val perSession = governor.allocatePeerLimit(defaultMaxPeerConnections, activeSessions.size)
        for (session in activeSessions) {
            session.updateMaxPeerConnections(perSession)
        }
    }

    fun updateDefaultMaxPeerConnections(limit: Int) {
        defaultMaxPeerConnections = limit.coerceAtLeast(5)
        rebalancePeerLimits()
    }

    @Synchronized
    fun moveUpInQueue(torrentId: TorrentId) {
        val idx = queueOrder.indexOf(torrentId)
        if (idx > 0) {
            queueOrder.removeAt(idx)
            queueOrder.add(idx - 1, torrentId)
            syncState()
            processQueue()
        }
    }

    @Synchronized
    fun moveDownInQueue(torrentId: TorrentId) {
        val idx = queueOrder.indexOf(torrentId)
        if (idx >= 0 && idx < queueOrder.size - 1) {
            queueOrder.removeAt(idx)
            queueOrder.add(idx + 1, torrentId)
            syncState()
            processQueue()
        }
    }

    fun getQueuePosition(torrentId: TorrentId): Int {
        val idx = queueOrder.indexOf(torrentId)
        return if (idx >= 0) idx + 1 else -1
    }

    private fun syncState() {
        _activeSessionsFlow.value = sessions.values.toList()
        _queueOrderFlow.value = queueOrder.toList()
    }

    var batteryPaused: Boolean = false
        private set

    var currentBatteryPauseReason: com.hydratorrent.core.model.PauseReason = com.hydratorrent.core.model.PauseReason.NONE
        private set

    var schedulerThrottled: Boolean = false
        private set

    fun onBatteryChanged(
        status: com.hydratorrent.core.device.BatteryStatus,
        pauseOnLow: Boolean,
        pauseOnPowerSave: Boolean,
        batteryThresholdPct: Int = 15,
        downloadOnlyWhileCharging: Boolean = false
    ) {
        val isLow = status.batteryPct < batteryThresholdPct && !status.isCharging
        val notCharging = downloadOnlyWhileCharging && !status.isCharging
        val powerSave = pauseOnPowerSave && status.isPowerSaveMode

        val shouldPause = (pauseOnLow && isLow) || powerSave || notCharging
        val reason = when {
            notCharging -> com.hydratorrent.core.model.PauseReason.RULE_NOT_CHARGING
            pauseOnLow && isLow -> com.hydratorrent.core.model.PauseReason.RULE_LOW_BATTERY
            powerSave -> com.hydratorrent.core.model.PauseReason.RULE_BATTERY_SAVER
            else -> com.hydratorrent.core.model.PauseReason.NONE
        }

        if (shouldPause != batteryPaused || (shouldPause && reason != currentBatteryPauseReason)) {
            batteryPaused = shouldPause
            currentBatteryPauseReason = reason
            Lg.i(LogCategory.ENGINE, "Battery status updated: shouldPause=$shouldPause, reason=$reason (level=${status.batteryPct}%, charging=${status.isCharging}, powerSave=${status.isPowerSaveMode})")
            if (shouldPause) {
                for (session in sessions.values) {
                    if (session.state.value.isActive && session.pauseReason.value != com.hydratorrent.core.model.PauseReason.USER_MANUAL) {
                        session.pause(reason)
                    }
                }
            } else {
                // Resume ONLY sessions paused by battery rules; NEVER override manual pause!
                for (session in sessions.values) {
                    val pr = session.pauseReason.value
                    if (pr == com.hydratorrent.core.model.PauseReason.RULE_LOW_BATTERY ||
                        pr == com.hydratorrent.core.model.PauseReason.RULE_BATTERY_SAVER ||
                        pr == com.hydratorrent.core.model.PauseReason.RULE_NOT_CHARGING
                    ) {
                        session.setQueued()
                    }
                }
                processQueue()
            }
        }
    }

    suspend fun applyScheduler(
        enabled: Boolean,
        startHour: Int,
        endHour: Int,
        limitBps: Long,
        defaultLimitBps: Long,
        currentHour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    ) {
        if (!enabled) {
            schedulerThrottled = false
            bandwidthManager.setGlobalDownloadLimit(defaultLimitBps)
            return
        }

        val inWindow = DownloadScheduler.isInsideWindow(currentHour, startHour, endHour)
        schedulerThrottled = inWindow
        if (inWindow) {
            bandwidthManager.setGlobalDownloadLimit(limitBps)
        } else {
            bandwidthManager.setGlobalDownloadLimit(defaultLimitBps)
        }
    }

    fun onNetworkChanged(isWifi: Boolean, isConnected: Boolean) {
        Lg.d(LogCategory.ENGINE, "Network changed: isWifi=$isWifi, isConnected=$isConnected")
        isWifiConnected = isWifi
        isNetworkConnected = isConnected
        // Respect explicit user peer limit — never inflate above defaultMaxPeerConnections.
        rebalancePeerLimits()

        val isBlocked = !isConnected || (isWifiOnly && !isWifi)
        val reason = if (isWifiOnly && !isWifi) {
            com.hydratorrent.core.model.PauseReason.RULE_WIFI_ONLY
        } else {
            com.hydratorrent.core.model.PauseReason.RULE_MOBILE_DATA
        }

        if (isBlocked) {
            // Pause active downloading sessions
            for (session in sessions.values) {
                if (session.state.value.isActive && session.pauseReason.value != com.hydratorrent.core.model.PauseReason.USER_MANUAL) {
                    session.pause(reason)
                }
            }
        } else {
            // Auto-resume ONLY sessions paused by network rules; NEVER touch USER_MANUAL!
            for (session in sessions.values) {
                val pr = session.pauseReason.value
                if (pr == com.hydratorrent.core.model.PauseReason.RULE_WIFI_ONLY ||
                    pr == com.hydratorrent.core.model.PauseReason.RULE_MOBILE_DATA
                ) {
                    session.setQueued()
                }
            }
            processQueue()
            for (session in sessions.values) {
                if (session.state.value.isActive) {
                    session.peerManager.reconnectIfNeeded()
                }
            }
        }
    }

    fun setWifiOnlyMode(enabled: Boolean) {
        if (isWifiOnly != enabled) {
            isWifiOnly = enabled
            onNetworkChanged(isWifi = isWifiConnected, isConnected = isNetworkConnected)
        }
    }

    fun setLpdEnabled(enabled: Boolean) {
        isLpdEnabled = enabled
        if (enabled && networkSubsystemsStarted) {
            lpdSubsystem.start()
        } else {
            lpdSubsystem.stop()
        }
    }

    fun updateGovernorConfig(newConfig: ResourceGovernorConfig) {
        governor.updateConfig(newConfig)
        rebalancePeerLimits()
        processQueue()
    }

    fun startMetadataFetch(
        torrentId: TorrentId,
        trackers: List<String>,
        peerHints: List<String> = emptyList(),
        exactSources: List<String> = emptyList(),
        onFailed: (suspend (String) -> Unit)? = null,
        onResolved: suspend (TorrentMetadata, ByteArray, Set<com.hydratorrent.core.model.PeerEndpoint>) -> Unit
    ): com.hydratorrent.torrent.metadata.MagnetMetadataFetcher {
        ensureNetworkSubsystemsStarted()
        metadataFetchers[torrentId]?.stop()
        incomingPeerServer.unregisterSession(torrentId.bytes)
        val port = if (incomingPeerServer.boundPort > 0) incomingPeerServer.boundPort else 6881
        val fetcher = com.hydratorrent.torrent.metadata.MagnetMetadataFetcher(
            torrentId = torrentId,
            initialTrackers = trackers,
            trackerClient = trackerClient ?: com.hydratorrent.torrent.tracker.DefaultTrackerClient(),
            dhtNode = dhtNode,
            scope = engineScope,
            maxConnections = 80,
            peerHints = peerHints,
            exactSources = exactSources,
            listenPort = port,
            onFailed = { reason ->
                incomingPeerServer.unregisterSession(torrentId.bytes)
                metadataFetchers.remove(torrentId)
                _metadataFetchersFlow.value = metadataFetchers.toMap()
                stopNetworkSubsystemsIfIdle()
                onFailed?.invoke(reason)
            },
            onResolved = { meta, raw, discoveredPeers ->
                incomingPeerServer.unregisterSession(torrentId.bytes)
                metadataFetchers.remove(torrentId)
                _metadataFetchersFlow.value = metadataFetchers.toMap()
                onResolved(meta, raw, discoveredPeers)
            }
        )
        metadataFetchers[torrentId] = fetcher
        _metadataFetchersFlow.value = metadataFetchers.toMap()

        // Hook incoming peer connections for this torrent during metadata exchange
        incomingPeerServer.registerSession(torrentId.bytes) { socket, handshake ->
            fetcher.acceptIncomingPeer(socket, handshake)
        }

        fetcher.start()
        return fetcher
    }

    fun cancelMetadataFetch(torrentId: TorrentId) {
        incomingPeerServer.unregisterSession(torrentId.bytes)
        metadataFetchers.remove(torrentId)?.let {
            it.stop()
            _metadataFetchersFlow.value = metadataFetchers.toMap()
            stopNetworkSubsystemsIfIdle()
        }
    }

    /**
     * Pauses all active sessions and metadata fetches and stops network sockets without destroying
     * the session list (used when clearing the app from Recents or tapping Stop All & Exit).
     */
    fun pauseAllForExit() {
        for (fetcher in metadataFetchers.values) {
            fetcher.stop()
        }
        metadataFetchers.clear()
        _metadataFetchersFlow.value = emptyMap()
        for (session in sessions.values) {
            if (session.state.value.isActive) {
                session.pause(com.hydratorrent.core.model.PauseReason.USER_MANUAL)
            }
        }
        _totalDownloadSpeedBps.value = 0L
        _totalUploadSpeedBps.value = 0L
        stopNetworkSubsystemsNow()
    }

    fun getMetadataFetcher(torrentId: TorrentId): com.hydratorrent.torrent.metadata.MagnetMetadataFetcher? = metadataFetchers[torrentId]

    fun shutdown() {
        statsJob?.cancel()
        lpdSubsystem.stop()
        dhtNode.stop()
        val portToRelease = incomingPeerServer.boundPort
        incomingPeerServer.stop()
        if (portToRelease > 0) {
            engineScope.launch {
                com.hydratorrent.torrent.network.UpnpClient.deletePortMapping(portToRelease)
            }
        }
        for (fetcher in metadataFetchers.values) {
            fetcher.stop()
        }
        metadataFetchers.clear()
        _metadataFetchersFlow.value = emptyMap()
        for (session in sessions.values) {
            session.stop()
        }
        sessions.clear()
        queueOrder.clear()
        syncState()
    }
}
