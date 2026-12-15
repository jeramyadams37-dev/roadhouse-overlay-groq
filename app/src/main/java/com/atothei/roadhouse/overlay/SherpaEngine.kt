package com.atothei.roadhouse.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.getFeatureConfig
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * On-device streaming ASR via sherpa-onnx (Zipformer transducer).
 * v10 fixes (Jeramy, Dec 15): first words were clipped and the listen
 * window ended too fast.
 * - Pre-roll: AudioRecord starts the instant the mic is tapped, with a
 *   ~4 s internal buffer, BEFORE the recognizer loads — speech during
 *   model warmup is captured, not lost. Recognizer also prewarms when
 *   VoiceManager is created.
 * - Endpointing is ours, not sherpa's short defaults: finalize only
 *   after 1.5 s of trailing silence with text heard, 8 s to start
 *   speaking, 30 s max. A mid-sentence pause no longer cuts him off.
 * - Tail flush: 0.4 s of silence + inputFinished() before reading the
 *   final text, so the last words decode instead of being dropped.
 * No audio leaves the phone.
 */
class SherpaEngine(private val context: Context) {

    interface Listener {
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onError(message: String)
    }

    var listener: Listener? = null

    @Volatile
    var isListening = false
        private set

    private var recognizer: OnlineRecognizer? = null
    private var audioRecord: AudioRecord? = null
    private var worker: Thread? = null

    /** Load the model in the background so the first tap is instant. */
    fun prewarm() {
        if (recognizer != null) return
        thread(name = "sherpa-prewarm") { ensureRecognizer() }
    }

    @Synchronized
    private fun ensureRecognizer(): OnlineRecognizer? {
        recognizer?.let { return it }
        if (!SherpaModelManager.isReady(context)) return null
        return try {
            val dir = SherpaModelManager.dir(context).absolutePath
            val config = OnlineRecognizerConfig(
                featConfig = getFeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "$dir/encoder-epoch-99-avg-1.int8.onnx",
                        decoder = "$dir/decoder-epoch-99-avg-1.onnx",
                        joiner = "$dir/joiner-epoch-99-avg-1.int8.onnx"
                    ),
                    tokens = "$dir/tokens.txt",
                    numThreads = 2,
                    modelType = "zipformer"
                ),
                // Long trailing silence; our own VoiceEndpoint logic is
                // the real gate (enableEndpoint kept for stream state).
                endpointConfig = EndpointConfig(
                    rule1 = EndpointRule(false, 8.0f, 0.0f),
                    rule2 = EndpointRule(true, 1.5f, 0.0f),
                    rule3 = EndpointRule(false, 0.0f, 30.0f)
                ),
                enableEndpoint = true
            )
            OnlineRecognizer(assetManager = null, config = config).also { recognizer = it }
        } catch (e: Throwable) {
            Log.w("SherpaEngine", "recognizer init failed", e)
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (isListening) return
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            listener?.onError("Microphone is not available.")
            return
        }
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                // ~4 s pre-roll buffer: holds speech while the model loads.
                maxOf(minBuf, SAMPLE_RATE * 2 * 4)
            )
        } catch (e: Exception) {
            listener?.onError("Could not open the microphone.")
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            listener?.onError("Microphone is not available.")
            return
        }
        audioRecord = record
        isListening = true
        // Capture FIRST, load model second — nothing spoken is clipped.
        record.startRecording()
        worker = thread(name = "sherpa-asr") { runSession(record) }
    }

    private fun runSession(record: AudioRecord) {
        var finalText = ""
        try {
            val rec = ensureRecognizer()
            if (rec == null) {
                listener?.onError("Offline voice model is not ready yet.")
                return
            }
            val stream = rec.createStream()
            val buffer = ShortArray(SAMPLE_RATE / 10) // 100 ms chunks
            val startedAt = System.currentTimeMillis()
            var lastSpeechAt = startedAt
            var heardSpeech = false
            var lastPartial = ""
            while (isListening) {
                val n = record.read(buffer, 0, buffer.size)
                if (n <= 0) break
                var sumSq = 0.0
                val samples = FloatArray(n) {
                    val v = buffer[it] / 32768.0f
                    sumSq += v * v
                    v
                }
                if (sqrt(sumSq / n) > SPEECH_RMS) {
                    heardSpeech = true
                    lastSpeechAt = System.currentTimeMillis()
                }
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                while (rec.isReady(stream)) rec.decode(stream)
                val text = rec.getResult(stream).text.trim()
                if (text.isNotEmpty() && text != lastPartial) {
                    lastPartial = text
                    listener?.onPartial(text)
                }
                val now = System.currentTimeMillis()
                if (VoiceEndpoint.shouldFinalize(
                        elapsedMs = now - startedAt,
                        silenceMs = now - lastSpeechAt,
                        heardSpeech = heardSpeech,
                        hasText = text.isNotEmpty()
                    )
                ) break
            }
            // Flush the tail so the last words decode.
            stream.acceptWaveform(FloatArray(SAMPLE_RATE * 2 / 5), sampleRate = SAMPLE_RATE)
            stream.inputFinished()
            while (rec.isReady(stream)) rec.decode(stream)
            finalText = rec.getResult(stream).text.trim().ifEmpty { lastPartial }
            stream.release()
        } catch (e: Throwable) {
            Log.w("SherpaEngine", "session failed", e)
        } finally {
            try { record.stop() } catch (_: Exception) {}
            record.release()
            if (audioRecord === record) audioRecord = null
            isListening = false
        }
        listener?.onFinal(finalText)
    }

    fun stop() { isListening = false }

    fun destroy() {
        stop()
        try { recognizer?.release() } catch (_: Throwable) {}
        recognizer = null
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val SPEECH_RMS = 0.012
    }
}

/** Pure endpoint rules, unit-tested. Generous on purpose: a driver
 *  pauses mid-sentence; cutting him off is worse than waiting. */
object VoiceEndpoint {
    const val TRAILING_SILENCE_MS = 1_500L
    const val NO_SPEECH_TIMEOUT_MS = 8_000L
    const val MAX_SESSION_MS = 30_000L
    const val MIN_SESSION_MS = 1_200L

    fun shouldFinalize(elapsedMs: Long, silenceMs: Long, heardSpeech: Boolean, hasText: Boolean): Boolean {
        if (elapsedMs >= MAX_SESSION_MS) return true
        if (!heardSpeech) return elapsedMs >= NO_SPEECH_TIMEOUT_MS
        if (elapsedMs < MIN_SESSION_MS) return false
        return hasText && silenceMs >= TRAILING_SILENCE_MS
    }
}
