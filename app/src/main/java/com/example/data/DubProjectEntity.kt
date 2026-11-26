package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "dub_projects")
data class DubProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val sourceVideoPath: String,
    val dubbedVideoPath: String? = null,
    val languageName: String = DubLanguage.ARABIC_MSA.name,
    val voiceStyleName: String = VoiceStyle.AUTO_MULTI.name,
    val originalVolume: Float = 0.12f,
    val dubbedVolume: Float = 1.0f,
    val durationMs: Long = 0L,
    val segmentsJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis()
)
