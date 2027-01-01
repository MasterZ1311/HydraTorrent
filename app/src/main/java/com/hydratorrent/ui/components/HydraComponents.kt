package com.hydratorrent.ui.components

import com.hydratorrent.ui.theme.*

import androidx.compose.ui.composed
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.interaction.MutableInteractionSource

import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.luminance
import com.hydratorrent.BuildConfig
import com.hydratorrent.core.device.HydraHaptics
import com.hydratorrent.core.model.PauseReason
import com.hydratorrent.core.model.PieceState
import com.hydratorrent.core.model.TorrentState
import com.hydratorrent.core.util.FormatUtils
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import com.hydratorrent.R

@Composable
fun StatusBadge(
    state: TorrentState,
    modifier: Modifier = Modifier,
    pauseReason: PauseReason = PauseReason.NONE
) {
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val warningColor = if (isLight) HydraWarningDark else HydraWarning
    val primaryColor = if (isLight) HydraPrimaryDark else HydraPrimary
    val successColor = if (isLight) HydraSuccessDark else HydraSuccess
    val (bgColor, textColor, text) = when {
        state == TorrentState.PAUSED && pauseReason != PauseReason.NONE && pauseReason != PauseReason.USER_MANUAL ->
            Triple(HydraWarning.copy(alpha = 0.15f), warningColor, pauseReason.label)
        state == TorrentState.PAUSED -> Triple(HydraSecondary.copy(alpha = 0.15f), HydraSecondary, "Paused")
        state == TorrentState.QUEUED -> Triple(HydraSecondary.copy(alpha = 0.15f), HydraSecondary, "Queued")
        state == TorrentState.FETCHING_METADATA -> Triple(HydraPrimary.copy(alpha = 0.15f), primaryColor, "Metadata")
        state == TorrentState.DOWNLOADING -> Triple(HydraPrimary.copy(alpha = 0.15f), primaryColor, "Downloading")
        state == TorrentState.DISCOVERING_PEERS -> Triple(HydraPrimary.copy(alpha = 0.15f), primaryColor, "Discovering")
        state == TorrentState.VERIFYING -> Triple(HydraWarning.copy(alpha = 0.15f), warningColor, "Verifying")
        state == TorrentState.SEEDING -> Triple(HydraSuccess.copy(alpha = 0.15f), successColor, "Seeding")
        state == TorrentState.COMPLETED -> Triple(HydraSuccess.copy(alpha = 0.15f), successColor, "Completed")
        state == TorrentState.ERROR -> Triple(HydraError.copy(alpha = 0.15f), HydraError, "Error")
        else -> Triple(HydraSecondary.copy(alpha = 0.15f), HydraSecondary, state.name)
    }

    val isLiveActive = state == TorrentState.DOWNLOADING ||
            state == TorrentState.FETCHING_METADATA ||
            state == TorrentState.DISCOVERING_PEERS ||
            state == TorrentState.VERIFYING

    val infiniteTransition = rememberInfiniteTransition(label = "badgePulse")
    val dotPulseScale by if (isLiveActive) {
        infiniteTransition.animateFloat(
            initialValue = 0.82f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(
                animation = tween(850),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dotPulse"
        )
    } else {
        remember { mutableFloatStateOf(1.0f) }
    }

    val animatedBgColor by animateColorAsState(
        targetValue = bgColor,
        animationSpec = tween(400),
        label = "badgeBg"
    )
    val animatedTextColor by animateColorAsState(
        targetValue = textColor,
        animationSpec = tween(400),
        label = "badgeText"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(animatedBgColor)
            .border(0.5.dp, textColor.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .graphicsLayer {
                    scaleX = dotPulseScale
                    scaleY = dotPulseScale
                }
                .clip(CircleShape)
                .background(animatedTextColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = animatedTextColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun PieceProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    downloadSpeedBps: Long = 0L,
    isActive: Boolean = false,
    isFinished: Boolean = false
) {
    val targetProgress = progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "progress"
    )

    val targetColor = when {
        isFinished || targetProgress >= 1f -> MaterialTheme.colorScheme.tertiary
        else -> color
    }
    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(500),
        label = "progressColor"
    )

    // Throughput-coupled shimmer duration: fast on 5G/gigabit, gentle on trickle
    val durationMillis = remember(downloadSpeedBps, isActive) {
        if (!isActive) 3500
        else when {
            downloadSpeedBps > 10_000_000 -> 450   // High throughput (>10 MB/s)
            downloadSpeedBps > 2_000_000  -> 850   // Medium-high (>2 MB/s)
            downloadSpeedBps > 200_000    -> 1500  // Moderate (>200 KB/s)
            else                          -> 2600  // Trickle
        }
    }

    val shouldAnimate = isActive && !isFinished && targetProgress < 1f
    val shimmerOffset: Float
    val sparkAlpha: Float
    if (shouldAnimate) {
        val infiniteTransition = rememberInfiniteTransition(label = "shimmerTransition")
        shimmerOffset = infiniteTransition.animateFloat(
            initialValue = -1f,
            targetValue = 2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmerOffset"
        ).value
        sparkAlpha = infiniteTransition.animateFloat(
            initialValue = 0.40f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(600),
                repeatMode = RepeatMode.Reverse
            ),
            label = "sparkAlpha"
        ).value
    } else {
        shimmerOffset = 0f
        sparkAlpha = 0f
    }

    // Throughput-coupled height pulsing (>5 MB/s activates thicker beam)
    val animatedHeight by animateDpAsState(
        targetValue = if (isActive && downloadSpeedBps > 5_000_000) 10.dp else 7.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "barHeight"
    )

    Box(
        modifier = modifier
            .height(animatedHeight)
            .fillMaxWidth()
            .clip(RoundedCornerShape(animatedHeight / 2))
            .background(trackColor)
    ) {
        if (animatedProgress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animatedProgress)
                    .clip(RoundedCornerShape(animatedHeight / 2))
                    .background(
                        if (isActive && !isFinished && targetProgress < 1f) {
                            Brush.horizontalGradient(
                                colors = listOf(
                                    animatedColor.copy(alpha = 0.85f),
                                    Color.White.copy(alpha = 0.65f),
                                    animatedColor
                                ),
                                startX = shimmerOffset * 500f,
                                endX = (shimmerOffset + 1.2f) * 500f
                            )
                        } else {
                            Brush.horizontalGradient(
                                colors = listOf(
                                    animatedColor.copy(alpha = 0.95f),
                                    animatedColor
                                )
                            )
                        }
                    )
            )

            // Leading-edge plasma head on active downloads
            if (isActive && !isFinished && animatedProgress in 0.02f..0.98f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(width = 6.dp, height = animatedHeight)
                            .clip(RoundedCornerShape(animatedHeight / 2))
                            .background(Color.White.copy(alpha = sparkAlpha * 0.9f))
                    )
                }
            }
        }
    }
}

