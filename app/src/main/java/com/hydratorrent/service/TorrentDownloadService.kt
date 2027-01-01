package com.hydratorrent.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.hydratorrent.HydraTorrentApplication
import com.hydratorrent.R
import com.hydratorrent.core.model.TorrentState
import com.hydratorrent.core.util.FormatUtils
import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import com.hydratorrent.data.repository.TorrentSummaryItem
import com.hydratorrent.data.storage.FastResumeData
import com.hydratorrent.data.storage.FastResumeManager
import com.hydratorrent.ui.MainActivity
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class TransferNotificationState(
    val title: String,
    val content: String,
    val progressPercent: Int,
    val indeterminate: Boolean,
    val showProgress: Boolean,
    val showPauseAll: Boolean,
    val showResumeAll: Boolean,
    val subText: String? = null,
    val expandedLines: List<String> = emptyList()
)

object NotificationFormatter {

    private fun buildExpandedLines(activeTransfers: List<TorrentSummaryItem>): List<String> {
        return activeTransfers
            .sortedByDescending { it.progress.downloadSpeedBps + it.progress.uploadSpeedBps }
            .take(4)
            .map { item ->
                val pct = (item.progress.progressFraction * 100f).toInt().coerceIn(0, 100)
                val shortName = if (item.name.length > 26) item.name.take(24) + "…" else item.name
                when (item.state) {
                    TorrentState.SEEDING -> "↑ $shortName • ${FormatUtils.formatSpeed(item.progress.uploadSpeedBps)}"
                    TorrentState.FETCHING_METADATA -> "⋯ $shortName • Metadata"
                    TorrentState.VERIFYING -> "✓ $shortName • Verifying"
                    else -> "↓ $shortName • $pct% • ${FormatUtils.formatSpeed(item.progress.downloadSpeedBps)}"
                }
            }
    }

