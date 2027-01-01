package com.hydratorrent.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hydratorrent.core.device.HydraHaptics
import com.hydratorrent.core.util.FormatUtils
import com.hydratorrent.ui.theme.HydraOrchid
import com.hydratorrent.ui.theme.HydraCream
import com.hydratorrent.ui.theme.HydraNumericStyle
import com.hydratorrent.ui.theme.HydraPrimary
import com.hydratorrent.ui.theme.HydraPrimaryDark
import com.hydratorrent.ui.theme.HydraSuccess
import com.hydratorrent.ui.theme.HydraSuccessDark
import com.hydratorrent.ui.theme.HydraWarning
import com.hydratorrent.ui.theme.HydraWarningDark
import java.util.Locale

/** Subtle ambient radial glow backdrop (static — zero idle GPU frames). */
@Composable
fun AtmosphericGlowBackdrop(
    accentColor: Color = MaterialTheme.colorScheme.primary,
    secondaryAccent: Color = MaterialTheme.colorScheme.secondary,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Canvas(modifier = modifier.fillMaxSize()) {
        val topAlpha = if (isDark) 0.08f else 0.05f
        val sideAlpha = if (isDark) 0.12f else 0.06f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accentColor.copy(alpha = topAlpha), Color.Transparent),
                center = Offset(size.width * 0.18f, size.height * 0.04f),
                radius = size.width * 0.85f
            ),
            radius = size.width * 0.85f,
            center = Offset(size.width * 0.18f, size.height * 0.04f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(secondaryAccent.copy(alpha = sideAlpha), Color.Transparent),
                center = Offset(size.width * 0.92f, size.height * 0.14f),
                radius = size.width * 0.7f
            ),
            radius = size.width * 0.7f,
            center = Offset(size.width * 0.92f, size.height * 0.14f)
        )
    }
}

/** Smooth spring-press scale micro-interaction. */
fun Modifier.springPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.97f
): Modifier = composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "springPressScale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Bento telemetry hero card with live dual-series Bezier sparkline and rolling speed digits. */
@Composable
fun LiveThroughputHero(
    downloadSpeedBps: Long,
    uploadSpeedBps: Long,
    peakDownloadBps: Long,
    activeCount: Int,
    totalPeers: Int,
    downloadHistory: List<Float>,
    uploadHistory: List<Float>,
    isConnected: Boolean,
    isWifi: Boolean,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val dlColor = MaterialTheme.colorScheme.primary
    val ulColor = if (isDark) HydraSuccess else HydraSuccessDark
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val borderBrush = if (downloadSpeedBps > 0L) {
        Brush.linearGradient(
            listOf(
                dlColor.copy(alpha = if (isDark) 0.55f else 0.35f),
                MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                ulColor.copy(alpha = if (uploadSpeedBps > 0L) 0.4f else 0.12f)
            )
        )
    } else {
        Brush.linearGradient(
            listOf(
                MaterialTheme.colorScheme.outline.copy(alpha = 0.85f),
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        surfaceColor.copy(alpha = if (isDark) 0.94f else 1f),
                        MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.96f else 1f)
                    )
                )
            )
            .border(1.dp, borderBrush, RoundedCornerShape(24.dp))
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            // Top Status Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (activeCount > 0) dlColor.copy(alpha = 0.12f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    downloadSpeedBps > 0L -> dlColor
                                    activeCount > 0 -> ulColor
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                }
                            )
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            activeCount == 0 -> "SWARM IDLE"
                            activeCount == 1 -> "1 ACTIVE • $totalPeers PEERS"
                            else -> "$activeCount ACTIVE • $totalPeers PEERS"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (activeCount > 0) dlColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Network Pill
                val netIcon = when {
                    !isConnected -> Icons.Default.WifiOff
                    isWifi -> Icons.Default.Wifi
                    else -> Icons.Default.SignalCellularAlt
                }
                val netLabel = when {
                    !isConnected -> "Offline"
                    isWifi -> "Wi-Fi"
                    else -> "Mobile"
                }
                val netColor = if (!isConnected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Icon(netIcon, contentDescription = null, tint = netColor, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(netLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = netColor)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Dual Speed Readouts
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.ArrowDownward,
                            contentDescription = "Download",
                            tint = dlColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "DOWNLOAD",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    AnimatedContent(
                        targetState = FormatUtils.formatSpeed(downloadSpeedBps),
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically { it / 4 }) togetherWith
                                (fadeOut(tween(140)) + slideOutVertically { -it / 4 })
                        },
                        label = "dlSpeedRoll"
                    ) { formatted ->
                        Text(
                            text = formatted,
                            style = HydraNumericStyle.copy(
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (downloadSpeedBps > 0L) dlColor else MaterialTheme.colorScheme.onSurface
                            ),
                            maxLines = 1
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.ArrowUpward,
                            contentDescription = "Upload",
                            tint = ulColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "UPLOAD",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    AnimatedContent(
                        targetState = FormatUtils.formatSpeed(uploadSpeedBps),
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically { it / 4 }) togetherWith
                                (fadeOut(tween(140)) + slideOutVertically { -it / 4 })
                        },
                        label = "ulSpeedRoll"
                    ) { formatted ->
                        Text(
                            text = formatted,
                            style = HydraNumericStyle.copy(
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (uploadSpeedBps > 0L) ulColor else MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Dual-Series Live Bezier Sparkline
            ThroughputSparkline(
                downloadHistory = downloadHistory,
                uploadHistory = uploadHistory,
                downloadColor = dlColor,
                uploadColor = ulColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
            )

            if (peakDownloadBps > 0L) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Peak ${FormatUtils.formatSpeed(peakDownloadBps)}",
                        style = HydraNumericStyle.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        }
    }
}