@Composable
fun MetricChip(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun StatItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label.uppercase(),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun PieceMapView(
    pieceStates: List<PieceState>,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    blockSizeDp: Float = 6f,
    spacingDp: Float = 2f
) {
    if (pieceStates.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(80.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No pieces loaded",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val missingColor = MaterialTheme.colorScheme.surfaceVariant
    val verifiedColor = MaterialTheme.colorScheme.tertiary
    val downloadingColor = MaterialTheme.colorScheme.primary
    val failedColor = MaterialTheme.colorScheme.error

    val infiniteTransition = rememberInfiniteTransition(label = "pieceMapPulse")
    val downloadingAlpha by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "downloadingAlpha"
    )

    val radarSweepX by if (isActive) {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "radarSweepX"
        )
    } else {
        remember { mutableFloatStateOf(-1f) }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
            .padding(8.dp)
    ) {
        val density = this
        val blockSize = with(density) { blockSizeDp.dp.toPx() }
        val spacing = with(density) { spacingDp.dp.toPx() }
        val step = blockSize + spacing

        val cols = (size.width / step).toInt().coerceAtLeast(1)
        val totalPieces = pieceStates.size

        for (i in 0 until totalPieces) {
            val col = i % cols
            val row = i / cols
            val x = col * step
            val y = row * step

            if (y + blockSize > size.height) {
                break
            }

            val pieceState = pieceStates[i]
            val color = when (pieceState) {
                PieceState.COMPLETE -> verifiedColor
                PieceState.DOWNLOADING, PieceState.QUEUED, PieceState.VERIFYING ->
                    downloadingColor.copy(alpha = downloadingAlpha)
                PieceState.FAILED -> failedColor
                PieceState.MISSING -> missingColor
            }

            // 3D Depth illusion: shadow under completed blocks
            if (pieceState == PieceState.COMPLETE) {
                drawRect(
                    color = Color.Black.copy(alpha = 0.22f),
                    topLeft = androidx.compose.ui.geometry.Offset(x + 1f, y + 1f),
                    size = androidx.compose.ui.geometry.Size(blockSize, blockSize)
                )
            } else if (pieceState == PieceState.DOWNLOADING || pieceState == PieceState.VERIFYING) {
                // Radial energy glow around active piece transfers
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(downloadingColor.copy(alpha = 0.38f * downloadingAlpha), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(x + blockSize / 2, y + blockSize / 2),
                        radius = blockSize * 1.3f
                    ),
                    topLeft = androidx.compose.ui.geometry.Offset(x - blockSize * 0.15f, y - blockSize * 0.15f),
                    size = androidx.compose.ui.geometry.Size(blockSize * 1.3f, blockSize * 1.3f)
                )
            }

            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(blockSize, blockSize),
                cornerRadius = CornerRadius(2f, 2f)
            )
        }

        // Radar sweep laser line across active swarm piece maps
        if (isActive && radarSweepX in 0f..1f) {
            val sweepPx = radarSweepX * size.width
            drawLine(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        downloadingColor.copy(alpha = 0.75f),
                        downloadingColor.copy(alpha = 0.95f),
                        Color.Transparent
                    )
                ),
                start = Offset(sweepPx, 0f),
                end = Offset(sweepPx, size.height),
                strokeWidth = 2.dp.toPx()
            )
        }
    }
}

