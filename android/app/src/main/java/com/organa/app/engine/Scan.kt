package com.organa.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.atan2

/**
 * The camera reading pipeline, shared by the scan screen and the bench:
 * photo -> quality gate -> on-device text recognition (Latin + Devanagari) -> straightened table rows -> values.
 */
object Scan {
    private fun lines(t: Text) = t.textBlocks.flatMap { b ->
        b.lines.map { l ->
            val c = l.cornerPoints
            val ang = if (c != null && c.size >= 2) Math.toDegrees(atan2((c[1].y - c[0].y).toDouble(), (c[1].x - c[0].x).toDouble())).toFloat() else 0f
            OcrLine(l.text, l.boundingBox ?: Rect(), ang)
        }
    }

    @Volatile var lastAngle = 0.0

    suspend fun read(img: InputImage, aliases: Map<String, String>): Pair<ReadResult, String> = suspendCancellableCoroutine { k ->
        val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val deva = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        latin.process(img).addOnCompleteListener { a ->
            deva.process(img).addOnCompleteListener { b ->
                val textA = if (a.isSuccessful) ReportReader.rows(lines(a.result)) else ""
                val textB = if (b.isSuccessful) ReportReader.rows(lines(b.result)) else ""
                val ra = ReportReader.parse(textA, aliases)
                // the Devanagari pass only adds rows that are actually written in Devanagari
                val script = Regex("[\\u0900-\\u097f]{2,}")
                val rb0 = ReportReader.parse(textB.lines().filter { script.containsMatchIn(it) }.joinToString("\n"), aliases)
                val rb = rb0.copy(values = rb0.values.filterKeys { it != "age" && it != "sex" })
                // Latin wins for each value; the Devanagari pass adds what only it could read
                val r = ReadResult(rb.values + ra.values, rb.shown + ra.shown, (ra.unknown + rb.unknown).distinctBy { it.first },
                    rb.source + ra.source, (rb.doubt - ra.values.keys) + ra.doubt)
                latin.close(); deva.close()
                k.resume(r to textA)
            }
        }
    }

    /**
     * Sharpness and light of a photo, before reading it. Variance of the Laplacian on a small grey copy:
     * low means blurred or shaken. Returns a message when the photo is likely to be misread, else null.
     */
    fun quality(bmp: Bitmap): String? {
        val w = 360; val h = (bmp.height * w.toFloat() / bmp.width).toInt().coerceAtLeast(10)
        val s = Bitmap.createScaledBitmap(bmp, w, h, true)
        val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
        val g = DoubleArray(px.size) { val c = px[it]; 0.299 * ((c shr 16) and 255) + 0.587 * ((c shr 8) and 255) + 0.114 * (c and 255) }
        var sum = 0.0; var sq = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val lap = 4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]
            sum += lap; sq += lap * lap; n++
        }
        val mean = sum / n; val variance = sq / n - mean * mean
        val bright = g.average()
        if (s !== bmp) s.recycle()
        return when {
            bright < 55 -> "The photo is too dark. Turn on a light or move near a window, then retake."
            variance < 40 -> "The photo looks blurred. Hold the phone still, a little further from the page, and retake."
            else -> null
        }
    }

    // ---------------------------------------------------------------- bench (tools/make_scan_bench.py)
    /** Reads every photo in files/bench and writes what was read to files/bench/out.json. Started with an intent extra. */
    suspend fun bench(ctx: Context) {
        val dir = File(ctx.getExternalFilesDir(null), "bench").apply { mkdirs() }
        val out = JSONObject()
        val files = dir.listFiles { f -> f.name.endsWith(".jpg") || f.name.endsWith(".png") }?.sortedBy { it.name } ?: emptyList()
        for (f in files) {
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: continue
            val (r, text) = read(InputImage.fromBitmap(bmp, 0), emptyMap())
            out.put(f.name, JSONObject().apply {
                put("values", JSONObject(r.values.mapValues { it.value }))
                put("source", JSONObject(r.source))
                put("doubt", org.json.JSONArray(r.doubt.toList()))
                put("quality", quality(bmp) ?: "")
                put("text", text)
                put("angle", lastAngle)
            })
            bmp.recycle(); Log.i("OrganaBench", "read ${f.name}")
        }
        File(dir, "out.json").writeText(out.toString(1))
        Log.i("OrganaBench", "done ${files.size}")
    }
}
