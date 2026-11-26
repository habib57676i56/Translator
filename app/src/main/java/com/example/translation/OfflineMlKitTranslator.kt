package com.example.translation

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 100% on-device offline neural translation engine using downloadable ML Kit language packs.
 * Zero cloud AI, zero API keys, zero data uploaded off the user's phone.
 */
class OfflineMlKitTranslator {

    private val translators = ConcurrentHashMap<String, Translator>()

    fun supportsPair(sourceCode: String, targetCode: String): Boolean {
        val src = LanguageCatalog.findByCode(sourceCode)?.mlKitCode
        val dst = LanguageCatalog.findByCode(targetCode)?.mlKitCode
        return src != null && dst != null
    }

    suspend fun translate(
        text: String,
        sourceCode: String,
        targetCode: String,
        allowAutoDownloadPack: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        if (text.isBlank() || sourceCode.equals(targetCode, ignoreCase = true)) {
            return@withContext text
        }
        val srcMl = LanguageCatalog.findByCode(sourceCode)?.mlKitCode
            ?: throw IllegalStateException("الحزمة الأوفلاين غير متوفرة للغة المصدر ($sourceCode).")
        val dstMl = LanguageCatalog.findByCode(targetCode)?.mlKitCode
            ?: throw IllegalStateException("الحزمة الأوفلاين غير متوفرة للغة الهدف ($targetCode).")

        val key = "$srcMl->$dstMl"
        val translator = translators.getOrPut(key) {
            val opts = TranslatorOptions.Builder()
                .setSourceLanguage(srcMl)
                .setTargetLanguage(dstMl)
                .build()
            Translation.getClient(opts)
        }

        if (allowAutoDownloadPack) {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        }
        translator.translate(text).await()
    }

    fun close() {
        translators.values.forEach { runCatching { it.close() } }
        translators.clear()
    }
}