/**
 * Cyber-kinetic live network throughput meter with glowing neon plasma ring.
 */
@Composable
fun NetworkSpeedGauge(
    downloadSpeedBps: Long,
    uploadSpeedBps: Long,
    activeTransfersCount: Int,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "gaugePulse")
    val pulseGlow by infiniteTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseGlow"
    )

    val isActive = downloadSpeedBps > 0 || uploadSpeedBps > 0

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        HydraGlassCard,
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    )
                )
            )
            .border(1.dp, if (isActive) HydraGlassBorder.copy(alpha = 0.45f * pulseGlow) else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Download Speed Cluster
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(HydraPrimary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowDownward,
                        contentDescription = "Download",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "DOWNLOAD",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = FormatUtils.formatSpeed(downloadSpeedBps),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (downloadSpeedBps > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Central Active Transfers Status Indicator
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (isActive) HydraSuccess.copy(alpha = pulseGlow) else HydraSecondary.copy(alpha = 0.5f))
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "$activeTransfersCount active",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Upload Speed Cluster
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "UPLOAD",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = FormatUtils.formatSpeed(uploadSpeedBps),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (uploadSpeedBps > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(HydraSuccess.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        contentDescription = "Upload",
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

/**
 * Animated Contextual Action Bar for Multi-Select Batch Operations.
 */
@Composable
fun BatchActionBar(
    selectedCount: Int,
    totalCount: Int,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onPauseSelected: () -> Unit,
    onResumeSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, HydraPrimary.copy(alpha = 0.4f), RoundedCornerShape(14.dp)),
        color = HydraGlassCard,
        tonalElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        HydraHaptics.tick(context)
                        onClearSelection()
                    }
                ) {
                    Icon(Icons.Default.Clear, contentDescription = "Cancel selection", tint = MaterialTheme.colorScheme.onSurface)
                }
                Text(
                    text = "$selectedCount selected",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        HydraHaptics.tick(context)
                        onSelectAll()
                    }
                ) {
                    Icon(Icons.Default.SelectAll, contentDescription = "Select All", tint = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(
                    onClick = {
                        HydraHaptics.click(context)
                        onPauseSelected()
                    }
                ) {
                    Icon(Icons.Default.Pause, contentDescription = "Pause selected", tint = HydraWarning)
                }
                IconButton(
                    onClick = {
                        HydraHaptics.click(context)
                        onResumeSelected()
                    }
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Resume selected", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(
                    onClick = {
                        HydraHaptics.warning(context)
                        onDeleteSelected()
                    }
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete selected", tint = HydraError)
                }
            }
        }
    }
}

