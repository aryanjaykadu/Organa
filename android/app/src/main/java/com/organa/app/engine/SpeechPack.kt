package com.organa.app.engine

import android.content.Context
import android.net.Uri
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Organa's own speech-to-text, fully on the phone: Meta's Omnilingual ASR (300M, int8, Apache-2.0), run by
 * sherpa-onnx. One model covers all 12 Indian languages Organa speaks, with no Google service and no internet.
 * The model is an add-on file (organa-speech-omnilingual.zip, about 350 MB) so the app itself stays small.
 */
object SpeechPack {
    private fun dir(ctx: Context) = File(ctx.filesDir, "asr").also { it.mkdirs() }
    private fun model(ctx: Context) = File(dir(ctx), "model.int8.onnx")
    private fun tokens(ctx: Context) = File(dir(ctx), "tokens.txt")

    fun installed(ctx: Context) = model(ctx).length() > 50_000_000 && tokens(ctx).length() > 1000
    fun sizeMb(ctx: Context) = (model(ctx).length() + tokens(ctx).length()) / 1_048_576

    /** Copy the chosen zip (or a bare model.int8.onnx / tokens.txt) into app storage. Slow: call off the main thread. */
    fun import(ctx: Context, uri: Uri) {
        release()
        var gotModel = false; var gotTokens = false
        ctx.contentResolver.openInputStream(uri).use { raw ->
            requireNotNull(raw) { "cannot open the file" }
            val zip = ZipInputStream(raw.buffered(1 shl 16))
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name.substringAfterLast('/')
                val to = when { e.isDirectory -> null; name.endsWith(".onnx") -> model(ctx); name == "tokens.txt" -> tokens(ctx); else -> null }
                if (to != null) {
                    val tmp = File(to.path + ".part")
                    tmp.outputStream().use { zip.copyTo(it, 1 shl 16) }
                    require(tmp.renameTo(to) || (to.delete() && tmp.renameTo(to))) { "could not save ${to.name}" }
                    if (to == model(ctx)) gotModel = true else gotTokens = true
                }
                zip.closeEntry()
            }
        }
        require(gotModel && gotTokens) { "the zip must hold model.int8.onnx and tokens.txt" }
        require(installed(ctx)) { "the model file looks incomplete" }
    }

    fun remove(ctx: Context) { release(); dir(ctx).deleteRecursively() }

    @Volatile private var rec: OfflineRecognizer? = null

    /** Loading takes a second or two; Talk calls this ahead of time so the first answer is quick. */
    @Synchronized fun load(ctx: Context): OfflineRecognizer? {
        rec?.let { return it }
        if (!installed(ctx)) return null
        val cfg = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                omnilingual = OfflineOmnilingualAsrCtcModelConfig(model = model(ctx).absolutePath),
                tokens = tokens(ctx).absolutePath,
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
            ),
        )
        return runCatching { OfflineRecognizer(null, cfg) }.getOrNull().also { rec = it }
    }

    @Synchronized private fun release() { rec?.release(); rec = null }

    /** 16 kHz mono samples in, text out (numbers turned into digits for the value parser). */
    fun transcribe(ctx: Context, samples: FloatArray, lang: String): String {
        val r = load(ctx) ?: return ""
        NumberWords.load(ctx)
        val s = r.createStream()
        return try {
            s.acceptWaveform(samples, 16000)
            r.decode(s)
            NumberWords.toDigits(r.getResult(s).text.trim(), lang)
        } finally { s.release() }
    }
}
