package com.organa.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.organa.app.engine.SpeechPack
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Spoken replies with the phone's own text-to-speech engine. Voices are offline once their data pack is installed.
 * A reply asked for before the engine has started is kept and spoken as soon as it is ready (it used to be lost).
 */
class Speaker(ctx: Context) {
    private var ready = false
    private var pending: Pair<String, String>? = null
    var speaking by mutableStateOf(false); private set
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(ctx.applicationContext) { st ->
            ready = st == TextToSpeech.SUCCESS
            if (ready) {
                tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(id: String?) { speaking = true }
                    override fun onDone(id: String?) { speaking = false }
                    @Deprecated("old API") override fun onError(id: String?) { speaking = false }
                })
                pending?.let { (t, l) -> pending = null; speak(t, l) }
            }
        }
    }

    private fun pick(lang: String): Boolean {
        val full = Locale.forLanguageTag(lang)
        if (tts.isLanguageAvailable(full) >= TextToSpeech.LANG_AVAILABLE) return tts.setLanguage(full) >= TextToSpeech.LANG_AVAILABLE
        val base = Locale(lang.substringBefore('-'))
        return tts.isLanguageAvailable(base) >= TextToSpeech.LANG_AVAILABLE && tts.setLanguage(base) >= TextToSpeech.LANG_AVAILABLE
    }

    fun has(lang: String): Boolean = ready && (tts.isLanguageAvailable(Locale.forLanguageTag(lang)) >= TextToSpeech.LANG_AVAILABLE ||
        tts.isLanguageAvailable(Locale(lang.substringBefore('-'))) >= TextToSpeech.LANG_AVAILABLE)

    /** Returns false when no voice for this language is installed (the reply is then shown as text only). */
    fun speak(text: String, lang: String): Boolean {
        if (!ready) { pending = text to lang; return true }
        val ok = pick(lang)
        if (ok) {
            tts.setSpeechRate(0.95f)
            // long replies are split so the engine never refuses them (its limit is about 4000 characters)
            text.chunked(3500).forEachIndexed { i, part ->
                tts.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "organa$i")
            }
        }
        return ok
    }
    fun stop() { pending = null; if (ready) tts.stop(); speaking = false }
    fun shutdown() = tts.shutdown()
}

/**
 * Speech recognition. When Organa's own speech model is installed (SpeechPack: one model for all 12 languages),
 * listening never leaves the app: the microphone is recorded here and the model turns it into text on the phone.
 * Without it the order of tries is the phone's on-device recogniser, then the default recogniser, then the system's
 * voice-typing screen, so the microphone always does something.
 */
class Listener(private val ctx: Context) {
    var listening by mutableStateOf(false); private set
    var partial by mutableStateOf(""); private set
    var level by mutableFloatStateOf(0f); private set   // microphone loudness 0..1, for the animated rings
    var decoding by mutableStateOf(false); private set  // Organa's own model is turning speech into text
    private var rec: SpeechRecognizer? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopNow = false

