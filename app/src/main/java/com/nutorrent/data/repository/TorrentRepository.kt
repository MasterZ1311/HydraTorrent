package com.nutorrent.data.repository

import android.content.Context
import com.nutorrent.core.model.FilePriority
import com.nutorrent.core.model.TorrentFile
import com.nutorrent.core.model.TorrentId
import com.nutorrent.core.model.TorrentMetadata
import com.nutorrent.torrent.metainfo.MagnetUri
import com.nutorrent.core.model.TorrentProgress
import com.nutorrent.core.model.TorrentState
import com.nutorrent.core.model.AppError
import com.nutorrent.core.model.PauseReason
import com.nutorrent.core.util.Lg
import com.nutorrent.core.util.LogCategory
import com.nutorrent.data.database.NuTorrentDatabase
import com.nutorrent.data.database.TorrentEntity
import com.nutorrent.data.database.TorrentFileEntity
import com.nutorrent.data.database.TrackerEntity
import com.nutorrent.data.storage.FileTorrentStorage
import com.nutorrent.torrent.download.TorrentSession
import com.nutorrent.torrent.engine.TorrentEngine
import com.nutorrent.torrent.metainfo.MetainfoParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class TorrentSummaryItem(
    val torrentId: TorrentId,
    val name: String,
    val totalLength: Long,
    val state: TorrentState,
    val progress: TorrentProgress,
    val destinationPath: String,
    val addedDate: Long,
    val queuePosition: Int = -1,
    val isMagnet: Boolean = false,
    val uploadedBytes: Long = 0L,
    val sequentialDownload: Boolean = false,
    val category: String = "",
    val error: AppError? = null,
    val pauseReason: PauseReason = PauseReason.NONE
)