@Composable
fun ThroughputSparkline(
    downloadHistory: List<Float>,
    uploadHistory: List<Float>,
    downloadColor: Color,
    uploadColor: Color,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Subtle telemetry gridlines
        listOf(0.25f, 0.5f, 0.75f, 1.0f).forEach { frac ->
            val y = h * frac
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1f
            )
        }

        val maxSample = maxOf(
            downloadHistory.maxOrNull() ?: 0f,
            uploadHistory.maxOrNull() ?: 0f,
            1024f // floor so idle flatline sits cleanly at bottom
        )

        fun drawSeries(samples: List<Float>, strokeColor: Color, fillAlpha: Float, showHead: Boolean) {
            if (samples.size < 2) return
            val stepX = w / (samples.size - 1).coerceAtLeast(1)
            val points = samples.mapIndexed { idx, value ->
                val norm = (value / maxSample).coerceIn(0f, 1f)
                Offset(
                    x = idx * stepX,
                    y = h - 4f - (norm * (h - 10f))
                )
            }
            val linePath = Path().apply {
                moveTo(points.first().x, points.first().y)
                for (i in 1 until points.size) {
                    val prev = points[i - 1]
                    val curr = points[i]
                    val cx = (prev.x + curr.x) / 2f
                    cubicTo(cx, prev.y, cx, curr.y, curr.x, curr.y)
                }
            }
            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(points.last().x, h)
                lineTo(points.first().x, h)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(strokeColor.copy(alpha = fillAlpha), Color.Transparent),
                    startY = 0f,
                    endY = h
                )
            )
            drawPath(
                path = linePath,
                color = strokeColor,
                style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            if (showHead && samples.last() > 0f) {
                val head = points.last()
                drawCircle(color = strokeColor.copy(alpha = 0.28f), radius = 12f, center = head)
                drawCircle(color = strokeColor, radius = 5f, center = head)
            }
        }

        drawSeries(uploadHistory, uploadColor, fillAlpha = 0.14f, showHead = true)
        drawSeries(downloadHistory, downloadColor, fillAlpha = 0.26f, showHead = true)
    }
}

