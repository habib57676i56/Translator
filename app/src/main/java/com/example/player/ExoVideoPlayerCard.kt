package com.example.player

import android.net.Uri
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.subtitles.SubtitleCue
import com.example.subtitles.SubtitleDisplayMode
import com.example.subtitles.SubtitleExportManager
import com.example.subtitles.SubtitleStyleConfig
import com.example.subtitles.SubtitleSyncManager
import com.example.translation.LanguageCatalog
import kotlinx.coroutines.delay

@Composable
fun ExoVideoPlayerCard(
    videoUri: Uri,
    cues: List<SubtitleCue>,
    styleConfig: SubtitleStyleConfig,
    targetLangCode: String,
    seekRequestMs: Long?,
    onSeekConsumed: () -> Unit,
    onPlayheadTick: (Long) -> Unit,
    onAdjustSyncMs: (Long) -> Unit,
    onCycleDisplayMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build()
    }

    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(1_000L) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isFullscreen by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }

    LaunchedEffect(videoUri) {
        exoPlayer.setMediaItem(MediaItem.fromUri(videoUri))
        exoPlayer.prepare()
    }

    LaunchedEffect(seekRequestMs) {
        if (seekRequestMs != null) {
            exoPlayer.seekTo(seekRequestMs.coerceAtLeast(0L))
            positionMs = seekRequestMs.coerceAtLeast(0L)
            onSeekConsumed()
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (exoPlayer.duration > 0L) {
                    durationMs = exoPlayer.duration
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Smooth 100ms playhead sync loop for subtitles & real-time lookahead translation
    LaunchedEffect(exoPlayer, isPlaying) {
        while (true) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            positionMs = pos
            if (exoPlayer.duration > 0L) {
                durationMs = exoPlayer.duration
            }
            onPlayheadTick(pos)
            delay(if (isPlaying) 100L else 350L)
        }
    }

    val activeCues = remember(cues, positionMs, styleConfig.syncOffsetMs) {
        SubtitleSyncManager.findActiveCues(cues, positionMs, styleConfig.syncOffsetMs)
    }

    val targetIsRtl = remember(targetLangCode) {
        LanguageCatalog.findByCode(targetLangCode)?.isRtl == true
    }

    if (isFullscreen) {
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                PlayerViewportContent(
                    exoPlayer = exoPlayer,
                    activeCues = activeCues,
                    styleConfig = styleConfig,
                    targetIsRtl = targetIsRtl,
                    isPlaying = isPlaying,
                    isFullscreen = true,
                    playbackSpeed = playbackSpeed,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onTogglePlay = {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                    },
                    onSeek = { target ->
                        exoPlayer.seekTo(target)
                        positionMs = target
                    },
                    onSpeedChange = { speed ->
                        playbackSpeed = speed
                        exoPlayer.playbackParameters = PlaybackParameters(speed)
                    },
                    onToggleFullscreen = { isFullscreen = false },
                    onAdjustSyncMs = onAdjustSyncMs,
                    onCycleDisplayMode = onCycleDisplayMode,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    } else {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(22.dp)),
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF06090D),
            tonalElevation = 4.dp
        ) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9.5f)
                        .background(Color.Black)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                player = exoPlayer
                            }
                        },
                        update = { view ->
                            if (view.player != exoPlayer) view.player = exoPlayer
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            }
                    )

                    // Top quick bar: Display mode badge & Fullscreen button
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = onCycleDisplayMode,
                            color = Color.Black.copy(alpha = 0.68f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("cycle_subtitle_mode_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    Icons.Default.Subtitles,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = styleConfig.displayMode.labelAr,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box {
                                Surface(
                                    onClick = { showSpeedMenu = true },
                                    color = Color.Black.copy(alpha = 0.68f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.testTag("playback_speed_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Speed, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("${playbackSpeed}x", style = MaterialTheme.typography.labelSmall, color = Color.White)
                                    }
                                }
                                DropdownMenu(
                                    expanded = showSpeedMenu,
                                    onDismissRequest = { showSpeedMenu = false }
                                ) {
                                    listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                        DropdownMenuItem(
                                            text = { Text("${spd}x") },
                                            onClick = {
                                                playbackSpeed = spd
                                                exoPlayer.playbackParameters = PlaybackParameters(spd)
                                                showSpeedMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            IconButton(
                                onClick = { isFullscreen = true },
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .testTag("enter_fullscreen_button")
                            ) {
                                Icon(
                                    Icons.Default.Fullscreen,
                                    contentDescription = "ملء الشاشة",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // Live Dual Subtitle Overlay
                    if (activeCues.isNotEmpty()) {
                        LiveSubtitleOverlay(
                            activeCues = activeCues,
                            styleConfig = styleConfig,
                            targetIsRtl = targetIsRtl,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }

                // Controls Deck
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                val target = (positionMs - 10_000L).coerceAtLeast(0L)
                                exoPlayer.seekTo(target)
                                positionMs = target
                            },
                            modifier = Modifier.testTag("player_rewind_10")
                        ) {
                            Icon(Icons.Default.Replay10, contentDescription = "رجوع 10 ثوانٍ")
                        }

                        IconButton(
                            onClick = {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            },
                            modifier = Modifier.testTag("player_play_pause")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "تشغيل أو إيقاف",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }

                        IconButton(
                            onClick = {
                                val target = (positionMs + 10_000L).coerceAtMost(durationMs)
                                exoPlayer.seekTo(target)
                                positionMs = target
                            },
                            modifier = Modifier.testTag("player_forward_10")
                        ) {
                            Icon(Icons.Default.Forward10, contentDescription = "تقديم 10 ثوانٍ")
                        }

                        Text(
                            text = SubtitleExportManager.formatTxtTime(positionMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Slider(
                            value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat().coerceAtLeast(1000f)),
                            onValueChange = { pos ->
                                positionMs = pos.toLong()
                                exoPlayer.seekTo(pos.toLong())
                            },
                            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1000f),
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp)
                        )

                        Text(
                            text = SubtitleExportManager.formatTxtTime(durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerViewportContent(
    exoPlayer: ExoPlayer,
    activeCues: List<SubtitleCue>,
    styleConfig: SubtitleStyleConfig,
    targetIsRtl: Boolean,
    isPlaying: Boolean,
    isFullscreen: Boolean,
    playbackSpeed: Float,
    positionMs: Long,
    durationMs: Long,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onToggleFullscreen: () -> Unit,
    onAdjustSyncMs: (Long) -> Unit,
    onCycleDisplayMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    var controlsVisible by remember { mutableStateOf(true) }

    Box(
        modifier = modifier.clickable { controlsVisible = !controlsVisible }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    player = exoPlayer
                }
            },
            update = { view ->
                if (view.player != exoPlayer) view.player = exoPlayer
            },
            modifier = Modifier.fillMaxSize()
        )

        if (activeCues.isNotEmpty()) {
            LiveSubtitleOverlay(
                activeCues = activeCues,
                styleConfig = styleConfig,
                targetIsRtl = targetIsRtl,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = if (controlsVisible) 92.dp else 28.dp, start = 24.dp, end = 24.dp)
            )
        }

        if (controlsVisible) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = onCycleDisplayMode,
                        color = Color.White.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = styleConfig.displayMode.labelAr,
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        onClick = { onAdjustSyncMs(-250L) },
                        color = Color.White.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "تزامن -0.25s",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        onClick = { onAdjustSyncMs(+250L) },
                        color = Color.White.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "تزامن +0.25s",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                IconButton(onClick = onToggleFullscreen) {
                    Icon(
                        imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                        contentDescription = "خروج من ملء الشاشة",
                        tint = Color.White
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onTogglePlay) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "تشغيل",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = SubtitleExportManager.formatTxtTime(positionMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
                Slider(
                    value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat().coerceAtLeast(1000f)),
                    onValueChange = { onSeek(it.toLong()) },
                    valueRange = 0f..durationMs.toFloat().coerceAtLeast(1000f),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp)
                )
                Text(
                    text = "${playbackSpeed}x",
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .clickable {
                            val next = when {
                                playbackSpeed < 1f -> 1.0f
                                playbackSpeed < 1.5f -> 1.5f
                                playbackSpeed < 2f -> 2.0f
                                else -> 0.75f
                            }
                            onSpeedChange(next)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun LiveSubtitleOverlay(
    activeCues: List<SubtitleCue>,
    styleConfig: SubtitleStyleConfig,
    targetIsRtl: Boolean,
    modifier: Modifier = Modifier
) {
    val textColor = Color(styleConfig.textColorArgb.toInt())
    val bgColor = Color.Black.copy(alpha = styleConfig.backgroundOpacity.coerceIn(0f, 0.95f))

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        activeCues.forEach { cue ->
            Surface(
                color = bgColor,
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (styleConfig.displayMode == SubtitleDisplayMode.DUAL ||
                        styleConfig.displayMode == SubtitleDisplayMode.ORIGINAL_ONLY
                    ) {
                        Text(
                            text = cue.cleanOriginalForDisplay,
                            fontSize = (styleConfig.fontSizeSp * 0.78f).coerceAtLeast(11f).sp,
                            color = Color.White.copy(alpha = 0.82f),
                            textAlign = TextAlign.Center
                        )
                    }

                    if (styleConfig.displayMode == SubtitleDisplayMode.DUAL ||
                        styleConfig.displayMode == SubtitleDisplayMode.TRANSLATED_ONLY
                    ) {
                        val displayTranslated = when {
                            cue.hasTranslation -> cue.cleanTranslatedForDisplay
                            cue.isTranslating -> "جاري الترجمة الفورية..."
                            else -> cue.cleanOriginalForDisplay
                        }
                        CompositionLocalProvider(
                            LocalLayoutDirection provides if (targetIsRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                        ) {
                            Text(
                                text = displayTranslated,
                                fontSize = styleConfig.fontSizeSp.sp,
                                lineHeight = (styleConfig.fontSizeSp * 1.35f).sp,
                                fontWeight = FontWeight.Bold,
                                color = textColor,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}
