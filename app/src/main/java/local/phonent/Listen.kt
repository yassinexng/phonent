package local.phonent

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Live transcription with the phone's own offline recogniser. It keeps listening through pauses until it is stopped. */
class Listen(private val c: Context, private val language: String, private val on: Events) {
    interface Events {
        fun words(text: String)
        fun level(value: Float)
        /** The recogniser cannot be used for this language or on this phone. */
        fun unavailable(needsDownload: Boolean)
    }

    private val recogniser = if (Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(c) else null
    private var settled = ""
    private var active = true
    private var errors = 0
    private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .apply { if (Build.VERSION.SDK_INT >= 33) putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY) }
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.packageName)

    fun start(extra: (Intent) -> Unit = {}) {
        if (recogniser == null) return on.unavailable(false)
        extra(intent)
        recogniser.setRecognitionListener(object : RecognitionListener {
            private fun text(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            override fun onPartialResults(b: Bundle?) { text(b).let { if (it.isNotEmpty()) on.words("$settled $it".trim()) } }
            override fun onResults(b: Bundle?) {
                errors = 0
                settled = "$settled ${text(b)}".trim()
                on.words(settled)
                again()
            }
            override fun onError(code: Int) {
                when (code) {
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> on.unavailable(true)
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> on.unavailable(false)
                    else -> if (++errors > 4) on.unavailable(false) else again()
                }
            }
            override fun onRmsChanged(db: Float) = on.level(((db + 2) / 12).coerceIn(0f, 1f))
            override fun onReadyForSpeech(b: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        recogniser.startListening(intent)
    }
    private fun again() { if (active) recogniser?.startListening(intent) }
    fun download() { if (Build.VERSION.SDK_INT >= 33) recogniser?.triggerModelDownload(intent) }
    fun stop() { active = false; recogniser?.cancel(); recogniser?.destroy() }

    companion object {
        fun possible(c: Context) = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)
        val languages = listOf("en-US" to "English", "fr-FR" to "Français", "ar-MA" to "العربية", "es-ES" to "Español")
    }
}