/** Semantic rounded-square icon badge derived from torrent/file extension. */
@Composable
fun FileCategoryIconTile(
    name: String,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val (icon, rawTint) = when {
        ext in setOf("mkv", "mp4", "avi", "mov", "webm", "m4v", "ts") -> Icons.Default.Movie to HydraOrchid
        ext in setOf("mp3", "flac", "wav", "aac", "m4a", "ogg", "opus") -> Icons.Default.GraphicEq to HydraSuccess
        ext in setOf("iso", "img", "dmg", "bin") -> Icons.Default.Album to HydraPrimary
        ext in setOf("zip", "rar", "7z", "tar", "gz", "xz") -> Icons.Default.FolderZip to HydraWarning
        ext == "apk" -> Icons.Default.Android to HydraSuccess
        ext in setOf("pdf", "epub", "txt", "md", "doc", "docx", "csv") -> Icons.Default.Description to HydraCream
        else -> Icons.AutoMirrored.Filled.InsertDriveFile to MaterialTheme.colorScheme.primary
    }
    val tint = if (!isDark) {
        when (rawTint) {
            HydraPrimary -> HydraPrimaryDark
            HydraCream, HydraOrchid -> HydraPrimaryDark
            HydraSuccess -> HydraSuccessDark
            HydraWarning -> HydraWarningDark
            else -> rawTint
        }
    } else rawTint

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(
                Brush.linearGradient(
                    listOf(
                        tint.copy(alpha = if (isDark) 0.22f else 0.14f),
                        tint.copy(alpha = if (isDark) 0.08f else 0.06f)
                    )
                )
            )
            .border(
                width = 0.75.dp,
                color = tint.copy(alpha = if (isDark) 0.32f else 0.22f),
                shape = RoundedCornerShape(size * 0.3f)
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

/** Circular animated telemetry progress ring for TorrentDetailsScreen hero. */
@Composable
fun ProgressRingGauge(
    progress: Float,
    isFinished: Boolean,
    size: Dp = 84.dp,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val clamped = progress.coerceIn(0f, 1f)
    val animatedSweep by animateFloatAsState(
        targetValue = clamped * 360f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "ringSweep"
    )
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val primaryColor = MaterialTheme.colorScheme.primary
    val doneColor = if (isDark) HydraSuccess else HydraSuccessDark
    val activeColor = if (isFinished || clamped >= 1f) doneColor else primaryColor

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 7.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            if (animatedSweep > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(activeColor.copy(alpha = 0.7f), activeColor, activeColor)
                    ),
                    startAngle = -90f,
                    sweepAngle = animatedSweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${(clamped * 100f).toInt()}%",
                style = HydraNumericStyle.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isFinished || clamped >= 1f) doneColor else MaterialTheme.colorScheme.onSurface
                )
            )
            if (isFinished || clamped >= 1f) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Complete",
                    tint = doneColor,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

enum class DockTab(val label: String, val icon: ImageVector) {
    QUEUE("Queue", Icons.Default.CloudDownload),
    ACTIVE("Active", Icons.Default.Hub),
    SHARE("Share", Icons.Default.People),
    SETTINGS("Settings", Icons.Default.Settings)
}

/** Floating translucent pill bottom dock for compact portrait phones. */
@Composable
fun FloatingBottomDock(
    selectedTab: DockTab,
    activeCount: Int,
    onSelectTab: (DockTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val primary = MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (isDark) 18.dp else 10.dp,
                    shape = RoundedCornerShape(999.dp),
                    ambientColor = primary.copy(alpha = 0.25f),
                    spotColor = Color.Black.copy(alpha = 0.45f)
                )
                .clip(RoundedCornerShape(999.dp))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.9f else 0.7f),
                    shape = RoundedCornerShape(999.dp)
                ),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.94f else 0.98f),
            shape = RoundedCornerShape(999.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DockTab.entries.forEach { tab ->
                    val isSelected = selectedTab == tab
                    val bgColor by animateColorAsState(
                        targetValue = if (isSelected) primary.copy(alpha = if (isDark) 0.18f else 0.13f) else Color.Transparent,
                        animationSpec = tween(220),
                        label = "dockBg"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(220),
                        label = "dockTint"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(bgColor)
                            .clickable {
                                HydraHaptics.tick(context)
                                onSelectTab(tab)
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Box {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = contentColor,
                                    modifier = Modifier.size(19.dp)
                                )
                                if (tab == DockTab.ACTIVE && activeCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(primary)
                                    )
                                }
                            }
                            if (isSelected) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = tab.label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = contentColor,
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
