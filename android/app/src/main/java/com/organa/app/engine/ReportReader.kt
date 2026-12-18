package com.organa.app.engine

import android.content.Context
import android.graphics.Rect

/** One recognised line of text with its position on the page and its slant (degrees, from the text's own baseline). */
data class OcrLine(val text: String, val box: Rect, val angle: Float = 0f)

data class ReadResult(
    val values: Map<String, Double>,           // canonical units
    val shown: Map<String, String>,            // value as printed, with its unit
    val unknown: List<Pair<String, Double>>,   // "name number" rows no pattern matched: the person can teach these
    val source: Map<String, String> = emptyMap(), // the printed row each value came from, so the person can check it
    val doubt: Set<String> = emptySet(),        // values far outside anything a body produces: probably misread
)

// Reads lab values out of report text. A port of web/report-import.js, plus what the phone camera needs:
// straightening tilted photos, rebuilding table rows, finding the result column, and remembering names the
// person teaches it (on-device learning). Tuned on tools/make_scan_bench.py photographs (see README).
object ReportReader {
    private val RESULT_HEAD = Regex("""^(?:test\s+)?(?:results?|observed\s*values?|observed|values?|your\s+values?|patient\s+values?)\s*:?$""")

    private class P(val l: OcrLine, val x: Double, val y: Double, val left: Double, val right: Double)

    private fun project(lines: List<OcrLine>, deg: Double): List<P> {
        val a = Math.toRadians(deg); val cs = kotlin.math.cos(a); val sn = kotlin.math.sin(a)
        return lines.map { l ->
            val cx = l.box.exactCenterX().toDouble(); val cy = l.box.exactCenterY().toDouble()
            P(l, cx * cs + cy * sn, -cx * sn + cy * cs, cx - l.box.width() / 2.0, cx + l.box.width() / 2.0)
        }
    }

    private fun group(ps: List<P>, h: Int): MutableList<MutableList<P>> {
        val rows = mutableListOf<MutableList<P>>()
        for (p in ps.sortedBy { it.y }) {
            val row = rows.lastOrNull()
            if (row != null && kotlin.math.abs(row.map { it.y }.average() - p.y) < h * 0.5) row += p else rows += mutableListOf(p)
        }
        return rows
    }

    /** How table-like a grouping is: pieces sharing a row, minus pieces that overlap side by side (same column twice). */
    private fun score(rows: List<List<P>>): Double {
        var s = 0.0
        for (r in rows) {
            if (r.size < 2) continue
            val sorted = r.sortedBy { it.left }
            var overlap = 0
            for (i in 1 until sorted.size) if (sorted[i].left < sorted[i - 1].right - 4) overlap++
            s += (r.size - 1) - 3.0 * overlap
        }
        return s
    }