class TorrentRepository(
    private val context: Context,
    val engine: TorrentEngine,
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository? = null
) {
    private val db = NuTorrentDatabase.getInstance(context)
    private val dao = db.torrentDao()

    private val _torrentsList = MutableStateFlow<List<TorrentSummaryItem>>(emptyList())
    val torrentsList: StateFlow<List<TorrentSummaryItem>> = _torrentsList.asStateFlow()

    init {
        scope.launch {
            loadTorrentsFromDatabase()
            observeTorrents()
        }
    }

    private fun tickerFlow(periodMillis: Long = 1000L): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(periodMillis)
        }
    }

    private suspend fun observeTorrents() {
        combine(
            dao.getAllTorrentsFlow(),
            engine.activeSessionsFlow,
            engine.metadataFetchersFlow,
            tickerFlow(1000L)
        ) { entities, sessions, fetchers, _ ->
            entities.map { entity ->
                val torrentId = TorrentId.fromHex(entity.infoHash)
                val session = sessions.firstOrNull { it.metadata.torrentId == torrentId }
                val fetcher = fetchers[torrentId]

                val state: TorrentState
                val progress: TorrentProgress
                val err: AppError?
                val pauseReason: PauseReason

                if (session != null) {
                    val sessState = session.state.value
                    if (sessState == TorrentState.SEEDING && entity.state != TorrentState.SEEDING.name) {
                        scope.launch(Dispatchers.IO) {
                            dao.updateState(entity.infoHash, TorrentState.SEEDING.name)
                        }
                    }
                    state = sessState
                    progress = session.progress.value
                    err = session.lastError.value
                    pauseReason = session.pauseReason.value
                } else if (fetcher != null) {
                    state = TorrentState.FETCHING_METADATA
                    progress = TorrentProgress(
                        totalBytes = entity.totalLength,
                        totalPieces = entity.piecesCount,
                        connectedPeers = fetcher.connectedPeersCount,
                        totalPeers = fetcher.totalDiscoveredCount
                    )
                    err = null
                    pauseReason = PauseReason.NONE
                } else {
                    state = try {
                        TorrentState.valueOf(entity.state)
                    } catch (e: Exception) {
                        TorrentState.PAUSED
                    }
                    progress = TorrentProgress(
                        totalBytes = entity.totalLength,
                        totalPieces = entity.piecesCount,
                        verifiedBytes = if (state == TorrentState.COMPLETED) entity.totalLength else 0L
                    )
                    err = entity.lastError?.let { AppError.UnexpectedError(it) }
                    pauseReason = PauseReason.NONE
                }

                TorrentSummaryItem(
                    torrentId = torrentId,
                    name = entity.name,
                    totalLength = entity.totalLength,
                    state = state,
                    progress = progress,
                    destinationPath = entity.destinationPath,
                    addedDate = entity.addedDate,
                    queuePosition = engine.getQueuePosition(torrentId),
                    isMagnet = entity.isMagnet,
                    uploadedBytes = if (session != null) session.progress.value.uploadedBytes else entity.uploadedBytes,
                    sequentialDownload = session?.isSequentialDownload ?: entity.sequentialDownload,
                    category = entity.category,
                    error = err,
                    pauseReason = pauseReason
                )
            }
        }.collect { items ->
            _torrentsList.value = items
        }
    }

    private fun encodeSelectedFiles(selected: Set<Int>?, totalFiles: Int = 0): String {
        if (selected == null) return ""
        if (selected.isEmpty()) return "NONE"
        if (totalFiles > 0 && selected.size >= totalFiles) return ""
        return selected.sorted().joinToString(",")
    }

    private fun decodeSelectedFiles(raw: String, totalFiles: Int): Set<Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed == "NONE") return emptySet()
        val parsed = trimmed.split(',').mapNotNull { it.trim().toIntOrNull() }
            .filter { totalFiles <= 0 || it in 0 until totalFiles }
            .toSet()
        if (totalFiles > 0 && parsed.size >= totalFiles) return null
        return parsed
    }

    suspend fun loadTorrentsFromDatabase() = withContext(Dispatchers.IO) {
        val entities = dao.getAllTorrents()
        Lg.d(LogCategory.STORAGE, "Restoring ${entities.size} torrents from nutorrent.db")

        for (entity in entities) {
            try {
                var effectiveDestPath = entity.destinationPath
                if (!SettingsRepository.isPathWritable(effectiveDestPath, context)) {
                    val safeDir = SettingsRepository.getDefaultDownloadDir(context)
                    Lg.w(LogCategory.STORAGE, "Auto-healing stored torrent '${entity.name}' destination from '$effectiveDestPath' to '$safeDir'")
                    dao.updateDestinationPath(entity.infoHash, safeDir)
                    effectiveDestPath = safeDir
                }

                if (entity.isMagnet && entity.piecesCount == 0) {
                    val torrentId = TorrentId.fromHex(entity.infoHash)
                    val parsedMagnet = runCatching {
                        val rawText = String(entity.rawTorrentBytes, Charsets.UTF_8)
                        if (rawText.isNotBlank()) MagnetUri.parse(rawText) else null
                    }.getOrNull()
                    val trackers = (dao.getTrackersForTorrent(entity.infoHash).map { it.url } + (parsedMagnet?.trackers ?: emptyList())).distinct()
                    val selected = decodeSelectedFiles(entity.selectedFiles, 0) ?: parsedMagnet?.selectedIndices?.takeIf { it.isNotEmpty() }?.toSet()
                    if (entity.state == TorrentState.FETCHING_METADATA.name || entity.state == TorrentState.DOWNLOADING.name) {
                        startMagnetMetadataFetch(
                            torrentId = torrentId,
                            displayName = parsedMagnet?.displayName ?: entity.name,
                            trackers = trackers,
                            destinationPath = effectiveDestPath,
                            autoStart = true,
                            peerHints = parsedMagnet?.peerHints ?: emptyList(),
                            exactSources = parsedMagnet?.exactSources ?: emptyList(),
                            selectedFileIndices = selected
                        )
                    }
                    continue
                }

                val metadata = MetainfoParser.parse(entity.rawTorrentBytes)
                val selected = decodeSelectedFiles(entity.selectedFiles, metadata.files.size)
                val rawInfoBytes = MetainfoParser.extractInfoBytes(entity.rawTorrentBytes)
                val storage = com.nutorrent.data.storage.TorrentStorageFactory.create(
                    context = context,
                    destinationPath = effectiveDestPath,
                    metadata = metadata,
                    selectedFileIndices = selected,
                    onDestinationChanged = { newPath ->
                        scope.launch(Dispatchers.IO) {
                            dao.updateDestinationPath(entity.infoHash, newPath)
                        }
                    }
                )
                val session = engine.createSession(metadata, storage, rawInfoBytes = rawInfoBytes)
                session.applySelectedFiles(selected)
                session.isSequentialDownload = entity.sequentialDownload

                if (entity.state == TorrentState.DOWNLOADING.name || entity.state == TorrentState.DISCOVERING_PEERS.name) {
                    engine.startOrQueue(metadata.torrentId)
                }
            } catch (e: Exception) {
                Lg.e(LogCategory.STORAGE, "Failed restoring torrent ${entity.name}", e)
            }
        }
    }

    suspend fun addTorrent(
        metadata: TorrentMetadata,
        rawBytes: ByteArray,
        destinationPath: String,
        autoStart: Boolean = true,
        selectedFileIndices: Set<Int>? = null
    ): TorrentSession = withContext(Dispatchers.IO) {
        val resolvedDestPath = if (destinationPath.isNotBlank() && SettingsRepository.isPathWritable(destinationPath, context)) {
            destinationPath
        } else {
            SettingsRepository.getDefaultDownloadDir(context)
        }
        if (!resolvedDestPath.startsWith("content://", ignoreCase = true)) {
            val dir = File(resolvedDestPath)
            if (!dir.exists()) {
                dir.mkdirs()
            }
        }

        val infoHex = metadata.torrentId.hex

        val entity = TorrentEntity(
            infoHash = infoHex,
            name = metadata.name,
            totalLength = metadata.totalLength,
            pieceLength = metadata.pieceLength,
            piecesCount = metadata.piecesCount,
            rawTorrentBytes = rawBytes,
            destinationPath = resolvedDestPath,
            state = if (autoStart) TorrentState.DOWNLOADING.name else TorrentState.PAUSED.name,
            selectedFiles = encodeSelectedFiles(selectedFileIndices, metadata.files.size)
        )
        val fileEntities = metadata.files.map { f ->
            TorrentFileEntity(
                torrentInfoHash = infoHex,
                fileIndex = f.index,
                relativePath = f.relativePath,
                length = f.length
            )
        }

        val trackerEntities = metadata.announceList.mapIndexed { idx, url ->
            TrackerEntity(
                torrentInfoHash = infoHex,
                url = url,
                tier = idx
            )
        }

        dao.insertTorrentWithFilesAndTrackers(entity, fileEntities, trackerEntities)

        val storage = com.nutorrent.data.storage.TorrentStorageFactory.create(
            context = context,
            destinationPath = resolvedDestPath,
            metadata = metadata,
            selectedFileIndices = selectedFileIndices,
            onDestinationChanged = { newPath ->
                scope.launch(Dispatchers.IO) {
                    dao.updateDestinationPath(infoHex, newPath)
                }
            }
        )

        val rawInfoBytes = MetainfoParser.extractInfoBytes(rawBytes)
        val session = engine.createSession(metadata, storage, rawInfoBytes = rawInfoBytes)
        session.applySelectedFiles(selectedFileIndices)

        if (autoStart) {
            com.nutorrent.service.TorrentDownloadService.start(context, ensurePinned = true)
            engine.startOrQueue(metadata.torrentId)
        }

        session
    }

    suspend fun addMagnetTorrent(
        magnet: MagnetUri,
        destinationPath: String,
        autoStart: Boolean = true,
        selectedFileIndices: Set<Int>? = null
    ): Unit = withContext(Dispatchers.IO) {
        val infoHex = magnet.torrentId.hex
        val resolvedDestPath = if (destinationPath.isNotBlank() && SettingsRepository.isPathWritable(destinationPath, context)) {
            destinationPath
        } else {
            SettingsRepository.getDefaultDownloadDir(context)
        }
        if (!resolvedDestPath.startsWith("content://", ignoreCase = true)) {
            val dir = File(resolvedDestPath)
            if (!dir.exists()) {
                dir.mkdirs()
            }
        }

        val effectiveSelected = selectedFileIndices ?: magnet.selectedIndices.takeIf { it.isNotEmpty() }?.toSet()
        val entity = TorrentEntity(
            infoHash = infoHex,
            name = magnet.displayName ?: magnet.torrentId.hex,
            totalLength = magnet.exactLength ?: 0L,
            pieceLength = 0L,
            piecesCount = 0,
            rawTorrentBytes = magnet.rawUri.toByteArray(Charsets.UTF_8),
            destinationPath = resolvedDestPath,
            state = if (autoStart) TorrentState.FETCHING_METADATA.name else TorrentState.PAUSED.name,
            isMagnet = true,
            selectedFiles = encodeSelectedFiles(effectiveSelected, 0)
        )
        val trackerEntities = magnet.trackers.mapIndexed { idx, url ->
            TrackerEntity(
                torrentInfoHash = infoHex,
                url = url,
                tier = idx
            )
        }
        dao.insertTorrentWithFilesAndTrackers(entity, emptyList(), trackerEntities)

        if (autoStart) {
            com.nutorrent.service.TorrentDownloadService.start(context, ensurePinned = true)
            startMagnetMetadataFetch(
                torrentId = magnet.torrentId,
                displayName = magnet.displayName,
                trackers = magnet.trackers,
                destinationPath = resolvedDestPath,
                autoStart = true,
                peerHints = magnet.peerHints,
                exactSources = magnet.exactSources,
                selectedFileIndices = effectiveSelected
            )
        }
    }

    private fun startMagnetMetadataFetch(
        torrentId: TorrentId,
        displayName: String?,
        trackers: List<String>,
        destinationPath: String,
        autoStart: Boolean,
        peerHints: List<String> = emptyList(),
        exactSources: List<String> = emptyList(),
        selectedFileIndices: Set<Int>? = null
    ) {
        engine.startMetadataFetch(
            torrentId = torrentId,
            trackers = trackers,
            peerHints = peerHints,
            exactSources = exactSources,
            onFailed = { reason ->
                val infoHex = torrentId.hex
                dao.updateState(infoHex, TorrentState.ERROR.name)
                dao.updateLastError(infoHex, reason)
            },
            onResolved = { metadata, fullTorrentBytes, discoveredPeers ->
                val infoHex = torrentId.hex
                dao.updateLastError(infoHex, null)
                dao.updateMetadataForMagnet(
                    infoHash = infoHex,
                    name = metadata.name,
                    isMagnet = false,
                    totalLength = metadata.totalLength,
                    pieceLength = metadata.pieceLength,
                    piecesCount = metadata.piecesCount,
                    rawTorrentBytes = fullTorrentBytes,
                    state = if (autoStart) TorrentState.DOWNLOADING.name else TorrentState.PAUSED.name
                )
                val validSelected = selectedFileIndices
                    ?.filter { it in metadata.files.indices }
                    ?.toSet()
                    ?.takeIf { selectedFileIndices.isNotEmpty() || metadata.files.isEmpty() }
                if (validSelected != null) {
                    dao.updateSelectedFiles(infoHex, encodeSelectedFiles(validSelected, metadata.files.size))
                }

                val fileEntities = metadata.files.map { f ->
                    TorrentFileEntity(
                        torrentInfoHash = infoHex,
                        fileIndex = f.index,
                        relativePath = f.relativePath,
                        length = f.length
                    )
                }
                dao.insertFiles(fileEntities)

                val trackerEntities = metadata.announceList.mapIndexed { idx, url ->
                    TrackerEntity(
                        torrentInfoHash = infoHex,
                        url = url,
                        tier = idx
                    )
                }
                if (trackerEntities.isNotEmpty()) {
                    dao.insertTrackers(trackerEntities)
                }

                val targetDestPath = if (SettingsRepository.isPathWritable(destinationPath, context)) {
                    destinationPath
                } else {
                    val safeDir = SettingsRepository.getDefaultDownloadDir(context)
                    Lg.w(LogCategory.STORAGE, "Healing destinationPath for magnet ${metadata.name} from '$destinationPath' to '$safeDir'")
                    dao.updateDestinationPath(infoHex, safeDir)
                    safeDir
                }

                val storage = com.nutorrent.data.storage.TorrentStorageFactory.create(
                    context = context,
                    destinationPath = targetDestPath,
                    metadata = metadata,
                    selectedFileIndices = validSelected,
                    onDestinationChanged = { newPath ->
                        scope.launch(Dispatchers.IO) {
                            dao.updateDestinationPath(infoHex, newPath)
                        }
                    }
                )
                val rawInfoBytes = MetainfoParser.extractInfoBytes(fullTorrentBytes)
                val session = engine.createSession(metadata, storage, initialPeers = discoveredPeers, rawInfoBytes = rawInfoBytes)
                session.applySelectedFiles(validSelected)

                if (autoStart) {
                    engine.startOrQueue(metadata.torrentId)
                }
            }
        )
    }

    suspend fun pauseTorrent(torrentId: TorrentId) = withContext(Dispatchers.IO) {
        dao.updateState(torrentId.hex, TorrentState.PAUSED.name)
        engine.cancelMetadataFetch(torrentId)
        engine.pauseSession(torrentId)
    }

    suspend fun resumeTorrent(torrentId: TorrentId) = withContext(Dispatchers.IO) {
        val entity = dao.getTorrent(torrentId.hex)
        var effectiveDest = entity?.destinationPath ?: ""
        if (entity != null && !SettingsRepository.isPathWritable(effectiveDest, context)) {
            val safeDir = SettingsRepository.getDefaultDownloadDir(context)
            Lg.w(LogCategory.STORAGE, "Auto-healing destination path for '${entity.name}' from '${entity.destinationPath}' to '$safeDir'")
            dao.updateDestinationPath(torrentId.hex, safeDir)
            updateTorrentDestination(torrentId, safeDir)
            effectiveDest = safeDir
        }

        if (entity != null && entity.isMagnet && entity.piecesCount == 0) {
            dao.updateLastError(torrentId.hex, null)
            dao.updateState(torrentId.hex, TorrentState.FETCHING_METADATA.name)
            val parsedMagnet = runCatching {
                val rawText = String(entity.rawTorrentBytes, Charsets.UTF_8)
                if (rawText.isNotBlank()) MagnetUri.parse(rawText) else null
            }.getOrNull()
            val trackers = (dao.getTrackersForTorrent(entity.infoHash).map { it.url } + (parsedMagnet?.trackers ?: emptyList())).distinct()
            val selected = decodeSelectedFiles(entity.selectedFiles, 0) ?: parsedMagnet?.selectedIndices?.takeIf { it.isNotEmpty() }?.toSet()
            com.nutorrent.service.TorrentDownloadService.start(context, ensurePinned = true)
            startMagnetMetadataFetch(
                torrentId = torrentId,
                displayName = parsedMagnet?.displayName ?: entity.name,
                trackers = trackers,
                destinationPath = effectiveDest,
                autoStart = true,
                peerHints = parsedMagnet?.peerHints ?: emptyList(),
                exactSources = parsedMagnet?.exactSources ?: emptyList(),
                selectedFileIndices = selected
            )
            return@withContext
        }

        dao.updateLastError(torrentId.hex, null)
        dao.updateState(torrentId.hex, TorrentState.DOWNLOADING.name)
        com.nutorrent.service.TorrentDownloadService.start(context, ensurePinned = true)
        if (engine.getSession(torrentId) == null && entity != null && !entity.isMagnet && entity.rawTorrentBytes.isNotEmpty()) {
            try {
                val metadata = MetainfoParser.parse(entity.rawTorrentBytes)
                val selected = decodeSelectedFiles(entity.selectedFiles, metadata.files.size)
                val rawInfoBytes = MetainfoParser.extractInfoBytes(entity.rawTorrentBytes)
                val storage = com.nutorrent.data.storage.TorrentStorageFactory.create(
                    context = context,
                    destinationPath = effectiveDest,
                    metadata = metadata,
                    selectedFileIndices = selected,
                    onDestinationChanged = { newPath ->
                        scope.launch(Dispatchers.IO) {
                            dao.updateDestinationPath(entity.infoHash, newPath)
                        }
                    }
                )
                val session = engine.createSession(metadata, storage, rawInfoBytes = rawInfoBytes)
                session.applySelectedFiles(selected)
            } catch (e: Exception) {
                Lg.e(LogCategory.STORAGE, "Failed to restore session on resume for ${entity.name}", e)
            }
        }
        engine.resumeSession(torrentId)
    }

    suspend fun deleteTorrent(torrentId: TorrentId, deleteFiles: Boolean) = withContext(Dispatchers.IO) {
        engine.cancelMetadataFetch(torrentId)
        val entity = dao.getTorrent(torrentId.hex)
        engine.getSession(torrentId)?.storage?.cleanupParts()
        engine.removeSession(torrentId)
        dao.deleteTorrent(torrentId.hex)

        if (deleteFiles && entity != null) {
            try {
                val dir = File(entity.destinationPath)
                // If single file
                val targetFile = File(dir, entity.name)
                if (targetFile.exists()) {
                    targetFile.deleteRecursively()
                }
            } catch (e: Exception) {
                Lg.w(LogCategory.STORAGE, "Failed to delete files for torrent ${torrentId.hex}", e)
            }
        }
    }

    fun moveUpInQueue(torrentId: TorrentId) = engine.moveUpInQueue(torrentId)
    fun moveDownInQueue(torrentId: TorrentId) = engine.moveDownInQueue(torrentId)
    fun getQueuePosition(torrentId: TorrentId): Int = engine.getQueuePosition(torrentId)

    suspend fun setSequentialDownload(torrentId: TorrentId, sequential: Boolean) = withContext(Dispatchers.IO) {
        engine.getSession(torrentId)?.isSequentialDownload = sequential
        dao.updateSequentialDownload(torrentId.hex, sequential)
    }

    suspend fun setFilePriority(torrentId: TorrentId, fileIndex: Int, priority: FilePriority) = withContext(Dispatchers.IO) {
        val session = engine.getSession(torrentId) ?: return@withContext
        session.setFilePriority(fileIndex, priority)
        dao.updateSelectedFiles(
            torrentId.hex,
            encodeSelectedFiles(session.storage.selectedFileIndices, session.metadata.files.size)
        )
    }

    suspend fun forceRecheck(torrentId: TorrentId) = withContext(Dispatchers.IO) {
        dao.updateState(torrentId.hex, com.nutorrent.core.model.TorrentState.VERIFYING.name)
        engine.forceRecheck(torrentId)?.join()
    }

    suspend fun setCategory(torrentId: TorrentId, category: String) = withContext(Dispatchers.IO) {
        dao.updateCategory(torrentId.hex, category)
    }

    fun getSession(torrentId: TorrentId): TorrentSession? = engine.getSession(torrentId)

    fun getFilesForTorrentFlow(infoHash: String): Flow<List<TorrentFileEntity>> = dao.getFilesForTorrentFlow(infoHash)

    suspend fun updateTorrentDestination(torrentId: TorrentId, newDestination: String) = withContext(Dispatchers.IO) {
        dao.updateDestinationPath(torrentId.hex, newDestination)
        val session = engine.getSession(torrentId)
        if (session != null) {
            val storage = com.nutorrent.data.storage.TorrentStorageFactory.create(
                context = context,
                destinationPath = newDestination,
                metadata = session.metadata,
                selectedFileIndices = session.storage.selectedFileIndices,
                onDestinationChanged = { newPath ->
                    scope.launch(Dispatchers.IO) {
                        dao.updateDestinationPath(torrentId.hex, newPath)
                    }
                }
            )
            session.storage = storage
            session.uploadManager.storage = storage
        }
    }
}
