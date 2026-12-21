package com.nutorrent.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.nutorrent.NuTorrentApplication
import com.nutorrent.core.device.NuHaptics
import com.nutorrent.core.model.TorrentState
import com.nutorrent.core.util.FormatUtils
import com.nutorrent.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Android Quick Settings Tile giving instant one-tap Pause All / Resume All
 * control and live transfer throughput directly from the system shade.
 */
class NuTorrentTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? NuTorrentApplication ?: return
        val torrents = app.torrentRepository.torrentsList.value
        val active = torrents.filter { it.state.isActive }
        val paused = torrents.filter { it.state == TorrentState.PAUSED }

        when {
            active.isNotEmpty() -> {
                NuHaptics.pauseThud(this)
                scope.launch {
                    active.forEach { app.torrentRepository.pauseTorrent(it.torrentId) }
                    refreshTile()
                }
            }
            paused.isNotEmpty() -> {
                NuHaptics.resumePulse(this)
                scope.launch {
                    paused.forEach { app.torrentRepository.resumeTorrent(it.torrentId) }
                    refreshTile()
                }
            }
            else -> {
                NuHaptics.click(this)
                openAppFromTile()
            }
        }
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openAppFromTile() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = android.app.PendingIntent.getActivity(
                this,
                99,
                openIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(openIntent)
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val app = application as? NuTorrentApplication
        val torrents = app?.torrentRepository?.torrentsList?.value.orEmpty()
        val active = torrents.filter { it.state.isActive }
        val paused = torrents.filter { it.state == TorrentState.PAUSED }
        val downBps = active.sumOf { it.progress.downloadSpeedBps }

        tile.label = "HydraTorrent"
        when {
            active.isNotEmpty() -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (downBps > 0L) {
                        "${active.size} active • ↓ ${FormatUtils.formatSpeed(downBps)}"
                    } else {
                        "${active.size} active • Tap to pause"
                    }
                }
            }
            paused.isNotEmpty() -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "${paused.size} paused • Tap to resume"
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Idle • Tap to open"
                }
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, NuTorrentTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
