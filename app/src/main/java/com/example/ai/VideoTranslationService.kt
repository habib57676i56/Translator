package com.example.ai

import android.content.Context
import android.util.Log
import com.example.data.DubEnginePreference
import com.example.data.DubLanguage
import com.example.data.DubSegment
import com.example.data.SpeakerGender
import com.example.media.VideoMediaHelper
import com.example.translation.OfflineMlKitTranslator
import com.example.translation.OpenSourceOnlineTranslator
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File

private const val TAG = "VideoTranslationService"

sealed interface VideoAnalysisOutcome {
    data class Success(
        val segments: List<DubSegment>,
        val engineUsedLabel: String
    ) : VideoAnalysisOutcome

    data class FallbackNeeded(
        val headlineAr: String,
        val detailAr: String
    ) : VideoAnalysisOutcome

    data class Error(val messageAr: String) : VideoAnalysisOutcome
}

class VideoTranslationService(private val context: Context) {

    private val offlineTranslator = OfflineMlKitTranslator()
    private val openSourceTranslator = OpenSourceOnlineTranslator()

    private val dubbingSchema = Schema.obj(
        properties = mapOf(
            "segments" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "startMs" to Schema.integer(description = "Segment start time in milliseconds"),
                        "endMs" to Schema.integer(description = "Segment end time in milliseconds"),
                        "originalText" to Schema.string(description = "Exact transcribed speech in original language"),
                        "translatedText" to Schema.string(description = "Natural, idiomatic dubbing translation in the requested language and dialect"),
                        "speakerName" to Schema.string(description = "Short speaker name or role in target language"),
                        "speakerGender" to Schema.enumeration(
                            values = listOf("male", "female", "narrator"),
                            description = "Speaker vocal profile for multi-voice dubbing"
                        )
                    )
                ),
                description = "Chronological spoken segments across the video"
            )
        )
    )

    private val generativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = dubbingSchema
                temperature = 0.25f
            }
        )
    }

    /**
     * Automatically transcribes and translates a video using Firebase AI Logic when available,
     * and gracefully falls back to embedded subtitles or free open-source translation without
     * EVER throwing "Default FirebaseApp is not initialized".
     */
    suspend fun analyzeAndTranslateVideo(
        videoFile: File,
        durationMs: Long,
        targetLanguage: DubLanguage,
        enginePreference: DubEnginePreference,
        onStatus: (String) -> Unit
    ): VideoAnalysisOutcome = withContext(Dispatchers.IO) {
        // 1. Check if embedded subtitle tracks exist first when Free/No-Google mode is preferred
        if (enginePreference == DubEnginePreference.FREE_NO_GOOGLE) {
            onStatus("جارٍ فحص مسارات الترجمة المدمجة داخل الفيديو...")
            val embedded = VideoMediaHelper.extractEmbeddedSubtitles(videoFile)
            if (embedded.isNotEmpty()) {
                val translated = translateSegmentsWithFreeEngines(embedded, "en", targetLanguage, onStatus)
                return@withContext VideoAnalysisOutcome.Success(
                    segments = translated,
                    engineUsedLabel = "الترجمة المجانية المفتوحة (بدون خدمات جوجل)"
                )
            }
            return@withContext VideoAnalysisOutcome.FallbackNeeded(
                headlineAr = "الوضع المجاني بدون خدمات جوجل مفعّل",
                detailAr = "يمكنك دبلجة هذا الفيديو فوراً ومجاناً عبر استيراد ملف ترجمة (SRT/VTT) أو لصق النص أو استخدام الاستماع الصوتي المباشر من الخيارات أدناه."
            )
        }

        // 2. Verify FirebaseApp is actually initialized before touching Firebase.ai
        if (!isFirebaseReady(context)) {
            Log.w(TAG, "FirebaseApp is not initialized in this APK build; checking embedded subtitles fallback.")
            onStatus("جارٍ التحقق من بديل الترجمة المجاني...")
            val embedded = VideoMediaHelper.extractEmbeddedSubtitles(videoFile)
            if (embedded.isNotEmpty()) {
                val translated = translateSegmentsWithFreeEngines(embedded, "en", targetLanguage, onStatus)
                return@withContext VideoAnalysisOutcome.Success(
                    segments = translated,
                    engineUsedLabel = "الترجمة المجانية المفتوحة (مسار مدمج)"
                )
            }
            return@withContext VideoAnalysisOutcome.FallbackNeeded(
                headlineAr = "الوضع المجاني المباشر جاهز للدبلجة بدون خدمات جوجل",
                detailAr = "نسخة GitHub APK هذه لا تحتوي على إعدادات Firebase السحابية، لذلك يمكنك الدبلجة والترجمة فوراً 100% مجاناً عبر: استيراد ملف ترجمة (SRT/VTT/ASS/TXT) أو الاستماع التلقائي لصوت الفيديو أو لصق النص أدناه."
            )
        }

        // 3. Extract compact audio track (.m4a) to stay well under 20MB inline limit
        onStatus("جارٍ استخراج المسار الصوتي وتحليله بدقة...")
        val media = VideoMediaHelper.extractAudioTrackForAi(context, videoFile)
        try {
            val fileBytes = media.file.readBytes()
            if (fileBytes.size > 19 * 1024 * 1024) {
                return@withContext VideoAnalysisOutcome.Error(
                    "حجم الصوت المستخرج يتجاوز 19 ميجابايت. جرّب مقطعاً أقصر أو استورد ملف ترجمة SRT لدبلجة أي مدة بلا حدود."
                )
            }

            val prompt = """
                You are a professional Arabic & multilingual cinema dubbing director and translator.
                Listen carefully to the entire audio track (duration approx ${durationMs} ms).
                1. Transcribe every spoken sentence accurately with realistic startMs and endMs timestamps (0 to ${durationMs.coerceAtLeast(1000L)} ms).
                2. Translate each sentence naturally for voice-over dubbing into: ${targetLanguage.aiDialectPrompt}.
                3. Preserve exact intended meaning, tone, slang, idioms, and technical terms — NEVER translate literally when unnatural.
                4. Match spoken duration so the dubbing voice fits comfortably inside each timestamp window.
                5. Identify distinct speakers (male, female, or narrator) for authentic multi-voice dubbing.
                Return valid JSON matching the exact schema.
            """.trimIndent()

            onStatus("جارٍ ترجمة الحوارات وإعداد سيناريو الدبلجة (${targetLanguage.labelAr})...")
            val response = withTimeout(60_000L) {
                generativeModel.generateContent(
                    content {
                        inlineData(fileBytes, media.mimeType)
                        text(prompt)
                    }
                )
            }

            val rawJson = response.text
                ?: throw IllegalStateException("أعاد محرك الذكاء الاصطناعي استجابة فارغة.")
            val parsed = parseAiSegmentsJson(rawJson, durationMs)
            if (parsed.isEmpty()) {
                return@withContext VideoAnalysisOutcome.FallbackNeeded(
                    headlineAr = "لم يتم اكتشاف حوار واضح في المسار الصوتي",
                    detailAr = "يمكنك استيراد ملف ترجمة أو كتابة النص يدوياً لدبلجته مباشرة على الفيديو."
                )
            }

            VideoAnalysisOutcome.Success(
                segments = parsed,
                engineUsedLabel = "الذكاء الاصطناعي (Gemini AI)"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI video analysis timed out", e)
            VideoAnalysisOutcome.FallbackNeeded(
                headlineAr = "انتهت مهلة الاتصال بالخادم السحابي",
                detailAr = "يمكنك إعادة المحاولة أو استخدام الدبلجة المجانية المحلية عبر استيراد ترجمة (SRT/VTT) أو الاستماع الصوتي المباشر أو لصق النص أدناه."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI analysis failed, checking free fallback", e)
            val embedded = VideoMediaHelper.extractEmbeddedSubtitles(videoFile)
            if (embedded.isNotEmpty()) {
                val translated = translateSegmentsWithFreeEngines(embedded, "en", targetLanguage, onStatus)
                return@withContext VideoAnalysisOutcome.Success(
                    segments = translated,
                    engineUsedLabel = "الترجمة المجانية المفتوحة (بديل تلقائي)"
                )
            }
            VideoAnalysisOutcome.FallbackNeeded(
                headlineAr = "الخدمة السحابية غير متاحة حالياً على هذا الاتصال",
                detailAr = "قد تكون خدمات جوجل مقيدة في منطقتك أو عبر VPN. يمكنك المتابعة فوراً ومجاناً عبر استيراد ملف ترجمة (SRT/VTT) أو الاستماع الصوتي المباشر أو لصق النص أدناه ليتم ترجمته ودبلجته بالكامل!"
            )
        } finally {
            if (media.isTemporary) {
                runCatching { media.file.delete() }
            }
        }
    }

    /**
     * Translates a list of DubSegments using free on-device ML Kit (if downloaded) or
     * free open-source online engines (Lingva / LibreTranslate / MyMemory) — works without Firebase or Google Play.
     */
    suspend fun translateSegmentsWithFreeEngines(
        segments: List<DubSegment>,
        sourceLangCode: String,
        targetLanguage: DubLanguage,
        onStatus: (String) -> Unit
    ): List<DubSegment> = withContext(Dispatchers.IO) {
        val targetCode = targetLanguage.code
        val output = mutableListOf<DubSegment>()

        segments.forEachIndexed { idx, seg ->
            onStatus("جارٍ ترجمة السطر ${idx + 1} من ${segments.size} مجاناً...")
            val src = seg.originalText.trim()
            if (src.isBlank()) {
                output.add(seg)
                return@forEachIndexed
            }

            // If source is already in target language (e.g., user pasted Arabic text for Arabic dubbing), keep as-is
            val looksArabic = src.count { it in '\u0600'..'\u06FF' } >= (src.length / 3).coerceAtLeast(2)
            if (targetCode == "ar" && looksArabic) {
                output.add(seg.copy(translatedText = src))
                return@forEachIndexed
            }

            val detectedSrc = if (looksArabic) "ar" else sourceLangCode
            val translated = runCatching {
                openSourceTranslator.translate(src, detectedSrc, targetCode)
            }.getOrElse {
                runCatching {
                    offlineTranslator.translate(src, detectedSrc, targetCode)
                }.getOrDefault(src)
            }

            output.add(seg.copy(translatedText = translated.ifBlank { src }))
        }
        output
    }

    private fun parseAiSegmentsJson(jsonString: String, durationMs: Long): List<DubSegment> {
        val root = JSONObject(jsonString)
        val arr = root.optJSONArray("segments") ?: return emptyList()
        val list = mutableListOf<DubSegment>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val start = obj.optLong("startMs", (i * 3000L)).coerceAtLeast(0L)
            val rawEnd = obj.optLong("endMs", start + 3000L)
            val end = rawEnd.coerceAtLeast(start + 600L).let {
                if (durationMs > 0L) it.coerceAtMost(durationMs) else it
            }
            val orig = obj.optString("originalText", "").trim()
            val trans = obj.optString("translatedText", "").trim()
            if (orig.isBlank() && trans.isBlank()) continue
            val speaker = obj.optString("speakerName", "الراوي").trim().ifBlank { "الراوي" }
            val gender = SpeakerGender.fromString(obj.optString("speakerGender", "narrator"))
            list.add(
                DubSegment(
                    id = i + 1,
                    startMs = start,
                    endMs = end,
                    originalText = orig,
                    translatedText = trans.ifBlank { orig },
                    speakerName = speaker,
                    speakerGender = gender
                )
            )
        }
        return list.sortedBy { it.startMs }
    }

    fun close() {
        offlineTranslator.close()
    }
}
