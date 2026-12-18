package com.organa.app.engine

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer

/**
 * The offline speech model often writes numbers as words ("one hundred and forty", "एक सौ चालीस", "இரண்டு புள்ளி நான்கு").
 * The value parser needs digits, so this turns number words back into digits in any of Organa's 12 languages.
 * Word lists: assets/numwords.json (tools/make_numwords.py, from Unicode CLDR and num2words). When the model spells a
 * word a little differently, the consonant skeleton still finds it, as long as only one number has that skeleton.
 * English number words are always understood too, because people often say values in English inside other languages.
 */
object NumberWords {
    private class Lang(val words: Map<String, Int>, val skel: Map<String, Int>, val longest: Int, val mult: Map<String, Long>, val point: Set<String>)
    private val langs = HashMap<String, Lang>()
    @Volatile private var loaded = false

    /** Folds spelling variants that speech output mixes freely: nukta, candrabindu vs anusvara, joiners, case. */
    fun norm(s: String): String {
        val sb = StringBuilder()
        for (c in Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)) {
            val o = c.code
            when {
                c == '\u200C' || c == '\u200D' -> {}
                o in 0x0900..0x0DFF && (o and 0x7F) == 0x3C -> {}                          // nukta
                o in 0x0900..0x0DFF && (o and 0x7F) == 0x01 -> sb.append((o + 1).toChar()) // candrabindu -> anusvara
                c == '-' || c == ',' -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        return Normalizer.normalize(sb.toString(), Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ")
    }

    /** Consonants only: Brahmi scripts through VoiceParser.skel, Urdu by dropping vowel letters and marks. */
    private fun skeleton(s: String): String {
        val t = s.replace(" ", "")
        if (t.any { it.code in 0x0600..0x06FF }) {
            val sb = StringBuilder()
            for (c in t) {
                if (c in "اآوےیئءٰ" || c.code in 0x064B..0x0652) continue
                val d = if (c == 'ں') 'ن' else c
                if (sb.isEmpty() || sb.last() != d) sb.append(d)
            }
            return sb.toString()
        }
        return if (t.any { it.code in 0x0900..0x0DFF }) VoiceParser.skel(t) else ""
    }

    @Synchronized fun load(ctx: Context) {
        if (loaded) return
        val root = JSONObject(ctx.assets.open("numwords.json").bufferedReader().use { it.readText() })
        for (code in root.keys()) {
            val o = root.getJSONObject(code)
            val w = HashMap<String, Int>(); var longest = 1
            val sk = HashMap<String, Int>(); val clash = HashSet<String>()
            val wo = o.getJSONObject("w")
            for (k in wo.keys()) {
                val v = wo.getInt(k); val n = norm(k)
                w.putIfAbsent(n, v); w.putIfAbsent(n.replace(" ", ""), v); longest = maxOf(longest, n.split(' ').size)
                val s = skeleton(n)
                if (s.length >= 2) { val had = sk[s]; if (had != null && had != v) clash += s else sk[s] = v }
            }
            clash.forEach { sk.remove(it) }
            val mo = o.getJSONObject("m"); val mult = HashMap<String, Long>()
            for (k in mo.keys()) { val n = norm(k); mult[n] = mo.getLong(k); val bare = n.split(' ').last(); if (n.split(' ').size > 1) mult.putIfAbsent(bare, mo.getLong(k)) }
            val pa = o.getJSONArray("p"); val point = (0 until pa.length()).map { norm(pa.getString(it)) }.toSet()
            langs[code] = Lang(w, sk, longest, mult, point)
        }
        loaded = true
    }

    private val POINT_WORDS = setOf("point", "dot", "decimal", "दशमलव", "پوائنٹ", "اعشاریہ", "புள்ளி", "దశాంశం", "ದಶಮಾಂಶ", "ദശാംശം", "দশমিক", "દશાંશ", "ਦਸ਼ਮਲਵ", "ଦଶମିକ")
    private fun isPoint(tok: String, langs: List<Lang>): Boolean {
        val t = norm(tok)
        if (t in POINT_WORDS || langs.any { t in it.point }) return true
        // "point" said in English inside an Indian language: पॉइंट, பாயிண்ட், ಪಾಯಿಂಟ್ ... all reduce to P-(Y)-N-T
        val sk = VoiceParser.skel(tok)
        return sk == "PNT" || sk == "PYNT"
    }

    fun toDigits(text: String, code: String): String {
        if (text.isBlank()) return text
        val langs = listOfNotNull(this.langs[code], if (!code.startsWith("en")) this.langs["en-IN"] else null)
        if (langs.isEmpty()) return text
        val en = code.startsWith("en")
        val toks = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val keys = toks.map { norm(it) }

        fun numAt(i: Int): Pair<Int, Int>? {
            if (i >= toks.size) return null
            keys[i].toIntOrNull()?.let { if (it in 0..999 && keys[i].all { c -> c in '0'..'9' }) return it to 1 }
            for (l in langs) for (n in minOf(l.longest, toks.size - i) downTo 1) {
                val k = keys.subList(i, i + n).joinToString(" ")
                (l.words[k] ?: if (n > 1) l.words[k.replace(" ", "")] else null)?.let { return it to n }
            }
            // spelt a little differently: same consonants, and only one number has them
            for (l in langs) for (n in minOf(l.longest, toks.size - i) downTo 1) {
                val sk = skeleton(keys.subList(i, i + n).joinToString(""))
                if (sk.length >= 2) l.skel[sk]?.let { return it to n }
            }
            return null
        }
        fun multAt(i: Int): Long? = if (i >= toks.size) null else langs.firstNotNullOfOrNull { it.mult[keys[i]] }

        val out = ArrayList<String>()
        var i = 0
        while (i < toks.size) {
            val a = numAt(i)
            if (a == null) { out += toks[i]; i++; continue }
            var v = a.first.toLong(); var j = i + a.second
            // "two thousand five hundred", "दो लाख"
            while (true) {
                val m = multAt(j) ?: break
                v *= m; j++
                val rest = numAt(j)
                if (rest != null && rest.first < m) { v += rest.first; j += rest.second } else break
            }
            // "one hundred and forty"
            if (v >= 100 && v % 100 == 0L && j + 1 < toks.size && keys[j] == "and") numAt(j + 1)?.takeIf { it.first < 100 }?.let { v += it.first; j += 1 + it.second }
            // English habit "one forty" = 140 (not inside "one twenty by eighty"'s second half: that is a plain 80)
            if (en || langs.size > 1) if (v in 1..9 && a.second == 1) numAt(j)?.takeIf { it.first in 10..99 }?.let { v = v * 100 + it.first; j += it.second }
            var s = v.toString()
            // "two point four", "दो दशमलव चार"
            if (j < toks.size && isPoint(toks[j], langs)) {
                val ds = StringBuilder(); var k = j + 1
                while (k < toks.size) {
                    val d = numAt(k) ?: break
                    if (ds.isNotEmpty() && d.first > 9) break
                    ds.append(d.first); k += d.second
                    if (d.first > 9) break
                }
                if (ds.isNotEmpty()) { s += "." + ds; j = k }
            }
            out += s; i = j
        }
        return out.joinToString(" ")
    }
}
