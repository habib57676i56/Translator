package com.example.translation

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

private const val TAG = "OpenSourceTranslator"

/**
 * Free, open-source, zero-API-key HTTP translation client (NO Gemini, NO OpenAI, NO paid APIs).
 * Supports custom/self-hosted LibreTranslate servers and falls back to open MyMemory/Lingva endpoints
 * (essential for languages without ML Kit offline packs such as Uzbek).
 */
class OpenSourceOnlineTranslator(
    private val customLibreTranslateUrlProvider: () -> String = { "" }
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String
    ): String = withContext(Dispatchers.IO) {
        if (text.isBlank() || sourceLang.equals(targetLang, ignoreCase = true)) {
            return@withContext text
        }

        val customUrl = customLibreTranslateUrlProvider().trim().trimEnd('/')
        if (customUrl.startsWith("http://") || customUrl.startsWith("https://")) {
            val libre = runCatching { translateViaLibreTranslate(customUrl, text, sourceLang, targetLang) }.getOrNull()
            if (!libre.isNullOrBlank()) return@withContext libre
        }

        // Try open-source Lingva public bridge
        val lingva = runCatching { translateViaLingva(text, sourceLang, targetLang) }.getOrNull()
        if (!lingva.isNullOrBlank()) return@withContext lingva

        // Try free MyMemory Open Translation Memory API (supports Uzbek & 100+ pairs, no API key)
        val myMemory = runCatching { translateViaMyMemory(text, sourceLang, targetLang) }.getOrNull()
        if (!myMemory.isNullOrBlank()) return@withContext myMemory

        throw IllegalStateException(
            "تعذر الاتصال بخدمة الترجمة مفتوحة المصدر. تحقّق من الاتصال أو قم بتنزيل حزمة اللغة للترجمة أوفلاين."
        )
    }

    private fun translateViaLibreTranslate(
        baseUrl: String,
        text: String,
        sourceLang: String,
        targetLang: String
    ): String? {
        val endpoint = if (baseUrl.endsWith("/translate")) baseUrl else "$baseUrl/translate"
        val bodyJson = JSONObject().apply {
            put("q", text)
            put("source", sourceLang)
            put("target", targetLang)
            put("format", "text")
        }
        val req = Request.Builder()
            .url(endpoint)
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string().orEmpty()
            return JSONObject(raw).optString("translatedText").takeIf { it.isNotBlank() }
        }
    }

    private fun translateViaLingva(
        text: String,
        sourceLang: String,
        targetLang: String
    ): String? {
        val encoded = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        val url = "https://lingva.ml/api/v1/$sourceLang/$targetLang/$encoded"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string().orEmpty()
            return JSONObject(raw).optString("translation").takeIf { it.isNotBlank() }
        }
    }

    private fun translateViaMyMemory(
        text: String,
        sourceLang: String,
        targetLang: String
    ): String? {
        val encoded = URLEncoder.encode(text, "UTF-8")
        val pair = URLEncoder.encode("$sourceLang|$targetLang", "UTF-8")
        val url = "https://api.mymemory.translated.net/get?q=$encoded&langpair=$pair"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string().orEmpty()
            val root = JSONObject(raw)
            val status = root.optInt("responseStatus", 0)
            if (status != 200) {
                Log.w(TAG, "MyMemory non-200 status: $status")
                return null
            }
            val translated = root.optJSONObject("responseData")?.optString("translatedText").orEmpty()
            return translated.takeIf { it.isNotBlank() && !it.startsWith("MYMEMORY WARNING", ignoreCase = true) }
        }
    }
}
