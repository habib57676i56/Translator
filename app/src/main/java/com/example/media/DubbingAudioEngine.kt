package com.example.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.DubLanguage
import com.example.data.DubSegment
import com.example.data.SpeakerGender
import com.example.data.VoiceStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh

private const val TAG = "DubbingAudioEngine"
private const val TARGET_SAMPLE_RATE = 44100
private const val TARGET_CHANNELS = 1

class DubbingAudioEngine(private val context: Context) {

    @Volatile
    private var tts: TextToSpeech? = null

    private suspend fun ensureTts(): TextToSpeech = withContext(Dispatchers.Main) {
        tts?.let { return@withContext it }
        suspendCancellableCoroutine { cont ->
            var engineRef: TextToSpeech? = null
            engineRef = TextToSpeech(context.applicationContext) { status ->
                val instance = engineRef
                if (status == TextToSpeech.SUCCESS && instance != null) {
                    tts = instance
                    if (cont.isActive) cont.resume(instance)
                } else {
                    if (cont.isActive) {
                        cont.cancel(IllegalStateException("تعذر تهيئة محرك النطق الصوتي (TTS) على الجهاز."))
                    }
                }
            }
        }
    }

    suspend fun previewSegment(
        segment: DubSegment,
        language: DubLanguage,
        voiceStyle: VoiceStyle
    ) {
        val text = segment.translatedText.ifBlank { segment.originalText }.trim()
        if (text.isEmpty()) return
        val engine = ensureTts()
        withContext(Dispatchers.Main) {
            configureVoice(engine, language, voiceStyle, segment.speakerGender)
            engine.stop()
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "preview_${segment.id}")
            }
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, "preview_${segment.id}")
        }
    }

    fun stopPreview() {
        runCatching { tts?.stop() }
    }

    /**
     * Synthesizes every DubSegment using multi-voice TTS, decodes original video audio,
     * applies smooth Auto-Ducking, encodes to AAC, and muxes a crisp dubbed MP4 file.
     */
    suspend fun renderDubbedVideo(
        sourceVideo: File,
        segments: List<DubSegment>,
        durationMs: Long,
        language: DubLanguage,
        voiceStyle: VoiceStyle,
        originalVolume: Float,
        dubbedVolume: Float,
        onProgress: (Float, String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val engine = ensureTts()
        val effectiveDurationMs = durationMs.coerceAtLeast(
            (segments.maxOfOrNull { it.endMs } ?: 5000L) + 1000L
        )
        // Cap PCM master buffer cleanly for long videos (up to ~12 minutes at 44.1kHz mono = ~63MB short array -> use 22050Hz if > 5 min)
        val sampleRate = if (effectiveDurationMs > 300_000L) 22050 else TARGET_SAMPLE_RATE
        val totalSamples = ((effectiveDurationMs * sampleRate) / 1000L).toInt().coerceAtLeast(sampleRate)

        onProgress(0.08f, "جارٍ توليد أصوات الدبلجة المتزامنة...")
        val tempDir = File(context.cacheDir, "dub_tts_${System.currentTimeMillis()}").apply { mkdirs() }
        val dubFloatBuffer = FloatArray(totalSamples)
        val speechMask = BooleanArray(totalSamples)

        try {
            // 1. Synthesize each translated segment to WAV and place on exact timeline
            segments.forEachIndexed { idx, seg ->
                coroutineContext.ensureActive()
                val text = seg.translatedText.ifBlank { seg.originalText }.trim()
                if (text.isEmpty()) return@forEachIndexed

                val pct = 0.08f + (0.42f * (idx.toFloat() / segments.size.coerceAtLeast(1)))
                onProgress(pct, "جارٍ نطق المقطع ${idx + 1} من ${segments.size} (${seg.speakerName})...")

                val wavFile = File(tempDir, "seg_${seg.id}.wav")
                val slotMs = (seg.endMs - seg.startMs).coerceAtLeast(800L)
                val synthesized = synthesizeSegmentToWav(engine, text, wavFile, language, voiceStyle, seg.speakerGender, 1.0f)
                if (synthesized && wavFile.exists() && wavFile.length() > 44) {
                    var pcm = readWavToFloatMono(wavFile, sampleRate)
                    // If TTS audio is much longer than the segment slot, re-synthesize slightly faster to preserve sync
                    val spokenMs = (pcm.size * 1000L) / sampleRate
                    if (spokenMs > slotMs * 1.35 && text.length > 15) {
                        val speedBoost = (spokenMs.toFloat() / slotMs.toFloat()).coerceIn(1.08f, 1.35f)
                        val fastWav = File(tempDir, "seg_${seg.id}_fast.wav")
                        if (synthesizeSegmentToWav(engine, text, fastWav, language, voiceStyle, seg.speakerGender, speedBoost) &&
                            fastWav.exists() && fastWav.length() > 44
                        ) {
                            pcm = readWavToFloatMono(fastWav, sampleRate)
                        }
                    }

                    val startSample = ((seg.startMs * sampleRate) / 1000L).toInt().coerceIn(0, totalSamples - 1)
                    val copyLen = min(pcm.size, totalSamples - startSample)
                    for (i in 0 until copyLen) {
                        val pos = startSample + i
                        dubFloatBuffer[pos] = (dubFloatBuffer[pos] + pcm[i]).coerceIn(-1.2f, 1.2f)
                        if (abs(pcm[i]) > 0.008f) {
                            speechMask[pos] = true
                        }
                    }
                }
            }

            // 2. Decode original video background audio
            onProgress(0.55f, "جارٍ معالجة صوت الفيديو الأصلي وتطبيق Auto-Ducking...")
            val originalPcm = decodeOriginalAudioToFloat(sourceVideo, sampleRate, totalSamples)

            // 3. Mix original audio + dubbed voice with smooth 120ms Auto-Ducking envelope
            val mixedPcm = ShortArray(totalSamples)
            val duckGain = originalVolume.coerceIn(0f, 1f)
            val idleGain = max(duckGain, min(0.85f, originalVolume * 2.5f + 0.35f)).let {
                if (originalVolume <= 0.01f) 0f else it
            }
            val voiceGain = dubbedVolume.coerceIn(0f, 1.6f)
            val attackStep = 1f / (sampleRate * 0.08f)
            val releaseStep = 1f / (sampleRate * 0.22f)
            var currentBgGain = idleGain

            // Expand speech mask slightly so ducking stays smooth between words inside a sentence
            val holdWindow = (sampleRate * 0.28f).toInt()
            var holdCounter = 0

            for (i in 0 until totalSamples) {
                if (speechMask[i]) {
                    holdCounter = holdWindow
                } else if (holdCounter > 0) {
                    holdCounter--
                }
                val targetBg = if (holdCounter > 0) duckGain else idleGain
                currentBgGain = if (currentBgGain > targetBg) {
                    max(targetBg, currentBgGain - attackStep)
                } else {
                    min(targetBg, currentBgGain + releaseStep)
                }

                val bgSample = if (i < originalPcm.size) originalPcm[i] * currentBgGain else 0f
                val voiceSample = dubFloatBuffer[i] * voiceGain
                val combined = tanh((bgSample + voiceSample).toDouble()).toFloat()
                mixedPcm[i] = (combined * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            }

            // 4. Encode mixed PCM to AAC and mux with original video track
            onProgress(0.76f, "جارٍ دمج الدبلجة مع الفيديو بدقة عالية...")
            val outDir = File(context.filesDir, "dubbed").apply { mkdirs() }
            val outMp4 = File(outDir, "SadaDub_${System.currentTimeMillis()}.mp4")
            encodeAndMuxVideo(sourceVideo, mixedPcm, sampleRate, outMp4) { p ->
                onProgress(0.76f + (0.22f * p), "جارٍ تصدير الفيديو المدبلج...")
            }

            onProgress(1f, "اكتملت الدبلجة الاحترافية بنجاح!")
            outMp4
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    private fun configureVoice(
        engine: TextToSpeech,
        language: DubLanguage,
        style: VoiceStyle,
        gender: SpeakerGender,
        speedMultiplier: Float = 1.0f
    ) {
        val locale = language.toLocale()
        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(java.util.Locale.forLanguageTag(language.code))
        }

        val genderPitchShift = when {
            style != VoiceStyle.AUTO_MULTI -> 0f
            gender == SpeakerGender.FEMALE -> 0.16f
            gender == SpeakerGender.MALE -> -0.10f
            else -> 0.0f
        }

        val pitch = (style.basePitch + genderPitchShift).coerceIn(0.65f, 1.45f)
        val speed = (style.baseSpeed * speedMultiplier).coerceIn(0.75f, 1.45f)
        engine.setPitch(pitch)
        engine.setSpeechRate(speed)

        // Pick a matching gender voice if the device TTS engine exposes multiple voices for the language
        runCatching {
            val voices = engine.voices.orEmpty().filter {
                it.locale.language.equals(language.code, ignoreCase = true) && !it.isNetworkConnectionRequired
            }
            if (voices.size > 1 && style == VoiceStyle.AUTO_MULTI) {
                val chosen = when (gender) {
                    SpeakerGender.FEMALE -> voices.firstOrNull {
                        it.name.contains("female", true) || it.name.contains("-f-", true) || it.name.endsWith("a")
                    } ?: voices.last()
                    SpeakerGender.MALE -> voices.firstOrNull {
                        it.name.contains("male", true) || it.name.contains("-m-", true) || it.name.endsWith("b")
                    } ?: voices.first()
                    SpeakerGender.NARRATOR -> voices.first()
                }
                engine.voice = chosen
            }
        }
    }

    private suspend fun synthesizeSegmentToWav(
        engine: TextToSpeech,
        text: String,
        outFile: File,
        language: DubLanguage,
        style: VoiceStyle,
        gender: SpeakerGender,
        speedMultiplier: Float
    ): Boolean = suspendCancellableCoroutine { cont ->
        val utteranceId = "utt_${System.nanoTime()}"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                if (id == utteranceId && cont.isActive) cont.resume(true)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId && cont.isActive) cont.resume(false)
            }
            override fun onError(id: String?, errorCode: Int) {
                if (id == utteranceId && cont.isActive) cont.resume(false)
            }
        })

        configureVoice(engine, language, style, gender, speedMultiplier)
        val res = engine.synthesizeToFile(text, Bundle(), outFile, utteranceId)
        if (res != TextToSpeech.SUCCESS && cont.isActive) {
            cont.resume(false)
        }
    }

    private fun readWavToFloatMono(wavFile: File, targetRate: Int): FloatArray {
        val bytes = wavFile.readBytes()
        if (bytes.size < 44) return FloatArray(0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        // Locate "fmt " and "data" chunks safely
        var sampleRate = 22050
        var channels = 1
        var bitsPerSample = 16
        var dataOffset = 44
        var dataSize = bytes.size - 44

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(pos + 4)
            if (chunkId == "fmt " && pos + 24 <= bytes.size) {
                channels = bb.getShort(pos + 10).toInt().coerceAtLeast(1)
                sampleRate = bb.getInt(pos + 12).coerceAtLeast(8000)
                bitsPerSample = bb.getShort(pos + 22).toInt().coerceAtLeast(8)
            } else if (chunkId == "data") {
                dataOffset = pos + 8
                dataSize = min(chunkSize, bytes.size - dataOffset)
                break
            }
            pos += 8 + chunkSize + (chunkSize and 1)
        }

        if (bitsPerSample != 16 || dataSize <= 0) return FloatArray(0)
        val frameCount = dataSize / (2 * channels)
        val monoSrc = FloatArray(frameCount)
        var idx = dataOffset
        for (f in 0 until frameCount) {
            var sum = 0f
            for (c in 0 until channels) {
                if (idx + 1 < bytes.size) {
                    sum += bb.getShort(idx) / 32768f
                    idx += 2
                }
            }
            monoSrc[f] = sum / channels
        }

        return resampleLinear(monoSrc, sampleRate, targetRate)
    }

    private fun decodeOriginalAudioToFloat(
        videoFile: File,
        targetRate: Int,
        maxSamples: Int
    ): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(videoFile.absolutePath)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrack = i
                    format = fmt
                    break
                }
            }
            if (audioTrack < 0 || format == null) return FloatArray(0)
            extractor.selectTrack(audioTrack)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return FloatArray(0)
            var srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val pcmOut = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxRawBytes = (maxSamples.toLong() * srcRate / targetRate) * srcChannels * 2L + 1_000_000L

            while (!outputDone && pcmOut.size() < maxRawBytes) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            val chunk = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.get(chunk)
                            pcmOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }

            val rawBytes = pcmOut.toByteArray()
            val bb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
            val frames = rawBytes.size / (2 * srcChannels)
            val mono = FloatArray(frames)
            var p = 0
            for (f in 0 until frames) {
                var sum = 0f
                for (c in 0 until srcChannels) {
                    if (p + 1 < rawBytes.size) {
                        sum += bb.getShort(p) / 32768f
                        p += 2
                    }
                }
                mono[f] = sum / srcChannels
            }
            return resampleLinear(mono, srcRate, targetRate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Original audio decode skipped: ${e.message}")
            return FloatArray(0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun encodeAndMuxVideo(
        sourceVideo: File,
        mixedPcm: ShortArray,
        sampleRate: Int,
        outputMp4: File,
        onProgress: (Float) -> Unit
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var encoder: MediaCodec? = null
        try {
            extractor.setDataSource(sourceVideo.absolutePath)
            var videoTrackIndex = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    videoTrackIndex = i
                    videoFormat = fmt
                    break
                }
            }
            require(videoTrackIndex >= 0 && videoFormat != null) { "لم يتم العثور على مسار فيديو صالح." }

            // Configure AAC audio encoder
            val audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                TARGET_CHANNELS
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val rotation = if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                videoFormat.getInteger(MediaFormat.KEY_ROTATION)
            } else 0
            if (rotation in listOf(0, 90, 180, 270)) {
                muxer.setOrientationHint(rotation)
            }

            val muxVideoTrack = muxer.addTrack(videoFormat)
            var muxAudioTrack = -1
            var muxerStarted = false

            // Encode PCM -> AAC while feeding encoder and waiting for INFO_OUTPUT_FORMAT_CHANGED
            val pcmBytes = ByteArray(mixedPcm.size * 2)
            ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(mixedPcm)

            val pendingAudioSamples = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()
            var pcmCursor = 0
            var inputDone = false
            var outputDone = false
            val encInfo = MediaCodec.BufferInfo()
            var totalSamplesFed = 0L

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val remaining = pcmBytes.size - pcmCursor
                            if (remaining <= 0) {
                                encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val toWrite = min(remaining, inBuf.capacity())
                                inBuf.put(pcmBytes, pcmCursor, toWrite)
                                val ptsUs = (totalSamplesFed * 1_000_000L) / sampleRate
                                encoder.queueInputBuffer(inIdx, 0, toWrite, ptsUs, 0)
                                pcmCursor += toWrite
                                totalSamplesFed += (toWrite / 2)
                                onProgress((pcmCursor.toFloat() / pcmBytes.size.coerceAtLeast(1)) * 0.5f)
                            }
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(encInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            muxAudioTrack = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                            for ((bytes, info) in pendingAudioSamples) {
                                muxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(bytes), info)
                            }
                            pendingAudioSamples.clear()
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if (outBuf != null && encInfo.size > 0 && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val data = ByteArray(encInfo.size)
                            outBuf.position(encInfo.offset)
                            outBuf.limit(encInfo.offset + encInfo.size)
                            outBuf.get(data)
                            val copyInfo = MediaCodec.BufferInfo().apply {
                                set(0, data.size, encInfo.presentationTimeUs, encInfo.flags)
                            }
                            if (muxerStarted) {
                                muxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(data), copyInfo)
                            } else {
                                pendingAudioSamples.add(data to copyInfo)
                            }
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (!muxerStarted) {
                muxAudioTrack = muxer.addTrack(encoder.outputFormat)
                muxer.start()
                muxerStarted = true
            }

            // Copy original video track losslessly into the muxer
            extractor.selectTrack(videoTrackIndex)
            val maxBufSize = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(512 * 1024)
            } else {
                1024 * 1024
            }
            val videoBuf = ByteBuffer.allocate(maxBufSize)
            val vInfo = MediaCodec.BufferInfo()
            while (true) {
                val sampleSize = extractor.readSampleData(videoBuf, 0)
                if (sampleSize < 0) break
                vInfo.offset = 0
                vInfo.size = sampleSize
                vInfo.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                vInfo.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(muxVideoTrack, videoBuf, vInfo)
                extractor.advance()
            }
            onProgress(1f)
            muxer.stop()
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate == dstRate) return input
        val outLen = ((input.size.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx = srcPos.toInt()
            val frac = (srcPos - idx).toFloat()
            val s0 = input[idx.coerceIn(0, input.lastIndex)]
            val s1 = input[(idx + 1).coerceIn(0, input.lastIndex)]
            out[i] = s0 + (s1 - s0) * frac
        }
        return out
    }

    fun release() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
            tts = null
        }
    }
}
