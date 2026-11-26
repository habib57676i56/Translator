package com.example.ai

import android.util.Log
import com.example.data.DubLanguage
import com.example.data.DubSegment
import com.example.data.TranslationResult
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "VideoTranslationService"
private const val MAX_INLINE_BYTES = 18 * 1024 * 1024 // Stay safely under Gemini 20MB inline limit

class VideoTranslationService {

    private val dubbingSchema: Schema = Schema.obj(
        properties = mapOf(
            "detectedLanguage" to Schema.string(
                description = "Detected original spoken language name in Arabic (e.g. الإنجليزية، التركية، الفرنسية)"
            ),
            "videoSummary" to Schema.string(
                description = "A concise 1-2 sentence summary of the video's content in Arabic"
            ),
            "segments" to Schema.array(
                description = "Ordered list of spoken dialogue segments with accurate start/end timestamps in milliseconds for synchronized dubbing",
                items = Schema.obj(
                    properties = mapOf(
                        "startMs" to Schema.integer(description = "Segment start time in milliseconds"),
                        "endMs" to Schema.integer(description = "Segment end time in milliseconds"),
                        "speaker" to Schema.string(description = "Short speaker label in Arabic e.g. المتحدث 1 or الراوية"),
                        "speakerGender" to Schema.enumeration(
                            values = listOf("male", "female"),
                            description = "Estimated vocal gender of the speaker for voice casting"
                        ),
                        "emotion" to Schema.enumeration(
                            values = listOf("neutral", "excited", "calm", "dramatic", "cheerful"),
                            description = "Vocal tone of the line"
                        ),
                        "originalText" to Schema.string(description = "Accurate transcription of the spoken line in its original language"),
                        "translatedText" to Schema.string(description = "Natural, concise dubbing translation timed to fit the segment duration")
                    )
                )
            )
        )
    )

    private val model by lazy {
        val config = generationConfig {
            responseMimeType = "application/json"
            responseSchema = dubbingSchema
            temperature = 0.25f
        }
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = config
        )
    }

    suspend fun transcribeAndTranslateMedia(
        mediaBytes: ByteArray,
        mimeType: String,
        videoDurationMs: Long,
        targetLanguage: DubLanguage
    ): TranslationResult {
        if (mediaBytes.isEmpty()) {
            throw IllegalArgumentException("ملف الصوت المستخرج فارغ ولا يمكن تحليله.")
        }
        if (mediaBytes.size > MAX_INLINE_BYTES) {
            throw IllegalArgumentException(
                "حجم مسار الصوت (${mediaBytes.size / (1024 * 1024)} MB) يتجاوز الحد المسموح (18 MB). جرّب فيديو أقصر."
            )
        }

        val durationSec = (videoDurationMs / 1000L).coerceAtLeast(1L)
        val prompt = """
            You are an elite film and video localization & dubbing director.
            Carefully listen to the attached media track (total duration: ${durationSec} seconds / ${videoDurationMs} ms).
            
            Your tasks:
            1. Detect the spoken language and identify distinct speakers (including speakerGender: male or female).
            2. Transcribe every spoken sentence accurately with precise non-overlapping timestamps (`startMs` and `endMs` within 0..${videoDurationMs}).
            3. Translate each line into: ${targetLanguage.promptInstruction}.
            4. CRITICAL FOR DUBBING SYNC: Make each `translatedText` natural, expressive, and roughly the same spoken syllable length as the original segment so a voice actor / TTS engine can speak it cleanly within `startMs` to `endMs` without rushing.
            5. Never invent dialogue during pure music/silence. If the video has no clear speech at all, return an empty `segments` array and note that in `videoSummary`.
        """.trimIndent()

        return try {
            val response = withTimeout(60_000L) {
                model.generateContent(
                    content {
                        inlineData(mediaBytes, mimeType)
                        text(prompt)
                    }
                )
            }
            val rawJson = response.text?.trim()
                ?: throw IllegalStateException("لم يُرجع نموذج الذكاء الاصطناعي أي استجابة.")
            parseTranslationResponse(rawJson, videoDurationMs)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Translation timed out", e)
            throw IllegalStateException("انتهت مهلة تحليل الفيديو (60 ثانية). تحقق من الاتصال أو جرّب مقطعاً أقصر.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI video translation failed", e)
            throw IllegalStateException(
                "تعذر تحليل وترجمة الفيديو عبر الذكاء الاصطناعي: ${e.localizedMessage ?: "خطأ غير متوقع"}"
            )
        }
    }

    suspend fun retranslateSegments(
        existingSegments: List<DubSegment>,
        videoDurationMs: Long,
        targetLanguage: DubLanguage
    ): TranslationResult {
        val scriptBlock = existingSegments.joinToString("\n") { seg ->
            "[${seg.startMs}-${seg.endMs} | ${seg.speaker} | ${seg.speakerGender}] ${seg.originalText}"
        }
        val prompt = """
            You are a professional dubbing script adapter.
            Re-translate the following timestamped video script into: ${targetLanguage.promptInstruction}.
            Keep the exact `startMs`, `endMs`, `speaker`, `speakerGender`, and `originalText`, and produce natural, lip-sync-friendly `translatedText` matching the timing.
            
            Script:
            $scriptBlock
        """.trimIndent()

        return try {
            val response = withTimeout(60_000L) {
                model.generateContent(prompt)
            }
            val rawJson = response.text?.trim()
                ?: throw IllegalStateException("لم يُرجع نموذج الذكاء الاصطناعي أي نص.")
            parseTranslationResponse(rawJson, videoDurationMs)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Re-translation timed out", e)
            throw IllegalStateException("انتهت مهلة إعادة الترجمة. حاول مجدداً.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Re-translation failed", e)
            throw IllegalStateException("فشل تحديث الترجمة: ${e.localizedMessage ?: "خطأ غير معروف"}")
        }
    }

    private fun parseTranslationResponse(rawJson: String, videoDurationMs: Long): TranslationResult {
        val root = JSONObject(rawJson)
        val detectedLang = root.optString("detectedLanguage", "غير محدد")
        val summary = root.optString("videoSummary", "")
        val segmentsArr = root.optJSONArray("segments")
        val parsed = mutableListOf<DubSegment>()

        if (segmentsArr != null) {
            for (i in 0 until segmentsArr.length()) {
                val obj = segmentsArr.getJSONObject(i)
                val rawStart = obj.optLong("startMs", 0L).coerceAtLeast(0L)
                val rawEnd = obj.optLong("endMs", rawStart + 2500L)
                val clampedEnd = if (videoDurationMs > 0L) {
                    rawEnd.coerceIn(rawStart + 400L, videoDurationMs.coerceAtLeast(rawStart + 400L))
                } else {
                    rawEnd.coerceAtLeast(rawStart + 400L)
                }
                val translated = obj.optString("translatedText", "").trim()
                val original = obj.optString("originalText", "").trim()
                if (translated.isNotEmpty() || original.isNotEmpty()) {
                    parsed.add(
                        DubSegment(
                            id = i + 1,
                            startMs = rawStart,
                            endMs = clampedEnd,
                            speaker = obj.optString("speaker", "المتحدث 1"),
                            speakerGender = obj.optString("speakerGender", "male"),
                            emotion = obj.optString("emotion", "neutral"),
                            originalText = original,
                            translatedText = translated.ifEmpty { original }
                        )
                    )
                }
            }
        }

        val sorted = parsed.sortedBy { it.startMs }.mapIndexed { idx, seg -> seg.copy(id = idx + 1) }
        return TranslationResult(
            detectedLanguage = detectedLang,
            summary = summary,
            segments = sorted
        )
    }
}
