package com.hydratorrent.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import com.hydratorrent.BuildConfig
import com.hydratorrent.R
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hydratorrent.core.device.HydraHaptics
import com.hydratorrent.core.device.HydraSoundFeedback
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hydratorrent.data.repository.SettingsRepository
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsRepository: SettingsRepository,
    torrentRepository: com.hydratorrent.data.repository.TorrentRepository? = null,
    onBack: () -> Unit
) {
    val settings by settingsRepository.settings.collectAsStateWithLifecycle()

    val context = androidx.compose.ui.platform.LocalContext.current
    val folderPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val takeFlags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (e: Exception) {
                com.hydratorrent.core.util.Lg.w(
                    com.hydratorrent.core.util.LogCategory.STORAGE,
                    "takePersistableUriPermission failed for $uri: ${e.message}"
                )
            }
            settingsRepository.updateSettings(settings.copy(defaultDownloadPath = uri.toString()))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            SettingsSection(title = "Interface mode") {
                Column(modifier = Modifier.padding(12.dp).selectableGroup()) {
                    val modes = listOf(
                        "SIMPLE" to ("Simple (Standard)" to "Minimal view with Overview and Files. Hides raw swarm internals, piece maps, and queue reordering."),
                        "ADVANCED" to ("Advanced (Power User)" to "Full view with live connected peers, tracker logs, piece bitmap visualizer, and manual queue reordering.")
                    )
                    modes.forEach { (mode, pair) ->
                        val (title, description) = pair
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .selectable(
                                    selected = settings.uiMode == mode,
                                    role = Role.RadioButton,
                                    onClick = {
                                        settingsRepository.updateSettings(settings.copy(uiMode = mode))
                                    }
                                )
                                .padding(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            RadioButton(
                                selected = settings.uiMode == mode,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            // Appearance section
            SettingsSection(title = "Appearance") {
                Column(modifier = Modifier.padding(8.dp)) {
                    Column(modifier = Modifier.selectableGroup()) {
                        val themes = listOf("SYSTEM" to "System Default", "DARK" to "Dark Mode", "LIGHT" to "Light Mode")
                        themes.forEach { (mode, label) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .selectable(
                                        selected = settings.themeMode == mode,
                                        role = Role.RadioButton,
                                        onClick = {
                                            HydraHaptics.tick(context)
                                            settingsRepository.updateSettings(settings.copy(themeMode = mode))
                                        }
                                    )
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.themeMode == mode,
                                    onClick = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(label, fontSize = 14.sp)
                            }
                        }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                Text("Material You Wallpaper Color", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "Match system accent palette on Android 12+",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.dynamicColorEnabled,
                                onCheckedChange = { checked ->
                                    HydraHaptics.tick(context)
                                    settingsRepository.updateSettings(settings.copy(dynamicColorEnabled = checked))
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("OLED True Black", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Pure #000000 background in dark mode for AMOLED power savings",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.amoledBlackEnabled,
                            onCheckedChange = { checked ->
                                HydraHaptics.tick(context)
                                settingsRepository.updateSettings(settings.copy(amoledBlackEnabled = checked))
                            }
                        )
                    }
                }
            }

            // Haptics & Audio Feedback section
            // Downloads section
            SettingsSection(title = "Downloads") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Text("Default Download Location", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = com.hydratorrent.core.util.FormatUtils.formatStoragePath(settings.defaultDownloadPath),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    val defaultPath = com.hydratorrent.data.repository.SettingsRepository.getDefaultDownloadDir(context)
                    val isDefault = settings.defaultDownloadPath == defaultPath
                    val isSAF = settings.defaultDownloadPath.startsWith("content://")
                    if (isDefault) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "App-specific storage (removed on uninstall and hidden in some file managers). Use 'Change Folder' for public Downloads.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 15.sp
                        )
                    } else if (isSAF) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Custom SAF Storage: Files are saved directly to your chosen device storage and are accessible by any file manager or media app.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 15.sp
                        )
                    } else {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Custom Storage Location: Files are saved to a custom directory.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 15.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        androidx.compose.material3.Button(
                            onClick = { folderPickerLauncher.launch(null) },
                            modifier = Modifier.weight(1f),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Default.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Change Folder", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                com.hydratorrent.core.util.FileOpener.openFolder(context, settings.defaultDownloadPath)
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Default.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Folder", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                        }
                    }
                    if (!isDefault) {
                        Spacer(modifier = Modifier.height(6.dp))
                        androidx.compose.material3.TextButton(
                            onClick = {
                                val defStoragePath = com.hydratorrent.data.repository.SettingsRepository.getDefaultDownloadDir(context)
                                settingsRepository.updateSettings(settings.copy(defaultDownloadPath = defStoragePath))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Reset to Default Storage (HydraTorrent)", fontSize = 12.sp)
                        }
                    }

                    var draftMaxDownloads by remember(settings.maxActiveDownloads) { mutableFloatStateOf(settings.maxActiveDownloads.toFloat()) }
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Active Downloads Limit", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "${draftMaxDownloads.roundToInt()}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = draftMaxDownloads,
                        onValueChange = { draftMaxDownloads = it },
                        onValueChangeFinished = {
                            settingsRepository.updateSettings(
                                settings.copy(maxActiveDownloads = draftMaxDownloads.roundToInt())
                            )
                        },
                        valueRange = 1f..10f,
                        steps = 8
                    )

                    var draftMaxSeeds by remember(settings.maxActiveSeeds) { mutableFloatStateOf(settings.maxActiveSeeds.toFloat()) }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Active Seeds Limit", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "${draftMaxSeeds.roundToInt()}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = draftMaxSeeds,
                        onValueChange = { draftMaxSeeds = it },
                        onValueChangeFinished = {
                            settingsRepository.updateSettings(
                                settings.copy(maxActiveSeeds = draftMaxSeeds.roundToInt())
                            )
                        },
                        valueRange = 1f..10f,
                        steps = 8
                    )
                }
            }

            // Network section
            SettingsSection(title = "Network") {
                Column(modifier = Modifier.padding(16.dp)) {
                    val downloadSpeedSteps = listOf(
                        0L,
                        256 * 1024L,
                        512 * 1024L,
                        1024 * 1024L,
                        2 * 1024 * 1024L,
                        5 * 1024 * 1024L,
                        10 * 1024 * 1024L,
                        25 * 1024 * 1024L,
                        50 * 1024 * 1024L,
                        100 * 1024 * 1024L
                    )
                    var draftDownIdx by remember(settings.downloadSpeedLimitBps) {
                        mutableFloatStateOf(downloadSpeedSteps.indexOfFirst { it >= settings.downloadSpeedLimitBps }.let { if (it < 0) 0 else it }.toFloat())
                    }
                    val draftDownBps = downloadSpeedSteps[draftDownIdx.roundToInt().coerceIn(0, downloadSpeedSteps.size - 1)]

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Max Download Speed", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = when {
                                draftDownBps <= 0L -> "Unlimited"
                                draftDownBps >= 1024 * 1024L -> "${draftDownBps / (1024 * 1024)} MB/s"
                                else -> "${draftDownBps / 1024} KB/s"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = draftDownIdx,
                        onValueChange = { draftDownIdx = it },
                        onValueChangeFinished = {
                            settingsRepository.updateSettings(settings.copy(downloadSpeedLimitBps = draftDownBps))
                        },
                        valueRange = 0f..(downloadSpeedSteps.size - 1).toFloat(),
                        steps = downloadSpeedSteps.size - 2
                    )

                    val uploadSpeedSteps = listOf(
                        0L,
                        128 * 1024L,
                        256 * 1024L,
                        512 * 1024L,
                        1024 * 1024L,
                        2 * 1024 * 1024L,
                        5 * 1024 * 1024L,
                        10 * 1024 * 1024L,
                        25 * 1024 * 1024L
                    )
                    var draftUpIdx by remember(settings.uploadSpeedLimitBps) {
                        mutableFloatStateOf(uploadSpeedSteps.indexOfFirst { it >= settings.uploadSpeedLimitBps }.let { if (it < 0) 0 else it }.toFloat())
                    }
                    val draftUpBps = uploadSpeedSteps[draftUpIdx.roundToInt().coerceIn(0, uploadSpeedSteps.size - 1)]

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Max Upload Speed", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = when {
                                draftUpBps <= 0L -> "Unlimited"
                                draftUpBps >= 1024 * 1024L -> "${draftUpBps / (1024 * 1024)} MB/s"
                                else -> "${draftUpBps / 1024} KB/s"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = draftUpIdx,
                        onValueChange = { draftUpIdx = it },
                        onValueChangeFinished = {
                            settingsRepository.updateSettings(settings.copy(uploadSpeedLimitBps = draftUpBps))
                        },
                        valueRange = 0f..(uploadSpeedSteps.size - 1).toFloat(),
                        steps = uploadSpeedSteps.size - 2
                    )

                    var draftMaxPeers by remember(settings.maxPeerConnections) { mutableFloatStateOf(settings.maxPeerConnections.toFloat()) }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Maximum Peer Connections", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "${draftMaxPeers.roundToInt()}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = draftMaxPeers,
                        onValueChange = { draftMaxPeers = it },
                        onValueChangeFinished = {
                            settingsRepository.updateSettings(
                                settings.copy(maxPeerConnections = draftMaxPeers.roundToInt())
                            )
                        },
                        valueRange = 10f..200f,
                        steps = 18
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Local Peer Discovery (BEP 14)", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Discover high-speed peers on the same local Wi-Fi / LAN",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.enableLpd,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(enableLpd = it))
                            }
                        )
                    }
                }
            }

            // Battery and Power section
            SettingsSection(title = "Battery & data") {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Download Over Wi-Fi Only", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Pause transfers when cellular data is active",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.wifiOnly,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(wifiOnly = it))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Pause on Battery Saver", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Automatically pause swarms when Android Power Save mode is enabled",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.pauseOnBatterySaver,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(pauseOnBatterySaver = it))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Pause on Low Battery", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Conserve remaining battery until plugged into power",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.pauseOnLowBattery,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(pauseOnLowBattery = it))
                            }
                        )
                    }

                    if (settings.pauseOnLowBattery) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Low Battery Threshold", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = "${settings.batteryThresholdPercent}%",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = settings.batteryThresholdPercent.toFloat(),
                                onValueChange = {
                                    settingsRepository.updateSettings(
                                        settings.copy(batteryThresholdPercent = it.roundToInt())
                                    )
                                },
                                valueRange = 5f..50f,
                                steps = 8
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Download Only While Charging", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Pause all transfers whenever device is running on battery",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.downloadOnlyWhileCharging,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(downloadOnlyWhileCharging = it))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Stop When Download Completes", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Disconnect peers and stop automatically when finished to save battery and prevent heat",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.autoStopOnComplete,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(autoStopOnComplete = it))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Stop When Cleared From Recents", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Turn off active downloads, notifications, and network sockets when you swipe HydraTorrent away",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.stopWhenClearedFromRecents,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(stopWhenClearedFromRecents = it))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Keep Screen Awake", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Prevent display from sleeping during downloads",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.keepScreenAwake,
                            onCheckedChange = {
                                settingsRepository.updateSettings(settings.copy(keepScreenAwake = it))
                            }
                        )
                    }

                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            val app = context.applicationContext as? com.hydratorrent.HydraTorrentApplication
                            app?.shutdownAppForExit()
                            (context as? android.app.Activity)?.finishAndRemoveTask()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text("Stop All Transfers & Exit App", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Background & Pinned Notifications section
            SettingsSection(title = "Permissions & background") {
                val powerManager = androidx.compose.runtime.remember(context) {
                    context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
                }
                val notifManager = androidx.compose.runtime.remember(context) {
                    context.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                }
                var isIgnoringBattery by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(
                        powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
                    )
                }
                var areNotificationsEnabled by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(
                        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
                    )
                }
                var hasStoragePerm by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(
                        com.hydratorrent.core.util.PermissionManager.hasStoragePermission(context)
                    )
                }
                var channelImportance by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableIntStateOf(
                        notifManager?.getNotificationChannel(com.hydratorrent.service.TorrentDownloadService.CHANNEL_ID)?.importance
                            ?: android.app.NotificationManager.IMPORTANCE_DEFAULT
                    )
                }
                val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    hasStoragePerm = com.hydratorrent.core.util.PermissionManager.hasStoragePermission(context)
                    areNotificationsEnabled = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
                }
                val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            isIgnoringBattery = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
                            areNotificationsEnabled = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
                            hasStoragePerm = com.hydratorrent.core.util.PermissionManager.hasStoragePermission(context)
                            channelImportance = notifManager?.getNotificationChannel(com.hydratorrent.service.TorrentDownloadService.CHANNEL_ID)?.importance
                                ?: android.app.NotificationManager.IMPORTANCE_DEFAULT
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
                val warnTextColor = if (isLight) com.hydratorrent.ui.theme.HydraWarningDark else com.hydratorrent.ui.theme.HydraWarning
                val okTextColor = if (isLight) com.hydratorrent.ui.theme.HydraSuccessDark else com.hydratorrent.ui.theme.HydraSuccess
                val storagePerms = com.hydratorrent.core.util.PermissionManager.requiredStoragePermissions()
                val notifPerms = com.hydratorrent.core.util.PermissionManager.requiredNotificationPermissions()
                val hasPublicFolder = com.hydratorrent.core.util.PermissionManager.hasPublicFolderAccess(settings.defaultDownloadPath)
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("File & Storage Access", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val storageSummary = when {
                                storagePerms.isNotEmpty() && !hasStoragePerm -> "Not granted — tap Allow to read .torrent files from shared storage"
                                hasPublicFolder -> "Public Downloads folder granted (SAF)"
                                storagePerms.isNotEmpty() -> "File access granted — tap Folder to use public Downloads"
                                else -> "App-specific storage active — tap Folder for public Downloads"
                            }
                            Text(
                                text = storageSummary,
                                fontSize = 12.sp,
                                color = when {
                                    storagePerms.isNotEmpty() && !hasStoragePerm -> warnTextColor
                                    hasPublicFolder || hasStoragePerm -> okTextColor
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                if (storagePerms.isNotEmpty() && !hasStoragePerm) {
                                    permissionLauncher.launch(storagePerms)
                                } else {
                                    folderPickerLauncher.launch(null)
                                }
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (storagePerms.isNotEmpty() && !hasStoragePerm) "Allow" else "Folder",
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Pinned Transfer Notification", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val notifSummary = when {
                                !areNotificationsEnabled -> "Blocked — allow notifications so background downloads stay pinned"
                                channelImportance == android.app.NotificationManager.IMPORTANCE_NONE -> "Channel muted/hidden — enable channel in Notification Settings"
                                else -> "Active (Default importance, silent pinned progress bar)"
                            }
                            Text(
                                text = notifSummary,
                                fontSize = 12.sp,
                                color = if (areNotificationsEnabled && channelImportance != android.app.NotificationManager.IMPORTANCE_NONE) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    warnTextColor
                                }
                            )
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                if (!areNotificationsEnabled && notifPerms.isNotEmpty()) {
                                    permissionLauncher.launch(notifPerms)
                                } else {
                                    val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    }
                                    try {
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        val fallback = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = android.net.Uri.fromParts("package", context.packageName, null)
                                        }
                                        try { context.startActivity(fallback) } catch (_: Exception) {}
                                    }
                                }
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (!areNotificationsEnabled && notifPerms.isNotEmpty()) "Allow" else "Configure",
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Background Battery Mode", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (isIgnoringBattery) {
                                    "Unrestricted — downloads continue reliably with screen off"
                                } else {
                                    "Battery optimized — set to Unrestricted so the OS won't pause background transfers"
                                },
                                fontSize = 12.sp,
                                color = if (isIgnoringBattery) {
                                    okTextColor
                                } else {
                                    warnTextColor
                                }
                            )
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                val intent = android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                try {
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    val fallback = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = android.net.Uri.fromParts("package", context.packageName, null)
                                    }
                                    try { context.startActivity(fallback) } catch (_: Exception) {}
                                }
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (isIgnoringBattery) "Unrestricted" else "Allow",
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Interface Mode section
            SettingsSection(title = "Haptics & audio feedback") {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Tactile Haptics", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "Android LRA primitive vibrations for clicks, pauses, and completions",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.enableHaptics,
                            onCheckedChange = { checked ->
                                settingsRepository.updateSettings(settings.copy(enableHaptics = checked))
                                if (checked) HydraHaptics.click(context)
                            }
                        )
                    }

                    if (settings.enableHaptics) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Preview vibration signatures:",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "Tap" to { HydraHaptics.click(context) },
                                "Start" to { HydraHaptics.resumePulse(context) },
                                "Pause" to { HydraHaptics.pauseThud(context) },
                                "Done" to { HydraHaptics.celebrate(context) },
                                "Alert" to { HydraHaptics.warning(context) }
                            ).forEach { (label, action) ->
                                androidx.compose.material3.FilledTonalButton(
                                    onClick = action,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(label, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text("Synthesized Audio Chimes", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "Futuristic audio chime on torrent download completion and start",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.enableSoundEffects,
                            onCheckedChange = { checked ->
                                settingsRepository.updateSettings(settings.copy(enableSoundEffects = checked))
                                if (checked) HydraSoundFeedback.playCompletionChime(context)
                            }
                        )
                    }
                }
            }

            // Performance Insights section
            SettingsSection(title = "Performance insights") {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val uptimeMs = torrentRepository?.engine?.getSessionUptimeMs() ?: 0L
                    val uptimeSec = uptimeMs / 1000L
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Session Uptime", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = com.hydratorrent.core.util.FormatUtils.formatDuration(uptimeSec),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Lifetime Downloaded", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = com.hydratorrent.core.util.FormatUtils.formatBytes(settings.lifetimeDownloadedBytes),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Lifetime Uploaded", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val isLightPerf = MaterialTheme.colorScheme.background.luminance() > 0.5f
                        Text(
                            text = com.hydratorrent.core.util.FormatUtils.formatBytes(settings.lifetimeUploadedBytes),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (isLightPerf) com.hydratorrent.ui.theme.HydraSuccessDark else com.hydratorrent.ui.theme.HydraSuccess
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Completed Downloads", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = "${settings.completedTorrentsCount}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            // Privacy Transparency section
            SettingsSection(title = "Privacy transparency") {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Local Storage & Analytics",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "• 100% Local Database: Torrent records and settings reside exclusively in local SQLite on your device.\n• Zero Telemetry: No Firebase, Crashlytics, or analytics SDKs.\n• No User Accounts: No sign-in, email, advertising IDs, or tracking cookies.",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "BitTorrent Swarm Transparency",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "• Swarm IP Broadcast: As required by the BitTorrent protocol, your IP address and listening port are shared with connected peers and trackers (including public fallback trackers for non-private torrents).\n• Community Tracker Sync: On launch, HydraTorrent fetches public best-tracker lists over HTTPS from jsDelivr/GitHub (no device identifiers sent).\n• Transport Encryption: Peer connections are unencrypted TCP (no MSE/PE). Private torrents (BEP 27) are strictly isolated from DHT, PEX, LPD, and fallback trackers.\n• Ephemeral Peer IDs: A new random peer ID is generated on each session.",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Diagnostics section
            SettingsSection(title = "Diagnostics") {
                val torrents by (torrentRepository?.torrentsList?.collectAsState() ?: androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(emptyList())
                })
                val activeCount = torrents.count { it.state.isActive }
                val totalPeers = torrents.sumOf { it.progress.connectedPeers }
                val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
                var copiedNotification by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

                val diagText = buildString {
                    appendLine("HydraTorrent Diagnostics")
                    appendLine("App Version: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                    appendLine("Android OS: Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                    appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                    appendLine("Storage: ${settings.defaultDownloadPath}")
                    appendLine("UI Mode: ${settings.uiMode}")
                    appendLine("Active Torrents: $activeCount / ${torrents.size}")
                    appendLine("Connected Swarm Peers: $totalPeers")
                    appendLine("Max Peer Connections: ${settings.maxPeerConnections}")
                    appendLine("Local Peer Discovery (BEP 14): ${if (settings.enableLpd) "Enabled" else "Disabled"}")
                    appendLine("Wi-Fi Only: ${settings.wifiOnly}")
                    appendLine("Battery Threshold: ${settings.batteryThresholdPercent}%")
                    appendLine("Only While Charging: ${settings.downloadOnlyWhileCharging}")
                    appendLine("Theme Mode: ${settings.themeMode}")
                }

                Column(modifier = Modifier.padding(16.dp)) {
                    Text("System & Engine Status", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) • $activeCount active • $totalPeers peers",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(diagText))
                            copiedNotification = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (copiedNotification) "Copied Diagnostics to Clipboard!" else "Copy Diagnostics to Clipboard",
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // About section
            SettingsSection(title = "About") {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_app_logo),
                            contentDescription = "HydraTorrent Logo",
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text("HydraTorrent", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                text = "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Fast. Minimal. Private. Transparent.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "A modern peer-to-peer BitTorrent client for Android designed for lawful distribution of open-source software, Linux distributions, public datasets, and user-owned media.",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Open Source / Licenses: Apache 2.0 / MIT",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column {
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.8.sp,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
        ) {
            content()
        }
    }
}
