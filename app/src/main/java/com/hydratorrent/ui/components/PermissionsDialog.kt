package com.hydratorrent.ui.components

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hydratorrent.core.util.PermissionManager
import com.hydratorrent.ui.theme.HydraSuccess
import com.hydratorrent.ui.theme.HydraSuccessDark

/**
 * Clean in-app permissions prompt allowing users to grant File/Storage access,
 * Notifications, Public Folder (SAF), and Unrestricted Battery directly from HydraTorrent.
 */
@Composable
fun PermissionsDialog(
    defaultDownloadPath: String,
    permissionVersion: Int,
    onRequestStorage: () -> Unit,
    onChoosePublicFolder: () -> Unit,
    onRequestNotifications: () -> Unit,
    onGrantAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val okColor = if (isDark) HydraSuccess else HydraSuccessDark

    val hasStoragePerm = PermissionManager.hasStoragePermission(context)
    val hasPublicFolder = PermissionManager.hasPublicFolderAccess(defaultDownloadPath)
    val hasNotifPerm = PermissionManager.hasNotificationPermission(context)
    val ignoringBattery = PermissionManager.isIgnoringBatteryOptimizations(context)
    val missingRuntime = PermissionManager.missingRuntimePermissions(context)
    val needsLegacyStorage = Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2

    // Read permissionVersion so UI recomputes immediately after OS permission dialogs resolve
    @Suppress("UNUSED_VARIABLE")
    val refreshTick = permissionVersion

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        title = {
            Text(
                text = "App Permissions",
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Allow HydraTorrent to read .torrent files, save to public folders, and keep background download alerts visible.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                PermissionItemRow(
                    icon = Icons.Default.FolderOpen,
                    title = "File & Storage Access",
                    subtitle = when {
                        hasStoragePerm && hasPublicFolder -> "File access & public folder active"
                        hasStoragePerm && needsLegacyStorage -> "File access granted — pick public Downloads anytime"
                        needsLegacyStorage -> "Needed to read .torrent files from shared storage"
                        hasPublicFolder -> "Public Downloads folder granted (SAF)"
                        else -> "Using private app storage — choose a public folder"
                    },
                    isGranted = if (needsLegacyStorage) hasStoragePerm else hasPublicFolder,
                    okColor = okColor,
                    actionLabel = when {
                        needsLegacyStorage && !hasStoragePerm -> "Allow"
                        !hasPublicFolder -> "Folder"
                        else -> null
                    },
                    onAction = {
                        if (needsLegacyStorage && !hasStoragePerm) {
                            onRequestStorage()
                        } else {
                            onChoosePublicFolder()
                        }
                    }
                )

                PermissionItemRow(
                    icon = Icons.Default.NotificationsActive,
                    title = "Notifications",
                    subtitle = if (hasNotifPerm) {
                        "Enabled for progress & completion alerts"
                    } else {
                        "Required to show download progress & completion"
                    },
                    isGranted = hasNotifPerm,
                    okColor = okColor,
                    actionLabel = if (!hasNotifPerm) "Allow" else null,
                    onAction = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            onRequestNotifications()
                        } else {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            try { context.startActivity(intent) } catch (_: Exception) {}
                        }
                    }
                )

                PermissionItemRow(
                    icon = Icons.Default.BatterySaver,
                    title = "Background Battery",
                    subtitle = if (ignoringBattery) {
                        "Unrestricted for reliable background transfers"
                    } else {
                        "Optional: set Unrestricted so Android won't pause downloads"
                    },
                    isGranted = ignoringBattery,
                    okColor = okColor,
                    actionLabel = if (!ignoringBattery) "Set" else null,
                    onAction = {
                        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        try {
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                            try { context.startActivity(fallback) } catch (_: Exception) {}
                        }
                    }
                )
            }
        },
        confirmButton = {
            if (missingRuntime.isNotEmpty()) {
                Button(onClick = onGrantAll) {
                    Text("Grant All", maxLines = 1, softWrap = false)
                }
            } else {
                Button(onClick = onDismiss) {
                    Text("Done", maxLines = 1, softWrap = false)
                }
            }
        },
        dismissButton = {
            if (missingRuntime.isNotEmpty()) {
                TextButton(onClick = onDismiss) {
                    Text("Later", maxLines = 1, softWrap = false)
                }
            }
        }
    )
}

@Composable
private fun PermissionItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isGranted: Boolean,
    okColor: Color,
    actionLabel: String?,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isGranted) okColor else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (isGranted) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = "Granted",
                        tint = okColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (actionLabel != null) {
            OutlinedButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Text(actionLabel, fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
        }
    }
}
