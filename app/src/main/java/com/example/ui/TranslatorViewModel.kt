package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.dictionary.DictionaryEntryEntity
import com.example.dictionary.DictionaryRepository
import com.example.dictionary.TerminologyCollectionEntity
import com.example.qc.QualityReport
import com.example.qc.TranslationQualityChecker
import com.example.subtitles.SubtitleCue
import com.example.subtitles.SubtitleDisplayMode
import com.example.subtitles.SubtitleDocument
import com.example.subtitles.SubtitleExportManager
import com.example.subtitles.SubtitleFormat
import com.example.subtitles.SubtitleParser
import com.example.subtitles.SubtitleStyleConfig
import com.example.subtitles.SubtitleSyncManager
import com.example.translation.ContextAwareTranslationEngine
import com.example.translation.LanguageCatalog
import com.example.translation.LanguageManager
import com.example.translation.OfflineMlKitTranslator
import com.example.translation.OpenSourceOnlineTranslator
import com.example.translation.RawTextTranslator
import com.example.translation.SupportedLanguage
import com.example.translation.TranslationEngineMode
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

private const val TAG = "TranslatorViewModel"

enum class MainTab {
    PLAYER_STUDIO,
    DICTIONARY,
    LANGUAGES,
    SETTINGS
}

data class TranslationProgressState(
    val isRunning: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val activeEngineLabel: String = "",
    val errorMessage: String? = null
)

data class TranslatorUiState(
    val activeTab: MainTab = MainTab.PLAYER_STUDIO,
    val darkTheme: Boolean = true,
    val uiRtlArabic: Boolean = true,
    val videoUri: Uri? = null,
    val videoFileName: String = "",
    val subtitleDocument: SubtitleDocument? = null,
    val sourceLangCode: String = LanguageCatalog.AUTO_DETECT,
    val detectedLangCode: String? = null,
    val targetLangCode: String = "ar",
    val engineMode: TranslationEngineMode = TranslationEngineMode.OFFLINE_FIRST,
    val customLibreTranslateUrl: String = "",
    val realTimeTranslateOnPlay: Boolean = true,
    val styleConfig: SubtitleStyleConfig = SubtitleStyleConfig(),
    val progress: TranslationProgressState = TranslationProgressState(),
    val qualityReport: QualityReport? = null,
    val showQcDialog: Boolean = false,
    val editingCue: SubtitleCue? = null,
    val seekRequestMs: Long? = null,
    val downloadedPackCodes: Set<String> = emptySet(),
    val downloadingPacks: Set<String> = emptySet(),
    val lastExportedFile: File? = null,
    val lastExportedFormat: SubtitleFormat = SubtitleFormat.SRT,
    val snackbarMessage: String? = null
)

class TranslatorViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefs = appContext.getSharedPreferences("sada_sub_translator_prefs", Context.MODE_PRIVATE)
    private val db = AppDatabase.getInstance(appContext)
    private val dictionaryRepo = DictionaryRepository(db.dictionaryDao())

    private val languageManager = LanguageManager()
    private val offlineTranslator = OfflineMlKitTranslator()
    private val onlineTranslator = OpenSourceOnlineTranslator(
        customLibreTranslateUrlProvider = { _uiState.value.customLibreTranslateUrl }
    )

    private val routedRawTranslator = RawTextTranslator { text, src, dst ->
        routeTranslation(text, src, dst)
    }
    private val contextEngine = ContextAwareTranslationEngine(routedRawTranslator)

    private val _uiState = MutableStateFlow(
        TranslatorUiState(
            darkTheme = prefs.getBoolean("dark_theme", true),
            uiRtlArabic = prefs.getBoolean("ui_rtl_arabic", true),
            targetLangCode = prefs.getString("target_lang", "ar") ?: "ar",
            customLibreTranslateUrl = prefs.getString("libre_url", "") ?: "",
            engineMode = runCatching {
                TranslationEngineMode.valueOf(prefs.getString("engine_mode", TranslationEngineMode.OFFLINE_FIRST.name)!!)
            }.getOrDefault(TranslationEngineMode.OFFLINE_FIRST),
            styleConfig = SubtitleStyleConfig(
                fontSizeSp = prefs.getFloat("sub_font_sp", 18f),
                textColorArgb = prefs.getLong("sub_color_argb", 0xFFFFFFFFL),
                backgroundOpacity = prefs.getFloat("sub_bg_alpha", 0.78f)
            )
        )
    )
    val uiState: StateFlow<TranslatorUiState> = _uiState.asStateFlow()

    val dictionaryEntries: StateFlow<List<DictionaryEntryEntity>> = dictionaryRepo.allEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val collections: StateFlow<List<TerminologyCollectionEntity>> = dictionaryRepo.allCollections
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private var batchJob: Job? = null
    private var realtimeJob: Job? = null
    private var lastLookaheadIndex: Int = -1

    init {
        viewModelScope.launch {
            dictionaryRepo.ensureStarterCollections()
            refreshDownloadedPacks()
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleDarkTheme(dark: Boolean) {
        prefs.edit().putBoolean("dark_theme", dark).apply()
        _uiState.update { it.copy(darkTheme = dark) }
    }

    fun toggleUiDirectionArabic(arabicRtl: Boolean) {
        prefs.edit().putBoolean("ui_rtl_arabic", arabicRtl).apply()
        _uiState.update { it.copy(uiRtlArabic = arabicRtl) }
    }

    fun setEngineMode(mode: TranslationEngineMode) {
        prefs.edit().putString("engine_mode", mode.name).apply()
        _uiState.update { it.copy(engineMode = mode) }
    }

    fun setCustomLibreTranslateUrl(url: String) {
        prefs.edit().putString("libre_url", url.trim()).apply()
        _uiState.update { it.copy(customLibreTranslateUrl = url.trim()) }
    }

    fun setRealTimeTranslateOnPlay(enabled: Boolean) {
        _uiState.update { it.copy(realTimeTranslateOnPlay = enabled) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun setSourceLanguage(code: String) {
        _uiState.update { it.copy(sourceLangCode = code) }
    }

    fun setTargetLanguage(code: String) {
        prefs.edit().putString("target_lang", code).apply()
        contextEngine.clearSessionCache()
        lastLookaheadIndex = -1
        _uiState.update {
            it.copy(
                targetLangCode = code,
                qualityReport = null
            )
        }
    }

    // --- Video & Subtitle Import ---

    fun importVideoUri(uri: Uri) {
        val name = resolveDisplayName(uri) ?: "فيديو محلي"
        _uiState.update {
            it.copy(
                videoUri = uri,
                videoFileName = name,
                activeTab = MainTab.PLAYER_STUDIO,
                snackbarMessage = "تم تحميل الفيديو محلياً بخصوصية تامة: $name"
            )
        }
    }

    fun importSubtitleUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val fileName = resolveDisplayName(uri) ?: "subtitles.srt"
                val rawText = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: throw IllegalStateException("تعذر قراءة ملف الترجمة.")
                }
                val parsed = SubtitleParser.parse(rawText, fileName)
                if (parsed.cues.isEmpty()) {
                    _uiState.update { it.copy(snackbarMessage = "لم يتم العثور على سطور ترجمة صالحة في الملف.") }
                    return@launch
                }

                // Auto-detect source language on-device
                val sample = parsed.cues.take(8).joinToString(" ") { it.cleanOriginalForDisplay }
                val detected = languageManager.detectLanguageCode(sample)

                contextEngine.clearSessionCache()
                lastLookaheadIndex = -1
                _uiState.update {
                    it.copy(
                        subtitleDocument = parsed,
                        detectedLangCode = detected,
                        qualityReport = null,
                        progress = TranslationProgressState(),
                        snackbarMessage = "تم استيراد ${parsed.cues.size} سطر (${parsed.format.displayName}) • اللغة المكتشفة: ${LanguageCatalog.displayNameAr(detected)}"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Subtitle import failed", e)
                _uiState.update { it.copy(snackbarMessage = "خطأ في استيراد الترجمة: ${e.localizedMessage}") }
            }
        }
    }

    // --- Styling & Synchronization ---

    fun updateFontSize(sp: Float) {
        val clamped = sp.coerceIn(12f, 32f)
        prefs.edit().putFloat("sub_font_sp", clamped).apply()
        _uiState.update { it.copy(styleConfig = it.styleConfig.copy(fontSizeSp = clamped)) }
    }

    fun updateTextColor(argb: Long) {
        prefs.edit().putLong("sub_color_argb", argb).apply()
        _uiState.update { it.copy(styleConfig = it.styleConfig.copy(textColorArgb = argb)) }
    }

    fun updateBackgroundOpacity(alpha: Float) {
        val clamped = alpha.coerceIn(0f, 0.95f)
        prefs.edit().putFloat("sub_bg_alpha", clamped).apply()
        _uiState.update { it.copy(styleConfig = it.styleConfig.copy(backgroundOpacity = clamped)) }
    }

    fun cycleDisplayMode() {
        val modes = SubtitleDisplayMode.entries
        val next = modes[(_uiState.value.styleConfig.displayMode.ordinal + 1) % modes.size]
        _uiState.update { it.copy(styleConfig = it.styleConfig.copy(displayMode = next)) }
    }

    fun adjustSyncOffsetMs(deltaMs: Long) {
        _uiState.update { state ->
            val updated = (state.styleConfig.syncOffsetMs + deltaMs).coerceIn(-15_000L, 15_000L)
            state.copy(styleConfig = state.styleConfig.copy(syncOffsetMs = updated))
        }
    }

    fun resetSyncOffset() {
        _uiState.update { it.copy(styleConfig = it.styleConfig.copy(syncOffsetMs = 0L)) }
    }

    fun requestSeekTo(ms: Long) {
        _uiState.update { it.copy(seekRequestMs = ms) }
    }

    fun consumeSeekRequest() {
        _uiState.update { it.copy(seekRequestMs = null) }
    }

    // --- Full Batch Translation (No Line Limit) ---

    fun translateAllSubtitles(retranslateExisting: Boolean = true) {
        val doc = _uiState.value.subtitleDocument ?: return
        batchJob?.cancel()
        realtimeJob?.cancel()

        batchJob = viewModelScope.launch {
            val resolvedSrc = resolveEffectiveSourceLang()
            val dst = _uiState.value.targetLangCode
            val dict = dictionaryRepo.getActiveEntriesForPair(resolvedSrc, dst)

            _uiState.update {
                it.copy(
                    progress = TranslationProgressState(
                        isRunning = true,
                        completed = 0,
                        total = doc.cues.size,
                        activeEngineLabel = describeActiveEngine(resolvedSrc, dst),
                        errorMessage = null
                    )
                )
            }

            try {
                if (retranslateExisting) contextEngine.clearSessionCache()
                val updatedCues = contextEngine.translateCues(
                    cues = doc.cues,
                    sourceLang = resolvedSrc,
                    targetLang = dst,
                    dictionaryEntries = dict,
                    skipAlreadyTranslated = !retranslateExisting
                ) { cueIdx, translatedText, completedCount ->
                    _uiState.update { state ->
                        val currentDoc = state.subtitleDocument ?: return@update state
                        val nextCues = currentDoc.cues.toMutableList()
                        if (cueIdx in nextCues.indices) {
                            nextCues[cueIdx] = nextCues[cueIdx].copy(
                                translatedText = translatedText,
                                isTranslating = false
                            )
                        }
                        state.copy(
                            subtitleDocument = currentDoc.copy(cues = nextCues),
                            progress = state.progress.copy(completed = completedCount)
                        )
                    }
                }

                val report = TranslationQualityChecker.analyze(updatedCues, resolvedSrc, dst, dict)
                refreshDownloadedPacks()

                _uiState.update { state ->
                    state.copy(
                        subtitleDocument = state.subtitleDocument?.copy(cues = updatedCues),
                        qualityReport = report,
                        progress = TranslationProgressState(
                            isRunning = false,
                            completed = updatedCues.size,
                            total = updatedCues.size,
                            activeEngineLabel = describeActiveEngine(resolvedSrc, dst)
                        ),
                        snackbarMessage = if (report.hasIssues) {
                            "اكتملت ترجمة ${updatedCues.size} سطر مع ${report.issues.size} ملاحظة في فحص الجودة."
                        } else {
                            "اكتملت ترجمة جميع السطور (${updatedCues.size} سطر) بنجاح!"
                        }
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(progress = it.progress.copy(isRunning = false)) }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Batch translation error", e)
                _uiState.update {
                    it.copy(
                        progress = it.progress.copy(
                            isRunning = false,
                            errorMessage = e.localizedMessage ?: "حدث خطأ أثناء الترجمة."
                        )
                    )
                }
            }
        }
    }

    fun cancelTranslation() {
        batchJob?.cancel()
        _uiState.update { it.copy(progress = it.progress.copy(isRunning = false)) }
    }

    /**
     * Real-Time Lookahead Translation while video plays: translates current + next 8 cues on the fly!
     */
    fun onVideoPlayheadTick(playheadMs: Long) {
        val state = _uiState.value
        if (!state.realTimeTranslateOnPlay || state.progress.isRunning) return
        val doc = state.subtitleDocument ?: return
        if (doc.cues.isEmpty()) return

        val upcomingIdx = SubtitleSyncManager.findUpcomingCueIndex(doc.cues, playheadMs, state.styleConfig.syncOffsetMs)
        if (upcomingIdx < 0 || upcomingIdx == lastLookaheadIndex) return

        val windowEnd = (upcomingIdx + 8).coerceAtMost(doc.cues.lastIndex)
        val missingIndices = (upcomingIdx..windowEnd).filter { idx ->
            val c = doc.cues[idx]
            c.translatedText.isBlank() && !c.isTranslating
        }
        if (missingIndices.isEmpty()) {
            lastLookaheadIndex = upcomingIdx
            return
        }

        lastLookaheadIndex = upcomingIdx
        if (realtimeJob?.isActive == true) return

        realtimeJob = viewModelScope.launch {
            val src = resolveEffectiveSourceLang()
            val dst = _uiState.value.targetLangCode
            val dict = dictionaryRepo.getActiveEntriesForPair(src, dst)
            for (idx in missingIndices) {
                val cue = _uiState.value.subtitleDocument?.cues?.getOrNull(idx) ?: continue
                if (cue.translatedText.isNotBlank()) continue
                updateCueAt(idx) { it.copy(isTranslating = true) }
                try {
                    val result = contextEngine.translateSingleCue(cue, src, dst, dict)
                    updateCueAt(idx) { it.copy(translatedText = result, isTranslating = false) }
                } catch (e: CancellationException) {
                    updateCueAt(idx) { it.copy(isTranslating = false) }
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Real-time cue #$idx translation failed: ${e.message}")
                    updateCueAt(idx) { it.copy(isTranslating = false) }
                    break
                }
            }
        }
    }

    // --- Quality Control ---

    fun runQualityCheck() {
        val doc = _uiState.value.subtitleDocument ?: return
        viewModelScope.launch {
            val src = resolveEffectiveSourceLang()
            val dst = _uiState.value.targetLangCode
            val dict = dictionaryRepo.getActiveEntriesForPair(src, dst)
            val report = TranslationQualityChecker.analyze(doc.cues, src, dst, dict)
            _uiState.update { it.copy(qualityReport = report, showQcDialog = true) }
        }
    }

    fun dismissQcDialog() {
        _uiState.update { it.copy(showQcDialog = false) }
    }

    fun retranslateFlaggedCues() {
        val report = _uiState.value.qualityReport ?: return
        val doc = _uiState.value.subtitleDocument ?: return
        val flaggedIndices = report.issues.map { it.cueIndex }.toSet()
        if (flaggedIndices.isEmpty()) return

        _uiState.update { it.copy(showQcDialog = false) }
        batchJob?.cancel()
        batchJob = viewModelScope.launch {
            val src = resolveEffectiveSourceLang()
            val dst = _uiState.value.targetLangCode
            val dict = dictionaryRepo.getActiveEntriesForPair(src, dst)
            contextEngine.clearSessionCache()

            val targetPositions = doc.cues.mapIndexedNotNull { pos, cue ->
                if (cue.index in flaggedIndices) pos else null
            }
            _uiState.update {
                it.copy(
                    progress = TranslationProgressState(
                        isRunning = true,
                        completed = 0,
                        total = targetPositions.size,
                        activeEngineLabel = "إعادة ترجمة السطور المتأثرة"
                    )
                )
            }
            try {
                targetPositions.forEachIndexed { step, pos ->
                    val cue = _uiState.value.subtitleDocument?.cues?.getOrNull(pos) ?: return@forEachIndexed
                    val translated = contextEngine.translateSingleCue(cue, src, dst, dict)
                    updateCueAt(pos) { it.copy(translatedText = translated, isTranslating = false) }
                    _uiState.update { it.copy(progress = it.progress.copy(completed = step + 1)) }
                }
                val refreshed = _uiState.value.subtitleDocument?.cues.orEmpty()
                val newReport = TranslationQualityChecker.analyze(refreshed, src, dst, dict)
                _uiState.update {
                    it.copy(
                        qualityReport = newReport,
                        progress = it.progress.copy(isRunning = false),
                        snackbarMessage = "تمت إعادة ترجمة ${targetPositions.size} سطر. الملاحظات المتبقية: ${newReport.issues.size}"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(progress = it.progress.copy(isRunning = false, errorMessage = e.localizedMessage))
                }
            }
        }
    }

    // --- Cue Editing & Reusable Dictionary Corrections ---

    fun openCueEditor(cue: SubtitleCue) {
        _uiState.update { it.copy(editingCue = cue) }
    }

    fun dismissCueEditor() {
        _uiState.update { it.copy(editingCue = null) }
    }

    fun saveCueEdit(cue: SubtitleCue, newTranslation: String, saveToDictionary: Boolean) {
        viewModelScope.launch {
            val trimmed = newTranslation.trim()
            _uiState.update { state ->
                val doc = state.subtitleDocument ?: return@update state
                val updatedCues = doc.cues.map {
                    if (it.index == cue.index && it.startMs == cue.startMs) {
                        it.copy(translatedText = trimmed, isManuallyEdited = true)
                    } else {
                        it
                    }
                }
                state.copy(
                    subtitleDocument = doc.copy(cues = updatedCues),
                    editingCue = null
                )
            }
            if (saveToDictionary && trimmed.isNotEmpty()) {
                val src = resolveEffectiveSourceLang()
                val dst = _uiState.value.targetLangCode
                dictionaryRepo.saveUserCorrection(
                    sourcePhrase = cue.cleanOriginalForDisplay,
                    correctedTranslation = trimmed,
                    sourceLang = src,
                    targetLang = dst
                )
                _uiState.update {
                    it.copy(snackbarMessage = "تم حفظ التعديل وتخزينه في القاموس لإعادة استخدامه تلقائياً!")
                }
            }
        }
    }

    // --- Export Subtitles (Lossless, Never Damages Original) ---

    fun exportSubtitles(format: SubtitleFormat, bilingual: Boolean, shareImmediately: Boolean = false) {
        val state = _uiState.value
        val doc = state.subtitleDocument ?: return
        viewModelScope.launch {
            try {
                val (file, displayPath) = SubtitleExportManager.saveToDownloads(
                    context = appContext,
                    document = doc,
                    targetFormat = format,
                    targetLangCode = state.targetLangCode,
                    bilingual = bilingual,
                    syncOffsetMs = state.styleConfig.syncOffsetMs
                )
                _uiState.update {
                    it.copy(
                        lastExportedFile = file,
                        lastExportedFormat = format,
                        snackbarMessage = "تم حفظ ملف الترجمة دون تعديل الملف الأصلي: $displayPath"
                    )
                }
                if (shareImmediately) {
                    SubtitleExportManager.shareSubtitleFile(appContext, file, format)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Export failed", e)
                _uiState.update { it.copy(snackbarMessage = "فشل تصدير الترجمة: ${e.localizedMessage}") }
            }
        }
    }

    // --- Dictionary CRUD ---

    fun addDictionaryEntry(
        sourceTerm: String,
        targetTerm: String,
        sourceLang: String,
        targetLang: String,
        collectionName: String,
        caseSensitive: Boolean,
        notes: String
    ) {
        if (sourceTerm.isBlank() || targetTerm.isBlank()) return
        viewModelScope.launch {
            dictionaryRepo.saveEntry(
                DictionaryEntryEntity(
                    sourceTerm = sourceTerm.trim(),
                    targetTerm = targetTerm.trim(),
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    collectionName = collectionName.ifBlank { "عام" },
                    caseSensitive = caseSensitive,
                    notes = notes.trim()
                )
            )
            contextEngine.clearSessionCache()
            _uiState.update { it.copy(snackbarMessage = "تمت إضافة المصطلح «$sourceTerm» إلى القاموس.") }
        }
    }

    fun toggleDictionaryEntry(entry: DictionaryEntryEntity) {
        viewModelScope.launch {
            dictionaryRepo.updateEntry(entry.copy(enabled = !entry.enabled))
            contextEngine.clearSessionCache()
        }
    }

    fun deleteDictionaryEntry(entry: DictionaryEntryEntity) {
        viewModelScope.launch {
            dictionaryRepo.deleteEntry(entry.id)
            contextEngine.clearSessionCache()
        }
    }

    fun createCollection(name: String, description: String) {
        viewModelScope.launch {
            dictionaryRepo.addCollection(name, description)
            _uiState.update { it.copy(snackbarMessage = "تم إنشاء مجموعة المصطلحات «$name».") }
        }
    }

    // --- Offline Language Pack Manager ---

    fun refreshDownloadedPacks() {
        viewModelScope.launch {
            val codes = languageManager.getDownloadedPackCodes()
            _uiState.update { it.copy(downloadedPackCodes = codes) }
        }
    }

    fun downloadLanguagePack(language: SupportedLanguage) {
        val mlCode = language.mlKitCode ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(downloadingPacks = it.downloadingPacks + mlCode) }
            val result = languageManager.downloadLanguagePack(language)
            val refreshed = languageManager.getDownloadedPackCodes()
            _uiState.update { state ->
                state.copy(
                    downloadedPackCodes = refreshed,
                    downloadingPacks = state.downloadingPacks - mlCode,
                    snackbarMessage = if (result.isSuccess) {
                        "تم تنزيل حزمة ${language.nameAr} للترجمة أوفلاين بنجاح!"
                    } else {
                        "فشل تنزيل حزمة ${language.nameAr}: ${result.exceptionOrNull()?.localizedMessage}"
                    }
                )
            }
        }
    }

    fun deleteLanguagePack(language: SupportedLanguage) {
        viewModelScope.launch {
            val result = languageManager.deleteLanguagePack(language)
            val refreshed = languageManager.getDownloadedPackCodes()
            _uiState.update {
                it.copy(
                    downloadedPackCodes = refreshed,
                    snackbarMessage = if (result.isSuccess) {
                        "تم حذف حزمة ${language.nameAr} وتحرير مساحة التخزين."
                    } else {
                        "تعذر حذف الحزمة: ${result.exceptionOrNull()?.localizedMessage}"
                    }
                )
            }
        }
    }

    // --- Engine Routing (Offline ML Kit vs Open-Source Online) ---

    private suspend fun routeTranslation(text: String, sourceLang: String, targetLang: String): String {
        val mode = _uiState.value.engineMode
        val offlineSupported = offlineTranslator.supportsPair(sourceLang, targetLang)

        return when (mode) {
            TranslationEngineMode.OFFLINE_ONLY -> {
                if (!offlineSupported) {
                    throw IllegalStateException(
                        "اللغة المختارة (${LanguageCatalog.displayNameAr(sourceLang)} → ${LanguageCatalog.displayNameAr(targetLang)}) لا تملك حزمة أوفلاين. بدّل الوضع إلى «أوفلاين أولاً» لاستخدام المحرك مفتوح المصدر."
                    )
                }
                offlineTranslator.translate(text, sourceLang, targetLang, allowAutoDownloadPack = true)
            }
            TranslationEngineMode.OFFLINE_FIRST -> {
                if (offlineSupported) {
                    try {
                        offlineTranslator.translate(text, sourceLang, targetLang, allowAutoDownloadPack = true)
                    } catch (e: Exception) {
                        Log.w(TAG, "Offline ML Kit failed, falling back to free open-source engine", e)
                        onlineTranslator.translate(text, sourceLang, targetLang)
                    }
                } else {
                    onlineTranslator.translate(text, sourceLang, targetLang)
                }
            }
            TranslationEngineMode.OPENSOURCE_ONLINE -> {
                onlineTranslator.translate(text, sourceLang, targetLang)
            }
        }
    }

    private fun resolveEffectiveSourceLang(): String {
        val state = _uiState.value
        return if (state.sourceLangCode == LanguageCatalog.AUTO_DETECT) {
            state.detectedLangCode ?: "en"
        } else {
            state.sourceLangCode
        }
    }

    private fun describeActiveEngine(src: String, dst: String): String {
        val mode = _uiState.value.engineMode
        val offlineOk = offlineTranslator.supportsPair(src, dst)
        return when {
            mode == TranslationEngineMode.OPENSOURCE_ONLINE -> "محرك مفتوح المصدر (LibreTranslate / Lingva)"
            offlineOk -> "محرك أوفلاين محلي (ML Kit Offline Packs)"
            else -> "محرك مفتوح المصدر (دعم الأوزبكية واللغات الإضافية)"
        }
    }

    private fun updateCueAt(position: Int, transform: (SubtitleCue) -> SubtitleCue) {
        _uiState.update { state ->
            val doc = state.subtitleDocument ?: return@update state
            if (position !in doc.cues.indices) return@update state
            val list = doc.cues.toMutableList()
            list[position] = transform(list[position])
            state.copy(subtitleDocument = doc.copy(cues = list))
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && idx >= 0) cursor.getString(idx) else null
            }
        }.getOrNull()
    }

    override fun onCleared() {
        super.onCleared()
        offlineTranslator.close()
        languageManager.close()
    }
}