/**
 * Cyber-Kinetic Animated HydraTorrent Logo with smooth GPU-accelerated motion:
 * - Dual counter-rotating dashed orbital rings.
 * - Reactive pulse glow (speed increases when active torrent transfers occur).
 * - Floating micro-bobbing physics.
 * - Interactive 3D spring flip when tapped with crisp haptic response.
 */
@Composable
fun AnimatedHydraLogo(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    isTransferActive: Boolean = false,
    interactive: Boolean = true,
    onClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var isFlipped by remember { mutableStateOf(false) }

    // 3D Flip angle on tap
    val flipRotation by animateFloatAsState(
        targetValue = if (isFlipped) 360f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "LogoFlip"
    )

    // Only run continuous orbital animations while transfers are active (saves CPU/GPU/battery while idle)
    val ringRotation: Float
    val glowAlpha: Float
    val floatOffset: Float
    if (isTransferActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "LogoMotion")
        ringRotation = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(3500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "OrbitRotation"
        ).value
        glowAlpha = infiniteTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(1000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "GlowAlpha"
        ).value
        floatOffset = infiniteTransition.animateFloat(
            initialValue = -1.5f,
            targetValue = 1.5f,
            animationSpec = infiniteRepeatable(
                animation = tween(1800, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "FloatOffset"
        ).value
    } else {
        ringRotation = 0f
        glowAlpha = 0.30f
        floatOffset = 0f
    }

    val primaryColor = HydraPrimary
    val accentColor = if (isTransferActive) HydraChampagne else MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationY = flipRotation
                translationY = floatOffset
                cameraDistance = 12f * density
            }
            .then(
                if (interactive) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        HydraHaptics.heavyClick(context)
                        isFlipped = !isFlipped
                        onClick?.invoke()
                    }
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        // Orbital Kinetic Rings Canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = (this.size.minDimension * 0.045f).coerceAtLeast(1.5f)
            val ringRadius = (this.size.minDimension / 2f) - (strokeWidth / 2f)

            // Outer kinetic dashed ring (rotates clockwise)
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(
                        primaryColor.copy(alpha = glowAlpha),
                        accentColor.copy(alpha = glowAlpha * 0.5f),
                        Color.Transparent,
                        primaryColor.copy(alpha = glowAlpha)
                    )
                ),
                radius = ringRadius,
                style = Stroke(
                    width = strokeWidth,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), ringRotation)
                )
            )

            // Inner counter-rotating ring (rotates counter-clockwise)
            val innerRadius = ringRadius * 0.82f
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(
                        accentColor.copy(alpha = glowAlpha * 0.6f),
                        Color.Transparent,
                        primaryColor.copy(alpha = glowAlpha * 0.8f),
                        accentColor.copy(alpha = glowAlpha * 0.6f)
                    )
                ),
                radius = innerRadius,
                style = Stroke(
                    width = (strokeWidth * 0.75f).coerceAtLeast(1f),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), -ringRotation * 1.5f)
                )
            )

            // Radial ambient soft glow behind the logo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        (if (isTransferActive) HydraChampagne else HydraPrimary).copy(alpha = glowAlpha * 0.4f),
                        Color.Transparent
                    ),
                    radius = ringRadius * 0.95f
                ),
                radius = ringRadius * 0.95f
            )
        }

        // The core App Logo Icon
        Image(
            painter = painterResource(id = R.drawable.ic_app_logo),
            contentDescription = "HydraTorrent Logo",
            modifier = Modifier
                .size(size * 0.72f)
                .clip(CircleShape)
        )
    }
}