    /**
     * A printed report is a table. Text recognition returns its columns as separate pieces, so put each row back
     * together by position. Photos are rarely straight: the page slant is found by trying angles and keeping the one
     * that lines the pieces up into the most rows. A test name left alone on its row is joined to a following row
     * that holds only its numbers. When the table has a "Result" / "Observed value" header, the piece under it is
     * moved right after the test name, so a reference range printed before the result is never taken for it.
     */
    fun rows(lines: List<OcrLine>): String {
        if (lines.isEmpty()) return ""
        val h = lines.map { it.box.height() }.sorted()[lines.size / 2].coerceAtLeast(8)
        val seed = lines.map { it.angle.toDouble() }.sorted()[lines.size / 2].coerceIn(-10.0, 10.0)
        var bestDeg = 0.0; var best = Double.NEGATIVE_INFINITY
        val tried = (-32..32).map { it * 0.25 } + seed
        for (d in tried) {
            val sc = score(group(project(lines, d), h)) - kotlin.math.abs(d) * 0.01 // prefer straight on ties
            if (sc > best) { best = sc; bestDeg = d }
        }
        Scan.lastAngle = bestDeg
        val ps = project(lines, bestDeg)
        val rows = group(ps, h).map { r -> r.sortedBy { it.left }.toMutableList() }.toMutableList()
        // "AST (SGOT)" alone, then "24  U/L  10 - 40": one row printed in two lines
        val letters = Regex("[A-Za-z\\u0900-\\u097f]{3,}")
        var i = 0
        while (i < rows.size - 1) {
            val a = rows[i]; val b = rows[i + 1]
            val aNameOnly = a.size == 1 && !Data.num.containsMatchIn(a[0].l.text) && letters.containsMatchIn(a[0].l.text)
            val bNoName = !letters.containsMatchIn(b.firstOrNull()?.l?.text?.replace(Regex("(?i)mg|dl|ml|u/l|g/|iu|mmol|pg|ng|fl|%|mm|hr|cumm|lakh"), "") ?: "x")
            if (aNameOnly && bNoName && Data.num.containsMatchIn(b[0].l.text) && b[0].left > a[0].right) { a.addAll(b); rows.removeAt(i + 1) }
            i++
        }
        val width = (ps.maxOf { it.x } - ps.minOf { it.x }).coerceAtLeast(1.0)
        var resultX: Double? = null
        val out = StringBuilder()
        for (r in rows) {
            r.firstOrNull { RESULT_HEAD.matches(it.l.text.lowercase().trim()) }?.let { resultX = it.x }
            val rx = resultX
            if (rx != null && r.size >= 3 && !Data.num.containsMatchIn(r[0].l.text)) {
                val best2 = r.drop(1).filter { Data.num.containsMatchIn(it.l.text) && !RANGE.containsMatchIn(it.l.text) }
                    .minByOrNull { kotlin.math.abs(it.x - rx) }
                if (best2 != null && kotlin.math.abs(best2.x - rx) < width * 0.14 && r.indexOf(best2) > 1) { r.remove(best2); r.add(1, best2) }
            }
            out.append(r.joinToString("   ") { it.l.text }).append('\n')
        }
        return out.toString().trimEnd()
    }

    /** "13.0 - 17.0", "3.5–5.0", "70 to 100": a reference range, never the result. */
    private val RANGE = Regex("""\d+(?:\.\d+)?\s*(?:-|–|—|to)\s*\d+(?:\.\d+)?""")
    private val BOUND = Regex("""^[<>]=?""")

    /** "2 hour", "3rd gen", "75 g": numbers that belong to the test name, not the result. */
    private val NAME_NUM_AFTER = Regex("""^\s*(?:hours?|hrs?\b|nd\b|rd\b|th\b|st\b|gen\b|min\b|g\s+(?:ogtt|glucose)|ogtt)""")

    /** The result among the numbers after a test name: not part of a range or the name, and a bare number before a "< 50" bound. */
    private fun pick(rest: String): MatchResult? {
        val blank = RANGE.replace(rest) { " ".repeat(it.value.length) }
        val all = Data.num.findAll(blank).toList().filter { !NAME_NUM_AFTER.containsMatchIn(blank.substring(it.range.last + 1)) }
        // a number right after a dash is the end of a range the camera broke up ("3-5 -5")
        fun dangling(m: MatchResult) = Regex("""[-–—]\s*$""").containsMatchIn(blank.substring(0, m.range.first))
        return all.firstOrNull { !BOUND.containsMatchIn(it.groupValues[1].trim()) && !dangling(it) }
            ?: all.firstOrNull { !BOUND.containsMatchIn(it.groupValues[1].trim()) } ?: all.firstOrNull() ?: Data.num.find(rest)
    }

    /** Distance from the normal range on a log scale (0 inside it). */
    private fun offness(t: TestDef, v: Double): Double {
        val r = t.range ?: t.rangeM ?: t.rangeF ?: return 0.0
        val lo = r[0]; val hi = r[1]
        if (v <= 0) return 9.0
        return when { lo > 0 && v < lo -> kotlin.math.ln(lo / v); hi.isFinite() && v > hi -> kotlin.math.ln(v / hi); else -> 0.0 }
    }

    /** Far outside anything a living body produces: most likely a misread digit or decimal point. */
    private fun implausible(t: TestDef, v: Double): Boolean {
        val r = t.range ?: t.rangeM ?: t.rangeF ?: return false
        val lo = r[0]; val hi = r[1]
        // salts, albumin, protein, haemoglobin: the body holds these in a narrow band, so 3x out is already a misread
        val k = if (lo > 0 && hi.isFinite() && hi / lo < 2.0) 3.0 else 12.0
        return (hi.isFinite() && v > hi * k) || (lo > 0 && v < lo / k)
    }

