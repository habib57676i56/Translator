package com.example.data

import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

class DubProjectRepository(private val dao: DubProjectDao) {

    fun observeProjects(): Flow<List<DubProjectEntity>> = dao.observeAll()

    suspend fun saveProject(
        existingId: Long?,
        title: String,
        sourceVideoPath: String,
        dubbedVideoPath: String?,
        language: DubLanguage,
        voiceStyle: VoiceStyle,
        originalVolume: Float,
        dubbedVolume: Float,
        durationMs: Long,
        segments: List<DubSegment>
    ): Long {
        val entity = DubProjectEntity(
            id = existingId ?: 0L,
            title = title,
            sourceVideoPath = sourceVideoPath,
            dubbedVideoPath = dubbedVideoPath,
            languageName = language.name,
            voiceStyleName = voiceStyle.name,
            originalVolume = originalVolume,
            dubbedVolume = dubbedVolume,
            durationMs = durationMs,
            segmentsJson = serializeSegments(segments),
            createdAt = System.currentTimeMillis()
        )
        return dao.upsert(entity)
    }

    suspend fun deleteProject(id: Long) {
        dao.deleteById(id)
    }

    companion object {
        fun serializeSegments(segments: List<DubSegment>): String {
            val array = JSONArray()
            segments.forEach { seg ->
                array.put(
                    JSONObject().apply {
                        put("id", seg.id)
                        put("startMs", seg.startMs)
                        put("endMs", seg.endMs)
                        put("originalText", seg.originalText)
                        put("translatedText", seg.translatedText)
                        put("speakerName", seg.speakerName)
                        put("speakerGender", seg.speakerGender.name)
                    }
                )
            }
            return array.toString()
        }

        fun deserializeSegments(json: String): List<DubSegment> {
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).map { idx ->
                    val obj = arr.getJSONObject(idx)
                    DubSegment(
                        id = obj.optInt("id", idx + 1),
                        startMs = obj.optLong("startMs", 0L),
                        endMs = obj.optLong("endMs", 3000L),
                        originalText = obj.optString("originalText", ""),
                        translatedText = obj.optString("translatedText", ""),
                        speakerName = obj.optString("speakerName", "الراوي"),
                        speakerGender = SpeakerGender.fromString(obj.optString("speakerGender", "NARRATOR"))
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}
