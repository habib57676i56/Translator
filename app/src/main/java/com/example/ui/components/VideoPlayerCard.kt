package com.example.ui.components

import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SubtitlesOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.DubSegment
import com.example.data.formatTimeMs
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun VideoPlayerCard(
    sourceVideoPath: String,
    dubbedVideoPath: String?,
    playDubbedTrack: Boolean,
    showSubtitles: Boolean,
    segments: List<DubSegment>,
    totalDurationMs: Long,
    onToggleTrack: (Boolean) -> Unit,
    onToggleSubtitles: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val activePath = if (playDubbedTrack && !dubbedVideoPath.isNullOrBlank() && File(dubbedVideoPath).exists()) {
        dubbedVideoPath
    } else {
        sourceVideoPath
    }

    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember(totalDurationMs) { mutableLongStateOf(totalDurationMs.coerceAtLeast(1000L)) }
    var loadedPath by remember { mutableStateOf("") }

    // Poll playback position smoothly for subtitle sync & progress bar
    LaunchedEffect(isPlaying, videoViewRef) {
        while (isPlaying) {
            val vv = videoViewRef
            if (vv != null) {
                runCatching {
                    positionMs = vv.currentPosition.toLong().coerceAtLeast(0L)
                    if (vv.duration > 0) durationMs = vv.duration.toLong()
                    if (!vv.isPlaying && positionMs >= durationMs - 200L) {
                        isPlaying = false
                    }
                }
            }
            delay(120L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    val activeSubtitle = remember(positionMs, segments) {
        segments.firstOrNull { positionMs in it.startMs..it.endMs }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF070A0E),
        tonalElevation = 4.dp
    ) {
        Column {
            // Cinema video viewport + live subtitle overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9.5f)
                    .background(Color.Black)
                    .clickable {
                        val vv = videoViewRef ?: return@clickable
                        if (vv.isPlaying) {
                            vv.pause()
                            isPlaying = false
                        } else {
                            vv.start()
                            isPlaying = true
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setOnPreparedListener { mp ->
                                mp.isLooping = false
                                if (duration > 0) durationMs = duration.toLong()
                                if (positionMs > 0L && positionMs < durationMs) {
                                    seekTo(positionMs.toInt())
                                }
                                if (isPlaying) start()
                            }
                            setOnCompletionListener {
                                isPlaying = false
                                positionMs = durationMs
                            }
                            videoViewRef = this
                        }
                    },
                    update = { vv ->
                        videoViewRef = vv
                        if (loadedPath != activePath) {
                            val resumeAt = positionMs.toInt()
                            val shouldPlay = isPlaying
                            loadedPath = activePath
                            vv.setVideoURI(Uri.fromFile(File(activePath)))
                            vv.setOnPreparedListener { mp ->
                                mp.isLooping = false
                                if (vv.duration > 0) durationMs = vv.duration.toLong()
                                if (resumeAt > 0 && resumeAt < vv.duration) {
                                    vv.seekTo(resumeAt)
                                }
                                if (shouldPlay) vv.start()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Top track badge + A/B switcher pill
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                            )
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!dubbedVideoPath.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TrackSwitchChip(
                                label = stringResource(R.string.track_dubbed),
                                selected = playDubbedTrack,
                                accentColor = MaterialTheme.colorScheme.primary,
                                onClick = { onToggleTrack(true) },
                                modifier = Modifier.testTag("track_dubbed_chip")
                            )
                            TrackSwitchChip(
                                label = stringResource(R.string.track_original),
                                selected = !playDubbedTrack,
                                accentColor = MaterialTheme.colorScheme.secondary,
                                onClick = { onToggleTrack(false) },
                                modifier = Modifier.testTag("track_original_chip")
                            )
                        }
                    } else {
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = stringResource(R.string.track_original),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = { onToggleSubtitles(!showSubtitles) },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .testTag("toggle_subtitles_button")
                    ) {
                        Icon(
                            imageVector = if (showSubtitles) Icons.Default.Subtitles else Icons.Default.SubtitlesOff,
                            contentDescription = stringResource(R.string.label_show_subtitles),
                            tint = if (showSubtitles) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f)
                        )
                    }
                }

                // Center Play button when paused
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isPlaying,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                        shadowElevation = 10.dp,
                        modifier = Modifier.size(62.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                }

                // Synchronized Cinema Subtitle Overlay
                if (showSubtitles && activeSubtitle != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.78f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = activeSubtitle.translatedText,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            // Playback controls & scrub timeline bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(
                        onClick = {
                            val vv = videoViewRef ?: return@IconButton
                            if (vv.isPlaying) {
                                vv.pause()
                                isPlaying = false
                            } else {
                                if (positionMs >= durationMs - 200L) {
                                    vv.seekTo(0)
                                    positionMs = 0L
                                }
                                vv.start()
                                isPlaying = true
                            }
                        },
                        modifier = Modifier.testTag("player_play_pause_button")
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = stringResource(R.string.cd_play_pause),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    Text(
                        text = formatTimeMs(positionMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Slider(
                        value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                        onValueChange = { newPos ->
                            positionMs = newPos.toLong()
                            videoViewRef?.seekTo(newPos.toInt())
                        },
                        valueRange = 0f..durationMs.toFloat().coerceAtLeast(1000f),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                    )

                    Text(
                        text = formatTimeMs(durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (playDubbedTrack && !dubbedVideoPath.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "تشغيل المسار المدبلج مع موازنة صوت الخلفية تلقائياً",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackSwitchChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = if (selected) accentColor else Color.Transparent,
        shape = RoundedCornerShape(50),
        modifier = modifier.height(30.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (selected) Color(0xFF001F1C) else Color.White.copy(alpha = 0.85f)
            )
        }
    }
}
