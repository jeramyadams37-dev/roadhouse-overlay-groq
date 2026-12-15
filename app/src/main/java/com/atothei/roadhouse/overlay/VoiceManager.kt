package com.atothei.roadhouse.overlay

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Voice in and voice out (TextToSpeech).
 * Offline-first: sherpa-onnx on-device streaming when the model is
 * downloaded; Android SpeechRecognizer (cloud) as fallback on an
 * empty/low-confidence offline result while online, and as the engine
 * until the model arrives. Dictionary cleanup runs on every result
 * before command matching.
 * One listening session per tap: the driver taps the mic button, speaks a
 * command, gets a spoken answer. No always-on listening in v1 — that would
 * drain the battery and needs a hotword engine.
 */
class VoiceManager(private val context: Context) {

    interface Listener {
        fun onCommand(text: String)
        fun onPartial(text: String)
        fun onListenError(message: String)
    }

    var listener: Listener? = null

    var isListening = false
        private set

    private var recognizer: SpeechRecognizer? = null
    private var sherpa: SherpaEngine? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var modelDownloading = false
    init {
        // Prewarm offline model so first mic tap captures instantly.
        if (SherpaModelManager.isReady(context) && Prefs.isOfflineVoiceEnabled(context)) {
            sherpa = SherpaEngine(context.applicationContext).also { it.prewarm() }
        }
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    /** Called when a spoken utterance finishes (or fails), for speak-then-listen flows. */
    private var speakDone: (() -> Unit)? = null

    fun initTts() {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.US
                tts?.setSpeechRate(1.0f)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) = runSpeakDone()
                    override fun onError(utteranceId: String?) = runSpeakDone()
                })
            }
        }
    }

    private fun runSpeakDone() {
        val cb = speakDone
        speakDone = null
        cb?.invoke()
    }

    fun speak(text: String) {
        speak(text, null)
    }

    /**
     * Speak, then run onDone when the utterance finishes. If TTS is
     * unavailable, onDone runs immediately so a guided flow never stalls.
     */
    fun speak(text: String, onDone: (() -> Unit)?) {
        if (!ttsReady) initTts()
        if (tts == null || !ttsReady) {
            onDone?.invoke()
            return
        }
        speakDone = onDone
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "rh-utterance")
    }

    fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (e: Exception) {
            Log.w("VoiceManager", "stopSpeaking", e)
        }
    }

    fun startListening() {
        if (isListening) return
        val engine = VoiceFallback.firstEngine(
            modelReady = SherpaModelManager.isReady(context),
            offlineEnabled = Prefs.isOfflineVoiceEnabled(context)
        )
        if (engine == "sherpa") {
            startOfflineListening()
        } else {
            // Model not here yet: fetch it in the background (once) and
            // use cloud this time, exactly as before.
            maybeDownloadModel()
            startCloudListening()
        }
    }

    private fun isOnline(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) {
        false
    }

    /** Background first-run model download (~44 MB), spoken progress. */
    fun maybeDownloadModel() {
        if (modelDownloading || SherpaModelManager.isReady(context)) return
        if (!Prefs.isOfflineVoiceEnabled(context) || !isOnline()) return
        modelDownloading = true
        thread(name = "sherpa-model-download") {
            var lastPct = -1
            val ok = SherpaModelManager.download(context) { name, pct ->
                if (name.startsWith("encoder") && pct / 25 != lastPct / 25 && pct in 1..99) {
                    lastPct = pct
                    mainHandler.post {
                        listener?.onPartial("Downloading offline voice model: $pct%")
                    }
                }
            }
            modelDownloading = false
            mainHandler.post {
                if (ok) speak("Offline voice model ready. Voice commands now work without signal.")
                else Log.w("VoiceManager", "model download incomplete; will retry next tap")
            }
        }
    }

    private fun startOfflineListening() {
        val engine = sherpa ?: SherpaEngine(context.applicationContext).also { sherpa = it }
        engine.listener = object : SherpaEngine.Listener {
            override fun onPartial(text: String) {
                mainHandler.post { listener?.onPartial(clean(text)) }
            }
            override fun onFinal(text: String) {
                mainHandler.post {
                    isListening = false
                    when (VoiceFallback.decide(text, isOnline())) {
                        VoiceFallback.Decision.USE_OFFLINE ->
                            listener?.onCommand(clean(text))
                        VoiceFallback.Decision.FALLBACK_CLOUD ->
                            startCloudListening()
                        VoiceFallback.Decision.NO_RESULT ->
                            listener?.onListenError(
                                "I didn't catch that. Tap the mic and try again."
                            )
                    }
                }
            }
            override fun onError(message: String) {
                mainHandler.post {
                    isListening = false
                    if (isOnline()) startCloudListening()
                    else listener?.onListenError(message)
                }
            }
        }
        isListening = true
        listener?.onPartial("Listening…")
        engine.start()
        if (!engine.isListening && isListening) {
            // Engine refused synchronously; onError already routed fallback.
            isListening = false
        }
    }

    private fun clean(text: String): String =
        VoiceDictionary.clean(text, Prefs.getVoiceDictionary(context))

    private fun startCloudListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            listener?.onListenError(
                "Speech recognition is not available on this phone. " +
                    "Make sure the Google app is installed and updated."
            )
            return
        }
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                // Don't cut him off mid-sentence on the cloud path either.
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200)
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    isListening = false
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH ->
                            "I didn't catch that. Tap the mic and try again."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "I didn't hear anything. Tap the mic and try again."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Microphone permission is off. Allow it in the app settings."
                        else ->
                            "Listening stopped (error $error). Tap the mic and try again."
                    }
                    listener?.onListenError(msg)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val heard = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (heard.isBlank()) {
                        listener?.onListenError("I didn't catch that. Tap the mic and try again.")
                    } else {
                        listener?.onCommand(clean(heard))
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val heard = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (heard.isNotBlank()) listener?.onPartial(clean(heard))
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            sr.startListening(intent)
            isListening = true
        } catch (e: Exception) {
            isListening = false
            listener?.onListenError("Could not start listening: ${e.message ?: "unknown error"}")
        }
    }

    fun stopListening() {
        try {
            sherpa?.stop()
        } catch (e: Exception) {
            Log.w("VoiceManager", "stop sherpa", e)
        }
        try {
            recognizer?.stopListening()
        } catch (e: Exception) {
            Log.w("VoiceManager", "stopListening", e)
        }
        isListening = false
    }

    fun destroy() {
        try {
            sherpa?.destroy()
        } catch (e: Exception) {
            Log.w("VoiceManager", "destroy sherpa", e)
        }
        sherpa = null
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
            Log.w("VoiceManager", "destroy recognizer", e)
        }
        recognizer = null
        try {
            tts?.shutdown()
        } catch (e: Exception) {
            Log.w("VoiceManager", "destroy tts", e)
        }
        tts = null
    }
}
