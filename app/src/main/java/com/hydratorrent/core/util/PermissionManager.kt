package com.hydratorrent.core.util

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Centralized, Play-Store-safe runtime permission checks and helpers.
 * Avoids restricted permissions (no MANAGE_EXTERNAL_STORAGE / REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).
 */
object PermissionManager {

    /** Runtime storage permissions applicable to this Android API level. */
    fun requiredStoragePermissions(): Array<String> = when {
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2 -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE
        )
        else -> emptyArray() // API 33+: SAF folder grants handle public Downloads safely
    }

    /** Runtime notification permission applicable to this Android API level. */
    fun requiredNotificationPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyArray()
        }

    fun hasStoragePermission(context: Context): Boolean {
        val perms = requiredStoragePermissions()
        if (perms.isEmpty()) return true
        return perms.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasPublicFolderAccess(defaultDownloadPath: String): Boolean =
        defaultDownloadPath.startsWith("content://", ignoreCase = true)

    fun hasNotificationPermission(context: Context): Boolean {
        val runtimeGranted = requiredNotificationPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        return runtimeGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun activeChannelBlocked(context: Context, channelId: String): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE
    }

    /** Returns every ungranted runtime permission that can be requested via an in-app OS dialog. */
    fun missingRuntimePermissions(context: Context): Array<String> {
        val candidates = requiredStoragePermissions().toList() + requiredNotificationPermissions().toList()
        return candidates
            .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
            .distinct()
            .toTypedArray()
    }
}
