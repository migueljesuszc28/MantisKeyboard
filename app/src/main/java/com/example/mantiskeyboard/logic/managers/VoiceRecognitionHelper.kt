package com.example.mantiskeyboard.logic.managers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class VoiceRecognitionHelper(private val context: Context) {

    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val watchdogRunnable = Runnable {
        if (_isListening.value) {
            Log.w("HexKB", "VoiceRecognitionHelper: watchdog timeout reached, stopping recognition")
            val listener = resultListener
            stopListeningOnMain()
            listener?.onVoiceError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        }
    }

    private val _isListening = MutableStateFlow(false)
    val isListening = _isListening.asStateFlow()

    private val _partialResult = MutableStateFlow("")
    val partialResult = _partialResult.asStateFlow()

    interface VoiceResultListener {
        fun onVoiceResult(text: String)
        fun onVoiceError(error: Int)
    }

    private var resultListener: VoiceResultListener? = null

    companion object {
        private const val WATCHDOG_TIMEOUT_MS = 30_000L

        internal fun resolveRecognitionLanguageTag(
            languageTag: String?,
            defaultLocale: Locale = Locale.getDefault()
        ): String {
            val cleaned = languageTag?.trim().orEmpty()
            if (cleaned.isEmpty()) {
                return defaultLocale.toLanguageTag()
            }
            val normalized = cleaned.replace('_', '-')
            if (normalized.contains('-')) {
                return Locale.forLanguageTag(normalized).toLanguageTag()
            }
            if (defaultLocale.language.equals(normalized, ignoreCase = true)) {
                return defaultLocale.toLanguageTag()
            }
            return when (normalized.lowercase(Locale.ROOT)) {
                "es" -> "es-ES"
                "en" -> "en-US"
                else -> Locale.forLanguageTag(normalized).toLanguageTag()
            }
        }
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    fun startListening(listener: VoiceResultListener, languageTag: String? = null) {
        runOnMain {
            startListeningOnMain(listener, languageTag)
        }
    }

    private fun startListeningOnMain(listener: VoiceResultListener, languageTag: String? = null) {
        Log.d("HexKB", "VoiceRecognitionHelper: startListening called")
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w("HexKB", "VoiceRecognitionHelper: RECORD_AUDIO permission missing")
            listener.onVoiceError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.e("HexKB", "VoiceRecognitionHelper: Speech recognition not available")
            listener.onVoiceError(-1)
            return
        }

        stopListeningOnMain()

        resultListener = listener
        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            Log.e("HexKB", "VoiceRecognitionHelper: createSpeechRecognizer failed", e)
            resultListener = null
            listener.onVoiceError(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(createRecognitionListener(recognizer))

        val resolvedLangTag = resolveRecognitionLanguageTag(languageTag)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, resolvedLangTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, resolvedLangTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        try {
            recognizer.startListening(intent)
            _isListening.value = true
            mainHandler.removeCallbacks(watchdogRunnable)
            mainHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
        } catch (e: Exception) {
            Log.e("HexKB", "VoiceRecognitionHelper: startListening failed", e)
            stopListeningOnMain()
            listener.onVoiceError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    fun stopListening() {
        runOnMain {
            stopListeningOnMain()
        }
    }

    private fun stopListeningOnMain() {
        mainHandler.removeCallbacks(watchdogRunnable)
        resultListener = null
        val recognizer = speechRecognizer
        speechRecognizer = null
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {}
        _isListening.value = false
        _partialResult.value = ""
    }

    fun destroy() {
        runOnMain {
            stopListeningOnMain()
        }
    }

    private fun createRecognitionListener(owner: SpeechRecognizer) = object : RecognitionListener {
        private fun isActiveOwner(): Boolean = speechRecognizer === owner

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {
            if (!isActiveOwner()) return
            mainHandler.removeCallbacks(watchdogRunnable)
            mainHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
            Log.d("HexKB", "VoiceRecognitionHelper: onBeginningOfSpeech")
        }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            if (!isActiveOwner()) return
            Log.d("HexKB", "VoiceRecognitionHelper: onEndOfSpeech")
        }

        override fun onError(error: Int) {
            if (!isActiveOwner()) return
            Log.e("HexKB", "VoiceRecognitionHelper: onError: $error")
            val listener = resultListener
            stopListeningOnMain()
            listener?.onVoiceError(error)
        }

        override fun onResults(results: Bundle?) {
            if (!isActiveOwner()) return
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val listener = resultListener
            stopListeningOnMain()
            if (!matches.isNullOrEmpty()) {
                listener?.onVoiceResult(matches[0])
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isActiveOwner()) return
            mainHandler.removeCallbacks(watchdogRunnable)
            mainHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            if (!matches.isNullOrEmpty()) {
                _partialResult.value = matches[0]
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
