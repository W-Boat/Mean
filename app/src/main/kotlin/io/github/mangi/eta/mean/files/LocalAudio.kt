package io.github.mangi.eta.mean.files

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.system.Os
import android.system.OsConstants
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A bounded PCM16 downmix for system on-device recognition. Maintains phase across codec buffers. */
internal class Pcm16Converter(private val maxSamples: Int = 16_000 * 90) {
    private val sink = ByteArrayOutputStream()
    private var phase = 0L
    val full get() = sink.size() / 2 >= maxSamples

    fun append(source: ByteBuffer, sampleRate: Int, channels: Int, floating: Boolean) {
        require(sampleRate in 4_000..384_000 && channels in 1..32)
        val bytes = channels * if (floating) 4 else 2
        source.order(ByteOrder.LITTLE_ENDIAN)
        while (source.remaining() >= bytes && !full) {
            var sum = 0
            repeat(channels) {
                sum += if (floating) (source.float.coerceIn(-1f, 1f) * 32767).toInt() else source.short.toInt()
            }
            val sample = sum / channels
            phase += 16_000
            while (phase >= sampleRate && !full) {
                sink.write(sample and 255)
                sink.write((sample ushr 8) and 255)
                phase -= sampleRate
            }
        }
    }

    fun bytes(): ByteArray = sink.toByteArray()
}

internal object LocalAudio {
    fun decode(fd: FileDescriptor, checkActive: () -> Unit): ByteArray {
        val reader = MediaExtractor()
        try {
            reader.setDataSource(fd)
            val track = (0 until reader.trackCount).firstOrNull {
                reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return byteArrayOf()
            reader.selectTrack(track)
            val format = reader.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                val output = Pcm16Converter()
                var inputEos = false
                var stalls = 0
                while (!output.full && stalls++ < 300) {
                    checkActive()
                    if (!inputEos) {
                        val slot = codec.dequeueInputBuffer(10_000)
                        if (slot >= 0) {
                            val buffer = requireNotNull(codec.getInputBuffer(slot))
                            val size = reader.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                codec.queueInputBuffer(slot, 0, size, reader.sampleTime.coerceAtLeast(0), 0)
                                reader.advance()
                            }
                        }
                    }
                    val slot = codec.dequeueOutputBuffer(info, 10_000)
                    if (slot < 0) continue
                    try {
                        if (info.size > 0) {
                            stalls = 0
                            val pcm = codec.getOutputFormat(slot)
                            val encoding = pcm.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                            require(encoding == AudioFormat.ENCODING_PCM_16BIT || encoding == AudioFormat.ENCODING_PCM_FLOAT)
                            val buffer = requireNotNull(codec.getOutputBuffer(slot))
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            output.append(buffer, pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE), pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                                encoding == AudioFormat.ENCODING_PCM_FLOAT)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } finally { codec.releaseOutputBuffer(slot, false) }
                }
                return output.bytes()
            } finally { codec.release() }
        } finally { reader.release() }
    }

    suspend fun transcribe(app: Context, pcm: ByteArray, progress: (String) -> Unit): List<Passage> {
        val out = PassageBuilder(30_000)
        // Short segments keep a single stalled service from holding the file queue indefinitely.
        val segmentBytes = 15 * 32_000
        for (offset in pcm.indices step segmentBytes) {
            currentCoroutineContext().ensureActive()
            val end = (offset + segmentBytes).coerceAtMost(pcm.size)
            val at = offset / 32_000
            progress("本机听写 · 第 ${at + 1} 秒起")
            val text = LocalMediaExtractor.descriptor(app, pcm.inputStream(offset, end - offset)) { fd ->
                recognize(app, fd)
            }
            if (text == null) break
            if (text.isNotBlank()) out.add("${at}–${(end + 31_999) / 32_000} 秒 · 本机听写", text)
        }
        return out.finish().passages
    }

    private suspend fun recognize(app: Context, fd: ParcelFileDescriptor): String? = withContext(Dispatchers.Main.immediate) {
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) return@withContext null
        val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
        val result = CompletableDeferred<String?>()
        val segments = mutableListOf<String>()
        fun text(bundle: Bundle): String? = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        try {
            engine.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle) = Unit
                override fun onPartialResults(partialResults: Bundle) = Unit
                override fun onSegmentResults(segmentResults: Bundle) { text(segmentResults)?.let(segments::add) }
                override fun onEndOfSegmentedSession() { result.complete(segments.joinToString("\n")) }
                override fun onResults(results: Bundle) { result.complete(text(results) ?: segments.joinToString("\n")) }
                override fun onError(error: Int) { result.complete(if (error == SpeechRecognizer.ERROR_NO_MATCH) "" else null) }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, fd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
            engine.startListening(intent)
            val transcript = withTimeoutOrNull(24_000L) { result.await() }
            // Reject any result produced without reading the supplied file descriptor.
            if (Os.lseek(fd.fileDescriptor, 0, OsConstants.SEEK_CUR) <= 0L) null else transcript
        } finally {
            engine.cancel()
            engine.destroy()
        }
    }
}
