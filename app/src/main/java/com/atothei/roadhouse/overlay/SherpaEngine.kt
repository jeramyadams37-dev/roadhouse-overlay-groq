package com.atothei.roadhouse.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.getEndpointConfig
import com.k2fsa.sherpa.onnx.getFeatureConfig
import kotlin.concurrent.thread

/**
 * On-device streaming ASR via sherpa-onnx (Zipformer transducer).
 * Pipeline pattern ported from FED Dictate: capture 16 kHz mono ->
 * transcribe streaming -> dictionary cleanup (in VoiceManager) -> deliver.
 * One session per mic tap; endpoint detection ends the utterance.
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
                endpointConfig = getEndpointConfig(),
                enableEndpoint = true
            )
            // assetManager = null -> load model files from disk paths above.
            OnlineRecognizer(assetManager = null, config = config).also { recognizer = it }
        } catch (e: Throwable) {
            // UnsatisfiedLinkError etc. must never crash the overlay;
            // VoiceManager falls back to cloud recognition.
            Log.w("SherpaEngine", "recognizer init failed", e)
            null
        }
    }

    @SuppressLint("MissingPermission") // RECORD_AUDIO already granted by overlay flow
    fun start() {
        if (isListening) return
        val rec = ensureRecognizer()
        if (rec == null) {
            listener?.onError("Offline voice model is not ready yet.")
            return
        }
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            listener?.onError("Microphone is not available.")
            return
        }
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, SAMPLE_RATE * 2)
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
        worker = thread(name = "sherpa-asr") { runSession(rec, record) }
    }

    private fun runSession(rec: OnlineRecognizer, record: AudioRecord) {
        var finalText = ""
        try {
            val stream = rec.createStream()
            record.startRecording()
            val buffer = ShortArray(SAMPLE_RATE / 10) // 100 ms chunks
            val startedAt = System.currentTimeMillis()
            var lastPartial = ""
            while (isListening) {
                val n = record.read(buffer, 0, buffer.size)
                if (n <= 0) break
                val samples = FloatArray(n) { buffer[it] / 32768.0f }
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                while (rec.isReady(stream)) rec.decode(stream)
                val text = rec.getResult(stream).text.trim()
                if (text.isNotEmpty() && text != lastPartial) {
                    lastPartial = text
                    listener?.onPartial(text)
                }
                if (rec.isEndpoint(stream)) {
                    finalText = text
                    break
                }
                if (System.currentTimeMillis() - startedAt > MAX_SESSION_MS) {
                    finalText = text
                    break
                }
            }
            if (finalText.isEmpty()) finalText = rec.getResult(stream).text.trim()
            stream.release()
        } catch (e: Throwable) {
            Log.w("SherpaEngine", "session failed", e)
        } finally {
            try {
                record.stop()
            } catch (_: Exception) {
            }
            record.release()
            if (audioRecord === record) audioRecord = null
            isListening = false
        }
        // Always report, even empty: VoiceManager decides cloud fallback.
        listener?.onFinal(finalText)
    }

    fun stop() {
        isListening = false
    }

    fun destroy() {
        stop()
        try {
            recognizer?.release()
        } catch (_: Throwable) {
        }
        recognizer = null
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val MAX_SESSION_MS = 20_000L
    }
}
