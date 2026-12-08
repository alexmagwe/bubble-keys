package app.bubblekeys

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * One spoken phrase, through the phone's own speech service (Google's on most phones). Words come back
 * as they are heard ([Callbacks.onPartial]), then once settled ([Callbacks.onFinal]). It stops by itself
 * after a pause; [stop] ends it early and still delivers what was heard.
 */
class Dictation(private val context: Context, private val cb: Callbacks) {
    interface Callbacks {
        fun onPartial(text: String)
        fun onFinal(text: String)
        /** Loudness, roughly -2 (quiet) to 10 (loud). */
        fun onLevel(rmsDb: Float)
        /** Always called once at the end, with an [SpeechRecognizer] error code or null. */
        fun onStopped(error: Int?)
    }

    private var rec: SpeechRecognizer? = null
    val active get() = rec != null

    fun available() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start() {
        if (active) return
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(b: Bundle?) { best(b)?.let(cb::onPartial) }
            override fun onResults(b: Bundle?) { best(b)?.let(cb::onFinal); end(null) }
            override fun onError(error: Int) = end(error)
            override fun onRmsChanged(rmsdB: Float) = cb.onLevel(rmsdB)
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName))
    }

    /** Stop listening; the words heard so far still arrive as the final result. */
    fun stop() { rec?.stopListening() }

    /** Drop everything now, e.g. when the keyboard closes. */
    fun cancel() {
        val r = rec ?: return
        r.cancel()
        end(null)
    }

    private fun end(error: Int?) {
        val r = rec ?: return
        rec = null
        r.destroy()
        cb.onStopped(error)
    }

    private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
}
