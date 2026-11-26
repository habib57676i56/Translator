package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.VideoTranslationService
import com.example.data.AppDatabase
import com.example.data.DubLanguage
import com.example.data.DubProjectEntity
import com.example.data.DubProjectRepository
import com.example.data.DubSegment
import com.example.data.DubSegmentSerializer
import com.example.data.VoiceStyle
import com.example.media.DownloadProgress
import com.example.media.DubbingAudioEngine
import com.example.media.DubbingProgress
import com.example.media.VideoDownloader
import com.example.media.VideoMediaHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

private const val TAG = "StudioViewModel"

enum class AppTab {
    STUDIO,
    DOWNLOADER,
    LIBRARY,
    SETTINGS
}

sealed interface PipelineState {
    data object Idle : PipelineState
    data object Importing : PipelineState
    data object ExtractingAudio : PipelineState
    data object TranslatingAi : PipelineState
    data class SynthesizingDub(val current: Int, val total: Int) : PipelineState
    data class MixingAudio(val percent: Int) : PipelineState
    data object RenderingVideo : PipelineState
    data object Completed : PipelineState
    data class Error(val message: String) : PipelineState
}

sealed interface DownloadUiState {
    data object Idle : DownloadUiState
    data class Downloading(val progress: DownloadProgress) : DownloadUiState
    data class Success(val file: File, val title: String, val durationMs: Long) : DownloadUiState
    data class Error(val message: String) : DownloadUiState
}

