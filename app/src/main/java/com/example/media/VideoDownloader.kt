package com.example.media

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

private const val TAG = "VideoDownloader"

data class DownloadProgress(
    val progress: Float, // 0f..1f or -1f if indeterminate
    val downloadedMb: Float,
    val totalMb: Float
)

class VideoDownloader {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun downloadVideo(
        context: Context,
        rawUrl: String,
        onProgress: (DownloadProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            throw IllegalArgumentException("يرجى إدخال رابط صحيح يبدأ بـ https://")
        }

        val resolvedVideoUrl = resolveDirectVideoUrl(trimmed)
        streamToFile(context, resolvedVideoUrl, onProgress)
    }

    private fun resolveDirectVideoUrl(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("تعذر الوصول للرابط (رمز الخطأ ${response.code}).")
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.startsWith("video/") ||
                contentType.contains("octet-stream") ||
                url.lowercase().substringBefore("?").let {
                    it.endsWith(".mp4") || it.endsWith(".webm") || it.endsWith(".mov") || it.endsWith(".mkv")
                }
            ) {
                return response.request.url.toString()
            }

            if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
                val html = response.body?.string().orEmpty().take(512 * 1024)
                val extracted = extractVideoUrlFromHtml(html, response.request.url.toString())
                if (extracted != null) {
                    Log.d(TAG, "Extracted direct video URL from HTML: $extracted")
                    return extracted
                }
                throw IllegalStateException(
                    "هذه الصفحة لا توفر رابط فيديو مباشر قابل للتنزيل (قد يكون محمياً). استخدم رابط MP4 مباشر أو اختر الفيديو من جهازك."
                )
            }

            return response.request.url.toString()
        }
    }

    private fun extractVideoUrlFromHtml(html: String, baseUrl: String): String? {
        val patterns = listOf(
            Regex("""<meta[^>]+property=["']og:video(?::secure_url|:url)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:video(?::secure_url|:url)?["']""", RegexOption.IGNORE_CASE),
            Regex("""<source[^>]+src=["']([^"']+\.(?:mp4|webm|mov)[^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""(https?://[^\s"'<>\\]+\.mp4(?:\?[^\s"'<>\\]*)?)""", RegexOption.IGNORE_CASE)
        )

        for (pattern in patterns) {
            val match = pattern.find(html)?.groupValues?.getOrNull(1)
                ?.replace("&amp;", "&")
                ?.trim()
            if (!match.isNullOrBlank()) {
                return runCatching { URL(URL(baseUrl), match).toString() }.getOrNull()
            }
        }
        return null
    }

    private suspend fun streamToFile(
        context: Context,
        videoUrl: String,
        onProgress: (DownloadProgress) -> Unit
    ): File {
        val request = Request.Builder()
            .url(videoUrl)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("فشل تنزيل الفيديو (رمز ${response.code}).")
            }
            val body = response.body ?: throw IllegalStateException("لم يتم استلام بيانات الفيديو.")
            val totalBytes = body.contentLength()
            val outFile = File(
                VideoMediaHelper.getStudioVideosDir(context),
                "download_${System.currentTimeMillis()}.mp4"
            )

            try {
                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var downloaded = 0L
                        var lastEmitTime = 0L

                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime >= 120L) {
                                lastEmitTime = now
                                val pct = if (totalBytes > 0L) {
                                    (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    -1f
                                }
                                onProgress(
                                    DownloadProgress(
                                        progress = pct,
                                        downloadedMb = downloaded / (1024f * 1024f),
                                        totalMb = if (totalBytes > 0L) totalBytes / (1024f * 1024f) else 0f
                                    )
                                )
                            }
                        }
                        val finalMb = downloaded / (1024f * 1024f)
                        onProgress(DownloadProgress(1f, finalMb, finalMb))
                    }
                }
            } catch (e: Exception) {
                runCatching { outFile.delete() }
                throw e
            }

            if (outFile.length() < 1024L) {
                runCatching { outFile.delete() }
                throw IllegalStateException("الملف الذي تم تنزيله غير صالح أو فارغ.")
            }

            return outFile
        }
    }
}