    val own get() = SpeechPack.installed(ctx)
    val available get() = own || SpeechRecognizer.isRecognitionAvailable(ctx) ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx))

    fun intent(lang: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true) // use the on-device pack when one is installed
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
    }

    /** Warm the model up while the person is still looking at the screen. */
    fun preload() { if (own) thread(name = "asr-load") { SpeechPack.load(ctx) } }

    /** [useScreen] is called when no in-app recogniser can run: the caller opens the system voice-typing screen. */
    fun start(lang: String, onText: (String) -> Unit, onError: (String) -> Unit, useScreen: () -> Unit) {
        if (decoding) return
        if (listening) { stopNow = true; rec?.stopListening(); return }
        if (own) { record(lang, onText, onError); return }
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        run(lang, onDevice, onText, onError, useScreen)
    }

    // ---------------------------------------------------------------- Organa's own recogniser
    @SuppressLint("MissingPermission") // the Talk screen asks for the microphone before calling start()
    private fun record(lang: String, onText: (String) -> Unit, onError: (String) -> Unit) {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val ar = try { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate)) }
            catch (_: Exception) { null }
        if (ar == null || ar.state != AudioRecord.STATE_INITIALIZED) { ar?.release(); onError("The microphone is busy. Close other apps using it and try again."); return }
        stopNow = false; listening = true; partial = ""
        thread(name = "asr-record") {
            val frame = ShortArray(rate / 20)          // 50 ms
            val audio = FloatArray(rate * 20)          // at most 20 s
            var n = 0; var heard = false; var quiet = 0; var noise = 0.0; var frames = 0
            try {
                ar.startRecording()
                while (!stopNow && n + frame.size <= audio.size) {
                    val got = ar.read(frame, 0, frame.size)
                    if (got <= 0) break
                    var sum = 0.0
                    for (k in 0 until got) { val f = frame[k] / 32768f; audio[n + k] = f; sum += f * f }
                    n += got; frames++
                    val rms = sqrt(sum / got)
                    if (frames <= 6) noise = maxOf(noise, rms)                   // first 0.3 s: the room
                    level = (rms * 14).toFloat().coerceIn(0f, 1f)
                    val loud = rms > maxOf(0.012, noise * 2.8)
                    if (loud) { heard = true; quiet = 0 } else if (heard) quiet++
                    if (heard && quiet >= 26) break                           // 1.3 s of quiet after speech
                    if (!heard && frames >= 160) break                        // 8 s and nothing said
                }
            } catch (_: Exception) {}
            runCatching { ar.stop() }; ar.release()
            level = 0f; listening = false
            if (!heard && !(stopNow && n > rate / 2)) { main.post { onError("I did not hear anything. Tap the microphone and speak a little closer.") }; return@thread }
            decoding = true
            val text = runCatching { SpeechPack.transcribe(ctx, audio.copyOf(n), lang) }.getOrDefault("")
            decoding = false
            main.post { if (text.isNotBlank()) onText(text) else onError("I did not catch that. Tap the microphone and try again, a little slower.") }
        }
    }

    private fun run(lang: String, onDevice: Boolean, onText: (String) -> Unit, onError: (String) -> Unit, useScreen: () -> Unit) {
        rec?.destroy(); rec = null
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(ctx)) { useScreen(); return }
        val r = try {
            if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            else SpeechRecognizer.createSpeechRecognizer(ctx)
        } catch (_: Exception) { if (onDevice) run(lang, false, onText, onError, useScreen) else useScreen(); return }
        var heard = false
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { listening = true; partial = "" }
            override fun onBeginningOfSpeech() { heard = true }
            override fun onRmsChanged(v: Float) { level = ((v + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { level = 0f }
            override fun onEvent(t: Int, p: Bundle?) {}
            override fun onPartialResults(b: Bundle?) { partial = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.ifBlank { null } ?: partial }
            override fun onResults(b: Bundle?) {
                listening = false; level = 0f
                val text = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.ifBlank { null } ?: partial.ifBlank { null }
                partial = ""
                if (text != null) onText(text) else onError("I did not catch that. Tap the microphone and speak a little closer.")
            }
            override fun onError(e: Int) {
                listening = false; level = 0f
                val keep = partial; partial = ""
                if (keep.isNotBlank() && heard) { onText(keep); return }
                when (e) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> onError("I did not hear anything. Tap the microphone and try again.")
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> onError("Microphone permission is off. You can type instead.")
                    // this language is not on the phone yet, or the recogniser is busy or broken: step down
                    else -> if (onDevice) run(lang, false, onText, onError, useScreen) else useScreen()
                }
            }
        })
        try { r.startListening(intent(lang)) } catch (_: Exception) { if (onDevice) run(lang, false, onText, onError, useScreen) else useScreen() }
    }

    fun destroy() { stopNow = true; rec?.destroy(); rec = null }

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
