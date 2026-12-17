package com.organa.app.engine

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

// A line-for-line port of the web app's evaluation (web/labs.js, web/app.js, web/care.js).
// Everything runs on the phone: no value ever leaves the device.

/** Levels, as on the web: low = within range (good), mid = borderline, high = clearly outside, na = no range. */
val LEVEL_RANK = mapOf("na" to 0, "low" to 1, "mid" to 2, "high" to 3)
fun worst(a: String, b: String) = if ((LEVEL_RANK[b] ?: 0) > (LEVEL_RANK[a] ?: 0)) b else a

data class LabResult(val t: TestDef, val v: Double, val level: String, val text: String, val dir: Int)
data class Score(val key: String, val label: String, val value: String, val level: String, val text: String, val region: String?, val src: String)
data class Contribution(val label: String, val c: Double)
data class ModelResult(
    val organ: String, val missing: List<String> = emptyList(), val p: Double = 0.0, val lo: Double = 0.0, val hi: Double = 0.0,
    val thr: Double = 0.5, val contrib: List<Contribution> = emptyList(), val imputed: List<String> = emptyList(),
    /** split-conformal answer: "yes", "no" or "unsure" (null for models without calibration) */
    val conf: String? = null,
) {
    val ran get() = missing.isEmpty()
    val level get() = if (p >= max(0.8, thr)) "high" else if (p >= thr) "mid" else "low"
}
data class Alert(val sev: String, val text: String)
data class SpecNeed(val key: String, var sev: String, val reasons: MutableList<String>, val regions: MutableList<String>)
data class Triage(val sev: String, val specs: List<SpecNeed>, val alerts: List<Alert>)

data class Evaluation(
    val labs: List<LabResult>, val scores: Map<String, Score>, val pheno: Pair<Double, Double>?,
    val models: Map<String, ModelResult>, val regions: Map<String, String>, val triage: Triage,
)

private fun sigm(z: Double) = 1 / (1 + exp(-z))
private fun quantile(a: List<Double>, f: Double): Double {
    if (a.isEmpty()) return 0.0
    val s = a.sorted(); val i = (s.size - 1) * f; val l = i.toInt()
    return s[l] + (s[min(l + 1, s.size - 1)] - s[l]) * (i - l)
}
fun fmt(v: Double): String = if (v == v.roundToInt().toDouble() && kotlin.math.abs(v) < 1e7) v.roundToInt().toString() else "%.1f".format(v).trimEnd('0').trimEnd('.')

object Engine {
    // ---------------------------------------------------------------- one value against its range
    fun classify(t: TestDef, v: Double, male: Int?, age: Double?): Triple<String, String, Int>? {
        if (t.maleOnly && male == 0) return null
        if (t.ageBands) {
            val cut = if (age != null && age >= 75) 450.0 else 125.0
            return when {
                v < cut -> Triple("low", "below ${fmt(cut)} (rule-out)", 0)
                v < cut * 3 -> Triple("mid", "above ${fmt(cut)}", 1)
                else -> Triple("high", "well above ${fmt(cut)}", 1)
            }
        }
        t.bands?.let { bands ->
            val b = bands.firstOrNull { v >= it.lo && v < it.hi } ?: return null
            val normalLo = bands.firstOrNull { it.level == "low" }?.lo ?: 0.0
            return Triple(b.level, b.text, if (b.level == "low") 0 else if (v < normalLo) -1 else 1)
        }
        val r = t.range ?: when (male) {
            1 -> t.rangeM; 0 -> t.rangeF
            else -> if (t.rangeM != null && t.rangeF != null) doubleArrayOf(min(t.rangeM[0], t.rangeF[0]), max(t.rangeM[1], t.rangeF[1])) else null
        } ?: return Triple("na", t.note ?: "no single reference range", 0)
        val (lo, hi) = r[0] to r[1]
        if (v in lo..hi) return Triple("low", "within range", 0)
        val width = if (hi.isFinite()) hi - lo else lo
        val off = if (v < lo) (lo - v) / width else (v - hi) / width
        return Triple(if (off <= 0.25) "mid" else "high", if (v < lo) "below range" else "above range", if (v < lo) -1 else 1)
    }

