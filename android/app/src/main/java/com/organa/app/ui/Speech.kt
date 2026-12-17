package com.organa.app.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.util.Locale

/** Spoken replies with the phone's own text-to-speech engine. Voices are offline once their data pack is installed. */
class Speaker(ctx: Context) {
    private var ready = false
    private val tts = TextToSpeech(ctx) { ready = it == TextToSpeech.SUCCESS }

    fun has(lang: String): Boolean = ready && tts.isLanguageAvailable(Locale.forLanguageTag(lang)) >= TextToSpeech.LANG_AVAILABLE

    /** Returns false when no voice for this language is installed (the reply is then shown as text only). */
    fun speak(text: String, lang: String): Boolean {
        if (!ready) return true
        val ok = tts.setLanguage(Locale.forLanguageTag(lang)) >= TextToSpeech.LANG_AVAILABLE
        if (ok) { tts.setSpeechRate(0.95f); tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "organa") }
        return ok
    }
    fun stop() { if (ready) tts.stop() }
    fun shutdown() = tts.shutdown()
}

/** Speech recognition through Android's recogniser. With a downloaded language pack it works with no internet. */
class Listener(private val ctx: Context) {
    var listening by mutableStateOf(false); private set
    var partial by mutableStateOf(""); private set
    private var rec: SpeechRecognizer? = null

    val available get() = SpeechRecognizer.isRecognitionAvailable(ctx)

    private fun intent(lang: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true) // use the on-device pack when one is installed
    }

    fun start(lang: String, onText: (String) -> Unit, onError: (String) -> Unit) {
        if (listening) { rec?.stopListening(); return }
        rec?.destroy()
        rec = SpeechRecognizer.createSpeechRecognizer(ctx).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { listening = true; partial = "" }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(t: Int, p: Bundle?) {}
                override fun onPartialResults(b: Bundle?) { partial = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: partial }
                override fun onResults(b: Bundle?) {
                    listening = false; partial = ""
                    b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onText)
                }
                override fun onError(e: Int) {
                    listening = false; partial = ""
                    onError(when (e) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I did not hear anything. Tap the microphone and try again."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is off. You can type instead."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "This language needs the internet until its speech pack is downloaded. Open Language packs."
                        12, 13 -> "This language is not available for speech input yet. Open Language packs, or type instead."
                        else -> "Speech input stopped (code $e). You can type instead."
                    })
                }
            })
            startListening(intent(lang))
        }
    }

    fun destroy() { rec?.destroy(); rec = null }

    // ---------------------------------------------------------------- language packs (Android 13+)
    data class Pack(val installed: Boolean, val downloadable: Boolean, val known: Boolean)

    fun packStatus(lang: String, done: (Pack) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) { done(Pack(false, false, false)); return }
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        val base = lang.substringBefore('-')
        r.checkRecognitionSupport(intent(lang), ContextCompat.getMainExecutor(ctx), object : RecognitionSupportCallback {
            override fun onSupportResult(s: RecognitionSupport) {
                fun List<String>.hasIt() = any { it.equals(lang, true) || it.substringBefore('-').equals(base, true) }
                done(Pack(s.installedOnDeviceLanguages.hasIt(), s.supportedOnDeviceLanguages.hasIt() || s.pendingOnDeviceLanguages.hasIt(), true)); r.destroy()
            }
            override fun onError(error: Int) { done(Pack(false, false, false)); r.destroy() }
        })
    }

    fun downloadPack(lang: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        dl?.destroy()
        dl = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx).also { it.triggerModelDownload(intent(lang)) } // Android shows its own download prompt
    }
    private var dl: SpeechRecognizer? = null
}

/** Opens the system screen that installs text-to-speech voice data. */
fun installVoiceData(ctx: Context) {
    val i = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try { ctx.startActivity(i) } catch (_: Exception) { ctx.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
