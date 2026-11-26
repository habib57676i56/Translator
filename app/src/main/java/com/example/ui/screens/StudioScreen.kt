package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DubLanguage
import com.example.data.DubSegment
import com.example.data.VoiceStyle
import com.example.media.VideoMediaHelper
import com.example.ui.StudioUiState
import com.example.ui.components.ScriptInputDialog
import com.example.ui.components.SegmentEditDialog
import com.example.ui.components.VideoPlayerCard
import kotlin.math.roundToInt

@Composable
fun StudioScreen(
    uiState: StudioUiState,
    onPickVideo: () -> Unit,
    onPickSubtitleFile: () -> Unit,
    onOpenDownloader: () -> Unit,
    onOpenScriptDialog: () -> Unit,
    onDismissScriptDialog: () -> Unit,
    onConfirmScript: (String) -> Unit,
    onStartSpeechCapture: () -> Unit,
    onSelectLanguage: (DubLanguage) -> Unit,
    onSelectVoiceStyle: (VoiceStyle) -> Unit,
    onOriginalVolumeChange: (Float) -> Unit,
    onDubbedVolumeChange: (Float) -> Unit,
    onToggleShowSubtitles: (Boolean) -> Unit,
    onToggleTrack: (Boolean) -> Unit,
    onStartAutoDub: () -> Unit,
    onRedubEdits: () -> Unit,
    onSaveGallery: () -> Unit,
    onExportSrt: () -> Unit,
    onShareVideo: () -> Unit,
    onPreviewSegment: (DubSegment) -> Unit,
    onEditSegment: (DubSegment) -> Unit,
    onDismissSegmentEditor: () -> Unit,
    onSaveEditedSegment: (DubSegment) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeVideoFile = if (uiState.playDubbedTrack && uiState.dubbedVideoFile != null) {
        uiState.dubbedVideoFile
    } else {
        uiState.sourceVideoFile
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Hero Banner (when no video loaded yet) or Active Video Player
            if (activeVideoFile == null) {
                item {
                    HeroWelcomeCard(
                        onPickVideo = onPickVideo,
                        onOpenDownloader = onOpenDownloader
                    )
                }
            } else {
                item {
                    VideoPlayerCard(
                        videoFile = activeVideoFile,
                        hasDubbedTrack = uiState.dubbedVideoFile != null,
                        playDubbedTrack = uiState.playDubbedTrack,
                        onToggleTrack = onToggleTrack,
                        showSubtitles = uiState.showSubtitles,
                        segments = uiState.segments
                    )
                }

                // Quick secondary import actions row (Change video / Import SRT / Paste Script / Live Mic)
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            OutlinedButton(
                                onClick = onPickVideo,
                                modifier = Modifier.testTag("change_video_button")
                            ) {
                                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("تغيير الفيديو")
                            }
                        }
                        item {
                            FilledTonalButton(
                                onClick = onPickSubtitleFile,
                                modifier = Modifier.testTag("import_srt_button")
                            ) {
                                Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("استيراد ترجمة SRT/VTT")
                            }
                        }
                        item {
                            FilledTonalButton(
                                onClick = onOpenScriptDialog,
                                modifier = Modifier.testTag("open_script_dialog_button")
                            ) {
                                Icon(Icons.Rounded.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("لصق نص للدبلجة")
                            }
                        }
                        item {
                            FilledTonalButton(
                                onClick = onStartSpeechCapture,
                                modifier = Modifier.testTag("speech_capture_button")
                            ) {
                                Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (uiState.isListeningSpeech) "جارٍ الاستماع..." else "استماع صوتي مباشر")
                            }
                        }
                    }
                }
            }

            // 2. Smart Free Fallback Card (when Firebase is absent on GitHub APK or geo-blocked)
            if (uiState.fallbackGuide != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = uiState.fallbackGuide.headlineAr,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onDismissError) { Text("إخفاء") }
                            }
                            Text(
                                text = uiState.fallbackGuide.detailAr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onPickSubtitleFile,
                                    modifier = Modifier.weight(1f).testTag("fallback_srt_button")
                                ) {
                                    Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("ملف ترجمة")
                                }
                                FilledTonalButton(
                                    onClick = onOpenScriptDialog,
                                    modifier = Modifier.weight(1f).testTag("fallback_script_button")
                                ) {
                                    Icon(Icons.Rounded.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("لصق نص")
                                }
                            }
                            OutlinedButton(
                                onClick = onStartSpeechCapture,
                                modifier = Modifier.fillMaxWidth().testTag("fallback_mic_button")
                            ) {
                                Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("التعرف الصوتي المباشر (تحويل كلام الفيديو لنص ودبلجته)")
                            }
                        }
                    }
                }
            }

            // 3. Error Banner (if any real error occurs)
            if (uiState.errorMessage != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = uiState.errorMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissError) {
                                Text("حسناً", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            // 4. Progress Indicator
            if (uiState.isProcessing) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = uiState.processingStatus.ifBlank { "جارٍ المعالجة..." },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${(uiState.processingProgress * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            LinearProgressIndicator(
                                progress = { uiState.processingProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // 5. Dubbing Language & Dialect Selector
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Translate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "لغة ولهجة الدبلجة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(DubLanguage.entries) { lang ->
                            val selected = lang == uiState.selectedLanguage
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectLanguage(lang) },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = lang.shortBadge,
                                            color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(text = lang.labelAr)
                                    }
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier.testTag("lang_chip_${lang.name}")
                            )
                        }
                    }
                }
            }

            // 6. Voice Style & Auto-Ducking Audio Mixer Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = "نمط الأداء الصوتي",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(VoiceStyle.entries) { style ->
                                val selected = style == uiState.selectedVoiceStyle
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectVoiceStyle(style) },
                                    label = { Text(style.labelAr) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ),
                                    modifier = Modifier.testTag("voice_style_${style.name}")
                                )
                            }
                        }

                        // Auto-Ducking sliders
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("صوت الفيديو الأصلي بالخلفية", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${(uiState.originalVolume * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Slider(
                                value = uiState.originalVolume,
                                onValueChange = onOriginalVolumeChange,
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.secondary
                                )
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("قوة صوت الدبلجة", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${(uiState.dubbedVolume * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Slider(
                                value = uiState.dubbedVolume,
                                onValueChange = onDubbedVolumeChange,
                                valueRange = 0.2f..1.5f,
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.secondary,
                                    activeTrackColor = MaterialTheme.colorScheme.secondary
                                )
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ClosedCaption,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text("إظهار الترجمة المتزامنة على الفيديو", style = MaterialTheme.typography.bodyMedium)
                            }
                            Switch(
                                checked = uiState.showSubtitles,
                                onCheckedChange = onToggleShowSubtitles,
                                modifier = Modifier.testTag("toggle_subtitles_switch")
                            )
                        }
                    }
                }
            }

            // 7. Primary Dubbing & Export Actions
            if (uiState.sourceVideoFile != null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onStartAutoDub,
                            enabled = !uiState.isProcessing,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("start_auto_dub_button"),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "ترجمة ودبلجة تلقائية الآن",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (uiState.segments.isNotEmpty()) {
                            FilledTonalButton(
                                onClick = onRedubEdits,
                                enabled = !uiState.isProcessing,
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("redub_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("إعادة دبلجة الصوت بالتعديلات والإعدادات")
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onSaveGallery,
                                    enabled = uiState.dubbedVideoFile != null && !uiState.isProcessing,
                                    modifier = Modifier.weight(1f).testTag("save_gallery_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary
                                    )
                                ) {
                                    Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("حفظ بالمعرض")
                                }
                                OutlinedButton(
                                    onClick = onExportSrt,
                                    modifier = Modifier.weight(1f).testTag("export_srt_button")
                                ) {
                                    Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("تصدير SRT")
                                }
                                IconButton(
                                    onClick = onShareVideo,
                                    enabled = uiState.dubbedVideoFile != null,
                                    modifier = Modifier.size(48.dp).testTag("share_video_button")
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = "مشاركة")
                                }
                            }
                        }
                    }
                }
            }

            // 8. Synchronized Dubbing Script List
            if (uiState.segments.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "سيناريو الترجمة والدبلجة (${uiState.segments.size} مقطع)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (uiState.activeEngineUsed.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = uiState.activeEngineUsed,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                items(uiState.segments, key = { it.id }) { seg ->
                    SegmentCard(
                        segment = seg,
                        onPreview = { onPreviewSegment(seg) },
                        onEdit = { onEditSegment(seg) }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (uiState.editingSegment != null) {
        SegmentEditDialog(
            segment = uiState.editingSegment,
            onDismiss = onDismissSegmentEditor,
            onSave = onSaveEditedSegment
        )
    }

    if (uiState.showScriptDialog) {
        ScriptInputDialog(
            onDismiss = onDismissScriptDialog,
            onConfirm = onConfirmScript
        )
    }
}

@Composable
private fun HeroWelcomeCard(
    onPickVideo: () -> Unit,
    onOpenDownloader: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_studio_1795722521399),
                    contentDescription = "صورة استوديو الدبلجة الصوتية",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = "مجاني 100% • بدون اشتراك أو حساب",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        text = "استوديو الدبلجة والترجمة الذكية",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "ترجم أي فيديو تلقائياً ودبلجه بأصوات متعددة متزامنة مع الحفاظ على الموسيقى الخلفية",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.86f)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onPickVideo,
                    modifier = Modifier.weight(1f).height(50.dp).testTag("pick_video_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("اختر فيديو", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onOpenDownloader,
                    modifier = Modifier.weight(1f).height(50.dp).testTag("open_downloader_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تنزيل من رابط")
                }
            }
        }
    }
}

@Composable
private fun SegmentCard(
    segment: DubSegment,
    onPreview: () -> Unit,
    onEdit: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = "${segment.speakerName} • ${segment.speakerGender.labelAr}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = "${VideoMediaHelper.formatSrtTimestamp(segment.startMs).substringBefore(',')} → ${VideoMediaHelper.formatSrtTimestamp(segment.endMs).substringBefore(',')}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row {
                    IconButton(
                        onClick = onPreview,
                        modifier = Modifier.size(48.dp).testTag("preview_seg_${segment.id}")
                    ) {
                        Icon(
                            Icons.Rounded.VolumeUp,
                            contentDescription = "معاينة نطق هذا المقطع",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(48.dp).testTag("edit_seg_${segment.id}")
                    ) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = "تعديل نص الترجمة",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            Text(
                text = segment.translatedText.ifBlank { segment.originalText },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (segment.originalText.isNotBlank() && segment.originalText != segment.translatedText) {
                Text(
                    text = segment.originalText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