    // ---------------------------------------------------------------- published equations
    fun eGFR(creat: Double?, age: Double?, male: Int?): Double? { // CKD-EPI 2021, race-free (Inker et al., NEJM 2021)
        if (creat == null || age == null || male == null || age < 18) return null
        val k = if (male == 1) 0.9 else 0.7; val a = if (male == 1) -0.302 else -0.241
        return 142 * min(creat / k, 1.0).pow(a) * max(creat / k, 1.0).pow(-1.2) * 0.9938.pow(age) * (if (male == 1) 1.0 else 1.012)
    }
    private fun gfrStage(g: Double) = when {
        g >= 90 -> Triple("G1", "low", "normal"); g >= 60 -> Triple("G2", "low", "mildly decreased (normal for many older adults)")
        g >= 45 -> Triple("G3a", "mid", "mildly to moderately decreased"); g >= 30 -> Triple("G3b", "high", "moderately to severely decreased")
        g >= 15 -> Triple("G4", "high", "severely decreased"); else -> Triple("G5", "high", "kidney failure range")
    }
    fun fib4(age: Double?, ast: Double?, alt: Double?, plt: Double?): Double? { // Sterling et al., Hepatology 2006
        if (age == null || ast == null || alt == null || plt == null || alt <= 0 || plt <= 0) return null
        return age * ast / (plt * sqrt(alt))
    }
    private val PCE = mapOf(
        "f/white" to doubleArrayOf(-29.799, 4.884, 13.540, -3.114, -13.578, 3.149, 2.019, 0.0, 1.957, 0.0, 7.574, -1.665, 0.661, 0.9665, -29.18),
        "f/black" to doubleArrayOf(17.114, 0.0, 0.940, 0.0, -18.920, 4.475, 29.291, -6.432, 27.820, -6.087, 0.691, 0.0, 0.874, 0.9533, 86.61),
        "m/white" to doubleArrayOf(12.344, 0.0, 11.853, -2.664, -7.990, 1.769, 1.797, 0.0, 1.764, 0.0, 7.837, -1.795, 0.658, 0.9144, 61.18),
        "m/black" to doubleArrayOf(2.469, 0.0, 0.302, 0.0, -0.307, 0.0, 1.916, 0.0, 1.809, 0.0, 0.549, 0.0, 0.645, 0.8954, 19.54),
    )
    fun pce(male: Int?, black: Boolean, age: Double?, tc: Double?, hdl: Double?, sbp: Double?, treated: Boolean, smoker: Boolean, dm: Boolean): Double? {
        if (male == null || age == null || tc == null || hdl == null || sbp == null || age < 40 || age > 79) return null // Goff et al., Circulation 2014
        val c = PCE["${if (male == 1) "m" else "f"}/${if (black) "black" else "white"}"]!!
        val la = ln(age); val lt = ln(tc); val lh = ln(hdl); val ls = ln(sbp); val sm = if (smoker) 1.0 else 0.0
        val s = c[0] * la + c[1] * la * la + c[2] * lt + c[3] * la * lt + c[4] * lh + c[5] * la * lh +
            (if (treated) c[6] * ls + c[7] * la * ls else c[8] * ls + c[9] * la * ls) + c[10] * sm + c[11] * la * sm + c[12] * (if (dm) 1.0 else 0.0)
        return 1 - c[13].pow(exp(s - c[14]))
    }
    fun phenoAge(age: Double?, alb: Double?, creat: Double?, glu: Double?, crp: Double?, lymph: Double?, mcv: Double?, rdw: Double?, alp: Double?, wbc: Double?): Double? {
        if (listOf(age, alb, creat, glu, crp, lymph, mcv, rdw, alp, wbc).any { it == null }) return null // Levine et al., Aging 2018
        val xb = -19.907 - 0.0336 * alb!! * 10 + 0.0095 * creat!! * 88.42 + 0.1953 * glu!! / 18.016 + 0.0954 * ln(max(crp!!, 0.01) / 10) -
            0.0120 * lymph!! + 0.0268 * mcv!! + 0.3306 * rdw!! + 0.00188 * alp!! + 0.0554 * wbc!! + 0.0804 * age!!
        val g = 0.0076927; val m = 1 - exp(-exp(xb) * (exp(120 * g) - 1) / g)
        val pa = 141.50225 + ln(-0.00553 * ln(1 - m)) / 0.090165
        return pa.takeIf { it.isFinite() }
    }

    // ---------------------------------------------------------------- twelve organ models
    private val NEED = mapOf(
        "liver" to listOf("alt", "ast", "tbil", "alb"), "kidney" to listOf("creat", "urea"), "pancreas" to listOf("glu2h", "bmi"),
        "thyroid" to listOf("tsh", "tt4"), "fattyliver" to listOf("age", "bmi", "alt", "tg"), "fibrosis" to listOf("age", "ast", "alt", "plt"),
        "bones" to listOf("age", "weight"), "lungs" to listOf("age", "smoker"), "gallbladder" to listOf("age", "bmi", "alt", "tchol"),
        "hearing" to listOf("age", "smoker"), "gums" to listOf("age", "smoker"),
    )
    val MODEL_REGION = mapOf("heart" to "heart", "liver" to "liver", "fattyliver" to "liver", "fibrosis" to "liver", "kidney" to "kidneys", "pancreas" to "pancreas",
        "thyroid" to "thyroid", "bones" to "bones", "lungs" to "airways", "gallbladder" to "biliary", "hearing" to "ears", "gums" to "mouth")

