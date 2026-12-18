package com.organa.app.engine

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** A value that does not fit with the rest of the report, with a likely correction when there is one. */
data class Check(val sev: String, val text: String, val key: String? = null, val fix: Double? = null)

/** "If X reached Y, the organ model would move from p to q": a counterfactual on Organa's own models. */
data class WhatIf(val organ: String, val key: String, val label: String, val from: Double, val to: Double, val unit: String,
                  val p0: Double, val p1: Double, val flips: Boolean)

object Insight {
    // ---------------------------------------------------------------- self-check: catches misread or mistyped values
    /**
     * Report self-check. Lab values are tied to each other by chemistry (LDL + HDL cannot exceed total cholesterol,
     * direct bilirubin is part of total bilirubin, albumin is part of total protein, HbA1c tracks average glucose),
     * so a value that breaks those ties was probably misread by the camera or typed wrong. Values far outside what a
     * living person can have are tested for a slipped decimal point or another unit, and a fix is offered.
     */
    fun selfCheck(r: Report): List<Check> {
        val out = mutableListOf<Check>()
        fun v(k: String) = r.v(k)
        val male = v("sex")
        // 1. impossible values: a slipped decimal or the other unit
        for ((k, x) in r.values) {
            val t = Data.test[k] ?: continue
            val rg = (if (male == 1.0) t.rangeM else if (male == 0.0) t.rangeF else null) ?: t.range ?: t.rangeM ?: continue
            val lo = rg[0]; val hi = rg[1]
            if (hi <= 0) continue
            val wild = x > hi * 12 || (lo > 0 && x < lo / 12)
            if (!wild) continue
            val tries = t.units.drop(1).map { (u, f) -> x * f to "if it was in $u" } +
                listOf(x / 10 to "with the decimal point one place left", x * 10 to "with the decimal point one place right", x / 100 to "with the decimal point two places left")
            val good = tries.firstOrNull { (y, _) -> y >= lo * 0.5 && y <= hi * 2 }
            out += if (good != null) Check("fix", "${t.label} ${fmt(x)} ${t.unit} is not possible in a living person. It reads ${fmt(good.first)} ${good.second}.", k, round(good.first))
            else Check("fix", "${t.label} ${fmt(x)} ${t.unit} is far outside anything seen in people. Check it against the paper.", k)
        }
        // 2. chemistry ties between tests
        val tc = v("tchol"); val hdl = v("hdl"); val ldl = v("ldl"); val tg = v("tg")
        if (tc != null && hdl != null && ldl != null && ldl + hdl > tc + 15)
            out += Check("fix", "LDL ${fmt(ldl)} + HDL ${fmt(hdl)} is more than total cholesterol ${fmt(tc)}. One of the three was misread.", "ldl")
        else if (tc != null && hdl != null && ldl != null && tg != null && tg < 400) {
            val est = tc - hdl - tg / 5 // Friedewald, 1972
            if (est > 20 && abs(ldl - est) > maxOf(30.0, est * 0.35))
                out += Check("check", "LDL ${fmt(ldl)} does not match the other cholesterol values (they give about ${est.roundToInt()}). Labs that measure LDL directly can differ, but check for a misread digit.", "ldl")
        }
        val tb = v("tbil"); val db = v("dbil")
        if (tb != null && db != null && db > tb + 0.05) out += Check("fix", "Direct bilirubin ${fmt(db)} is more than total bilirubin ${fmt(tb)}, but it is part of it. The two may be swapped.", "dbil")
        val alb = v("alb"); val tp = v("tp")
        if (alb != null && tp != null) {
            if (alb >= tp) out += Check("fix", "Albumin ${fmt(alb)} is not less than total protein ${fmt(tp)}, but it is part of it. The two may be swapped.", "alb")
            else if (tp - alb > 5.5 || tp - alb < 1.2) out += Check("check", "Total protein minus albumin (globulin) comes to ${fmt(round(tp - alb))} g/dL, unusual. Check both values.", "tp")
        }
        val a1c = v("hba1c"); val fg = v("fglu")
        if (a1c != null && fg != null && a1c in 4.0..15.0) {
            val eag = 28.7 * a1c - 46.7 // ADAG study, Nathan et al., Diabetes Care 2008
            if (fg > eag + 110 || fg < eag - 90) out += Check("check", "Fasting sugar ${fmt(fg)} and HbA1c ${fmt(a1c)}% do not agree (that HbA1c means an average near ${eag.roundToInt()} mg/dL). Check the units, or whether the sample was fasting.", "fglu")
        }
        val ly = v("lymph"); val eo = v("eos")
        if (ly != null && eo != null && ly + eo > 100) out += Check("fix", "Lymphocytes and eosinophils add up to more than 100%. One was misread.", "lymph")
        val sbp = v("sbp"); val dbp = v("dbp")
        if (sbp != null && dbp != null && dbp >= sbp) out += Check("fix", "The lower BP number ${fmt(dbp)} is not below the upper one ${fmt(sbp)}. They may be swapped.", "dbp")
        return out
    }