/**
 * Stylish cyber-kinetic loading state featuring the animated HydraTorrent logo,
 * expanding pulse sonar rings, and status text.
 */
@Composable
fun HydraLogoLoadingIndicator(
    modifier: Modifier = Modifier,
    message: String = "Loading...",
    logoSize: Dp = 64.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "LoadingRings")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.8f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "PulseScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.6f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "PulseAlpha"
    )

    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.size(logoSize * 1.6f),
            contentAlignment = Alignment.Center
        ) {
            // Expanding Sonar Ping Ring
            Canvas(modifier = Modifier.fillMaxSize()) {
                val baseRadius = (size.minDimension / 2f) * 0.7f
                drawCircle(
                    color = HydraPrimary.copy(alpha = pulseAlpha),
                    radius = baseRadius * pulseScale,
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(
                    color = HydraChampagne.copy(alpha = pulseAlpha * 0.5f),
                    radius = baseRadius * (pulseScale * 0.85f),
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }

            AnimatedHydraLogo(
                size = logoSize,
                isTransferActive = true,
                interactive = false
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.5.sp
            ),
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/**
 * Interactive Cyber-Kinetic Engine dialog triggered by tapping the logo.
 * Displays high-performance architecture stats and features.
 */
@Composable
fun HydraAboutEngineDialog(
    onDismiss: () -> Unit
) {
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val accentSuccess = if (isLight) HydraSuccessDark else HydraChampagne
    val accentInfo = if (isLight) HydraPrimaryDark else HydraCream
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AnimatedHydraLogo(size = 36.dp, isTransferActive = false, interactive = false)
                Column {
                    Text(
                        text = "HydraTorrent Engine",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Pure Kotlin BitTorrent client built with non-blocking coroutines, SHA-1 verified piece storage, and zero ads or telemetry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "• Engine: Pure Kotlin Coroutines & Sockets",
                            style = MaterialTheme.typography.labelMedium,
                            color = accentSuccess
                        )
                        Text(
                            text = "• Privacy: Zero Telemetry & Sandboxed Paths",
                            style = MaterialTheme.typography.labelMedium,
                            color = accentInfo
                        )
                        Text(
                            text = "• Integrity: SHA-1 Pieces & Persistent Fast-Resume",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    text = "Note: BitTorrent peer traffic is not MSE/PE encrypted. Use a VPN if your network requires encrypted P2P transport.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("DISMISS", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}

/**
 * Design engineering motion defaults adhering to Emil Kowalski's doctrines:
 * - Dropdown/menu entrances: 180-220ms
 * - Exits ~20% shorter than entrances (150ms vs 190ms)
 * - Popovers start at scale 0.95f, anchored to trigger/top
 * - Fast reveals & color transitions: 100-140ms
 * - Non-bouncy critically damped easing (FastOutSlowInEasing)
 */
object HydraMotionDefaults {
    const val DropdownEnterDurationMs = 190
    const val DropdownExitDurationMs = 150 // ~20% shorter
    const val PopoverInitialScale = 0.95f
    val PopoverTransformOrigin = TransformOrigin(0.5f, 0.0f) // Anchored to trigger/top, not dead center
    const val FastRevealDurationMs = 120
    const val RowStaggerDelayMs = 30
}

/**
 * Scales button or clickable surface to 0.97 on press using hardware-accelerated graphicsLayer.
 * Zero layout re-measuring, exit is 20% faster than entrance.
 */
fun Modifier.hydraPressable(
    targetScale: Float = 0.97f,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) targetScale else 1.0f,
        animationSpec = if (isPressed) {
            tween(durationMillis = 100, easing = FastOutSlowInEasing)
        } else {
            tween(durationMillis = 80, easing = FastOutSlowInEasing)
        },
        label = "pressScale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                )
            } else Modifier
        )
}

/**
 * Staggers entrance of list rows by 30ms with subtle detail settle (12.dp -> 0.dp translateY).
 */
fun Modifier.staggeredRowEntrance(
    index: Int,
    baseDelayMs: Int = HydraMotionDefaults.RowStaggerDelayMs
): Modifier = composed {
    var isVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay((index * baseDelayMs).toLong())
        isVisible = true
    }
    val alpha by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "rowAlpha"
    )
    val offsetY by animateDpAsState(
        targetValue = if (isVisible) 0.dp else 12.dp,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "rowOffsetY"
    )
    this.graphicsLayer {
        this.alpha = alpha
        translationY = offsetY.toPx()
    }
}

/**
 * Applies horizontal squash & stretch (12%) to knobs/toggles during movement/drag.
 */
fun Modifier.hydraKnobStretch(
    isMoving: Boolean,
    stretchFactor: Float = 1.12f
): Modifier = composed {
    val scaleX by animateFloatAsState(
        targetValue = if (isMoving) stretchFactor else 1.0f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "knobScaleX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (isMoving) (1.0f / (stretchFactor * 0.95f)) else 1.0f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "knobScaleY"
    )
    this.graphicsLayer {
        this.scaleX = scaleX
        this.scaleY = scaleY
    }
}

/**
 * Single-cycle success pulse confirmation (1.0 -> 1.12 -> 1.0).
 */
@Composable
fun HydraSuccessPulse(
    trigger: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = if (trigger) 1.12f else 1.0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "successPulse"
    )
    Box(modifier = modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }) {
        content()
    }
}

