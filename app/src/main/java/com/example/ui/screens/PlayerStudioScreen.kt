package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.player.ExoVideoPlayerCard
import com.example.qc.QualityReport
import com.example.subtitles.SubtitleCue
import com.example.subtitles.SubtitleExportManager
import com.example.subtitles.SubtitleFormat
import com.example.translation.LanguageCatalog
import com.example.ui.TranslatorUiState
import kotlin.math.roundToInt

@Composable
fun PlayerStudioScreen(
    uiState: TranslatorUiState,
    onImportVideo: () -> Unit,
    onImportSubtitle: () -> Unit,
    onSelectSourceLang: (String) -> Unit,
    onSelectTargetLang: (String) -> Unit,
    onTranslateAll: () -> Unit,
    onCancelTranslation: () -> Unit,
    onPlayheadTick: (Long) -> Unit,
    onAdjustSyncMs: (Long) -> Unit,
    onResetSync: () -> Unit,
    onCycleDisplayMode: () -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onColorChange: (Long) -> Unit,
    onBgOpacityChange: (Float) -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekConsumed: () -> Unit,
    onRunQc: () -> Unit,
    onDismissQc: () -> Unit,
    onRetranslateFlagged: () -> Unit,
    onOpenCueEditor: (SubtitleCue) -> Unit,
    onDismissCueEditor: () -> Unit,
    onSaveCueEdit: (SubtitleCue, String, Boolean) -> Unit,
    onExportSubtitles: (SubtitleFormat, Boolean, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showStylePanel by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }

    uiState.editingCue?.let { cue ->
        CueEditDialog(
            cue = cue,
            onDismiss = onDismissCueEditor,
            onSave = { newText, saveToDict -> onSaveCueEdit(cue, newText, saveToDict) }
        )
    }

    if (uiState.showQcDialog && uiState.qualityReport != null) {
        QualityReportDialog(
            report = uiState.qualityReport,
            onDismiss = onDismissQc,
            onRetranslateFlagged = onRetranslateFlagged,
            onJumpToCue = { cueIdx ->
                onDismissQc()
                uiState.subtitleDocument?.cues?.firstOrNull { it.index == cueIdx }?.let { cue ->
                    onSeekTo(cue.startMs)
                    onOpenCueEditor(cue)
                }
            }
        )
    }

    if (showExportDialog && uiState.subtitleDocument != null) {
        ExportSubtitleDialog(
            defaultFormat = uiState.subtitleDocument.format,
            onDismiss = { showExportDialog = false },
            onExport = { fmt, bilingual, share ->
                showExportDialog = false
                onExportSubtitles(fmt, bilingual, share)
            }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero or Integrated Media3 ExoPlayer
            if (uiState.videoUri == null) {
                item {
                    WelcomeHeroCard(
                        hasSubtitle = uiState.subtitleDocument != null,
                        onImportVideo = onImportVideo,
                        onImportSubtitle = onImportSubtitle
                    )
                }
            } else {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = uiState.videoFileName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = onImportVideo, modifier = Modifier.testTag("replace_video_button")) {
                                Text("تغيير الفيديو")
                            }
                            TextButton(onClick = onImportSubtitle, modifier = Modifier.testTag("load_sub_inline_button")) {
                                Text("ملف ترجمة")
                            }
                        }
                    }
                }

                item {
                    ExoVideoPlayerCard(
                        videoUri = uiState.videoUri,
                        cues = uiState.subtitleDocument?.cues.orEmpty(),
                        styleConfig = uiState.styleConfig,
                        targetLangCode = uiState.targetLangCode,
                        seekRequestMs = uiState.seekRequestMs,
                        onSeekConsumed = onSeekConsumed,
                        onPlayheadTick = onPlayheadTick,
                        onAdjustSyncMs = onAdjustSyncMs,
                        onCycleDisplayMode = onCycleDisplayMode
                    )
                }
            }

            // Source -> Target Language Selection Bar
            item {
                LanguagePairCard(
                    sourceLangCode = uiState.sourceLangCode,
                    detectedLangCode = uiState.detectedLangCode,
                    targetLangCode = uiState.targetLangCode,
                    onSelectSource = onSelectSourceLang,
                    onSelectTarget = onSelectTargetLang
                )
            }

            // Loaded Subtitle File Controls, Progress, Sync/Style, QC & Export
            uiState.subtitleDocument?.let { doc ->
                item {
                    SubtitleActionDeck(
                        fileName = doc.fileName,
                        formatName = doc.format.displayName,
                        totalCues = doc.cues.size,
                        translatedCount = doc.cues.count { it.hasTranslation },
                        progress = uiState.progress,
                        showStylePanel = showStylePanel,
                        syncOffsetMs = uiState.styleConfig.syncOffsetMs,
                        onToggleStylePanel = { showStylePanel = !showStylePanel },
                        onTranslateAll = onTranslateAll,
                        onCancelTranslation = onCancelTranslation,
                        onRunQc = onRunQc,
                        onOpenExport = { showExportDialog = true }
                    )
                }

                item {
                    AnimatedVisibility(visible = showStylePanel) {
                        SyncAndStyleCard(
                            styleConfig = uiState.styleConfig,
                            onAdjustSyncMs = onAdjustSyncMs,
                            onResetSync = onResetSync,
                            onFontSizeChange = onFontSizeChange,
                            onColorChange = onColorChange,
                            onBgOpacityChange = onBgOpacityChange
                        )
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "محرر سطور الترجمة المتزامن (${doc.cues.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "اضغط على السطر للتعديل",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(doc.cues, key = { "${it.index}_${it.startMs}" }) { cue ->
                    SubtitleCueRow(
                        cue = cue,
                        onJumpToVideo = { onSeekTo(cue.startMs) },
                        onEdit = { onOpenCueEditor(cue) }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun WelcomeHeroCard(
    hasSubtitle: Boolean,
    onImportVideo: () -> Unit,
    onImportSubtitle: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(175.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_studio_1795722521399),
                    contentDescription = "استوديو ترجمة الفيديوهات",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.25f), Color(0xFF0B0F14).copy(alpha = 0.92f))
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(16.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "مجاني ومفتوح المصدر • أوفلاين بدون Gemini أو اشتراكات",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "مترجم ترجمات الفيديو الاحترافي",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White
                    )
                    Text(
                        text = "استورد فيديوهاتك وملفات SRT / VTT / ASS / SSA / TXT وترجمها بدقة سياقية فورية أثناء المشاهدة مع قاموس مصطلحات وفحص جودة شامل.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.84f)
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
                    onClick = onImportVideo,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("import_video_button")
                ) {
                    Icon(Icons.Default.VideoFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("استيراد فيديو")
                }

                FilledTonalButton(
                    onClick = onImportSubtitle,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("import_subtitle_button")
                ) {
                    Icon(Icons.Default.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (hasSubtitle) "تغيير الترجمة" else "ملف ترجمة")
                }
            }
        }
    }
}

