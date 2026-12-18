package com.organa.app.engine

import java.text.Normalizer

// Two-way voice: a port of web/voice.js and web/i18n.js.
// Test names are matched across scripts by a "consonant skeleton": the nine Brahmi-derived Unicode blocks share one
// layout, so any of them maps onto Devanagari, and loanwords like "sugar" (शुगर, சுகர், ಶುಗರ್, ഷുഗർ) all reduce to S-K-R.

data class Heard(val values: Map<String, Double>, val said: Map<String, String>, val intents: List<String>)

object VoiceParser {
    private val chillu: Map<Char, Char> by lazy { Data.voice.getJSONObject("chillu").let { o -> o.keys().asSequence().associate { it[0] to o.getString(it)[0] } } }

    fun toDeva(s: String): String {
        val t = s.replace("‌", "").replace("‍", "").replace("റ്റ", "ട")
        val sb = StringBuilder()
        for (ch in t) {
            val c = chillu[ch] ?: ch
            sb.append(if (c.code in 0x0980..0x0D7F) (0x0900 + (c.code - 0x0900) % 0x80).toChar() else c)
        }
        return sb.toString()
    }

    fun digits(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            val o = ch.code
            sb.append(
                when {
                    o in 0x0966..0x0D6F && (o - 0x0966) % 0x80 in 0..9 && Character.isDigit(ch) -> ('0' + Character.getNumericValue(ch))
                    o in 0x0660..0x0669 -> ('0' + (o - 0x0660)); o in 0x06F0..0x06F9 -> ('0' + (o - 0x06F0)); ch == '٫' -> '.'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private val CLS = HashMap<Int, Char>().apply {
        listOf(Triple(0x15, 0x18, 'K'), Triple(0x19, 0x19, 'N'), Triple(0x1A, 0x1D, 'C'), Triple(0x1E, 0x1E, 'N'), Triple(0x1F, 0x22, 'T'), Triple(0x23, 0x23, 'N'),
            Triple(0x24, 0x27, 'T'), Triple(0x28, 0x29, 'N'), Triple(0x2A, 0x2D, 'P'), Triple(0x2E, 0x2E, 'M'), Triple(0x2F, 0x2F, 'Y'), Triple(0x30, 0x31, 'R'),
            Triple(0x32, 0x34, 'L'), Triple(0x35, 0x35, 'P'), Triple(0x36, 0x38, 'S'), Triple(0x39, 0x39, 'H'), Triple(0x58, 0x5A, 'K'), Triple(0x5B, 0x5B, 'C'),
            Triple(0x5C, 0x5D, 'R'), Triple(0x5E, 0x5E, 'P'), Triple(0x5F, 0x5F, 'Y')).forEach { (a, b, c) -> for (o in a..b) put(o, c) }
    }

    fun skel(s: String): String {
        val out = StringBuilder(); var prevVirama = false
        for (ch in toDeva(Normalizer.normalize(s, Normalizer.Form.NFC))) {
            val o = ch.code - 0x0900
            if (o == 0x4D) { prevVirama = true; continue }
            val c = CLS[o]
            if (c != null) { if (!(prevVirama && out.endsWith(c))) out.append(c); prevVirama = false }
        }
        return out.toString()
    }

    private val EN = HashMap<String, String>(); private val SK = HashMap<String, String>(); private val NAT = LinkedHashMap<String, String>()
    private lateinit var YEARS: Set<String>; private lateinit var KILO: Set<String>
    private lateinit var POINT: Regex; private lateinit var BY: Regex
    private lateinit var INTENTS: List<Triple<String, Regex, List<String>>>
    private var ready = false

    private fun init() {
        if (ready) return
        val v = Data.voice; val vocab = v.getJSONObject("vocab")
        for (k in vocab.keys()) {
            val e = vocab.getJSONObject(k)
            e.optJSONArray("en")?.let { a -> for (i in 0 until a.length()) EN[a.getString(i)] = k }
            e.optJSONArray("dv")?.let { a -> for (i in 0 until a.length()) { val s = skel(a.getString(i).replace(Regex("\\s+"), "")); if (s.length >= 3) SK[s] = k } }
            e.optJSONArray("nat")?.let { a -> for (i in 0 until a.length()) NAT[a.getString(i)] = k }
        }
        fun set(n: String) = v.getJSONArray(n).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
        YEARS = set("years"); KILO = set("kilo")
        POINT = Regex(v.getString("point"), RegexOption.IGNORE_CASE); BY = Regex(v.getString("by"), RegexOption.IGNORE_CASE)
        val it = v.getJSONObject("intents")
        INTENTS = it.keys().asSequence().map { k -> val d = it.getJSONObject(k); Triple(k, Regex(d.getString("re"), RegexOption.IGNORE_CASE), d.getJSONArray("nat").let { a -> (0 until a.length()).map { i -> a.getString(i) } }) }.toList()
        ready = true
    }

    /** A test name heard with a letter or two wrong ("creatonine", "hemoglobn"): the closest English name, if it is close enough. */
    private fun near(w: String): String? {
        if (w.length < 5 || !w.all { it in 'a'..'z' }) return null
        val most = if (w.length >= 8) 2 else 1
        var best: String? = null; var bestD = most + 1; var tie = false
        for ((k, v) in EN) {
            if (' ' in k || kotlin.math.abs(k.length - w.length) > most) continue
            val d = dist(w, k)
            if (d < bestD) { bestD = d; best = v; tie = false } else if (d == bestD && v != best) tie = true
        }
        return if (bestD <= most && !tie) best else null
    }
    private fun dist(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    private val NUMW = Regex("""^\d+(?:\.\d+)?$""")
    private fun isNum(w: String) = NUMW.matches(w)
    private val INDIC = Regex("[ऀ-ൿ]")

    fun parse(text: String): Heard {
        init()
        val clean = digits(Normalizer.normalize(text, Normalizer.Form.NFC)).replace(POINT, "$1.$2").replace(Regex("""(\d),(\d{3})\b"""), "$1$2")
            .replace(Regex("""(\d+(?:\.\d+)?)\s*/\s*(\d+)"""), "$1 / $2").replace(Regex("[,;:=!?।॥،۔]"), " ").replace(Regex("""(\d)\.(?!\d)"""), "$1 ")
        val toks = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.replace(Regex("^[(\"'“”‘’]+|[)\"'“”‘’.]+$"), "") }.filter { it.isNotEmpty() }
        val low = toks.map { it.lowercase().replace('-', ' ') }
        val found = linkedMapOf<String, Double>(); val said = linkedMapOf<String, String>()
        fun take(k: String, v: Double, phrase: String) { if (!found.containsKey(k)) { found[k] = v; said[k] = phrase } }
        var i = 0
        while (i < toks.size) {
            if (isNum(toks[i])) {
                val nx = low.getOrNull(i + 1)
                if (nx != null && nx in YEARS) take("age", toks[i].toDouble(), "${toks[i]} ${toks[i + 1]}")
                else if (nx != null && nx in KILO) take("weight", toks[i].toDouble(), "${toks[i]} ${toks[i + 1]}")
                i++; continue
            }
            var hit: Triple<String, Int, String>? = null
            var n = minOf(4, toks.size - i)
            while (n >= 1 && hit == null) {
                val win = toks.subList(i, i + n)
                if (win.none(::isNum)) {
                    val en = low.subList(i, i + n).joinToString(" "); val nat = win.joinToString(" ")
                    val k = EN[en] ?: NAT[nat] ?: (if (INDIC.containsMatchIn(nat)) skel(win.joinToString("")).let { s -> if (s.length >= 3) SK[s] ?: SK[s.replace('C', 'S')] else null } else null)
                        ?: (if (n == 1 && nat.length >= 3) NAT.entries.firstOrNull { (w, _) -> w.length >= 3 && nat.startsWith(w) }?.value else null)
                        ?: (if (n == 1) near(low[i]) else null)
                    if (k != null) hit = Triple(k, n, nat)
                }
                n--
            }
            if (hit == null) { i++; continue }
            val nums = mutableListOf<Pair<Double, Int>>()
            var j = i + hit.second
            while (j < minOf(toks.size, i + hit.second + 5) && nums.size < 2) {
                if (isNum(toks[j])) nums += toks[j].toDouble() to j
                else if (nums.size == 1 && !BY.matches(toks[j])) break
                else if (nums.isEmpty() && (EN.containsKey(low[j]) || NAT.containsKey(toks[j]))) break
                j++
            }
            if (nums.isEmpty()) { i += hit.second; continue }
            if (hit.first == "bp") {
                val a = nums[0]; val b = nums.getOrNull(1)?.takeIf { it.first < a.first }
                take("sbp", a.first, "${hit.third} ${fmt(a.first)}${if (b != null) "/" + fmt(b.first) else ""}")
                if (b != null) take("dbp", b.first, "")
                i = (b ?: a).second + 1
            } else { take(hit.first, nums[0].first, "${hit.third} ${fmt(nums[0].first)}"); i = nums[0].second + 1 }
        }
        val intents = INTENTS.filter { (_, re, nat) -> re.containsMatchIn(clean) || nat.any { clean.contains(it) } }.map { it.first }
        return Heard(found, said, intents)
    }
}

/** Fixed, reviewable reply templates in 12 languages (web/i18n.js). Nothing is generated, so nothing is made up. */
object I18n {
    private fun pick(lang: String) = Data.i18n.getJSONObject("L").let { if (it.has(lang)) it.getJSONObject(lang) else it.getJSONObject("en-IN") }
    private fun en() = Data.i18n.getJSONObject("L").getJSONObject("en-IN")
    fun t(lang: String, key: String, vars: Map<String, String> = emptyMap()): String {
        val s = pick(lang).optString(key).ifEmpty { en().optString(key) }
        return Regex("""\{(\w+)\}""").replace(s) { vars[it.groupValues[1]] ?: "" }
    }
    private fun arrWord(lang: String, field: String, idx: Int): String? {
        if (idx < 0) return null
        return pick(lang).optJSONArray(field)?.optString(idx)?.ifEmpty { null } ?: en().optJSONArray(field)?.optString(idx)?.ifEmpty { null }
    }
    fun organWord(lang: String, id: String): String = arrWord(lang, "o", idxOf("org", id)) ?: id
    fun specWord(lang: String, key: String): String = arrWord(lang, "p", idxOf("spc", key)) ?: key
    fun statusWord(lang: String, level: String): String = arrWord(lang, "st", when (level) { "low" -> 0; "mid" -> 1; "high" -> 2; else -> 3 }) ?: level
    fun listSep(lang: String) = if (lang == "ur-IN") "، " else ", "
    fun stop(lang: String) = when (lang) { "hi-IN", "bn-IN", "pa-IN", "or-IN" -> "।"; "ur-IN" -> "۔"; else -> "." }
    fun regionOrgan(region: String): String? = Data.i18n.getJSONObject("regionOrgan").optString(region).ifEmpty { null }
    private fun idxOf(arr: String, id: String) = Data.i18n.getJSONArray(arr).let { a -> (0 until a.length()).firstOrNull { a.getString(it) == id } ?: -1 }
}