/**
 * Transfer Rate (TR) based real-time live throughput indicator with directional pulse,
 * speed tier badge, and fast 120ms color transitions.
 */
@Composable
fun TrRateIndicator(
    downloadSpeedBps: Long,
    uploadSpeedBps: Long,
    modifier: Modifier = Modifier
) {
    val totalRate = downloadSpeedBps + uploadSpeedBps
    val isTurbo = totalRate > 5_000_000L      // > 5 MB/s
    val isSustained = totalRate > 500_000L   // > 500 KB/s
    val isTrickle = totalRate > 10_000L      // > 10 KB/s

    val tierLabel = when {
        isTurbo -> "TURBO TR"
        isSustained -> "FAST TR"
        isTrickle -> "ACTIVE TR"
        else -> "IDLE TR"
    }

    val tierColor by animateColorAsState(
        targetValue = when {
            isTurbo -> MaterialTheme.colorScheme.tertiary
            isSustained -> MaterialTheme.colorScheme.primary
            isTrickle -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = HydraMotionDefaults.FastRevealDurationMs),
        label = "tierColor"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "trPulse")
    val pulseScale by if (totalRate > 0) {
        infiniteTransition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(
                animation = tween(if (isTurbo) 500 else 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "trDotPulse"
        )
    } else {
        remember { mutableFloatStateOf(1.0f) }
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(tierColor.copy(alpha = 0.12f))
            .border(1.dp, tierColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .graphicsLayer {
                    scaleX = pulseScale
                    scaleY = pulseScale
                }
                .clip(CircleShape)
                .background(tierColor)
        )
        Text(
            text = tierLabel,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black,
            color = tierColor,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 0.5.sp
        )
        if (downloadSpeedBps > 0) {
            Icon(
                imageVector = Icons.Default.ArrowDownward,
                contentDescription = null,
                tint = tierColor,
                modifier = Modifier.size(10.dp)
            )
            Text(
                text = FormatUtils.formatSpeed(downloadSpeedBps),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = FontFamily.Monospace
            )
        }
        if (uploadSpeedBps > 0) {
            Icon(
                imageVector = Icons.Default.ArrowUpward,
                contentDescription = null,
                tint = tierColor.copy(alpha = 0.8f),
                modifier = Modifier.size(10.dp)
            )
            Text(
                text = FormatUtils.formatSpeed(uploadSpeedBps),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