@Composable
private fun LanguagePairCard(
    sourceLangCode: String,
    detectedLangCode: String?,
    targetLangCode: String,
    onSelectSource: (String) -> Unit,
    onSelectTarget: (String) -> Unit
) {
    var expandSrc by remember { mutableStateOf(false) }
    var expandDst by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                val srcLabel = if (sourceLangCode == LanguageCatalog.AUTO_DETECT) {
                    if (detectedLangCode != null) "تلقائي (${LanguageCatalog.displayNameAr(detectedLangCode)})"
                    else "كشف تلقائي"
                } else {
                    LanguageCatalog.displayNameAr(sourceLangCode)
                }
                OutlinedButton(
                    onClick = { expandSrc = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("source_lang_button")
                ) {
                    Text(srcLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = expandSrc, onDismissRequest = { expandSrc = false }) {
                    DropdownMenuItem(
                        text = { Text("كشف تلقائي (Auto Detect)") },
                        onClick = {
                            onSelectSource(LanguageCatalog.AUTO_DETECT)
                            expandSrc = false
                        }
                    )
                    LanguageCatalog.languages.forEach { lang ->
                        DropdownMenuItem(
                            text = { Text("${lang.nameAr} (${lang.nativeName})") },
                            onClick = {
                                onSelectSource(lang.code)
                                expandSrc = false
                            }
                        )
                    }
                }
            }

            IconButton(
                onClick = {
                    val effectiveSrc = if (sourceLangCode == LanguageCatalog.AUTO_DETECT) {
                        detectedLangCode ?: "en"
                    } else {
                        sourceLangCode
                    }
                    onSelectSource(targetLangCode)
                    onSelectTarget(effectiveSrc)
                },
                modifier = Modifier.testTag("swap_languages_button")
            ) {
                Icon(Icons.Default.SwapHoriz, contentDescription = "تبديل اللغتين", tint = MaterialTheme.colorScheme.primary)
            }

            Box(modifier = Modifier.weight(1f)) {
                Button(
                    onClick = { expandDst = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("target_lang_button")
                ) {
                    Text(LanguageCatalog.displayNameAr(targetLangCode), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = expandDst, onDismissRequest = { expandDst = false }) {
                    LanguageCatalog.languages.forEach { lang ->
                        DropdownMenuItem(
                            text = { Text("${lang.nameAr} (${lang.nativeName})") },
                            onClick = {
                                onSelectTarget(lang.code)
                                expandDst = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleActionDeck(
    fileName: String,
    formatName: String,
    totalCues: Int,
    translatedCount: Int,
    progress: com.example.ui.TranslationProgressState,
    showStylePanel: Boolean,
    syncOffsetMs: Long,
    onToggleStylePanel: () -> Unit,
    onTranslateAll: () -> Unit,
    onCancelTranslation: () -> Unit,
    onRunQc: () -> Unit,
    onOpenExport: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$formatName • المترجم: $translatedCount / $totalCues سطر",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(
                    onClick = onToggleStylePanel,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("toggle_style_sync_button")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    val syncTxt = if (syncOffsetMs != 0L) " (${syncOffsetMs}ms)" else ""
                    Text(if (showStylePanel) "إخفاء الضبط" else "المزامنة والخط$syncTxt")
                }
            }

            if (progress.isRunning) {
                val frac = if (progress.total > 0) progress.completed.toFloat() / progress.total else 0f
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = progress.activeEngineLabel.ifBlank { "جاري الترجمة..." },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "${progress.completed} / ${progress.total}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LinearProgressIndicator(
                        progress = { frac.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(50))
                    )
                }
            }

            if (!progress.errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Text(
                            text = progress.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            Button(
                onClick = if (progress.isRunning) onCancelTranslation else onTranslateAll,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (progress.isRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("translate_all_subtitles_button")
            ) {
                Icon(if (progress.isRunning) Icons.Default.Close else Icons.Default.Translate, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (progress.isRunning) "إيقاف الترجمة" else "ترجمة كافة السطور بدقة سياقية")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRunQc,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .testTag("run_quality_check_button")
                ) {
                    Icon(Icons.Default.FactCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("فحص الجودة QC")
                }

                FilledTonalButton(
                    onClick = onOpenExport,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .testTag("open_export_dialog_button")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تصدير / حفظ")
                }
            }
        }
    }
}

@Composable
private fun SyncAndStyleCard(
    styleConfig: com.example.subtitles.SubtitleStyleConfig,
    onAdjustSyncMs: (Long) -> Unit,
    onResetSync: () -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onColorChange: (Long) -> Unit,
    onBgOpacityChange: (Float) -> Unit
) {
    val colorOptions = listOf(
        0xFFFFFFFFL to "أبيض",
        0xFFFFD54FL to "ذهبي سينمائي",
        0xFF00E5CCL to "سماوي",
        0xFF81C784L to "أخضر هادئ"
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("مزامنة توقيت الترجمة: ${styleConfig.syncOffsetMs} ms", style = MaterialTheme.typography.titleSmall)
                }
                TextButton(onClick = onResetSync) { Text("تصفير") }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(-500L to "-0.5s", -100L to "-0.1s", +100L to "+0.1s", +500L to "+0.5s").forEach { (delta, lbl) ->
                    OutlinedButton(
                        onClick = { onAdjustSyncMs(delta) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(lbl, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Text("حجم الخط: ${styleConfig.fontSizeSp.roundToInt()} sp", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = styleConfig.fontSizeSp,
                onValueChange = onFontSizeChange,
                valueRange = 12f..32f
            )

            Text("شفافية خلفية الترجمة: ${(styleConfig.backgroundOpacity * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = styleConfig.backgroundOpacity,
                onValueChange = onBgOpacityChange,
                valueRange = 0f..0.95f
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(colorOptions) { (argb, name) ->
                    val selected = styleConfig.textColorArgb == argb
                    Surface(
                        onClick = { onColorChange(argb) },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb.toInt()))
                                    .border(1.dp, Color.Gray, CircleShape)
                            )
                            Text(name, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleCueRow(
    cue: SubtitleCue,
    onJumpToVideo: () -> Unit,
    onEdit: () -> Unit
) {
    Surface(
        onClick = onEdit,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subtitle_cue_${cue.index}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onJumpToVideo,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "#${cue.index} • ${SubtitleExportManager.formatTxtTime(cue.startMs)} → ${SubtitleExportManager.formatTxtTime(cue.endMs)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (cue.isManuallyEdited) {
                        Text("معدّل يدوياً", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "تعديل السطر",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (cue.hasTranslation) {
                Text(
                    text = cue.cleanTranslatedForDisplay,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            } else if (cue.isTranslating) {
                Text(
                    text = "جاري الترجمة...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text(
                text = cue.cleanOriginalForDisplay,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CueEditDialog(
    cue: SubtitleCue,
    onDismiss: () -> Unit,
    onSave: (String, Boolean) -> Unit
) {
    var text by remember(cue) { mutableStateOf(cue.translatedText.ifBlank { cue.cleanOriginalForDisplay }) }
    var saveToDictionary by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل المقطع #${cue.index}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "الأصل: ${cue.cleanOriginalForDisplay}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("الترجمة") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { saveToDictionary = !saveToDictionary }
                ) {
                    Checkbox(checked = saveToDictionary, onCheckedChange = { saveToDictionary = it })
                    Text(
                        text = "حفظ التصحيح في القاموس لإعادة استخدامه تلقائياً",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(text, saveToDictionary) }) { Text("حفظ") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

@Composable
private fun QualityReportDialog(
    report: QualityReport,
    onDismiss: () -> Unit,
    onRetranslateFlagged: () -> Unit,
    onJumpToCue: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = if (report.hasIssues) Icons.Default.WarningAmber else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = if (report.hasIssues) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                )
                Text("تقرير فحص جودة الترجمة (QC)")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "نسبة الإنجاز: ${report.completionPercent}% (${report.translatedCues} من ${report.totalCues}) • التنبيهات المكتشفة: ${report.issues.size}",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "ملاحظة: الفحص الآلي يكشف السطور غير المترجمة أو الناقصة أو تفاوت المصطلحات، ولا يدّعي الكمال المطلق — راجع أي تنبيه للتأكد من الدقة السياقية.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (report.issues.isEmpty()) {
                    Text(
                        text = "لم يتم العثور على أخطاء هيكلية أو سطور فارغة أو غير مترجمة.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.height(220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(report.issues.take(40)) { issue ->
                            Surface(
                                onClick = { onJumpToCue(issue.cueIndex) },
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "${issue.type.labelAr} (#${issue.cueIndex})",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                    Text(issue.detail, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (report.hasIssues) {
                Button(onClick = onRetranslateFlagged) { Text("إعادة ترجمة المتأثر") }
            } else {
                Button(onClick = onDismiss) { Text("حسناً") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إغلاق") }
        }
    )
}

@Composable
private fun ExportSubtitleDialog(
    defaultFormat: SubtitleFormat,
    onDismiss: () -> Unit,
    onExport: (SubtitleFormat, Boolean, Boolean) -> Unit
) {
    var selectedFormat by remember { mutableStateOf(defaultFormat) }
    var bilingual by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تصدير ملف الترجمة") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "يتم حفظ نسخة جديدة بالكامل دون المساس بالملف الأصلي مع الحفاظ على التوقيت والتنسيق.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SubtitleFormat.entries) { fmt ->
                        FilterChip(
                            selected = fmt == selectedFormat,
                            onClick = { selectedFormat = fmt },
                            label = { Text(fmt.ext.uppercase()) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ترجمة ثنائية (الأصلي + المترجم)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = bilingual, onCheckedChange = { bilingual = it })
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onExport(selectedFormat, bilingual, true) }) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("مشاركة")
                }
                Button(onClick = { onExport(selectedFormat, bilingual, false) }) {
                    Text("حفظ بالتنزيلات")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}
