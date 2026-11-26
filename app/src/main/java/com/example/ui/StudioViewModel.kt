package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.VideoAnalysisOutcome
import com.example.ai.VideoTranslationService
import com.example.ai.isFirebaseReady
import com.example.data.AppDatabase
import com.example.data.DubEnginePreference
import com.example.data.DubLanguage
import com.example.data.DubProjectEntity
import com.example.data.DubProjectRepository
import com.example.data.DubSegment
import com.example.data.SadaTab
import com.example.data.SpeakerGender
import com.example.data.VoiceStyle
import com.example.media.DubbingAudioEngine
import com.example.media.VideoDownloader
import com.example.media.VideoMediaHelper
import com.example.subtitles.SubtitleParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "StudioViewModel"
private const val PREFS_NAME = "sadadub_prefs"

data class FallbackGuideState(
    val headlineAr: String,
    val detailAr: String
)

data class DownloaderUiState(
    val urlInput: String = "",
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val statusMessage: String = "",
    val downloadedFile: File? = null,
    val downloadedTitle: String = "",
    val errorMessage: String? = null
)

data class StudioUiState(
    val activeTab: SadaTab = SadaTab.STUDIO,
    val darkTheme: Boolean = true,
    val enginePreference: DubEnginePreference = DubEnginePreference.SMART_AUTO,
    val firebaseAvailable: Boolean = false,
    val currentProjectId: Long? = null,
    val projectTitle: String = "",
    val sourceVideoFile: File? = null,
    val dubbedVideoFile: File? = null,
    val videoDurationMs: Long = 0L,
    val playDubbedTrack: Boolean = true,
    val showSubtitles: Boolean = true,
    val selectedLanguage: DubLanguage = DubLanguage.ARABIC_MSA,
    val selectedVoiceStyle: VoiceStyle = VoiceStyle.AUTO_MULTI,
    val originalVolume: Float = 0.12f,
    val dubbedVolume: Float = 1.0f,
    val segments: List<DubSegment> = emptyList(),
    val importedSubtitleName: String? = null,
    val isProcessing: Boolean = false,
    val processingProgress: Float = 0f,
    val processingStatus: String = "",
    val activeEngineUsed: String = "",
    val errorMessage: String? = null,
    val fallbackGuide: FallbackGuideState? = null,
    val editingSegment: DubSegment? = null,
    val showScriptDialog: Boolean = false,
    val isListeningSpeech: Boolean = false,
    val snackbarMessage: String? = null,
    val downloader: DownloaderUiState = DownloaderUiState()
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val repository = DubProjectRepository(AppDatabase.getInstance(appContext).dubProjectDao())
    private val translationService = VideoTranslationService(appContext)
    private val dubbingEngine = DubbingAudioEngine(appContext)
    private val videoDownloader = VideoDownloader()

    private var activeJob: Job? = null
    private var downloadJob: Job? = null

    private val _uiState = MutableStateFlow(
        StudioUiState(
            darkTheme = prefs.getBoolean("dark_theme", true),
            enginePreference = runCatching {
                DubEnginePreference.valueOf(
                    prefs.getString("engine_pref", DubEnginePreference.SMART_AUTO.name)
                        ?: DubEnginePreference.SMART_AUTO.name
                )
            }.getOrDefault(DubEnginePreference.SMART_AUTO),
            firebaseAvailable = isFirebaseReady(appContext)
        )
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val savedProjects: StateFlow<List<DubProjectEntity>> = repository.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectTab(tab: SadaTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleDarkTheme(dark: Boolean) {
        prefs.edit().putBoolean("dark_theme", dark).apply()
        _uiState.update { it.copy(darkTheme = dark) }
    }

    fun setEnginePreference(pref: DubEnginePreference) {
        prefs.edit().putString("engine_pref", pref.name).apply()
        _uiState.update { it.copy(enginePreference = pref, fallbackGuide = null, errorMessage = null) }
    }

    fun selectLanguage(lang: DubLanguage) {
        _uiState.update { it.copy(selectedLanguage = lang) }
    }

    fun selectVoiceStyle(style: VoiceStyle) {
        _uiState.update { it.copy(selectedVoiceStyle = style) }
    }

    fun setOriginalVolume(vol: Float) {
        _uiState.update { it.copy(originalVolume = vol.coerceIn(0f, 1f)) }
    }

    fun setDubbedVolume(vol: Float) {
        _uiState.update { it.copy(dubbedVolume = vol.coerceIn(0f, 1.5f)) }
    }

    fun setShowSubtitles(show: Boolean) {
        _uiState.update { it.copy(showSubtitles = show) }
    }

    fun setPlayDubbedTrack(playDubbed: Boolean) {
        _uiState.update { it.copy(playDubbedTrack = playDubbed) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null, fallbackGuide = null) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun openSegmentEditor(segment: DubSegment?) {
        _uiState.update { it.copy(editingSegment = segment) }
    }

    fun setShowScriptDialog(show: Boolean) {
        _uiState.update { it.copy(showScriptDialog = show) }
    }

    fun setListeningSpeech(listening: Boolean) {
        _uiState.update { it.copy(isListeningSpeech = listening) }
    }

    fun importVideoUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingProgress = 0.2f,
                    processingStatus = "جارٍ تجهيز الفيديو في الاستوديو...",
                    errorMessage = null,
                    fallbackGuide = null
                )
            }
            try {
                val (localFile, title) = VideoMediaHelper.copyUriToLocalVideo(appContext, uri)
                val meta = withContext(Dispatchers.IO) { VideoMediaHelper.getVideoMetadata(localFile) }
                _uiState.update {
                    it.copy(
                        currentProjectId = null,
                        projectTitle = title,
                        sourceVideoFile = localFile,
                        dubbedVideoFile = null,
                        videoDurationMs = meta.durationMs,
                        segments = emptyList(),
                        importedSubtitleName = null,
                        playDubbedTrack = false,
                        isProcessing = false,
                        processingProgress = 0f,
                        processingStatus = "",
                        snackbarMessage = "تم تحميل الفيديو بنجاح: $title"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed importing video", e)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorMessage = e.localizedMessage ?: "تعذر استيراد ملف الفيديو."
                    )
                }
            }
        }
    }

    /**
     * Imports an external subtitle file (SRT/VTT/ASS/SSA/TXT), translates it for free using
     * open-source/offline engines, and immediately dubs it onto the loaded video!
     */
    fun importSubtitleForFreeDubbing(uri: Uri) {
        val videoFile = _uiState.value.sourceVideoFile
        if (videoFile == null) {
            _uiState.update { it.copy(snackbarMessage = "اختر فيديو أولاً ثم استورد ملف الترجمة.") }
            return
        }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingProgress = 0.05f,
                    processingStatus = "جارٍ قراءة ملف الترجمة...",
                    errorMessage = null,
                    fallbackGuide = null
                )
            }
            try {
                val (fileName, rawText) = withContext(Dispatchers.IO) {
                    val name = VideoMediaHelper.queryDisplayName(appContext, uri) ?: "subtitles.srt"
                    val text = appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException("تعذر قراءة ملف الترجمة.")
                    name to text
                }
                val doc = SubtitleParser.parse(rawText, fileName)
                if (doc.cues.isEmpty()) {
                    throw IllegalStateException("لم يتم العثور على أسطر ترجمة صالحة في الملف.")
                }

                val initialSegments = doc.cues.mapIndexed { idx, cue ->
                    DubSegment(
                        id = idx + 1,
                        startMs = cue.startMs,
                        endMs = cue.endMs,
                        originalText = cue.cleanOriginalForDisplay,
                        translatedText = "",
                        speakerName = cue.speakerLabel?.removeSuffix(":")?.trim().orEmpty().ifBlank { "الراوي" },
                        speakerGender = if (idx % 2 == 0) SpeakerGender.MALE else SpeakerGender.FEMALE
                    )
                }

                val state = _uiState.value
                val translated = translationService.translateSegmentsWithFreeEngines(
                    segments = initialSegments,
                    sourceLangCode = "en",
                    targetLanguage = state.selectedLanguage
                ) { status ->
                    _uiState.update { it.copy(processingStatus = status, processingProgress = 0.35f) }
                }

                _uiState.update {
                    it.copy(
                        segments = translated,
                        importedSubtitleName = fileName,
                        activeEngineUsed = "الترجمة المجانية المفتوحة ($fileName)"
                    )
                }

                renderDubbedAudioInternal(videoFile, translated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Subtitle import dubbing failed", e)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorMessage = e.localizedMessage ?: "تعذر معالجة ملف الترجمة."
                    )
                }
            }
        }
    }

    /**
     * Takes pasted or speech-recognized text lines, auto-times them across the video duration,
     * translates them for free if needed, and immediately dubs them onto the video!
     */
    fun dubFromScriptText(rawScript: String) {
        val videoFile = _uiState.value.sourceVideoFile ?: return
        val lines = rawScript.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "أدخل نصاً واحداً على الأقل للدبلجة.") }
            return
        }

        _uiState.update { it.copy(showScriptDialog = false, fallbackGuide = null, errorMessage = null) }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingProgress = 0.1f,
                    processingStatus = "جارٍ تقسيم النص ومزامنته مع الفيديو..."
                )
            }
            try {
                val totalMs = _uiState.value.videoDurationMs.coerceAtLeast(lines.size * 3200L)
                val totalChars = lines.sumOf { it.length.coerceAtLeast(8) }.toFloat()
                var cursorMs = 300L

                val initialSegments = lines.mapIndexed { idx, line ->
                    val share = ((line.length.coerceAtLeast(8) / totalChars) * (totalMs - 600L)).toLong()
                        .coerceIn(1500L, 9000L)
                    val start = cursorMs.coerceAtMost((totalMs - 800L).coerceAtLeast(0L))
                    val end = (start + share).coerceAtMost(totalMs)
                    cursorMs = (end + 120L)
                    DubSegment(
                        id = idx + 1,
                        startMs = start,
                        endMs = end.coerceAtLeast(start + 800L),
                        originalText = line,
                        translatedText = "",
                        speakerName = "الراوي",
                        speakerGender = SpeakerGender.NARRATOR
                    )
                }

                val translated = translationService.translateSegmentsWithFreeEngines(
                    segments = initialSegments,
                    sourceLangCode = "en",
                    targetLanguage = _uiState.value.selectedLanguage
                ) { status ->
                    _uiState.update { it.copy(processingStatus = status, processingProgress = 0.35f) }
                }

                _uiState.update {
                    it.copy(
                        segments = translated,
                        activeEngineUsed = "الدبلجة المجانية المحلية"
                    )
                }

                renderDubbedAudioInternal(videoFile, translated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Script dubbing failed", e)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorMessage = e.localizedMessage ?: "حدث خطأ أثناء دبلجة النص."
                    )
                }
            }
        }
    }

    /**
     * Main 1-tap automatic translation + multi-voice dubbing workflow.
     */
    fun startAutoTranslateAndDub() {
        val state = _uiState.value
        val videoFile = state.sourceVideoFile
        if (videoFile == null) {
            _uiState.update { it.copy(snackbarMessage = "اختر فيديو أولاً للبدء.") }
            return
        }

        // If segments are already loaded (e.g. from subtitle or script), re-translate or dub them directly!
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingProgress = 0.05f,
                    processingStatus = "جارٍ تحليل الفيديو وترجمة الحوارات تلقائياً...",
                    errorMessage = null,
                    fallbackGuide = null
                )
            }

            try {
                val outcome = translationService.analyzeAndTranslateVideo(
                    videoFile = videoFile,
                    durationMs = state.videoDurationMs,
                    targetLanguage = state.selectedLanguage,
                    enginePreference = state.enginePreference
                ) { status ->
                    _uiState.update {
                        it.copy(
                            processingStatus = status,
                            processingProgress = (it.processingProgress + 0.08f).coerceAtMost(0.45f)
                        )
                    }
                }

                when (outcome) {
                    is VideoAnalysisOutcome.Success -> {
                        _uiState.update {
                            it.copy(
                                segments = outcome.segments,
                                activeEngineUsed = outcome.engineUsedLabel,
                                processingProgress = 0.48f
                            )
                        }
                        renderDubbedAudioInternal(videoFile, outcome.segments)
                    }

                    is VideoAnalysisOutcome.FallbackNeeded -> {
                        _uiState.update {
                            it.copy(
                                isProcessing = false,
                                processingProgress = 0f,
                                processingStatus = "",
                                fallbackGuide = FallbackGuideState(
                                    headlineAr = outcome.headlineAr,
                                    detailAr = outcome.detailAr
                                )
                            )
                        }
                    }

                    is VideoAnalysisOutcome.Error -> {
                        _uiState.update {
                            it.copy(
                                isProcessing = false,
                                processingProgress = 0f,
                                processingStatus = "",
                                errorMessage = outcome.messageAr
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Auto dubbing error", e)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorMessage = e.localizedMessage ?: "تعذر إكمال الترجمة والدبلجة."
                    )
                }
            }
        }
    }

    fun redubWithCurrentEdits() {
        val state = _uiState.value
        val videoFile = state.sourceVideoFile ?: return
        if (state.segments.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "لا توجد مقاطع حوارية لإعادة دبلجتها.") }
            return
        }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingProgress = 0.05f,
                    processingStatus = "جارٍ إعادة توليد الدبلجة بالإعدادات الجديدة...",
                    errorMessage = null
                )
            }
            try {
                renderDubbedAudioInternal(videoFile, state.segments)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Redubbing failed", e)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorMessage = e.localizedMessage ?: "تعذر إعادة الدبلجة."
                    )
                }
            }
        }
    }

    private suspend fun renderDubbedAudioInternal(videoFile: File, segments: List<DubSegment>) {
        val state = _uiState.value
        val outMp4 = dubbingEngine.renderDubbedVideo(
            sourceVideo = videoFile,
            segments = segments,
            durationMs = state.videoDurationMs,
            language = state.selectedLanguage,
            voiceStyle = state.selectedVoiceStyle,
            originalVolume = state.originalVolume,
            dubbedVolume = state.dubbedVolume
        ) { p, msg ->
            _uiState.update {
                it.copy(
                    processingProgress = 0.48f + (p * 0.52f),
                    processingStatus = msg
                )
            }
        }

        val savedId = repository.saveProject(
            existingId = state.currentProjectId,
            title = state.projectTitle.ifBlank { "مشروع دبلجة" },
            sourceVideoPath = videoFile.absolutePath,
            dubbedVideoPath = outMp4.absolutePath,
            language = state.selectedLanguage,
            voiceStyle = state.selectedVoiceStyle,
            originalVolume = state.originalVolume,
            dubbedVolume = state.dubbedVolume,
            durationMs = state.videoDurationMs,
            segments = segments
        )

        _uiState.update {
            it.copy(
                currentProjectId = savedId,
                dubbedVideoFile = outMp4,
                playDubbedTrack = true,
                isProcessing = false,
                processingProgress = 1f,
                processingStatus = "",
                snackbarMessage = "تمت الدبلجة وحفظ المشروع بنجاح! يمكنك المعاينة أو الحفظ بالمعرض."
            )
        }
    }

    fun saveEditedSegment(updated: DubSegment) {
        _uiState.update { state ->
            val updatedList = state.segments.map { if (it.id == updated.id) updated else it }
            state.copy(
                segments = updatedList,
                editingSegment = null,
                snackbarMessage = "تم تحديث السطر #${updated.id}. اضغط «إعادة دبلجة الصوت بالتعديلات» لتطبيقه على الفيديو."
            )
        }
    }

    fun previewSegmentVoice(segment: DubSegment) {
        viewModelScope.launch {
            runCatching {
                dubbingEngine.previewSegment(
                    segment = segment,
                    language = _uiState.value.selectedLanguage,
                    voiceStyle = _uiState.value.selectedVoiceStyle
                )
            }.onFailure { e ->
                _uiState.update { it.copy(snackbarMessage = e.localizedMessage ?: "تعذر تشغيل معاينة الصوت.") }
            }
        }
    }

    fun saveDubbedVideoToGallery() {
        val dubbed = _uiState.value.dubbedVideoFile ?: _uiState.value.sourceVideoFile ?: return
        viewModelScope.launch {
            try {
                val loc = VideoMediaHelper.saveVideoToGallery(appContext, dubbed, _uiState.value.projectTitle)
                _uiState.update { it.copy(snackbarMessage = "تم حفظ الفيديو بالمعرض: $loc") }
            } catch (e: Exception) {
                _uiState.update { it.copy(snackbarMessage = "تعذر الحفظ بالمعرض: ${e.localizedMessage}") }
            }
        }
    }

    fun exportSrtSubtitles() {
        val segments = _uiState.value.segments
        if (segments.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "لا توجد ترجمة لتصديرها بعد.") }
            return
        }
        viewModelScope.launch {
            try {
                val (_, loc) = VideoMediaHelper.exportSrtToDownloads(appContext, segments, _uiState.value.projectTitle)
                _uiState.update { it.copy(snackbarMessage = "تم تصدير ملف SRT: $loc") }
            } catch (e: Exception) {
                _uiState.update { it.copy(snackbarMessage = "تعذر تصدير SRT: ${e.localizedMessage}") }
            }
        }
    }

    fun shareCurrentVideo() {
        val file = _uiState.value.dubbedVideoFile ?: _uiState.value.sourceVideoFile ?: return
        runCatching {
            VideoMediaHelper.shareFile(appContext, file, "video/mp4", "مشاركة الفيديو المدبلج")
        }.onFailure {
            _uiState.update { it.copy(snackbarMessage = "تعذر فتح قائمة المشاركة.") }
        }
    }

    // ---- Projects Library ----

    fun openProjectInStudio(project: DubProjectEntity) {
        val srcFile = File(project.sourceVideoPath)
        if (!srcFile.exists()) {
            _uiState.update { it.copy(snackbarMessage = "ملف الفيديو الأصلي لهذا المشروع لم يعد موجوداً.") }
            return
        }
        val dubFile = project.dubbedVideoPath?.let { File(it) }?.takeIf { it.exists() }
        val lang = runCatching { DubLanguage.valueOf(project.languageName) }.getOrDefault(DubLanguage.ARABIC_MSA)
        val style = runCatching { VoiceStyle.valueOf(project.voiceStyleName) }.getOrDefault(VoiceStyle.AUTO_MULTI)
        val segs = DubProjectRepository.deserializeSegments(project.segmentsJson)

        _uiState.update {
            it.copy(
                activeTab = SadaTab.STUDIO,
                currentProjectId = project.id,
                projectTitle = project.title,
                sourceVideoFile = srcFile,
                dubbedVideoFile = dubFile,
                videoDurationMs = project.durationMs,
                selectedLanguage = lang,
                selectedVoiceStyle = style,
                originalVolume = project.originalVolume,
                dubbedVolume = project.dubbedVolume,
                segments = segs,
                playDubbedTrack = dubFile != null,
                errorMessage = null,
                fallbackGuide = null
            )
        }
    }

    fun deleteProject(project: DubProjectEntity) {
        viewModelScope.launch {
            repository.deleteProject(project.id)
            _uiState.update { it.copy(snackbarMessage = "تم حذف المشروع «${project.title}».") }
        }
    }

    // ---- Video Downloader ----

    fun updateDownloadUrl(url: String) {
        _uiState.update { it.copy(downloader = it.downloader.copy(urlInput = url, errorMessage = null)) }
    }

    fun startVideoDownload() {
        val url = _uiState.value.downloader.urlInput.trim()
        if (url.isBlank()) {
            _uiState.update {
                it.copy(downloader = it.downloader.copy(errorMessage = "الرجاء لصق رابط فيديو صالح أولاً."))
            }
            return
        }
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    downloader = it.downloader.copy(
                        isDownloading = true,
                        progress = 0.04f,
                        statusMessage = "جارٍ تجهيز التنزيل...",
                        errorMessage = null,
                        downloadedFile = null
                    )
                )
            }
            try {
                val res = videoDownloader.downloadVideoFromUrl(appContext, url) { p, msg ->
                    _uiState.update {
                        it.copy(downloader = it.downloader.copy(progress = p, statusMessage = msg))
                    }
                }
                _uiState.update {
                    it.copy(
                        downloader = it.downloader.copy(
                            isDownloading = false,
                            progress = 1f,
                            statusMessage = "تم تنزيل الفيديو بنجاح (${res.title})",
                            downloadedFile = res.file,
                            downloadedTitle = res.title
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        downloader = it.downloader.copy(
                            isDownloading = false,
                            errorMessage = e.localizedMessage ?: "فشل تنزيل الفيديو من الرابط."
                        )
                    )
                }
            }
        }
    }

    fun openDownloadedInStudio() {
        val dl = _uiState.value.downloader
        val file = dl.downloadedFile ?: return
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) { VideoMediaHelper.getVideoMetadata(file) }
            _uiState.update {
                it.copy(
                    activeTab = SadaTab.STUDIO,
                    currentProjectId = null,
                    projectTitle = dl.downloadedTitle.ifBlank { "فيديو منزّل" },
                    sourceVideoFile = file,
                    dubbedVideoFile = null,
                    videoDurationMs = meta.durationMs,
                    segments = emptyList(),
                    playDubbedTrack = false,
                    errorMessage = null,
                    fallbackGuide = null,
                    snackbarMessage = "تم فتح الفيديو في استوديو الدبلجة!"
                )
            }
        }
    }

    fun saveDownloadedToGallery() {
        val dl = _uiState.value.downloader
        val file = dl.downloadedFile ?: return
        viewModelScope.launch {
            try {
                val loc = VideoMediaHelper.saveVideoToGallery(appContext, file, dl.downloadedTitle)
                _uiState.update { it.copy(snackbarMessage = "تم حفظ الفيديو بالمعرض: $loc") }
            } catch (e: Exception) {
                _uiState.update { it.copy(snackbarMessage = "تعذر الحفظ بالمعرض: ${e.localizedMessage}") }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        activeJob?.cancel()
        downloadJob?.cancel()
        dubbingEngine.release()
        translationService.close()
    }
}
