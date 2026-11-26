package com.example.translation

import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val TAG = "LanguageManager"

class LanguageManager {

    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private val languageIdentifier by lazy { LanguageIdentification.getClient() }

    suspend fun getDownloadedPackCodes(): Set<String> = withContext(Dispatchers.IO) {
        runCatching {
            val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).await()
            models.map { it.language }.toSet()
        }.getOrElse { e ->
            Log.w(TAG, "Failed querying downloaded ML Kit models", e)
            emptySet()
        }
    }

    suspend fun downloadLanguagePack(language: SupportedLanguage): Result<Unit> = withContext(Dispatchers.IO) {
        val mlCode = language.mlKitCode
            ?: return@withContext Result.failure(
                IllegalStateException("اللغة ${language.nameAr} تعمل عبر المحرك مفتوح المصدر أونلاين ولا تتطلب حزمة أوفلاين.")
            )
        runCatching {
            val model = TranslateRemoteModel.Builder(mlCode).build()
            val conditions = DownloadConditions.Builder().build()
            modelManager.download(model, conditions).await()
            Unit
        }
    }

    suspend fun deleteLanguagePack(language: SupportedLanguage): Result<Unit> = withContext(Dispatchers.IO) {
        val mlCode = language.mlKitCode
            ?: return@withContext Result.success(Unit)
        runCatching {
            val model = TranslateRemoteModel.Builder(mlCode).build()
            modelManager.deleteDownloadedModel(model).await()
            Unit
        }
    }

    suspend fun detectLanguageCode(sampleText: String): String = withContext(Dispatchers.IO) {
        val trimmed = sampleText.trim().take(600)
        if (trimmed.isBlank()) return@withContext "en"

        // Try on-device ML Kit Language Identification first
        val mlDetected = runCatching {
            val code = languageIdentifier.identifyLanguage(trimmed).await()
            if (code != "und" && code.isNotBlank()) code.substringBefore("-").lowercase() else null
        }.getOrNull()

        if (mlDetected != null && LanguageCatalog.findByCode(mlDetected) != null) {
            return@withContext mlDetected
        }

        // Deterministic script-based offline fallback
        detectByScriptHeuristic(trimmed)
    }

    fun detectByScriptHeuristic(text: String): String {
        var arabic = 0
        var cyrillic = 0
        var cjk = 0
        var hangul = 0
        var kana = 0
        var devanagari = 0
        var urduUnique = 0
        var turkishStrict = 0
        var hasCedilla = false
        var hasUmlaut = false

        for (ch in text) {
            when (ch.code) {
                in 0x0600..0x06FF -> {
                    arabic++
                    if (ch in setOf('ٹ', 'ڈ', 'ڑ', 'ے', 'ں', 'ھ')) urduUnique++
                }
                in 0x0400..0x04FF -> cyrillic++
                in 0x4E00..0x9FFF -> cjk++
                in 0xAC00..0xD7AF -> hangul++
                in 0x3040..0x30FF -> kana++
                in 0x0900..0x097F -> devanagari++
            }
            if (ch in setOf('ğ', 'Ğ', 'ş', 'Ş', 'ı', 'İ')) turkishStrict++
            if (ch == 'ç' || ch == 'Ç') hasCedilla = true
            if (ch in setOf('ü', 'Ü', 'ö', 'Ö')) hasUmlaut = true
        }

        return when {
            urduUnique >= 2 -> "ur"
            arabic >= 4 -> "ar"
            hangul >= 2 -> "ko"
            kana >= 2 -> "ja"
            cjk >= 3 -> "zh"
            devanagari >= 3 -> "hi"
            cyrillic >= 4 -> "ru"
            turkishStrict >= 1 || (hasCedilla && hasUmlaut) -> "tr"
            else -> "en"
        }
    }

    fun close() {
        runCatching { languageIdentifier.close() }
    }
}