    private fun inputs(organ: String, r: Report): Map<String, Double?> {
        val male = r.v("sex")
        return when (organ) {
            "liver" -> mapOf("age" to r.v("age"), "male" to male, "tbil" to r.v("tbil"), "dbil" to r.v("dbil"), "alp" to r.v("alp"), "alt" to r.v("alt"), "ast" to r.v("ast"), "tp" to r.v("tp"), "alb" to r.v("alb"))
            "kidney" -> mapOf("age" to r.v("age"), "bp" to r.v("dbp"), "glu" to r.v("fglu"), "urea" to r.v("urea"), "creat" to r.v("creat"), "na" to r.v("na"), "k" to r.v("k"), "hb" to r.v("hb"), "htn" to r.v("htn"), "dm" to r.v("dm"))
            "pancreas" -> mapOf("glu2h" to r.v("glu2h"), "bmi" to r.bmi(), "age" to r.v("age"), "dbp" to r.v("dbp"), "preg" to if (male == 1.0) 0.0 else r.v("preg"))
            "thyroid" -> mapOf("age" to r.v("age"), "male" to male, "tsh" to r.v("tsh"), "t3" to r.v("t3"), "tt4" to r.v("t4"), "on_thyroxine" to r.v("thx"))
            else -> {
                val sm = r.v("smoke")
                val g = mutableMapOf("age" to r.v("age"), "male" to male, "bmi" to r.bmi(), "waist" to r.v("waist"), "weight" to r.v("weight"), "height" to r.v("height"),
                    "dm" to r.v("dm"), "fracture" to r.v("fracture"), "asthma" to r.v("asthma"), "noisejob" to r.v("noise"), "firearms" to r.v("guns"),
                    "smoker" to sm?.let { if (it == 2.0) 1.0 else 0.0 }, "exsmoker" to sm?.let { if (it == 1.0) 1.0 else 0.0 })
                for (k in listOf("alt", "ast", "ggt", "tg", "hdl", "ldl", "tchol", "fglu", "crp", "hba1c", "plt", "alb", "alp", "ca", "phos", "creat", "vitd", "eos", "wbc", "hb")) g[k] = r.v(k)
                g
            }
        }
    }

    private fun scoreLinear(m: OrganModel, organ: String, r: Report): ModelResult {
        val x = inputs(organ, r)
        val missing = (NEED[organ] ?: emptyList()).filter { x[it] == null }
        if (missing.isNotEmpty()) return ModelResult(organ, missing = missing)
        val fa = m.features.firstOrNull { it.key == "age" }
        val age = x["age"]
        if (fa?.lo != null && fa.hi != null && age != null && (age < fa.lo || age > fa.hi)) return ModelResult(organ, missing = listOf("age ${fmt(fa.lo)}–${fmt(fa.hi)}"))
        val imputed = mutableListOf<String>()
        val v = m.features.map { f ->
            var a = x[f.key] ?: run { imputed += f.label; f.median }
            if (f.kind == "num" && f.lo != null && f.hi != null) a = min(f.hi, max(f.lo, a))
            if (f.transform == "log") ln(max(a, 1e-3)) else a
        }
        return finish(m, organ, v, m.features.map { it.label }, imputed)
    }

    private fun scoreHeart(m: OrganModel, r: Report): ModelResult {
        val age = r.v("age"); val cp = r.v("cp")
        val missing = listOfNotNull(if (age == null) "age" else null, if (cp == null) "chest pain type" else null)
        if (missing.isNotEmpty()) return ModelResult("heart", missing = missing)
        val male = r.v("sex"); val sbp = r.v("sbp"); val fg = r.v("fglu")
        val imputed = listOfNotNull(if (male == null) "Sex" else null, if (r.v("stt") == null) "ECG ST-T" else null, if (sbp == null) "Systolic BP" else null, if (fg == null) "Fasting glucose" else null)
        fun b(x: Boolean) = if (x) 1.0 else 0.0
        val v = listOf(age!!, male ?: 1.0, b(cp == 1.0), b(cp == 2.0), b(cp == 3.0), sbp ?: m.medianSbp, b(sbp == null),
            if (fg == null) 0.0 else b(fg > 120), b(fg == null), r.v("stt") ?: 0.0, r.v("lvh") ?: 0.0)
        val labels = listOf("Age", "Male sex", "Typical angina", "Atypical chest pain", "Non-anginal pain", "Systolic BP", "BP not recorded", "Fasting glucose > 120", "Glucose not recorded", "ECG ST-T change", "ECG LVH")
        return finish(m, "heart", v, labels, imputed)
    }

