package com.example.dictionary

import kotlinx.coroutines.flow.Flow

class DictionaryRepository(private val dao: DictionaryDao) {

    val allEntries: Flow<List<DictionaryEntryEntity>> = dao.getAllEntries()
    val allCollections: Flow<List<TerminologyCollectionEntity>> = dao.getAllCollections()

    suspend fun ensureStarterCollections() {
        val collections = listOf(
            TerminologyCollectionEntity("عام", "مصطلحات عامة وتصحيحات المستخدم"),
            TerminologyCollectionEntity("تعابير وعامية", "العامية والأمثال والتعابير الاصطلاحية (Idioms & Slang)"),
            TerminologyCollectionEntity("تقني وعلمي", "مصطلحات البرمجة والعلوم والهندسة"),
            TerminologyCollectionEntity("طبي", "المصطلحات الطبية والسريرية"),
            TerminologyCollectionEntity("قانوني وسياسي", "المصطلحات القانونية والدبلوماسية"),
            TerminologyCollectionEntity("ألعاب وإنترنت", "اختصارات الإنترنت ومصطلحات الألعاب"),
            TerminologyCollectionEntity("أسماء وأماكن", "أسماء الشخصيات والمنظمات والأماكن")
        )
        dao.insertAllCollections(collections)

        if (dao.getEntryCount() == 0) {
            dao.insertAllEntries(starterEntries())
        }
    }

    suspend fun getActiveEntriesForPair(sourceLang: String, targetLang: String): List<DictionaryEntryEntity> {
        val all = dao.getActiveEntriesSnapshot()
        return all.filter { entry ->
            (entry.sourceLang == "*" || entry.sourceLang.equals(sourceLang, ignoreCase = true)) &&
                (entry.targetLang == "*" || entry.targetLang.equals(targetLang, ignoreCase = true))
        }
    }

    suspend fun saveEntry(entry: DictionaryEntryEntity): Long {
        if (entry.collectionName.isNotBlank()) {
            dao.insertCollection(TerminologyCollectionEntity(name = entry.collectionName))
        }
        return dao.insertEntry(entry)
    }

    suspend fun updateEntry(entry: DictionaryEntryEntity) = dao.updateEntry(entry)

    suspend fun deleteEntry(id: Long) = dao.deleteEntryById(id)

