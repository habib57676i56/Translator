package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "dub_projects")
data class DubProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val sourceVideoPath: String,
    val dubbedVideoPath: String? = null,
    val durationMs: Long = 0L,
    val sourceLanguage: String = "تلقائي",
    val targetLanguageCode: String = DubLanguage.ARABIC_FUSHA.code,
    val summary: String = "",
    val segmentsJson: String = "[]",
    val originalVolume: Float = 0.2f,
    val dubbedVolume: Float = 1.0f,
    val voiceStyleName: String = VoiceStyle.AUTO_MULTI_SPEAKER.name,
    val createdAt: Long = System.currentTimeMillis()
) {
    val isDubbed: Boolean
        get() = !dubbedVideoPath.isNullOrBlank()
}