    private fun unitIndex(t: TestDef, tail: String): Int {
        if (t.units.size < 2) return 0
        var s = tail.lowercase().replace('μ', 'µ').replace(Regex("mc(?=g)|u(?=mol|g/)"), "µ")
        s = RANGE.replace(s, " ").replace(Regex("""^[\s<>=\d.,]+"""), "")
        val us = t.units.map { (u, _) -> u.lowercase().replace('μ', 'µ') }
        us.indexOfFirst { s.trimStart().startsWith(it) }.let { if (it >= 0) return it }
        // the unit may sit after a flag or the range: take the one printed first
        val at = us.map { s.indexOf(it) }.withIndex().filter { it.value >= 0 }.minByOrNull { it.value }
        return at?.index ?: 0
    }

    private val AGE1 = Regex("""\bage\s*[:/-]?\s*(\d{1,3})\b""")
    private val AGE2 = Regex("""\b(\d{1,3})\s*(?:y|yrs?|years?)\s*[/,]\s*(?:m|f|male|female)\b""")
    private val SEX1 = Regex("""\b(?:sex|gender)\s*[:/-]?\s*(male|female|m|f)\b""")
    private val SEX2 = Regex("""\b\d{1,3}\s*(?:y|yrs?|years?)\s*[/,]\s*(male|female|m|f)\b""")
    private val NAME_NUM = Regex("""^([a-z][a-z .()/%-]{1,40}?)\s*[:\-]?\s+([<>]?\s*\d+(?:\.\d+)?)\b""")

    fun parse(text: String, aliases: Map<String, String> = emptyMap()): ReadResult {
        val found = linkedMapOf<String, Double>(); val shown = linkedMapOf<String, String>(); val unknown = mutableListOf<Pair<String, Double>>()
        val source = linkedMapOf<String, String>(); val doubt = linkedSetOf<String>()
        val all = text.lowercase()
        (AGE1.find(all) ?: AGE2.find(all))?.groupValues?.get(1)?.toDoubleOrNull()?.let { if (it > 0 && it < 110) found["age"] = it }
        (SEX1.find(all) ?: SEX2.find(all))?.groupValues?.get(1)?.let { found["sex"] = if (it.startsWith("m")) 1.0 else 0.0 }

        for (raw in text.replace("\r", "").split("\n")) {
            val line = raw.lowercase().trim().replace(Regex("""(?<![a-z])o(?=[.,]?\d)|(?<=\d[.,])o"""), "0")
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
                    if (Regex("[a-z\\u0900-\\u097f]").findAll(name).count() < 1) continue // a leading serial number
                    if (NAME_NUM_AFTER.containsMatchIn(blank.substring(m.range.last + 1))) continue // "TSH 3rd Gen", "OGTT 2 hour"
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
            val n = pick(rest) ?: continue
            var v = n.groupValues[1].replace(Regex("[<>\\s,]"), "").toDoubleOrNull() ?: continue
            val tail = rest.substring(n.range.last + 1).trim()
            // common Indian report conventions
            if (key == "plt") { if (v > 5000) v /= 1000 else if ("lakh" in tail || (v < 10 && !Regex("""10\^?3|k/""").containsMatchIn(tail))) v *= 100 }
            if (key == "wbc" && v > 500) v /= 1000
            if (key == "bun") { if (!found.containsKey("urea")) { found["urea"] = Math.round(v * 2.14 * 10) / 10.0; shown["urea"] = "BUN ${fmt(v)} → urea" }; continue }
            val t = Data.test[key]
            var ui = if (t != null) unitIndex(t, tail) else 0
            // the printed unit gives an impossible value (a misread "µg" as "Hg", or a wrong unit column): take the unit that fits
            if (t != null && t.units.size > 1 && implausible(t, v * t.units[ui].second)) {
                val alt = t.units.indices.minByOrNull { offness(t, v * t.units[it].second) }
                if (alt != null && !implausible(t, v * t.units[alt].second)) ui = alt
            }
            found[key] = if (t != null) v * t.units[ui].second else v
            shown[key] = if (t != null) "${fmt(v)} ${t.units[ui].first}" else fmt(v)
            source[key] = raw.trim().replace(Regex("\\s{2,}"), "  ")
            if (t != null && implausible(t, found.getValue(key))) doubt += key
        }
        return ReadResult(found, shown, unknown.distinctBy { it.first }.take(12), source, doubt)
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
