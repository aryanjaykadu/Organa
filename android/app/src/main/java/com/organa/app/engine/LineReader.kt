package com.organa.app.engine

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Learned report-line reader (port of web/reader.js; trained by tools/train_reader.py).
 * Character n-grams (2-4 within words, sublinear TF-IDF) -> logistic regression over 49 tests + "skip".
 */
object LineReader {
    private lateinit var classes: List<String>
    private lateinit var index: Map<String, Int>
    private lateinit var idf: DoubleArray
    private lateinit var scale: DoubleArray
    private lateinit var intercept: DoubleArray
    private lateinit var w: ByteArray
    private var F = 0
    var confidence = 0.6; private set
    var ready = false; private set

    @Synchronized fun load(ctx: Context) {
        if (ready) return
        val j = JSONObject(ctx.assets.open("reader.json").bufferedReader().readText())
        val c = j.getJSONArray("classes"); classes = List(c.length()) { c.getString(it) }
        val v = j.getJSONArray("vocab"); F = v.length(); index = (0 until F).associateBy { v.getString(it) }
        fun da(n: String) = j.getJSONArray(n).let { a -> DoubleArray(a.length()) { a.getDouble(it) } }
        idf = da("idf"); scale = da("scale"); intercept = da("intercept")
        w = Base64.decode(j.getString("w"), Base64.DEFAULT)
        confidence = j.optDouble("hybrid_conf", 0.6)
        ready = true
    }

    private val INITIALS = Regex("""\b(?:[a-z]\.\s?){2,}(?:[a-z]\b\.?)?""")
    fun norm(s: String): String {
        var t = s.lowercase()
        t = INITIALS.replace(t) { it.value.replace(Regex("[.\\s]"), "") + " " }
        t = t.replace(Regex("[^0-9a-z\\u0900-\\u097f%/+γ]+"), " ")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun grams(s: String): List<String> {
        val out = ArrayList<String>()
        for (word in s.split(' ').filter { it.isNotEmpty() }) {
            val cps = " $word ".codePoints().toArray(); val L = cps.size
            fun g(a: Int, n: Int) = String(cps, a, minOf(n, L - a))
            for (n in 2..4) {
                var off = 0; out += g(off, n)
                while (off + n < L) { off++; out += g(off, n) }
                if (off == 0) break // a short word counts once, as sklearn does
            }
        }
        return out
    }

    fun read(name: String): Pair<String, Double>? {
        if (!ready) return null
        val tf = HashMap<Int, Int>()
        for (g in grams(norm(name))) index[g]?.let { tf[it] = (tf[it] ?: 0) + 1 }
        if (tf.isEmpty()) return "skip" to 0.0
        val x = tf.map { (i, c) -> i to (1 + ln(c.toDouble())) * idf[i] }
        val nrm = sqrt(x.sumOf { it.second * it.second })
        val z = DoubleArray(classes.size) { k -> var s = intercept[k]; val base = k * F; for ((i, v) in x) s += w[base + i] * scale[k] * v / nrm; s }
        val mx = z.max(); val se = z.sumOf { exp(it - mx) }
        val best = z.indices.maxBy { z[it] }
        return classes[best] to exp(z[best] - mx) / se
    }
}