data class StudioUiState(
    val activeTab: AppTab = AppTab.STUDIO,
    val darkTheme: Boolean = true,
    val currentProjectId: Long? = null,
    val videoTitle: String = "",
    val sourceVideoPath: String? = null,
    val dubbedVideoPath: String? = null,
    val videoDurationMs: Long = 0L,
    val videoResolution: String = "",
    val thumbnail: Bitmap? = null,
    val detectedSourceLanguage: String = "",
    val videoSummary: String = "",
    val targetLanguage: DubLanguage = DubLanguage.ARABIC_FUSHA,
    val voiceStyle: VoiceStyle = VoiceStyle.AUTO_MULTI_SPEAKER,
    val originalVolume: Float = 0.18f,
    val dubbedVolume: Float = 1.0f,
    val showSubtitles: Boolean = true,
    val playDubbedTrack: Boolean = true,
    val segments: List<DubSegment> = emptyList(),
    val pipelineState: PipelineState = PipelineState.Idle,
    val downloadUrlInput: String = "",
    val downloadState: DownloadUiState = DownloadUiState.Idle,
    val editingSegment: DubSegment? = null,
    val statusBannerMessage: String? = null
) {
    val isBusy: Boolean
        get() = pipelineState is PipelineState.Importing ||
            pipelineState is PipelineState.ExtractingAudio ||
            pipelineState is PipelineState.TranslatingAi ||
            pipelineState is PipelineState.SynthesizingDub ||
            pipelineState is PipelineState.MixingAudio ||
            pipelineState is PipelineState.RenderingVideo
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefs = appContext.getSharedPreferences("sada_dub_prefs", android.content.Context.MODE_PRIVATE)
    private val repository = DubProjectRepository(AppDatabase.getInstance(appContext).dubProjectDao())
    private val translationService = VideoTranslationService()
    private val dubbingEngine = DubbingAudioEngine(appContext)
    private val videoDownloader = VideoDownloader()

    private val _uiState = MutableStateFlow(
        StudioUiState(darkTheme = prefs.getBoolean("dark_theme", true))
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val savedProjects: StateFlow<List<DubProjectEntity>> = repository.allProjects
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    private var pipelineJob: Job? = null
    private var downloadJob: Job? = null

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleDarkTheme(enabled: Boolean) {
        prefs.edit().putBoolean("dark_theme", enabled).apply()
        _uiState.update { it.copy(darkTheme = enabled) }
    }

    fun setTargetLanguage(language: DubLanguage) {
        _uiState.update { it.copy(targetLanguage = language) }
    }

    fun setVoiceStyle(style: VoiceStyle) {
        _uiState.update { it.copy(voiceStyle = style) }
    }

    fun setOriginalVolume(vol: Float) {
        _uiState.update { it.copy(originalVolume = vol.coerceIn(0f, 1f)) }
    }

    fun setDubbedVolume(vol: Float) {
        _uiState.update { it.copy(dubbedVolume = vol.coerceIn(0.2f, 1.5f)) }
    }

    fun setShowSubtitles(show: Boolean) {
        _uiState.update { it.copy(showSubtitles = show) }
    }

    fun setPlayDubbedTrack(playDubbed: Boolean) {
        _uiState.update { it.copy(playDubbedTrack = playDubbed) }
    }

    fun clearBannerMessage() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    fun clearPipelineError() {
        _uiState.update {
            if (it.pipelineState is PipelineState.Error) it.copy(pipelineState = PipelineState.Idle)
            else it
        }
    }

    fun startNewVideoSession() {
        dubbingEngine.stopPreview()
        _uiState.update {
            it.copy(
                currentProjectId = null,
                videoTitle = "",
                sourceVideoPath = null,
                dubbedVideoPath = null,
                videoDurationMs = 0L,
                videoResolution = "",
                thumbnail = null,
                detectedSourceLanguage = "",
                videoSummary = "",
                segments = emptyList(),
                pipelineState = PipelineState.Idle,
                playDubbedTrack = false
            )
        }
    }

    fun importVideoUri(uri: Uri) {
        pipelineJob?.cancel()
        pipelineJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeTab = AppTab.STUDIO,
                    pipelineState = PipelineState.Importing
                )
            }
            try {
                val meta = VideoMediaHelper.importVideoFromUri(appContext, uri)
                val resolution = if (meta.width > 0 && meta.height > 0) "${meta.width}×${meta.height}" else "HD"
                val newId = repository.save(
                    DubProjectEntity(
                        title = meta.title,
                        sourceVideoPath = meta.filePath,
                        durationMs = meta.durationMs,
                        targetLanguageCode = _uiState.value.targetLanguage.code,
                        originalVolume = _uiState.value.originalVolume,
                        dubbedVolume = _uiState.value.dubbedVolume,
                        voiceStyleName = _uiState.value.voiceStyle.name
                    )
                )
                _uiState.update {
                    it.copy(
                        currentProjectId = newId,
                        videoTitle = meta.title,
                        sourceVideoPath = meta.filePath,
                        dubbedVideoPath = null,
                        videoDurationMs = meta.durationMs,
                        videoResolution = resolution,
                        thumbnail = meta.thumbnail,
                        detectedSourceLanguage = "",
                        videoSummary = "",
                        segments = emptyList(),
                        playDubbedTrack = false,
                        pipelineState = PipelineState.Idle,
                        statusBannerMessage = "تم استيراد الفيديو بنجاح! اختر اللغة واضغط بدء الترجمة والدبلجة."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Video import failed", e)
                _uiState.update {
                    it.copy(pipelineState = PipelineState.Error(e.localizedMessage ?: "تعذر استيراد الفيديو."))
                }
            }
        }
    }

    fun startFullTranslateAndDub() {
        val state = _uiState.value
        val videoPath = state.sourceVideoPath ?: return
        pipelineJob?.cancel()
        pipelineJob = viewModelScope.launch {
            try {
                // Step 1: Extract compact audio for Gemini multimodal AI
                _uiState.update { it.copy(pipelineState = PipelineState.ExtractingAudio) }
                val extracted = VideoMediaHelper.extractAudioForAi(appContext, videoPath)

                // Step 2: Multimodal transcription + lip-sync timed translation via Firebase AI Logic
                _uiState.update { it.copy(pipelineState = PipelineState.TranslatingAi) }
                val translation = translationService.transcribeAndTranslateMedia(
                    mediaBytes = extracted.bytes,
                    mimeType = extracted.mimeType,
                    videoDurationMs = state.videoDurationMs.coerceAtLeast(3_000L),
                    targetLanguage = state.targetLanguage
                )

                _uiState.update {
                    it.copy(
                        detectedSourceLanguage = translation.detectedLanguage,
                        videoSummary = translation.summary,
                        segments = translation.segments
                    )
                }

                if (translation.segments.isEmpty()) {
                    persistCurrentProject()
                    _uiState.update {
                        it.copy(
                            pipelineState = PipelineState.Completed,
                            statusBannerMessage = "لم يتم اكتشاف حوار منطوق في هذا الفيديو (ربما يحتوي موسيقى فقط)."
                        )
                    }
                    return@launch
                }

                // Step 3: Synthesize multi-speaker dubbed voices + Auto-Ducking mix + HD MP4 remux
                val dubbedMp4 = dubbingEngine.createDubbedVideo(
                    sourceVideoPath = videoPath,
                    videoDurationMs = state.videoDurationMs.coerceAtLeast(3_000L),
                    segments = translation.segments,
                    targetLanguage = state.targetLanguage,
                    voiceStyle = state.voiceStyle,
                    originalVolume = state.originalVolume,
                    dubbedVolume = state.dubbedVolume
                ) { progress ->
                    val mapped = when (progress) {
                        is DubbingProgress.Synthesizing -> PipelineState.SynthesizingDub(progress.current, progress.total)
                        is DubbingProgress.Mixing -> PipelineState.MixingAudio(progress.percent)
                        DubbingProgress.RenderingVideo -> PipelineState.RenderingVideo
                    }
                    _uiState.update { it.copy(pipelineState = mapped) }
                }

                _uiState.update {
                    it.copy(
                        dubbedVideoPath = dubbedMp4.absolutePath,
                        playDubbedTrack = true,
                        pipelineState = PipelineState.Completed,
                        statusBannerMessage = "اكتملت الترجمة والدبلجة بنجاح! يمكنك تشغيله الآن أو حفظه بالمعرض."
                    )
                }
                persistCurrentProject()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Full translate & dub pipeline failed", e)
                _uiState.update {
                    it.copy(
                        pipelineState = PipelineState.Error(
                            e.localizedMessage ?: "حدث خطأ أثناء معالجة الفيديو."
                        )
                    )
                }
            }
        }
    }

    fun redubWithCurrentSettings() {
        val state = _uiState.value
        val videoPath = state.sourceVideoPath ?: return
        if (state.segments.isEmpty()) {
            startFullTranslateAndDub()
            return
        }

        pipelineJob?.cancel()
        pipelineJob = viewModelScope.launch {
            try {
                val dubbedMp4 = dubbingEngine.createDubbedVideo(
                    sourceVideoPath = videoPath,
                    videoDurationMs = state.videoDurationMs.coerceAtLeast(3_000L),
                    segments = state.segments,
                    targetLanguage = state.targetLanguage,
                    voiceStyle = state.voiceStyle,
                    originalVolume = state.originalVolume,
                    dubbedVolume = state.dubbedVolume
                ) { progress ->
                    val mapped = when (progress) {
                        is DubbingProgress.Synthesizing -> PipelineState.SynthesizingDub(progress.current, progress.total)
                        is DubbingProgress.Mixing -> PipelineState.MixingAudio(progress.percent)
                        DubbingProgress.RenderingVideo -> PipelineState.RenderingVideo
                    }
                    _uiState.update { it.copy(pipelineState = mapped) }
                }

                _uiState.update {
                    it.copy(
                        dubbedVideoPath = dubbedMp4.absolutePath,
                        playDubbedTrack = true,
                        pipelineState = PipelineState.Completed,
                        statusBannerMessage = "تم تحديث الدبلجة الصوتية ومزج الفيديو بنجاح!"
                    )
                }
                persistCurrentProject()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Re-dub failed", e)
                _uiState.update {
                    it.copy(pipelineState = PipelineState.Error(e.localizedMessage ?: "فشلت إعادة الدبلجة."))
                }
            }
        }
    }

    fun retranslateToSelectedLanguage() {
        val state = _uiState.value
        if (state.segments.isEmpty()) {
            startFullTranslateAndDub()
            return
        }
        pipelineJob?.cancel()
        pipelineJob = viewModelScope.launch {
            try {
                _uiState.update { it.copy(pipelineState = PipelineState.TranslatingAi) }
                val updated = translationService.retranslateSegments(
                    existingSegments = state.segments,
                    videoDurationMs = state.videoDurationMs,
                    targetLanguage = state.targetLanguage
                )
                _uiState.update {
                    it.copy(
                        segments = updated.segments,
                        videoSummary = updated.summary.ifBlank { it.videoSummary }
                    )
                }
                redubWithCurrentSettings()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Re-translation failed", e)
                _uiState.update {
                    it.copy(pipelineState = PipelineState.Error(e.localizedMessage ?: "فشلت إعادة الترجمة."))
                }
            }
        }
    }

    fun openSegmentEditor(segment: DubSegment) {
        _uiState.update { it.copy(editingSegment = segment) }
    }

    fun dismissSegmentEditor() {
        _uiState.update { it.copy(editingSegment = null) }
    }

    fun updateSegment(updated: DubSegment) {
        _uiState.update { state ->
            state.copy(
                segments = state.segments.map { if (it.id == updated.id) updated else it },
                editingSegment = null,
                statusBannerMessage = "تم تعديل النص. اضغط «إعادة دبلجة الصوت» لتحديث الفيديو."
            )
        }
        viewModelScope.launch { persistCurrentProject() }
    }

    fun previewSegmentVoice(segment: DubSegment) {
        val state = _uiState.value
        dubbingEngine.speakPreview(
            text = segment.translatedText,
            language = state.targetLanguage,
            voiceStyle = state.voiceStyle,
            speakerGender = segment.speakerGender
        )
    }

    fun saveCurrentVideoToGallery() {
        val state = _uiState.value
        val filePath = state.dubbedVideoPath ?: state.sourceVideoPath ?: return
        viewModelScope.launch {
            try {
                val savedLocation = VideoMediaHelper.saveVideoToGallery(
                    context = appContext,
                    sourceFile = File(filePath),
                    displayTitle = if (state.dubbedVideoPath != null) "${state.videoTitle}_مدبلج" else state.videoTitle
                )
                _uiState.update {
                    it.copy(statusBannerMessage = "تم حفظ الفيديو في المعرض: $savedLocation")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Gallery export failed", e)
                _uiState.update {
                    it.copy(statusBannerMessage = "تعذر الحفظ: ${e.localizedMessage}")
                }
            }
        }
    }

    fun shareCurrentVideo() {
        val state = _uiState.value
        val filePath = state.dubbedVideoPath ?: state.sourceVideoPath ?: return
        val file = File(filePath)
        if (!file.exists()) {
            _uiState.update { it.copy(statusBannerMessage = "ملف الفيديو غير موجود للمشاركة.") }
            return
        }
        runCatching {
            VideoMediaHelper.shareFile(appContext, file, "video/mp4", "مشاركة الفيديو المدبلج")
        }.onFailure { err ->
            _uiState.update { it.copy(statusBannerMessage = "تعذرت المشاركة: ${err.localizedMessage}") }
        }
    }

    fun exportAndShareSrt() {
        val state = _uiState.value
        if (state.segments.isEmpty()) {
            _uiState.update { it.copy(statusBannerMessage = "لا توجد ترجمة لتصديرها بعد.") }
            return
        }
        viewModelScope.launch {
            try {
                val srtFile = VideoMediaHelper.saveSrtFile(appContext, state.videoTitle, state.segments)
                VideoMediaHelper.shareFile(appContext, srtFile, "application/x-subrip", "تصدير ملف الترجمة SRT")
                _uiState.update { it.copy(statusBannerMessage = "تم إنشاء ملف الترجمة ${srtFile.name}") }
            } catch (e: Exception) {
                _uiState.update { it.copy(statusBannerMessage = "فشل تصدير SRT: ${e.localizedMessage}") }
            }
        }
    }

    // --- Video URL Downloader ---

    fun onDownloadUrlChanged(url: String) {
        _uiState.update { it.copy(downloadUrlInput = url) }
    }

    fun startVideoDownload() {
        val url = _uiState.value.downloadUrlInput.trim()
        if (url.isEmpty()) {
            _uiState.update { it.copy(downloadState = DownloadUiState.Error("الرجاء لصق رابط الفيديو أولاً.")) }
            return
        }
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(downloadState = DownloadUiState.Downloading(DownloadProgress(-1f, 0f, 0f)))
            }
            try {
                val downloadedFile = videoDownloader.downloadVideo(appContext, url) { progress ->
                    _uiState.update { it.copy(downloadState = DownloadUiState.Downloading(progress)) }
                }
                val meta = VideoMediaHelper.extractMetadata(downloadedFile.absolutePath, "فيديو_منزل")
                repository.save(
                    DubProjectEntity(
                        title = meta.title,
                        sourceVideoPath = downloadedFile.absolutePath,
                        durationMs = meta.durationMs,
                        targetLanguageCode = _uiState.value.targetLanguage.code
                    )
                )
                _uiState.update {
                    it.copy(
                        downloadState = DownloadUiState.Success(
                            file = downloadedFile,
                            title = meta.title,
                            durationMs = meta.durationMs
                        ),
                        statusBannerMessage = "اكتمل تنزيل الفيديو! يمكنك حفظه بالمعرض أو دبلجته الآن."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Download failed", e)
                _uiState.update {
                    it.copy(
                        downloadState = DownloadUiState.Error(
                            e.localizedMessage ?: "تعذر تنزيل الفيديو من هذا الرابط."
                        )
                    )
                }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        _uiState.update { it.copy(downloadState = DownloadUiState.Idle) }
    }

    fun openDownloadedFileInStudio(file: File, title: String) {
        viewModelScope.launch {
            val meta = VideoMediaHelper.extractMetadata(file.absolutePath, title)
            val resolution = if (meta.width > 0 && meta.height > 0) "${meta.width}×${meta.height}" else "HD"
            val existing = savedProjects.value.firstOrNull { it.sourceVideoPath == file.absolutePath }
            _uiState.update {
                it.copy(
                    activeTab = AppTab.STUDIO,
                    currentProjectId = existing?.id,
                    videoTitle = meta.title,
                    sourceVideoPath = meta.filePath,
                    dubbedVideoPath = existing?.dubbedVideoPath,
                    videoDurationMs = meta.durationMs,
                    videoResolution = resolution,
                    thumbnail = meta.thumbnail,
                    segments = existing?.let { p -> DubSegmentSerializer.fromJson(p.segmentsJson) } ?: emptyList(),
                    playDubbedTrack = existing?.dubbedVideoPath != null,
                    pipelineState = PipelineState.Idle
                )
            }
        }
    }

    fun saveDownloadedFileToGallery(file: File, title: String) {
        viewModelScope.launch {
            try {
                val loc = VideoMediaHelper.saveVideoToGallery(appContext, file, title)
                _uiState.update { it.copy(statusBannerMessage = "تم حفظ الفيديو المنزل في المعرض: $loc") }
            } catch (e: Exception) {
                _uiState.update { it.copy(statusBannerMessage = "فشل الحفظ بالمعرض: ${e.localizedMessage}") }
            }
        }
    }

    // --- Saved Library Management ---

    fun openProject(project: DubProjectEntity) {
        viewModelScope.launch {
            val sourceExists = File(project.sourceVideoPath).exists()
            if (!sourceExists) {
                _uiState.update { it.copy(statusBannerMessage = "ملف الفيديو الأصلي غير موجود على الجهاز.") }
                return@launch
            }
            val meta = VideoMediaHelper.extractMetadata(project.sourceVideoPath, project.title)
            val dubbedValid = project.dubbedVideoPath?.takeIf { File(it).exists() }
            val segments = DubSegmentSerializer.fromJson(project.segmentsJson)
            val voiceStyle = runCatching { VoiceStyle.valueOf(project.voiceStyleName) }
                .getOrDefault(VoiceStyle.AUTO_MULTI_SPEAKER)

            _uiState.update {
                it.copy(
                    activeTab = AppTab.STUDIO,
                    currentProjectId = project.id,
                    videoTitle = project.title,
                    sourceVideoPath = project.sourceVideoPath,
                    dubbedVideoPath = dubbedValid,
                    videoDurationMs = meta.durationMs.takeIf { d -> d > 0L } ?: project.durationMs,
                    videoResolution = if (meta.width > 0) "${meta.width}×${meta.height}" else "HD",
                    thumbnail = meta.thumbnail,
                    detectedSourceLanguage = project.sourceLanguage,
                    videoSummary = project.summary,
                    targetLanguage = DubLanguage.fromCode(project.targetLanguageCode),
                    voiceStyle = voiceStyle,
                    originalVolume = project.originalVolume,
                    dubbedVolume = project.dubbedVolume,
                    segments = segments,
                    playDubbedTrack = dubbedValid != null,
                    pipelineState = PipelineState.Idle
                )
            }
        }
    }

    fun deleteProject(project: DubProjectEntity) {
        viewModelScope.launch {
            runCatching { File(project.sourceVideoPath).delete() }
            project.dubbedVideoPath?.let { path -> runCatching { File(path).delete() } }
            repository.deleteById(project.id)
            if (_uiState.value.currentProjectId == project.id) {
                startNewVideoSession()
            }
            _uiState.update { it.copy(statusBannerMessage = "تم حذف المشروع.") }
        }
    }

    private suspend fun persistCurrentProject() {
        val s = _uiState.value
        val source = s.sourceVideoPath ?: return
        val entity = DubProjectEntity(
            id = s.currentProjectId ?: 0L,
            title = s.videoTitle.ifBlank { "مشروع دبلجة" },
            sourceVideoPath = source,
            dubbedVideoPath = s.dubbedVideoPath,
            durationMs = s.videoDurationMs,
            sourceLanguage = s.detectedSourceLanguage.ifBlank { "تلقائي" },
            targetLanguageCode = s.targetLanguage.code,
            summary = s.videoSummary,
            segmentsJson = DubSegmentSerializer.toJson(s.segments),
            originalVolume = s.originalVolume,
            dubbedVolume = s.dubbedVolume,
            voiceStyleName = s.voiceStyle.name
        )
        val savedId = repository.save(entity)
        if (s.currentProjectId == null) {
            _uiState.update { it.copy(currentProjectId = savedId) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        dubbingEngine.release()
    }
}
