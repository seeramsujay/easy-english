package com.easyenglish.app.core.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers

sealed interface SpeechEvent {
    data object Ready : SpeechEvent
    /** 0f (silence) … 1f (loud) — drives the mic animation. */
    data class Level(val value: Float) : SpeechEvent
    data class Partial(val text: String) : SpeechEvent
    data class Final(val text: String) : SpeechEvent
    data class Failed(val message: String, val retryable: Boolean) : SpeechEvent
}

/** Speech-to-text. The flow ends after one utterance; cancel the collector to stop early. */
interface SpeechInput {
    val isAvailable: Boolean
    fun listen(languageTag: String): Flow<SpeechEvent>
}

class AndroidSpeechInput(private val context: Context) : SpeechInput {

    override val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    override fun listen(languageTag: String): Flow<SpeechEvent> = callbackFlow {
        if (!isAvailable) {
            trySend(SpeechEvent.Failed(NO_ENGINE, retryable = false))
            close()
            return@callbackFlow
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                trySend(SpeechEvent.Ready)
            }

            override fun onRmsChanged(rmsdB: Float) {
                // Typical range is about -2 dB (silence) to 10 dB (loud speech).
                trySend(SpeechEvent.Level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)))
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults.firstResult()?.let { trySend(SpeechEvent.Partial(it)) }
            }

            override fun onResults(results: Bundle?) {
                val text = results.firstResult()
                trySend(
                    if (text.isNullOrBlank()) SpeechEvent.Failed(NOT_HEARD, retryable = true)
                    else SpeechEvent.Final(text.replaceFirstChar { it.uppercase() }),
                )
                close()
            }

            override fun onError(error: Int) {
                trySend(SpeechEvent.Failed(messageFor(error), retryable = error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
                close()
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                // Give learners time to think between words before the recognizer gives up.
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
            },
        )
        awaitClose {
            recognizer.cancel()
            recognizer.destroy()
        }
    }.flowOn(Dispatchers.Main.immediate) // SpeechRecognizer must live on the main thread

    private fun Bundle?.firstResult(): String? =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()

    companion object {
        const val NO_ENGINE = "Speech recognition isn't available on this phone. Install or enable the Google app, or type instead."
        const val NOT_HEARD = "I didn't catch that. Tap the mic and try again."

        fun messageFor(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NOT_HEARD
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed to speak."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs an internet connection."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The microphone is busy. Try again in a second."
            SpeechRecognizer.ERROR_AUDIO -> "Couldn't record audio. Is another app using the microphone?"
            else -> "Speech recognition stopped unexpectedly. Try again or type instead."
        }
    }
}

/** Text-to-speech for the coach's replies. */
interface SpeechOutput {
    fun speak(text: String, languageTag: String, rate: Float)
    fun stop()
}

class AndroidSpeechOutput(context: Context) : SpeechOutput {
    private var ready = false
    private var pending: Triple<String, String, Float>? = null
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        pending?.let { (t, l, r) -> if (ready) speak(t, l, r) }
        pending = null
    }

    override fun speak(text: String, languageTag: String, rate: Float) {
        if (!ready) {
            pending = Triple(text, languageTag, rate)
            return
        }
        tts.language = Locale.forLanguageTag(languageTag)
        tts.setSpeechRate(rate)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "coach-${text.hashCode()}")
    }

    override fun stop() {
        pending = null
        if (ready) tts.stop()
    }
}