    private fun round(x: Double) = (x * 100).roundToInt() / 100.0

    // ---------------------------------------------------------------- what would change the result
    /** Things a person can change. Age, sex and history are left as they are. */
    private val FIXED = setOf("age", "sex", "height", "dm", "htn", "preg", "fracture", "asthma", "noise", "guns", "thx", "cp", "stt", "lvh")

    private fun target(t: TestDef, male: Double?, dir: Int): Double? {
        val rg = (if (male == 1.0) t.rangeM else if (male == 0.0) t.rangeF else null) ?: t.range ?: t.rangeM ?: return null
        return if (dir > 0) rg[1] else rg[0]
    }

    /**
     * For every organ model that flags this person, try moving each out-of-range result (and BP, weight, smoking)
     * to the edge of its normal range, re-run the model, and keep the changes that lower its estimate. A short
     * search then finds the value at which the flag would clear, when one exists. All on the phone, in milliseconds.
     */
    fun whatIf(r: Report, e: Evaluation): List<WhatIf> {
        val male = r.v("sex")
        val flagged = e.models.values.filter { it.ran && it.p >= it.thr }
        if (flagged.isEmpty()) return emptyList()
        data class Move(val key: String, val label: String, val unit: String, val from: Double, val to: Double)
        val moves = mutableListOf<Move>()
        for (l in e.labs) {
            if (l.t.key in FIXED || (l.level != "mid" && l.level != "high")) continue
            val to = target(l.t, male, l.dir) ?: continue
            moves += Move(l.t.key, l.t.label, l.t.unit, l.v, to)
        }
        r.v("sbp")?.takeIf { it > 130 }?.let { moves += Move("sbp", "Upper BP", "mmHg", it, 120.0) }
        r.v("dbp")?.takeIf { it > 85 }?.let { moves += Move("dbp", "Lower BP", "mmHg", it, 80.0) }
        val h = r.v("height"); val w = r.v("weight")
        if (h != null && w != null && h > 0 && w / (h / 100).pow(2) > 25.0 && r.v("bmi") == null)
            moves += Move("weight", "Weight", "kg", w, (24.9 * (h / 100).pow(2)).roundToInt().toDouble())
        r.v("smoke")?.takeIf { it == 2.0 }?.let { moves += Move("smoke", "Smoking", "", 2.0, 1.0) }

        val out = mutableListOf<WhatIf>()
        for (m in flagged) {
            for (mv in moves) {
                val p1 = Engine.evaluate(r.with(mapOf(mv.key to mv.to))).models[m.organ]?.takeIf { it.ran }?.p ?: continue
                if (m.p - p1 < 0.03) continue
                // the smallest change that clears the flag, if reaching the range edge does
                var to = mv.to; var p = p1
                if (p1 < m.thr) {
                    var a = mv.from; var b = mv.to
                    repeat(14) { val mid = (a + b) / 2; val pm = Engine.evaluate(r.with(mapOf(mv.key to mid))).models[m.organ]!!.p; if (pm < m.thr) b = mid else a = mid }
                    to = nice(b, mv.from > mv.to); p = Engine.evaluate(r.with(mapOf(mv.key to to))).models[m.organ]!!.p
                }
                out += WhatIf(m.organ, mv.key, mv.label, mv.from, to, mv.unit, m.p, p, p < m.thr)
            }
        }
        return out.sortedWith(compareByDescending<WhatIf> { it.flips }.thenByDescending { it.p0 - it.p1 }).distinctBy { it.organ to it.key }.take(9)
    }

    /** A value a person can remember: rounded in the direction that still clears the flag. */
    private fun nice(x: Double, down: Boolean): Double {
        val step = when { abs(x) >= 200 -> 5.0; abs(x) >= 20 -> 1.0; abs(x) >= 2 -> 0.1; else -> 0.01 }
        val k = x / step
        return (if (down) kotlin.math.floor(k) else kotlin.math.ceil(k)) * step
    }
}