    private fun finish(m: OrganModel, organ: String, v: List<Double>, labels: List<String>, imputed: List<String>): ModelResult {
        fun z(c0: Double, c: (Int) -> Double) = v.indices.fold(c0) { s, i -> s + c(i) * (v[i] - m.mean[i]) / m.scale[i] }
        val p = sigm(z(m.intercept) { m.coef[it] })
        val boot = m.boot.map { row -> sigm(z(row[0]) { row[it + 1] }) }
        val contrib = labels.indices.map { Contribution(labels[it], m.coef[it] * (v[it] - m.mean[it]) / m.scale[it]) }
        val conf = m.conformal?.let { q -> val yes = 1 - p <= q[1]; val no = p <= q[0]; if (yes && !no) "yes" else if (no && !yes) "no" else "unsure" }
        return ModelResult(organ, p = p, lo = quantile(boot, 0.05), hi = quantile(boot, 0.95), thr = m.threshold, contrib = contrib, imputed = imputed, conf = conf)
    }

    // ---------------------------------------------------------------- evaluate everything
    fun evaluate(r: Report): Evaluation {
        val male = r.v("sex")?.toInt(); val age = r.v("age")
        val labs = Data.tests.mapNotNull { t ->
            val v = r.v(t.key) ?: return@mapNotNull null
            val c = classify(t, v, male, age) ?: return@mapNotNull null
            LabResult(t, v, c.first, c.second, c.third)
        }
        val scores = linkedMapOf<String, Score>()
        eGFR(r.v("creat"), age, male)?.let { g ->
            val (st, lv, tx) = gfrStage(g)
            scores["egfr"] = Score("egfr", "eGFR (CKD-EPI 2021)", "${g.roundToInt()} mL/min/1.73m²", lv, "$st: $tx", "kidneys", "Inker et al., NEJM 2021; KDIGO stages")
        }
        fib4(age, r.v("ast"), r.v("alt"), r.v("plt"))?.let { f ->
            val lowCut = if (age!! >= 65) 2.0 else 1.3
            val (lv, tx) = when { f < lowCut -> "low" to "below ${fmt(lowCut)}: advanced scarring unlikely"; f <= 2.67 -> "mid" to "indeterminate: FibroScan or ELF test advised"; else -> "high" to "above 2.67: advanced scarring possible, see a liver specialist" }
            scores["fib4"] = Score("fib4", "FIB-4 (liver scarring)", "%.2f".format(f), lv, tx + if (age < 35) " (less reliable under 35)" else "", "liver", "Sterling et al., Hepatology 2006")
        }
        pce(male, r.v("black") == 1.0, age, r.v("tchol"), r.v("hdl"), r.v("sbp"), r.v("bpmed") == 1.0, r.v("smoke") == 2.0, r.v("dm") == 1.0)?.let { p ->
            val (lv, tx) = when { p < 0.05 -> "low" to "low (<5%)"; p < 0.075 -> "mid" to "borderline (5–7.5%)"; p < 0.2 -> "high" to "intermediate (7.5–20%): discuss a statin"; else -> "high" to "high (≥20%)" }
            scores["pce"] = Score("pce", "10-year heart attack/stroke risk (PCE)", "${(p * 100).roundToInt()}%", lv, tx + if (r.v("black") == 1.0) "" else "; may under- or over-estimate for South Asian adults", "heart", "Goff et al., Circulation 2014")
        }
        val pheno = phenoAge(age, r.v("alb"), r.v("creat"), r.v("fglu"), r.v("crp"), r.v("lymph"), r.v("mcv"), r.v("rdw"), r.v("alp"), r.v("wbc"))?.let { it to it - age!! }
        r.bmi()?.let { b ->
            val (lv, tx) = when { b < 18.5 -> "mid" to "underweight"; b < 23 -> "low" to "healthy"; b < 27.5 -> "mid" to "overweight (increased risk)"; else -> "high" to "obesity (high risk)" }
            scores["bmi"] = Score("bmi", "BMI (Asian cut-offs)", "%.1f".format(b), lv, tx, null, "WHO expert consultation, Lancet 2004")
        }
        val models = Data.ORGANS.associateWith { o -> if (o == "heart") scoreHeart(Data.models.getValue(o), r) else scoreLinear(Data.models.getValue(o), o, r) }

        val regions = mutableMapOf<String, String>()
        fun bump(reg: String, lv: String) { regions[reg] = worst(regions[reg] ?: "na", lv) }
        models.forEach { (o, m) -> if (m.ran) bump(MODEL_REGION.getValue(o), m.level) }
        for (l in labs) for (reg in l.t.direct.flatMap { if (it == "gonads") (if (male == 1) listOf("testes") else if (male == 0) listOf("ovaries") else listOf("testes", "ovaries")) else listOf(it) }) bump(reg, l.level)
        scores.values.forEach { s -> s.region?.let { bump(it, s.level) } }

        return Evaluation(labs, scores, pheno, models, regions, Care.triage(r, labs, scores, models))
    }
}
