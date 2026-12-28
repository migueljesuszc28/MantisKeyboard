package com.example.mantiskeyboard.logic.managers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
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

    fun startListening(listener: VoiceResultListener, languageTag: String? = null) {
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

        stopListening()

        resultListener = listener
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(createRecognitionListener())
        }

        val resolvedLangTag = resolveRecognitionLanguageTag(languageTag)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, resolvedLangTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, resolvedLangTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speechRecognizer?.startListening(intent)
        _isListening.value = true
    }

    fun stopListening() {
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
        stopListening()
    }

    private fun createRecognitionListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {
            Log.d("HexKB", "VoiceRecognitionHelper: onBeginningOfSpeech")
        }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            Log.d("HexKB", "VoiceRecognitionHelper: onEndOfSpeech")
        }

        override fun onError(error: Int) {
            Log.e("HexKB", "VoiceRecognitionHelper: onError: $error")
            val listener = resultListener
            stopListening()
            listener?.onVoiceError(error)
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val listener = resultListener
            stopListening()
            if (!matches.isNullOrEmpty()) {
                listener?.onVoiceResult(matches[0])
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            if (!matches.isNullOrEmpty()) {
                _partialResult.value = matches[0]
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
