package com.organa.app.engine

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Bench mode for listening (adb: --ez asrbench true). Checks, for every language:
 * 1. number words -> digits on the phone's own spell-out words, 2. the speech model on files/asr_bench/<lang>_*.wav,
 * 3. end to end: the phone's voice says "sugar <n>" in that language, the model hears it, the parser reads the value.
 * Writes files/asr_bench/out.json and logs lines tagged OrganaASR.
 */
object SpeechBench {
    private const val TAG = "OrganaASR"
    private val SUGAR = mapOf("hi-IN" to "शुगर", "mr-IN" to "शुगर", "bn-IN" to "সুগার", "te-IN" to "షుగర్", "ta-IN" to "சுகர்", "gu-IN" to "સુગર",
        "ur-IN" to "شوگر", "kn-IN" to "ಶುಗರ್", "or-IN" to "ସୁଗାର", "ml-IN" to "ഷുഗർ", "pa-IN" to "ਸ਼ੂਗਰ")

    private fun wav(f: File): Pair<FloatArray, Int>? = runCatching {
        val b = f.readBytes(); val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var p = 12; var rate = 16000; var ch = 1; var bits = 16
        while (p + 8 <= b.size) {
            val id = String(b, p, 4); val len = bb.getInt(p + 4)
            if (id == "fmt ") { ch = bb.getShort(p + 10).toInt(); rate = bb.getInt(p + 12); bits = bb.getShort(p + 22).toInt() }
            if (id == "data") {
                require(bits == 16)
                val n = minOf(len, b.size - p - 8) / 2 / ch
                return@runCatching FloatArray(n) { i -> bb.getShort(p + 8 + i * 2 * ch) / 32768f } to rate
            }
            p += 8 + len + (len and 1)
        }
        null
    }.getOrNull()

    private fun resample(x: FloatArray, from: Int): FloatArray {
        if (from == 16000) return x
        val n = (x.size.toLong() * 16000 / from).toInt()
        return FloatArray(n) { i -> val t = i.toDouble() * from / 16000; val a = t.toInt(); val f = (t - a).toFloat(); x[minOf(a, x.size - 1)] * (1 - f) + x[minOf(a + 1, x.size - 1)] * f }
    }

    suspend fun run(ctx: Context) {
        val dir = File(ctx.getExternalFilesDir(null), "asr_bench").apply { mkdirs() }
        val out = JSONObject()
        // the model, pushed by adb next to the bench files, is copied in as if the person had added it
        val ext = File(ctx.getExternalFilesDir(null), "asr").apply { mkdirs() }
        val zip = File(ext, "organa-speech-omnilingual.zip")
        Log.i(TAG, "bundled=${SpeechPack.bundled(ctx)}")
        if (!SpeechPack.bundled(ctx) && zip.exists()) {   // the same path the "Add speech model" button takes
            val t = System.currentTimeMillis()
            val r = runCatching { SpeechPack.import(ctx, android.net.Uri.fromFile(zip)) }
            Log.i(TAG, "import ${r.exceptionOrNull()?.message ?: "ok"} ${System.currentTimeMillis() - t} ms")
            out.put("import", r.exceptionOrNull()?.message ?: "ok")
        } else if (!SpeechPack.installed(ctx) && File(ext, "model.int8.onnx").exists()) {
            val d = File(ctx.filesDir, "asr").apply { mkdirs() }
            File(ext, "model.int8.onnx").copyTo(File(d, "model.int8.onnx"), true); File(ext, "tokens.txt").copyTo(File(d, "tokens.txt"), true)
        }
        Log.i(TAG, "installed=${SpeechPack.installed(ctx)}")
        val langs = Data.langs.map { it.code }

        // 1. number words
        NumberWords.load(ctx)
        val table = JSONObject(ctx.assets.open("numwords.json").bufferedReader().use { it.readText() })
        fun say(l: String, n: Int): String { val w = table.getJSONObject(l).getJSONObject("w"); return w.keys().asSequence().first { w.getInt(it) == n } }
        val nums = JSONObject()
        for (l in langs) {
            val pt = table.getJSONObject(l).getJSONArray("p").optString(0, "point")
            val cases = listOf(7, 98, 140).map { say(l, it) } + "${say(l, 2)} $pt ${say(l, 4)}" + "${say(l, 1)} ${say(l, 40)}"
            val got = cases.map { NumberWords.toDigits(it, l) }
            nums.put(l, JSONObject().put("words", cases.joinToString(" | ")).put("digits", got.joinToString(" | ")))
            Log.i(TAG, "num $l ${cases.joinToString(" | ")} -> ${got.joinToString(" | ")}")
        }
        out.put("numbers", nums)

        val t0 = System.currentTimeMillis(); SpeechPack.load(ctx); out.put("load_ms", System.currentTimeMillis() - t0)
        Log.i(TAG, "load ${System.currentTimeMillis() - t0} ms")

        // 2. recorded files
        val files = JSONObject()
        dir.listFiles { f -> f.name.endsWith(".wav") }?.sortedBy { it.name }?.forEach { f ->
            val (x, rate) = wav(f) ?: return@forEach
            val lang = f.name.substringBefore('_').let { if (it in langs) it else "en-IN" }
            val t = System.currentTimeMillis()
            val text = SpeechPack.transcribe(ctx, resample(x, rate), lang)
            val h = VoiceParser.parse(text)
            files.put(f.name, JSONObject().put("text", text).put("values", JSONObject(h.values as Map<*, *>)).put("ms", System.currentTimeMillis() - t))
            Log.i(TAG, "file ${f.name} ${System.currentTimeMillis() - t} ms | $text | ${h.values}")
        }
        out.put("files", files)

        // 3. end to end with the phone's own voices
        val e2e = JSONObject()
        val tts = suspendCancellableCoroutine<TextToSpeech?> { c -> var t: TextToSpeech? = null; t = TextToSpeech(ctx) { st -> c.resume(if (st == TextToSpeech.SUCCESS) t else null) } }
        if (tts != null) for (l in langs) {
            val loc = Locale.forLanguageTag(l)
            if (tts.isLanguageAvailable(loc) < TextToSpeech.LANG_AVAILABLE) { e2e.put(l, "no voice"); continue }
            tts.language = loc
            val sugar = SUGAR[l] ?: "sugar"
            val phrase = "$sugar ${say(l, 140)}"
            val wavFile = File(dir, "tts_$l.wav")
            val ok = suspendCancellableCoroutine<Boolean> { c ->
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { if (c.isActive) c.resume(true) }
                    @Deprecated("old") override fun onError(id: String?) { if (c.isActive) c.resume(false) }
                })
                if (tts.synthesizeToFile(phrase, null, wavFile, "b$l") != TextToSpeech.SUCCESS && c.isActive) c.resume(false)
            }
            val w = if (ok) wav(wavFile) else null
            if (w == null) { e2e.put(l, "synth failed"); continue }
            val text = SpeechPack.transcribe(ctx, resample(w.first, w.second), l)
            val h = VoiceParser.parse(text)
            e2e.put(l, JSONObject().put("said", phrase).put("heard", text).put("values", JSONObject(h.values as Map<*, *>)))
            Log.i(TAG, "e2e $l said [$phrase] heard [$text] values ${h.values}")
        }
        tts?.shutdown()
        out.put("e2e", e2e)
        File(dir, "out.json").writeText(out.toString(1))
        Log.i(TAG, "done")
    }
}
