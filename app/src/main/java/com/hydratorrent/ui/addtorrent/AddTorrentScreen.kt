package com.hydratorrent.ui.addtorrent

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.ui.graphics.graphicsLayer
import com.hydratorrent.ui.theme.HydraPrimary
import com.hydratorrent.ui.states.InvalidTorrentFileScreen
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import com.hydratorrent.ui.components.HydraLogoLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.core.util.FormatUtils
import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import com.hydratorrent.core.util.UniversalLinkDecoder
import com.hydratorrent.data.repository.SettingsRepository
import com.hydratorrent.data.repository.TorrentRepository
import com.hydratorrent.data.storage.StorageCalculator
import com.hydratorrent.torrent.metainfo.MagnetUri
import com.hydratorrent.torrent.metainfo.MetainfoParser
import com.hydratorrent.ui.components.StatItem
import com.hydratorrent.ui.states.PermissionDeniedScreen
import com.hydratorrent.ui.theme.HydraError
import com.hydratorrent.ui.theme.HydraWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

enum class AddTorrentErrorKind {
    PERMISSION_DENIED,
    INVALID_FILE
}

internal fun classifyTorrentLoadError(uriScheme: String?, error: Throwable): AddTorrentErrorKind {
    var cursor: Throwable? = error
    while (cursor != null) {
        if (cursor is SecurityException) {
            return AddTorrentErrorKind.PERMISSION_DENIED
        }
        val msg = cursor.message.orEmpty()
        if (msg.contains("EACCES", ignoreCase = true) ||
            msg.contains("Permission denied", ignoreCase = true) ||
            msg.contains("requires storage access", ignoreCase = true)
        ) {
            return AddTorrentErrorKind.PERMISSION_DENIED
        }
        if (uriScheme.equals("file", ignoreCase = true) &&
            (cursor is java.io.FileNotFoundException || msg.contains("open failed", ignoreCase = true))
        ) {
            return AddTorrentErrorKind.PERMISSION_DENIED
        }
        cursor = cursor.cause
    }
    return AddTorrentErrorKind.INVALID_FILE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTorrentScreen(
    fileUri: Uri,
    repository: TorrentRepository,
    settingsRepository: SettingsRepository,
    onStartDownload: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeFileUri by remember(fileUri) { mutableStateOf(fileUri) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var errorKind by remember { mutableStateOf<AddTorrentErrorKind?>(null) }
    var metadata by remember { mutableStateOf<TorrentMetadata?>(null) }
    var rawBytes by remember { mutableStateOf<ByteArray?>(null) }
    var destinationPath by remember { mutableStateOf(settingsRepository.settings.value.defaultDownloadPath) }
    var selectedFileIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showLowStorageDialog by remember { mutableStateOf(false) }
    var showPasteMagnetDialog by remember { mutableStateOf(false) }
    var magnetInputText by remember { mutableStateOf("") }
    var magnetInputError by remember { mutableStateOf<String?>(null) }
    var retryTrigger by remember { mutableStateOf(0) }
    val legacyStoragePerms = remember { com.hydratorrent.core.util.PermissionManager.requiredStoragePermissions() }
    var hasLegacyStoragePerm by remember {
        mutableStateOf(com.hydratorrent.core.util.PermissionManager.hasStoragePermission(context))
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasLegacyStoragePerm = com.hydratorrent.core.util.PermissionManager.hasStoragePermission(context)
        if (results.values.any { it } || hasLegacyStoragePerm) {
            isLoading = true
            errorMessage = null
            errorKind = null
            retryTrigger++
        }
    }

    val chooseAnotherFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            activeFileUri = uri
            isLoading = true
            errorMessage = null
            errorKind = null
            metadata = null
            rawBytes = null
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (e: Exception) {
                Lg.w(LogCategory.STORAGE, "Failed to persist URI permission: ${e.message}")
            }
            destinationPath = uri.toString()
        }
    }

    LaunchedEffect(activeFileUri, retryTrigger) {
        withContext(Dispatchers.IO) {
            try {
                val bytes = readUriBytes(context, activeFileUri)

                // Fast path: avoid converting entire multi-megabyte torrent file into a UTF-8 string.
                // A .torrent file always begins with 'd' (0x64) or UTF-8 BOM (0xEF, 0xBB, 0xBF) followed by 'd'.
                val isBencodeStart = bytes.isNotEmpty() && (
                    bytes[0] == 'd'.code.toByte() ||
                    (bytes.size >= 4 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() && bytes[3] == 'd'.code.toByte())
                )

                if (!isBencodeStart) {
                    // Check if input stream is a text magnet or thunder URI without allocating large strings
                    val checkLen = minOf(bytes.size, 4096)
                    val prefixCandidate = try { String(bytes, 0, checkLen, Charsets.UTF_8).trim() } catch (_: Exception) { "" }
                    val isLikelyMagnet = prefixCandidate.startsWith("magnet:", ignoreCase = true) ||
                        prefixCandidate.startsWith("thunder://", ignoreCase = true) ||
                        prefixCandidate.contains("xt=urn:btih:", ignoreCase = true) ||
                        prefixCandidate.contains("xt=urn:btmh:", ignoreCase = true) ||
                        activeFileUri.toString().endsWith(".magnet", ignoreCase = true)

                    if (isLikelyMagnet) {
                        try {
                            val fullCandidate = try { String(bytes, Charsets.UTF_8).trim() } catch (_: Exception) { prefixCandidate }
                            val magnet = MagnetUri.parse(fullCandidate)
                            repository.addMagnetTorrent(magnet, destinationPath, autoStart = true)
                            withContext(Dispatchers.Main) {
                                onStartDownload()
                            }
                            return@withContext
                        } catch (_: Exception) {}
                    }
                }

                val meta = try {
                    MetainfoParser.parse(bytes)
                } catch (bencodeErr: Exception) {
                    val fullCandidate = try { String(bytes, Charsets.UTF_8).trim() } catch (_: Exception) { "" }
                    if (fullCandidate.isNotEmpty()) {
                        try {
                            val magnet = MagnetUri.parse(fullCandidate)
                            repository.addMagnetTorrent(magnet, destinationPath, autoStart = true)
                            withContext(Dispatchers.Main) {
                                onStartDownload()
                            }
                            return@withContext
                        } catch (_: Exception) {}
                    }
                    throw bencodeErr
                }
                rawBytes = bytes
                metadata = meta
                selectedFileIndices = meta.files.map { it.index }.toSet()
                errorKind = null
                errorMessage = null
                isLoading = false
            } catch (e: Exception) {
                errorKind = classifyTorrentLoadError(activeFileUri.scheme, e)
                errorMessage = e.message ?: "Failed to read or parse torrent file"
                isLoading = false
            }
        }
    }

    var assessmentState by androidx.compose.runtime.remember(metadata, selectedFileIndices, destinationPath) {
        androidx.compose.runtime.mutableStateOf<com.hydratorrent.data.storage.StorageAssessment?>(null)
    }
    androidx.compose.runtime.LaunchedEffect(metadata, selectedFileIndices, destinationPath) {
        val meta = metadata
        assessmentState = if (meta != null) {
            withContext(Dispatchers.IO) {
                StorageCalculator.assessStorage(context, destinationPath, meta, selectedFileIndices)
            }
        } else null
    }
    val assessment = assessmentState

    if (showLowStorageDialog && assessment != null) {
        AlertDialog(
            onDismissRequest = { showLowStorageDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = HydraError)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Not Enough Storage", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "The selected destination does not have sufficient free space to complete this download.",
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Required: ${FormatUtils.formatBytes(assessment.requiredBytes)}",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "Available: ${FormatUtils.formatBytes(assessment.availableBytes ?: 0L)}",
                        fontSize = 13.sp
                    )
                    Text(
                        text = "Shortfall: ${FormatUtils.formatBytes(assessment.shortfallBytes ?: 0L)}",
                        color = HydraError,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Choose another location or free up storage before downloading.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLowStorageDialog = false
                        folderPickerLauncher.launch(null)
                    }
                ) {
                    Text("Choose Another Location")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showLowStorageDialog = false
                        // User chooses to proceed anyway
                        scope.launch {
                            val bytes = rawBytes ?: return@launch
                            val meta = metadata ?: return@launch
                            repository.addTorrent(meta, bytes, destinationPath, autoStart = true, selectedFileIndices = selectedFileIndices)
                            onStartDownload()
                        }
                    }
                ) {
                    Text("Download Anyway", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    if (showPasteMagnetDialog) {
        AlertDialog(
            onDismissRequest = {
                showPasteMagnetDialog = false
                magnetInputError = null
            },
            title = { Text("Paste Magnet Link", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = magnetInputText,
                        onValueChange = {
                            magnetInputText = it
                            magnetInputError = null
                        },
                        placeholder = { Text("magnet:?xt=urn:btih:...") },
                        singleLine = false,
                        maxLines = 4,
                        isError = magnetInputError != null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (magnetInputError != null) {
                        Text(
                            text = magnetInputError ?: "",
                            color = HydraError,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        try {
                            val decoded = UniversalLinkDecoder.decode(magnetInputText.trim())
                            val magnet = MagnetUri.parse(decoded)
                            showPasteMagnetDialog = false
                            scope.launch {
                                repository.addMagnetTorrent(magnet, destinationPath, autoStart = true)
                                onStartDownload()
                            }
                        } catch (e: Exception) {
                            magnetInputError = e.message ?: "Invalid magnet link or info hash"
                        }
                    }
                ) {
                    Text("Download")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPasteMagnetDialog = false
                    magnetInputError = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (!isLoading && errorMessage != null && errorKind == AddTorrentErrorKind.INVALID_FILE) {
        InvalidTorrentFileScreen(
            fileName = activeFileUri.lastPathSegment ?: activeFileUri.toString(),
            errorReason = errorMessage ?: "Failed to read or parse torrent file",
            onBack = onCancel,
            onChooseAnotherFile = {
                chooseAnotherFileLauncher.launch(arrayOf("*/*", "application/x-bittorrent"))
            },
            onPasteMagnetInstead = {
                showPasteMagnetDialog = true
            }
        )
        return
    }

    if (!isLoading && errorMessage != null && errorKind == AddTorrentErrorKind.PERMISSION_DENIED) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Storage Access Needed", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onCancel) {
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
            PermissionDeniedScreen(
                title = "Cannot Open File Directly",
                description = "Android Scoped Storage blocks direct read access to ${activeFileUri.lastPathSegment ?: "this file"}. Choose it using the system picker or paste a magnet link instead.",
                retryLabel = "Choose Another File",
                secondaryLabel = "Paste Magnet Link Instead",
                onSecondaryClick = { showPasteMagnetDialog = true },
                showLegacyStorageSteps = legacyStoragePerms.isNotEmpty(),
                onRequestLegacyPermission = if (legacyStoragePerms.isNotEmpty() && !hasLegacyStoragePerm) {
                    { storagePermissionLauncher.launch(legacyStoragePerms) }
                } else null,
                onRetry = {
                    chooseAnotherFileLauncher.launch(arrayOf("*/*", "application/x-bittorrent"))
                },
                onDismiss = onCancel,
                modifier = Modifier.padding(padding)
            )
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Review download", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                isLoading -> {
                    HydraLogoLoadingIndicator(
                        modifier = Modifier.fillMaxSize(),
                        message = "Reading torrent metainfo...",
                        logoSize = 56.dp
                    )
                }
                metadata != null -> {
                    metadata?.let { meta ->
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp)
                        ) {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                // Overview card
                                item {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                            .padding(16.dp)
                                    ) {
                                        Text(
                                            text = meta.name,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(modifier = Modifier.height(16.dp))

                                        Row(modifier = Modifier.fillMaxWidth()) {
                                            StatItem(
                                                label = "Total size",
                                                value = FormatUtils.formatBytes(meta.totalLength),
                                                modifier = Modifier.weight(1f)
                                            )
                                            StatItem(
                                                label = "Pieces",
                                                value = "${meta.piecesCount} (${FormatUtils.formatBytes(meta.pieceLength)})",
                                                modifier = Modifier.weight(1f)
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(12.dp))

                                        Row(modifier = Modifier.fillMaxWidth()) {
                                            StatItem(
                                                label = "Files",
                                                value = "${meta.files.size}",
                                                modifier = Modifier.weight(1f)
                                            )
                                            StatItem(
                                                label = "Info hash",
                                                value = meta.torrentId.hex.take(12) + "...",
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }

                                // Storage Capacity Check Card
                                item {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(
                                                1.dp,
                                                if (assessment?.isInsufficient == true) HydraError else MaterialTheme.colorScheme.outline,
                                                RoundedCornerShape(12.dp)
                                            )
                                            .padding(16.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    Icons.Default.Folder,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "Download Location",
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 14.sp
                                                )
                                            }
                                            TextButton(onClick = { folderPickerLauncher.launch(null) }) {
                                                Text("Change", fontSize = 13.sp)
                                            }
                                        }

                                        Text(
                                            text = FormatUtils.formatStoragePath(destinationPath),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (destinationPath.startsWith("content://")) {
                                            Text(
                                                text = destinationPath,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(12.dp))

                                        // Assessment feedback
                                        if (assessment != null) {
                                            if (assessment.isInsufficient) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(HydraError.copy(alpha = 0.12f))
                                                        .border(1.dp, HydraError.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                                        .padding(12.dp)
                                                ) {
                                                    Text(
                                                        text = "Not enough storage",
                                                        color = HydraError,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 14.sp
                                                    )
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = "Required: ${FormatUtils.formatBytes(assessment.requiredBytes)}",
                                                        fontSize = 12.sp
                                                    )
                                                    Text(
                                                        text = "Available: ${FormatUtils.formatBytes(assessment.availableBytes ?: 0L)}",
                                                        fontSize = 12.sp
                                                    )
                                                    Text(
                                                        text = "Shortfall: ${FormatUtils.formatBytes(assessment.shortfallBytes ?: 0L)}",
                                                        color = HydraError,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 12.sp
                                                    )
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = "Choose another location or free up storage.",
                                                        fontSize = 12.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            } else if (assessment.isCapacityUnknown) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(HydraWarning.copy(alpha = 0.1f))
                                                        .padding(10.dp)
                                                ) {
                                                    Text(
                                                        text = "Required Space: ${FormatUtils.formatBytes(assessment.requiredBytes)}",
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 13.sp
                                                    )
                                                    Text(
                                                        text = "Storage capacity cannot be verified for this location. Ensure your storage has sufficient space available.",
                                                        fontSize = 12.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            } else {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        text = "Required: ${FormatUtils.formatBytes(assessment.requiredBytes)}",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Text(
                                                        text = "Available: ${FormatUtils.formatBytes(assessment.availableBytes ?: 0L)}",
                                                        fontSize = 12.sp,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Trackers
                                if (meta.announceList.isNotEmpty()) {
                                    item {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.surface)
                                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                                .padding(16.dp)
                                        ) {
                                            Text(
                                                text = "TRACKERS (${meta.announceList.size})",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            for (tr in meta.announceList.take(3)) {
                                                Text(
                                                    text = tr,
                                                    fontSize = 12.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Spacer(modifier = Modifier.height(4.dp))
                                            }
                                        }
                                    }
                                }

                                // Files header with select/deselect all
                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "FILES (${selectedFileIndices.size}/${meta.files.size} selected)",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row {
                                            TextButton(
                                                onClick = { selectedFileIndices = meta.files.map { it.index }.toSet() },
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)
                                            ) {
                                                Text("All", fontSize = 12.sp)
                                            }
                                            TextButton(
                                                onClick = { selectedFileIndices = emptySet() },
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)
                                            ) {
                                                Text("None", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }

                                items(meta.files) { file ->
                                    val isSelected = file.index in selectedFileIndices
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .clickable {
                                                selectedFileIndices = if (isSelected) {
                                                    selectedFileIndices - file.index
                                                } else {
                                                    selectedFileIndices + file.index
                                                }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = isSelected,
                                                onCheckedChange = { checked ->
                                                    selectedFileIndices = if (checked) {
                                                        selectedFileIndices + file.index
                                                    } else {
                                                        selectedFileIndices - file.index
                                                    }
                                                }
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = file.relativePath,
                                                fontSize = 13.sp,
                                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = FormatUtils.formatBytes(file.length),
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            // Bottom actions
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onCancel,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Button(
                                    onClick = {
                                        if (assessment?.isInsufficient == true) {
                                            showLowStorageDialog = true
                                        } else {
                                            scope.launch {
                                                val bytes = rawBytes ?: return@launch
                                                repository.addTorrent(meta, bytes, destinationPath, autoStart = true, selectedFileIndices = selectedFileIndices)
                                                onStartDownload()
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    colors = if (assessment?.isInsufficient == true) {
                                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)
                                    } else {
                                        ButtonDefaults.buttonColors()
                                    }
                                ) {
                                    Text(
                                        if (assessment?.isInsufficient == true) "Review storage" else "Start download",
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val MAX_TORRENT_FILE_BYTES = 16 * 1024 * 1024 // 16 MiB cap prevents OOM on non-torrent files

private fun readUriBytes(context: Context, uri: Uri): ByteArray {
    val inputStream: InputStream = context.contentResolver.openInputStream(uri)
        ?: throw IllegalStateException("Could not open input stream from URI: $uri")
    val buffer = ByteArray(65536) // 64 KiB buffer for fast I/O
    val out = ByteArrayOutputStream()
    var total = 0
    inputStream.use { s ->
        var read: Int
        while (s.read(buffer).also { read = it } != -1) {
            total += read
            if (total > MAX_TORRENT_FILE_BYTES) {
                throw IllegalArgumentException("File exceeds maximum supported .torrent size (16 MB)")
            }
            out.write(buffer, 0, read)
        }
    }
    return out.toByteArray()
}
