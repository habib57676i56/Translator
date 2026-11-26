package com.example.dictionary

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "dictionary_entries")
data class DictionaryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceTerm: String,
    val targetTerm: String,
    val sourceLang: String = "en",
    val targetLang: String = "ar",
    val collectionName: String = "عام",
    val caseSensitive: Boolean = false,
    val isUserCorrection: Boolean = false,
    val enabled: Boolean = true,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "terminology_collections")
data class TerminologyCollectionEntity(
    @PrimaryKey val name: String,
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