    fun buildTransferState(torrents: List<TorrentSummaryItem>): TransferNotificationState? {
        val activeTransfers = torrents.filter { it.state.isActive }
        if (activeTransfers.isEmpty()) return null

        val hasPaused = torrents.any { it.state == TorrentState.PAUSED }
        val nonSeedingActive = activeTransfers.filter { it.state != TorrentState.SEEDING }
        val seedingCount = activeTransfers.size - nonSeedingActive.size

        var totalDownSpeed = 0L
        var totalUpSpeed = 0L
        for (t in activeTransfers) {
            totalDownSpeed += t.progress.downloadSpeedBps
            totalUpSpeed += t.progress.uploadSpeedBps
        }

        val speedSummary = "↓ ${FormatUtils.formatSpeed(totalDownSpeed)} • ↑ ${FormatUtils.formatSpeed(totalUpSpeed)}"

        if (nonSeedingActive.isEmpty()) {
            val single = activeTransfers.first()
            val title = if (activeTransfers.size == 1) {
                single.name
            } else {
                "Seeding ${activeTransfers.size} torrents"
            }
            val content = "Seeding • ↑ ${FormatUtils.formatSpeed(totalUpSpeed)}"
            return TransferNotificationState(
                title = title,
                content = content,
                progressPercent = 100,
                indeterminate = false,
                showProgress = false,
                showPauseAll = true,
                showResumeAll = hasPaused
            )
        }

        var dlVerified = 0L
        var dlTotal = 0L
        for (t in nonSeedingActive) {
            dlVerified += t.progress.verifiedBytes.coerceIn(0L, t.totalLength.coerceAtLeast(0L))
            dlTotal += t.totalLength.coerceAtLeast(0L)
        }
        val overallPercent = if (dlTotal > 0L) {
            ((dlVerified.toDouble() / dlTotal.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        } else {
            0
        }

        if (nonSeedingActive.size == 1) {
            val item = nonSeedingActive.first()
            val title = if (seedingCount > 0) {
                "${item.name} (+$seedingCount seeding)"
            } else {
                item.name
            }
            return when (item.state) {
                TorrentState.FETCHING_METADATA -> {
                    val peersText = if (item.progress.connectedPeers > 0) {
                        "Fetching metadata • ${item.progress.connectedPeers} peers"
                    } else {
                        "Fetching metadata from peers..."
                    }
                    TransferNotificationState(
                        title = title,
                        content = peersText,
                        progressPercent = 0,
                        indeterminate = true,
                        showProgress = true,
                        showPauseAll = true,
                        showResumeAll = hasPaused
                    )
                }
                TorrentState.VERIFYING -> {
                    TransferNotificationState(
                        title = title,
                        content = "Verifying local files...",
                        progressPercent = 0,
                        indeterminate = true,
                        showProgress = true,
                        showPauseAll = true,
                        showResumeAll = hasPaused
                    )
                }
                TorrentState.DISCOVERING_PEERS -> {
                    val content = if (item.progress.connectedPeers > 0) {
                        "$overallPercent% • $speedSummary • ${item.progress.connectedPeers} peers"
                    } else {
                        "Connecting to peers (${item.progress.totalPeers} found)..."
                    }
                    TransferNotificationState(
                        title = title,
                        content = content,
                        progressPercent = overallPercent,
                        indeterminate = item.progress.connectedPeers == 0 && dlVerified == 0L,
                        showProgress = true,
                        showPauseAll = true,
                        showResumeAll = hasPaused
                    )
                }
                else -> {
                    val eta = item.progress.etaSeconds?.let { " • ETA ${FormatUtils.formatDuration(it)}" } ?: ""
                    TransferNotificationState(
                        title = title,
                        content = "$overallPercent% • $speedSummary$eta",
                        progressPercent = overallPercent,
                        indeterminate = false,
                        showProgress = true,
                        showPauseAll = true,
                        showResumeAll = hasPaused,
                        subText = "$overallPercent% • ↓ ${FormatUtils.formatSpeed(totalDownSpeed)}"
                    )
                }
            }
        }

        val title = buildString {
            append("${nonSeedingActive.size} downloading")
            if (seedingCount > 0) {
                append(" • $seedingCount seeding")
            }
        }
        return TransferNotificationState(
            title = title,
            content = "$overallPercent% • $speedSummary",
            progressPercent = overallPercent,
            indeterminate = false,
            showProgress = true,
            showPauseAll = true,
            showResumeAll = hasPaused,
            subText = "$overallPercent% • ↓ ${FormatUtils.formatSpeed(totalDownSpeed)}",
            expandedLines = buildExpandedLines(activeTransfers)
        )
    }
}

class TorrentDownloadService : Service() {

    private val serviceExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Lg.e(LogCategory.SERVICE, "Uncaught error in TorrentDownloadService: ${throwable.message}", throwable)
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main + serviceExceptionHandler)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private fun acquireWakeAndWifiLocks() {
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (wakeLock == null) {
                wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HydraTorrent:DownloadWakeLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            // Bounded 30-minute wake lock (renewed only while active download work is ongoing)
            wakeLock?.let { wl ->
                if (!wl.isHeld) {
                    wl.acquire(30 * 60 * 1000L)
                }
            }
            if (wifiLock == null) {
                val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                } else {
                    WifiManager.WIFI_MODE_FULL
                }
                wifiLock = wifiManager?.createWifiLock(mode, "HydraTorrent:DownloadWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            wifiLock?.let { lock ->
                if (!lock.isHeld) {
                    lock.acquire()
                }
            }
        } catch (e: Exception) {
            Lg.w(LogCategory.SERVICE, "Failed acquiring WakeLock or WifiLock: ${e.message}")
        }
    }

    private fun releaseWakeAndWifiLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        } catch (e: Exception) {
            Lg.w(LogCategory.SERVICE, "Failed releasing WakeLock: ${e.message}")
        }
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
            wifiLock = null
        } catch (e: Exception) {
            Lg.w(LogCategory.SERVICE, "Failed releasing WifiLock: ${e.message}")
        }
    }

    private var observerJob: Job? = null
    private lateinit var notificationManager: NotificationManager

    private var lastNotificationState: TransferNotificationState? = null
    private var lastNotifyTimeMs: Long = 0L
    private val trackedDownloadingIds = mutableSetOf<String>()
    private val trackedErroredIds = mutableSetOf<String>()

    companion object {
        const val LEGACY_CHANNEL_ID = "nutorrent_downloads"
        const val CHANNEL_ID = "nutorrent_active_transfers_v2"
        const val COMPLETED_CHANNEL_ID = "nutorrent_completed"
        const val ERRORS_CHANNEL_ID = "nutorrent_errors"
        const val NOTIFICATION_ID = 1001
        const val TIMEOUT_NOTIFICATION_ID = 1002
        const val COMPLETED_NOTIFICATION_BASE_ID = 2000
        const val ERROR_NOTIFICATION_BASE_ID = 3000

        const val ACTION_START = "com.nutorrent.action.START"
        const val ACTION_PAUSE_ALL = "com.nutorrent.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.nutorrent.action.RESUME_ALL"
        const val ACTION_STOP = "com.nutorrent.action.STOP"
        const val ACTION_REPOST_NOTIFICATION = "com.nutorrent.action.REPOST_NOTIFICATION"
        const val ACTION_RETRY_TORRENT = "com.nutorrent.action.RETRY_TORRENT"
        const val EXTRA_TORRENT_ID = "extra_torrent_id"

        private const val NOTIFY_THROTTLE_MS = 1500L

        @Volatile
        var isServiceRunning = false
            private set

        @Volatile
        private var isStopping = false

        fun start(context: Context, ensurePinned: Boolean = false) {
            if (isServiceRunning && !isStopping && !ensurePinned) return
            val intent = Intent(context, TorrentDownloadService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                    Lg.w(LogCategory.SERVICE, "Background FGS start blocked by Android OS: ${e.message}")
                } else {
                    Lg.w(LogCategory.SERVICE, "Could not start Foreground Service: ${e.message}")
                }
            }
        }

        fun stop(context: Context) {
            if (!isServiceRunning) return
            val intent = Intent(context, TorrentDownloadService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
                Lg.w(LogCategory.SERVICE, "Could not stop Foreground Service: ${e.message}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        isStopping = false
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannels()
        val initialState = TransferNotificationState(
            title = "HydraTorrent",
            content = "Preparing transfers...",
            progressPercent = 0,
            indeterminate = false,
            showProgress = false,
            showPauseAll = true,
            showResumeAll = false
        )
        lastNotificationState = initialState
        startInForeground(createNotification(initialState))
        observeDownloads()
    }

    private fun createNotificationChannels() {
        // Delete legacy low-importance channel so users upgraded from older versions get pinned default importance
        try {
            notificationManager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        } catch (_: Exception) {}

        val activeChannel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_channel_description)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(activeChannel)

        val completedChannel = NotificationChannel(
            COMPLETED_CHANNEL_ID,
            getString(R.string.notification_completed_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_completed_channel_description)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            enableLights(true)
            lightColor = 0xFFFEC81D.toInt()
            setShowBadge(true)
        }
        notificationManager.createNotificationChannel(completedChannel)

        val errorsChannel = NotificationChannel(
            ERRORS_CHANNEL_ID,
            getString(R.string.notification_errors_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notification_errors_channel_description)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            enableLights(true)
            lightColor = 0xFFA91D36.toInt()
            setShowBadge(true)
        }
        notificationManager.createNotificationChannel(errorsChannel)
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun hasActiveDownloadWork(app: HydraTorrentApplication): Boolean {
        val repoDownloading = app.torrentRepository.torrentsList.value.any {
            it.state.isActive && it.state != TorrentState.SEEDING
        }
        val sessionDownloading = app.torrentEngine.activeSessionsFlow.value.any {
            it.state.value.isActive && it.state.value != TorrentState.SEEDING
        }
        val metadataActive = app.torrentEngine.metadataFetchersFlow.value.isNotEmpty()
        return repoDownloading || sessionDownloading || metadataActive
    }

    private fun hasActiveEngineWork(app: HydraTorrentApplication): Boolean {
        val repoActive = app.torrentRepository.torrentsList.value.any { it.state.isActive }
        val sessionActive = app.torrentEngine.activeSessionsFlow.value.any { it.state.value.isActive }
        val metadataActive = app.torrentEngine.metadataFetchersFlow.value.isNotEmpty()
        return repoActive || sessionActive || metadataActive
    }

    private fun observeDownloads() {
        val app = application as HydraTorrentApplication
        val repository = app.torrentRepository
        val engine = app.torrentEngine

        observerJob?.cancel()
        observerJob = serviceScope.launch {
            combine(
                repository.torrentsList,
                engine.activeSessionsFlow,
                engine.metadataFetchersFlow
            ) { torrents, _, _ ->
                torrents
            }.collectLatest { torrents ->
                checkCompletedTransitions(torrents)

                val notificationState = NotificationFormatter.buildTransferState(torrents)
                val engineBusy = engine.activeSessionsFlow.value.any { it.state.value.isActive } ||
                    engine.metadataFetchersFlow.value.isNotEmpty()

                if (notificationState == null && !engineBusy) {
                    // Grace period before stopping to avoid flapping between magnet resolution / queued items
                    releaseWakeAndWifiLocks()
                    delay(3000L)
                    if (!hasActiveEngineWork(app)) {
                        Lg.d(LogCategory.SERVICE, "No active torrent transfers after grace period. Stopping foreground service.")
                        isStopping = true
                        releaseWakeAndWifiLocks()
                        ServiceCompat.stopForeground(this@TorrentDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@collectLatest
                    }
                } else {
                    isStopping = false
                    // Only hold CPU WakeLock and Wi-Fi lock while actively downloading/verifying/fetching metadata.
                    // Never hold wake/Wi-Fi locks continuously while seeding-only or idle!
                    if (hasActiveDownloadWork(app)) {
                        acquireWakeAndWifiLocks()
                    } else {
                        releaseWakeAndWifiLocks()
                    }
                }

                if (notificationState != null) {
                    val now = System.currentTimeMillis()
                    val prev = lastNotificationState
                    val structuralChange = prev == null ||
                        prev.title != notificationState.title ||
                        prev.indeterminate != notificationState.indeterminate ||
                        prev.showProgress != notificationState.showProgress ||
                        prev.showPauseAll != notificationState.showPauseAll ||
                        prev.showResumeAll != notificationState.showResumeAll
                    val contentChanged = prev?.content != notificationState.content ||
                        prev.progressPercent != notificationState.progressPercent

                    if (structuralChange || (contentChanged && now - lastNotifyTimeMs >= NOTIFY_THROTTLE_MS)) {
                        lastNotificationState = notificationState
                        lastNotifyTimeMs = now
                        postTransferNotification(notificationState, rePromote = structuralChange)
                        HydraTorrentTileService.requestUpdate(this@TorrentDownloadService)
                    }
                }
            }
        }
    }

    private fun checkCompletedTransitions(torrents: List<TorrentSummaryItem>) {
        for (item in torrents) {
            val hex = item.torrentId.hex
            if (item.state == TorrentState.DOWNLOADING ||
                item.state == TorrentState.DISCOVERING_PEERS ||
                item.state == TorrentState.FETCHING_METADATA ||
                item.state == TorrentState.VERIFYING
            ) {
                trackedDownloadingIds.add(hex)
            } else if ((item.state == TorrentState.SEEDING || item.state == TorrentState.COMPLETED) &&
                trackedDownloadingIds.remove(hex) &&
                item.totalLength > 0L
            ) {
                trackedErroredIds.remove(hex)
                (application as? HydraTorrentApplication)?.settingsRepository?.incrementCompletedCount()
                postCompletionNotification(item)
            } else if (item.state == TorrentState.ERROR && trackedErroredIds.add(hex)) {
                postErrorNotification(item)
            } else if (item.state != TorrentState.ERROR) {
                trackedErroredIds.remove(hex)
            }
        }
        val activeKeys = torrents.map { it.torrentId.hex }.toSet()
        trackedDownloadingIds.retainAll(activeKeys)
        trackedErroredIds.retainAll(activeKeys)
    }

    private fun resolveTargetUri(item: TorrentSummaryItem): Pair<android.net.Uri, String>? {
        return try {
            val dest = item.destinationPath
            if (dest.startsWith("content://", ignoreCase = true)) {
                val treeUri = android.net.Uri.parse(dest)
                val doc = com.hydratorrent.core.util.FileOpener.findDocumentFile(this, treeUri, item.name)
                    ?: return null
                if (!doc.exists() || !doc.isFile) return null
                doc.uri to (doc.type ?: com.hydratorrent.core.util.FileOpener.getMimeType(item.name))
            } else {
                val f = java.io.File(dest, item.name)
                if (!f.exists() || !f.isFile) return null
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this,
                    "${packageName}.fileprovider",
                    f
                )
                uri to com.hydratorrent.core.util.FileOpener.getMimeType(f)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun postErrorNotification(item: TorrentSummaryItem) {
        try {
            val openAppIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentIntent = PendingIntent.getActivity(
                this,
                (item.torrentId.hex + "_err").hashCode(),
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val retryIntent = Intent(this, TorrentDownloadService::class.java).apply {
                action = ACTION_RETRY_TORRENT
                putExtra(EXTRA_TORRENT_ID, item.torrentId.hex)
            }
            val retryPendingIntent = PendingIntent.getService(
                this,
                (item.torrentId.hex + "_retry").hashCode(),
                retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, ERRORS_CHANNEL_ID)
                .setContentTitle("Transfer Needs Attention")
                .setContentText(item.name)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("${item.name}\n${item.error?.userMessage ?: "Paused due to an error. Tap Retry or open HydraTorrent to inspect."}")
                )
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFFA91D36.toInt())
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentIntent)
                .addAction(android.R.drawable.ic_menu_rotate, "Retry", retryPendingIntent)
                .build()
            val notifId = ERROR_NOTIFICATION_BASE_ID + (item.torrentId.hex.hashCode() and 0x0FFF)
            notificationManager.notify(notifId, notification)
        } catch (e: Exception) {
            Lg.w(LogCategory.SERVICE, "Could not post error notification: ${e.message}")
        }
    }

    private fun postTransferNotification(state: TransferNotificationState, rePromote: Boolean = false) {
        val notification = createNotification(state)
        try {
            if (rePromote) {
                startInForeground(notification)
            } else {
                notificationManager.notify(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Lg.w(LogCategory.SERVICE, "Could not update notification: ${e.message}")
        }
    }

    private fun postCompletionNotification(item: TorrentSummaryItem) {
        try {
            val openAppIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentIntent = PendingIntent.getActivity(
                this,
                item.torrentId.hex.hashCode(),
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(this, COMPLETED_CHANNEL_ID)
                .setContentTitle("Download Complete")
                .setContentText("${item.name} • ${FormatUtils.formatBytes(item.totalLength)}")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("${item.name}\n${FormatUtils.formatBytes(item.totalLength)} verified and ready to open.")
                )
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFFFEC81D.toInt())
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentIntent)

            resolveTargetUri(item)?.let { (uri, mime) ->
                val openFileIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val openPi = PendingIntent.getActivity(
                    this,
                    (item.torrentId.hex + "_open").hashCode(),
                    openFileIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val shareIntent = Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Share file"
                )
                val sharePi = PendingIntent.getActivity(
                    this,
                    (item.torrentId.hex + "_share").hashCode(),
                    shareIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_menu_view, "Open", openPi)
                builder.addAction(android.R.drawable.ic_menu_share, "Share", sharePi)
            }

            val notification = builder.build()

            val notifId = COMPLETED_NOTIFICATION_BASE_ID + (item.torrentId.hex.hashCode() and 0x0FFF)
            notificationManager.notify(notifId, notification)
        } catch (e: Exception) {
            Lg.w(LogCategory.SERVICE, "Could not post completion notification: ${e.message}")
        }
    }

    private fun createNotification(state: TransferNotificationState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val repostIntent = Intent(this, TorrentDownloadService::class.java).apply {
            action = ACTION_REPOST_NOTIFICATION
        }
        val deletePendingIntent = PendingIntent.getService(
            this,
            3,
            repostIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(state.title)
            .setContentText(state.content)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFEC81D.toInt())
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(deletePendingIntent)
            .addExtras(Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true)
            })

        if (state.expandedLines.size > 1) {
            val inbox = NotificationCompat.InboxStyle().setBigContentTitle(state.title)
            state.expandedLines.forEach { inbox.addLine(it) }
            builder.setStyle(inbox)
        }

        if (!state.subText.isNullOrBlank()) {
            builder.setSubText(state.subText)
        }

        if (state.showProgress) {
            builder.setProgress(100, state.progressPercent, state.indeterminate)
        } else {
            builder.setProgress(0, 0, false)
        }

        if (state.showPauseAll) {
            val pauseAllIntent = Intent(this, TorrentDownloadService::class.java).apply {
                action = ACTION_PAUSE_ALL
            }
            val pausePendingIntent = PendingIntent.getService(
                this,
                1,
                pauseAllIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_pause, "Pause All", pausePendingIntent)
        }

        if (state.showResumeAll) {
            val resumeAllIntent = Intent(this, TorrentDownloadService::class.java).apply {
                action = ACTION_RESUME_ALL
            }
            val resumePendingIntent = PendingIntent.getService(
                this,
                2,
                resumeAllIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_play, "Resume All", resumePendingIntent)
        }

        return builder.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isServiceRunning = true
        isStopping = false
        val app = application as HydraTorrentApplication

        if (intent?.action != ACTION_STOP) {
            if (hasActiveDownloadWork(app)) {
                acquireWakeAndWifiLocks()
            } else {
                releaseWakeAndWifiLocks()
            }
            val currentState = NotificationFormatter.buildTransferState(app.torrentRepository.torrentsList.value)
                ?: lastNotificationState
                ?: TransferNotificationState(
                    title = "HydraTorrent",
                    content = "Preparing transfers...",
                    progressPercent = 0,
                    indeterminate = false,
                    showProgress = false,
                    showPauseAll = true,
                    showResumeAll = false
                )
            startInForeground(createNotification(currentState))
        }

        when (intent?.action) {
            ACTION_REPOST_NOTIFICATION -> {
                if (!app.isShuttingDown && hasActiveEngineWork(app)) {
                    val refreshed = NotificationFormatter.buildTransferState(app.torrentRepository.torrentsList.value)
                        ?: lastNotificationState
                    if (refreshed != null) {
                        lastNotificationState = refreshed
                        lastNotifyTimeMs = System.currentTimeMillis()
                        postTransferNotification(refreshed, rePromote = true)
                    }
                }
            }
            ACTION_PAUSE_ALL -> {
                serviceScope.launch {
                    val torrents = app.torrentRepository.torrentsList.value
                    for (t in torrents) {
                        if (t.state.isActive) {
                            app.torrentRepository.pauseTorrent(t.torrentId)
                        }
                    }
                }
            }
            ACTION_RESUME_ALL -> {
                serviceScope.launch {
                    val torrents = app.torrentRepository.torrentsList.value
                    for (t in torrents) {
                        if (t.state == TorrentState.PAUSED) {
                            app.torrentRepository.resumeTorrent(t.torrentId)
                        }
                    }
                }
            }
            ACTION_RETRY_TORRENT -> {
                val hex = intent.getStringExtra(EXTRA_TORRENT_ID)
                if (!hex.isNullOrBlank()) {
                    serviceScope.launch {
                        try {
                            app.torrentRepository.resumeTorrent(com.hydratorrent.core.model.TorrentId.fromHex(hex))
                        } catch (_: Exception) {}
                    }
                }
            }
            ACTION_STOP -> {
                isStopping = true
                releaseWakeAndWifiLocks()
                HydraTorrentTileService.requestUpdate(this)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val app = application as HydraTorrentApplication
        val shouldStop = app.settingsRepository.settings.value.stopWhenClearedFromRecents
        if (shouldStop) {
            Lg.i(LogCategory.SERVICE, "App cleared from recents and stopWhenClearedFromRecents=true; shutting down cleanly.")
            isStopping = true
            app.shutdownAppForExit()
            releaseWakeAndWifiLocks()
            HydraTorrentTileService.requestUpdate(this)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        // User opted into keeping background downloads alive: persist fast-resume snapshots and keep active service
        for (session in app.torrentEngine.activeSessionsFlow.value) {
            if (session.pieceManager.completedPiecesCount > 0) {
                FastResumeManager.save(
                    FastResumeData(
                        infoHash = session.metadata.torrentId.hex,
                        isComplete = session.pieceManager.isComplete(),
                        completedPieces = session.pieceManager.completedPiecesCount,
                        totalPieces = session.metadata.piecesCount,
                        verifiedBytes = session.pieceManager.verifiedBytes,
                        totalBytes = session.metadata.totalLength,
                        bitfield = session.pieceManager.ourBitfield.bytes.clone()
                    )
                )
            }
        }
        if (hasActiveEngineWork(app)) {
            if (hasActiveDownloadWork(app)) {
                acquireWakeAndWifiLocks()
            } else {
                releaseWakeAndWifiLocks()
            }
            val refreshed = NotificationFormatter.buildTransferState(app.torrentRepository.torrentsList.value)
                ?: lastNotificationState
            if (refreshed != null) {
                postTransferNotification(refreshed, rePromote = true)
            }
            Lg.i(LogCategory.SERVICE, "App removed from recents while transfers active; continuing background service (user opted in).")
        } else {
            isStopping = true
            releaseWakeAndWifiLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Lg.w(LogCategory.SERVICE, "Android 15+ dataSync FGS timeout reached; saving state and pausing cleanly.")
        val app = application as HydraTorrentApplication
        for (session in app.torrentEngine.activeSessionsFlow.value) {
            if (session.pieceManager.completedPiecesCount > 0) {
                FastResumeManager.save(
                    FastResumeData(
                        infoHash = session.metadata.torrentId.hex,
                        isComplete = session.pieceManager.isComplete(),
                        completedPieces = session.pieceManager.completedPiecesCount,
                        totalPieces = session.metadata.piecesCount,
                        verifiedBytes = session.pieceManager.verifiedBytes,
                        totalBytes = session.metadata.totalLength,
                        bitfield = session.pieceManager.ourBitfield.bytes.clone()
                    )
                )
            }
        }
        serviceScope.launch {
            val torrents = app.torrentRepository.torrentsList.value
            for (t in torrents) {
                if (t.state.isActive) {
                    app.torrentRepository.pauseTorrent(t.torrentId)
                }
            }
        }
        try {
            val openIntent = PendingIntent.getActivity(
                this,
                10,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val resumeHint = NotificationCompat.Builder(this, COMPLETED_CHANNEL_ID)
                .setContentTitle("Background limit reached")
                .setContentText("Android paused transfers after 6 hours. Tap to open HydraTorrent and resume.")
                .setSmallIcon(R.drawable.ic_notification)
                .setAutoCancel(true)
                .setContentIntent(openIntent)
                .build()
            notificationManager.notify(TIMEOUT_NOTIFICATION_ID, resumeHint)
        } catch (_: Exception) {}

        isStopping = true
        releaseWakeAndWifiLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        isStopping = false
        releaseWakeAndWifiLocks()
        HydraTorrentTileService.requestUpdate(this)
        serviceScope.cancel()
        Lg.d(LogCategory.SERVICE, "TorrentDownloadService destroyed cleanly.")
    }
}