    suspend fun addCollection(name: String, description: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) {
            dao.insertCollection(TerminologyCollectionEntity(trimmed, description.trim()))
        }
    }

    suspend fun deleteCollection(name: String) = dao.deleteCollection(name)

    suspend fun saveUserCorrection(
        sourcePhrase: String,
        correctedTranslation: String,
        sourceLang: String,
        targetLang: String
    ) {
        val cleanSrc = sourcePhrase.trim()
        val cleanDst = correctedTranslation.trim()
        if (cleanSrc.isEmpty() || cleanDst.isEmpty()) return
        dao.insertEntry(
            DictionaryEntryEntity(
                sourceTerm = cleanSrc,
                targetTerm = cleanDst,
                sourceLang = sourceLang,
                targetLang = targetLang,
                collectionName = "عام",
                isUserCorrection = true,
                notes = "تصحيح محفوظ من المحرر"
            )
        )
    }

    private fun starterEntries(): List<DictionaryEntryEntity> = listOf(
        // Idioms & Slang (prevents literal mechanical translations!)
        DictionaryEntryEntity(sourceTerm = "break a leg", targetTerm = "بالتوفيق", collectionName = "تعابير وعامية"),
        DictionaryEntryEntity(sourceTerm = "piece of cake", targetTerm = "أمر في غاية السهولة", collectionName = "تعابير وعامية"),
        DictionaryEntryEntity(sourceTerm = "under the weather", targetTerm = "متوعك قليلاً", collectionName = "تعابير وعامية"),
        DictionaryEntryEntity(sourceTerm = "spill the beans", targetTerm = "يفشي السر", collectionName = "تعابير وعامية"),
        DictionaryEntryEntity(sourceTerm = "cut to the chase", targetTerm = "ادخل في صلب الموضوع", collectionName = "تعابير وعامية"),
        DictionaryEntryEntity(sourceTerm = "no cap", targetTerm = "بلا مبالغة", collectionName = "تعابير وعامية"),
        DictionaryEntryEntity(sourceTerm = "on the same page", targetTerm = "متفقون في الرأي", collectionName = "تعابير وعامية"),
        DictionaryEntryEntity(sourceTerm = "bite the bullet", targetTerm = "يتحمل الصعاب", collectionName = "تعابير وعامية"),
        // Technical & Scientific
        DictionaryEntryEntity(sourceTerm = "machine learning", targetTerm = "تعلّم الآلة", collectionName = "تقني وعلمي"),
        DictionaryEntryEntity(sourceTerm = "neural network", targetTerm = "الشبكة العصبية", collectionName = "تقني وعلمي"),
        DictionaryEntryEntity(sourceTerm = "open source", targetTerm = "مفتوح المصدر", collectionName = "تقني وعلمي"),
        DictionaryEntryEntity(sourceTerm = "quantum entanglement", targetTerm = "التشابك الكمومي", collectionName = "تقني وعلمي"),
        DictionaryEntryEntity(sourceTerm = "frame rate", targetTerm = "معدل الإطارات", collectionName = "تقني وعلمي"),
        // Medical
        DictionaryEntryEntity(sourceTerm = "myocardial infarction", targetTerm = "احتشاء عضلة القلب", collectionName = "طبي"),
        DictionaryEntryEntity(sourceTerm = "blood pressure", targetTerm = "ضغط الدم", collectionName = "طبي"),
        DictionaryEntryEntity(sourceTerm = "intensive care unit", targetTerm = "وحدة العناية المركزة", collectionName = "طبي"),
        DictionaryEntryEntity(sourceTerm = "CPR", targetTerm = "الإنعاش القلبي الرئوي", collectionName = "طبي", caseSensitive = true),
        // Legal & Political
        DictionaryEntryEntity(sourceTerm = "beyond a reasonable doubt", targetTerm = "بما لا يدع مجالاً للشك المعقول", collectionName = "قانوني وسياسي"),
        DictionaryEntryEntity(sourceTerm = "habeas corpus", targetTerm = "أمر المثول أمام القضاء", collectionName = "قانوني وسياسي"),
        DictionaryEntryEntity(sourceTerm = "ceasefire", targetTerm = "وقف إطلاق النار", collectionName = "قانوني وسياسي"),
        // Gaming & Internet Acronyms
        DictionaryEntryEntity(sourceTerm = "GG", targetTerm = "لعب رائع", collectionName = "ألعاب وإنترنت", caseSensitive = true),
        DictionaryEntryEntity(sourceTerm = "AFK", targetTerm = "بعيد عن الجهاز", collectionName = "ألعاب وإنترنت", caseSensitive = true),
        DictionaryEntryEntity(sourceTerm = "BRB", targetTerm = "سأعود حالاً", collectionName = "ألعاب وإنترنت", caseSensitive = true),
        DictionaryEntryEntity(sourceTerm = "FYI", targetTerm = "للعلم فقط", collectionName = "ألعاب وإنترنت", caseSensitive = true),
        DictionaryEntryEntity(sourceTerm = "ASAP", targetTerm = "في أقرب وقت ممكن", collectionName = "ألعاب وإنترنت", caseSensitive = true),
        DictionaryEntryEntity(sourceTerm = "boss fight", targetTerm = "معركة الزعيم", collectionName = "ألعاب وإنترنت"),
        DictionaryEntryEntity(sourceTerm = "respawn", targetTerm = "إعادة الظهور", collectionName = "ألعاب وإنترنت")
    )
}
