package com.example.media

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

private const val TAG = "VideoDownloader"

data class DownloadedVideoResult(
    val file: File,
    val title: String,
    val sizeBytes: Long
)

class VideoDownloader {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    suspend fun downloadVideoFromUrl(
        context: Context,
        rawUrl: String,
        onProgress: (progress: Float, statusText: String) -> Unit
    ): DownloadedVideoResult = withContext(Dispatchers.IO) {
        val cleanedUrl = rawUrl.trim()
        require(cleanedUrl.startsWith("http://") || cleanedUrl.startsWith("https://")) {
            "يرجى إدخال رابط يبدأ بـ https:// أو http://"
        }

        onProgress(0.05f, "جارٍ فحص الرابط واستخراج مصدر الفيديو...")
        val directUrl = resolveDirectMediaUrl(cleanedUrl)

        onProgress(0.12f, "جارٍ الاتصال وبدء التنزيل...")
        val req = Request.Builder()
            .url(directUrl)
            .header("User-Agent", USER_AGENT)
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("فشل التنزيل (رمز الاستجابة ${resp.code}). تأكد أن الرابط مباشر وعام.")
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/html")) {
                throw IllegalStateException("هذا الرابط يفتح صفحة محمية ولا يحتوي رابط فيديو مباشر (MP4/WEBM).")
            }

            val body = resp.body ?: throw IllegalStateException("استجابة التنزيل فارغة.")
            val totalBytes = body.contentLength()
            val ext = when {
                contentType.contains("webm") || directUrl.contains(".webm", ignoreCase = true) -> "webm"
                contentType.contains("matroska") || directUrl.contains(".mkv", ignoreCase = true) -> "mkv"
                else -> "mp4"
            }
            val urlTitle = runCatching {
                URI(directUrl).path.substringAfterLast('/').substringBeforeLast('.')
            }.getOrNull().orEmpty().replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "").take(40)
            val title = urlTitle.ifBlank { "SadaDub_${System.currentTimeMillis() % 100000}" }

            val outDir = File(context.filesDir, "downloads").apply { mkdirs() }
            val outFile = File(outDir, "${title}_${System.currentTimeMillis() % 10000}.$ext")

            body.byteStream().use { input ->
                outFile.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var downloaded = 0L
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        coroutineContext.ensureActive()
                        output.write(buffer, 0, read)
                        downloaded += read
                        val mb = downloaded / (1024f * 1024f)
                        if (totalBytes > 0) {
                            val pct = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0.12f, 0.99f)
                            val totalMb = totalBytes / (1024f * 1024f)
                            onProgress(pct, String.format("جارٍ التنزيل %.1f / %.1f MB", mb, totalMb))
                        } else {
                            onProgress(0.5f, String.format("جارٍ التنزيل %.1f MB...", mb))
                        }
                    }
                }
            }

            onProgress(1f, "اكتمل تنزيل الفيديو بنجاح!")
            DownloadedVideoResult(outFile, title, outFile.length())
        }
    }

    private fun resolveDirectMediaUrl(url: String): String {
        val lower = url.lowercase()
        if (lower.contains(".mp4") || lower.contains(".webm") || lower.contains(".mkv") || lower.contains(".mov")) {
            return url
        }
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.startsWith("video/") || ct.contains("octet-stream")) {
                    return@use resp.request.url.toString()
                }
                val html = resp.body?.string().orEmpty().take(400_000)
                val patterns = listOf(
                    Regex("""<meta[^>]+property=["']og:video(?::secure_url|:url)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                    Regex("""<source[^>]+src=["']([^"']+\.(?:mp4|webm)[^"']*)["']""", RegexOption.IGNORE_CASE),
                    Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                    Regex("""https?://[^\s"'<>\\]+\.(?:mp4|webm)(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE)
                )
                for (regex in patterns) {
                    val found = regex.find(html)?.groupValues?.lastOrNull()?.replace("&amp;", "&")
                    if (!found.isNullOrBlank()) {
                        return@use resolveRelativeUrl(url, found)
                    }
                }
                url
            }
        }.getOrElse { e ->
            Log.w(TAG, "URL inspection fallback", e)
            url
        }
    }

    private fun resolveRelativeUrl(baseUrl: String, candidate: String): String {
        return when {
            candidate.startsWith("http://") || candidate.startsWith("https://") -> candidate
            candidate.startsWith("//") -> "https:$candidate"
            else -> runCatching { URI(baseUrl).resolve(candidate).toString() }.getOrDefault(candidate)
        }
    }
}
