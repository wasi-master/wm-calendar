package com.wasimaster.wmcalendar.ui.editor

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Speech to text for quick add: WM Keyboard's own recogniser when the real keyboard is here
 * (same signing certificate), else the phone's. Nothing is kept; the text lands in the field.
 */
object Voice {
    private val KEYBOARD = ComponentName("com.wasimaster.wmkeyboard", "com.wasimaster.wmkeyboard.ime.sysvoice.WmRecognitionService")

    fun available(context: Context) = SpeechRecognizer.isRecognitionAvailable(context) || keyboard(context)

    private fun keyboard(context: Context): Boolean {
        val pm = context.packageManager
        val there = runCatching { pm.getServiceInfo(KEYBOARD, 0) }.isSuccess
        return there && pm.checkSignatures(context.packageName, KEYBOARD.packageName) == PackageManager.SIGNATURE_MATCH
    }

    /** A recogniser at work: [stop] ends listening and still gives the text; [cancel] drops it and frees the service. */
    class Session(val stop: () -> Unit, val cancel: () -> Unit)

    /** Listens once; [onPartial] while speaking, [onDone] with the final text or null. */
    fun listen(context: Context, language: String?, onPartial: (String) -> Unit, onDone: (String?) -> Unit, onError: (Int) -> Unit): Session {
        // Bound to the app, not the screen: a recogniser still running when the activity goes
        // (rotation, back) would otherwise leak the activity's connection to the speech service.
        val app = context.applicationContext
        val rec = if (keyboard(app)) SpeechRecognizer.createSpeechRecognizer(app, KEYBOARD) else SpeechRecognizer.createSpeechRecognizer(app)
        fun first(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { onError(error); rec.destroy() }
            override fun onResults(results: Bundle?) { onDone(first(results)); rec.destroy() }
            override fun onPartialResults(partialResults: Bundle?) { first(partialResults)?.let(onPartial) }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        rec.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        })
        // Once the screen is gone no result will be read, and none may come: destroy it then, or it stays bound.
        return Session(stop = { runCatching { rec.stopListening() } }, cancel = { runCatching { rec.cancel(); rec.destroy() } })
    }
}
