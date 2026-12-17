package com.organa.app.engine

import android.content.Context
import android.graphics.Rect

/** One recognised line of text with its position on the page. */
data class OcrLine(val text: String, val box: Rect)

data class ReadResult(
    val values: Map<String, Double>,           // canonical units
    val shown: Map<String, String>,            // value as printed, with its unit
    val unknown: List<Pair<String, Double>>,   // "name number" rows no pattern matched: the person can teach these
)

// Reads lab values out of report text. A port of web/report-import.js, plus two things the phone needs:
// rebuilding table rows from camera text, and remembering names the person teaches it (on-device learning).
object ReportReader {

    /** A printed report is a table. Text recognition returns its columns as separate blocks, so put each row back together by position. */
    fun rows(lines: List<OcrLine>): String {
        if (lines.isEmpty()) return ""
        val h = lines.map { it.box.height() }.sorted()[lines.size / 2].coerceAtLeast(8)
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (l in lines.sortedBy { it.box.centerY() }) {
            val row = rows.lastOrNull()
            if (row != null && kotlin.math.abs(row.map { it.box.centerY() }.average() - l.box.centerY()) < h * 0.55) row += l else rows += mutableListOf(l)
        }
        return rows.joinToString("\n") { r -> r.sortedBy { it.box.left }.joinToString("   ") { it.text } }
    }

    private fun unitIndex(t: TestDef, tail: String): Int {
        if (t.units.size < 2) return 0
        val s = tail.lowercase().replace('μ', 'µ').replace(Regex("mc(?=g)|u(?=mol|g/)"), "µ")
        val i = t.units.indexOfFirst { (u, _) -> s.trimStart().startsWith(u.lowercase().replace('μ', 'µ')) }
        return if (i < 0) 0 else i
    }

    private val AGE1 = Regex("""\bage\s*[:/-]?\s*(\d{1,3})\b""")
    private val AGE2 = Regex("""\b(\d{1,3})\s*(?:y|yrs?|years?)\s*[/,]\s*(?:m|f|male|female)\b""")
    private val SEX1 = Regex("""\b(?:sex|gender)\s*[:/-]?\s*(male|female|m|f)\b""")
    private val SEX2 = Regex("""\b\d{1,3}\s*(?:y|yrs?|years?)\s*[/,]\s*(male|female|m|f)\b""")
    private val NAME_NUM = Regex("""^([a-z][a-z .()/%-]{1,40}?)\s*[:\-]?\s+([<>]?\s*\d+(?:\.\d+)?)\b""")

    fun parse(text: String, aliases: Map<String, String> = emptyMap()): ReadResult {
        val found = linkedMapOf<String, Double>(); val shown = linkedMapOf<String, String>(); val unknown = mutableListOf<Pair<String, Double>>()
        val all = text.lowercase()
        (AGE1.find(all) ?: AGE2.find(all))?.groupValues?.get(1)?.toDoubleOrNull()?.let { if (it > 0 && it < 110) found["age"] = it }
        (SEX1.find(all) ?: SEX2.find(all))?.groupValues?.get(1)?.let { found["sex"] = if (it.startsWith("m")) 1.0 else 0.0 }

        for (raw in text.replace("\r", "").split("\n")) {
            val line = raw.lowercase().trim()
            if (line.isEmpty() || line.length > 160) continue
            var hit: Pair<String, Int>? = null
            // 1. names this person has taught the phone
            NAME_NUM.find(line)?.let { m -> aliases[normName(m.groupValues[1])]?.let { k -> hit = k to m.groups[1]!!.range.last + 1 } }
            // 2. the learned reader: the name is everything before the first value
            var learnedSkip = false
            if (hit == null && LineReader.ready) {
                val blank = line.replace(Regex("""\([^)]*\)""")) { " ".repeat(it.value.length) }
                for (m in Data.num.findAll(blank)) {
                    val name = line.substring(0, m.range.first)
                    if (Regex("[a-z\\u0900-\\u097f]").findAll(name).count() < 2) continue // "S.G.O.T." counts
                    if (Regex("^(?:st|nd|rd|th)\\b").containsMatchIn(blank.substring(m.range.last + 1))) continue // "TSH 3rd Gen"
                    var r = LineReader.read(name)
                    // other ratios share "creatinine ratio" with urine ACR, so ACR must say what it is
                    if (r != null && r.first == "uacr" && !Regex("alb|acr|micro").containsMatchIn(name)) r = "skip" to 1.0
                    if (r != null && r.second >= LineReader.confidence) { if (r.first == "skip") learnedSkip = true else hit = r.first to m.range.first }
                    break
                }
            }
            if (learnedSkip) continue
            // 3. the shared name patterns, when the learned reader is unsure
            if (hit == null) for ((k, rx) in Data.syn) { val m = rx.find(line) ?: continue; hit = k to (m.range.last + 1); break }
            val h = hit
            if (h == null) {
                NAME_NUM.find(line)?.let { m -> m.groupValues[2].replace(Regex("[<>\\s]"), "").toDoubleOrNull()?.let { unknown += m.groupValues[1].trim() to it } }
                continue
            }
            val (key, end) = h
            if (key.startsWith("_") || found.containsKey(key)) continue
            val rest = line.substring(end).replace(Regex("""\([^)]*\)"""), " ")
            val n = Data.num.find(rest) ?: continue
            var v = n.groupValues[1].replace(Regex("[<>\\s,]"), "").toDoubleOrNull() ?: continue
            val tail = rest.substring(n.range.last + 1).trim()
            // common Indian report conventions
            if (key == "plt") { if (v > 5000) v /= 1000 else if ("lakh" in tail || (v < 10 && !Regex("""10\^?3|k/""").containsMatchIn(tail))) v *= 100 }
            if (key == "wbc" && v > 500) v /= 1000
            if (key == "bun") { if (!found.containsKey("urea")) { found["urea"] = Math.round(v * 2.14 * 10) / 10.0; shown["urea"] = "BUN ${fmt(v)} → urea" }; continue }
            val t = Data.test[key]
            val ui = if (t != null) unitIndex(t, tail) else 0
            found[key] = if (t != null) v * t.units[ui].second else v
            shown[key] = if (t != null) "${fmt(v)} ${t.units[ui].first}" else fmt(v)
        }
        return ReadResult(found, shown, unknown.distinctBy { it.first }.take(12))
    }

    fun normName(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
}

/** Names the person has taught Organa, kept only on this phone. */
class AliasStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("aliases", Context.MODE_PRIVATE)
    fun all(): Map<String, String> = prefs.all.mapValues { it.value.toString() }
    fun teach(name: String, key: String) = prefs.edit().putString(ReportReader.normName(name), key).apply()
    fun forget(name: String) = prefs.edit().remove(name).apply()
}
