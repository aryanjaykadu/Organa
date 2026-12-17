package com.organa.app.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*
import kotlin.random.Random

/**
 * Next best test, on the phone. Port of src/nbt.py and web/nbt.js: a Gaussian mixture over ~40 lab
 * values (NHANES 2007-2023, one per sex) gives a distribution for everything the report lacks; each
 * open question (model flag, out-of-range result) gets a probability, and each panel is ranked by
 * how much it is expected to settle them.
 */
data class PanelRank(val key: String, val label: String, val value: Double, val tests: List<String>, val partial: Boolean, val settles: List<String>)
data class Estimate(val median: Double, val lo: Double, val hi: Double, val pOff: Double?)
data class NextTestResult(val uncertainty: Double, val ranked: List<PanelRank>, val estimates: Map<String, Estimate>)

object NextTest {
    private class Mix(val pi: DoubleArray, val mu: Array<DoubleArray>, val S: Array<Array<DoubleArray>>)
    private lateinit var vars: List<String>
    private lateinit var logs: Set<String>
    private lateinit var shift: Map<String, Double>
    private lateinit var mu: DoubleArray
    private lateinit var sd: DoubleArray
    private lateinit var free: Set<String>
    private lateinit var panels: List<Triple<String, String, List<String>>>
    private lateinit var mixes: Map<Int, Mix>
    var ready = false; private set

    fun load(ctx: Context) {
        if (ready) return
        val j = JSONObject(ctx.assets.open("nbt.json").bufferedReader().readText())
        fun arr(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
        vars = List(j.getJSONArray("vars").length()) { j.getJSONArray("vars").getString(it) }
        logs = List(j.getJSONArray("log").length()) { j.getJSONArray("log").getString(it) }.toSet()
        val sh = j.getJSONObject("shift"); shift = sh.keys().asSequence().associateWith { sh.getDouble(it) }
        mu = arr(j.getJSONArray("mu")); sd = arr(j.getJSONArray("sd"))
        free = List(j.getJSONArray("free").length()) { j.getJSONArray("free").getString(it) }.toSet()
        val p = j.getJSONObject("panels")
        panels = p.keys().asSequence().map { k -> val o = p.getJSONObject(k); val t = o.getJSONArray("tests"); Triple(k, o.getString("label"), List(t.length()) { t.getString(it) }) }.toList()
        val mx = j.getJSONObject("mix")
        mixes = mapOf("m" to 1, "f" to 0).entries.associate { (key, s) ->
            val o = mx.getJSONObject(key); val M = o.getJSONArray("mu"); val S = o.getJSONArray("S")
            s to Mix(arr(o.getJSONArray("pi")), Array(M.length()) { arr(M.getJSONArray(it)) },
                Array(S.length()) { k -> val Sk = S.getJSONArray(k); Array(Sk.length()) { arr(Sk.getJSONArray(it)) } })
        }
        ready = true
    }

    // ------------------------------------------------------------ linear algebra
    private fun chol(A: Array<DoubleArray>): Array<DoubleArray> {
        val n = A.size; val L = Array(n) { DoubleArray(n) }
        for (i in 0 until n) for (j in 0..i) {
            var s = A[i][j]; for (k in 0 until j) s -= L[i][k] * L[j][k]
            L[i][j] = if (i == j) sqrt(max(s, 1e-10)) else s / L[j][j]
        }
        return L
    }
    private fun fwd(L: Array<DoubleArray>, b: DoubleArray): DoubleArray { val y = DoubleArray(b.size); for (i in b.indices) { var s = b[i]; for (k in 0 until i) s -= L[i][k] * y[k]; y[i] = s / L[i][i] }; return y }
    private fun bwd(L: Array<DoubleArray>, y: DoubleArray): DoubleArray { val n = y.size; val x = DoubleArray(n); for (i in n - 1 downTo 0) { var s = y[i]; for (k in i + 1 until n) s -= L[k][i] * x[k]; x[i] = s / L[i][i] }; return x }
    private fun solve(L: Array<DoubleArray>, b: DoubleArray) = bwd(L, fwd(L, b))
    private fun sub(S: Array<DoubleArray>, r: List<Int>, c: List<Int>) = Array(r.size) { i -> DoubleArray(c.size) { j -> S[r[i]][c[j]] } }
    private fun logdet(L: Array<DoubleArray>) = L.indices.sumOf { ln(L[it][it]) }
    private fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    private class Rng(seed: Int) {
        val r = Random(seed); private var spare: Double? = null
        fun n(): Double { spare?.let { spare = null; return it }; var x: Double; var y: Double; var q: Double
            do { x = 2 * r.nextDouble() - 1; y = 2 * r.nextDouble() - 1; q = x * x + y * y } while (q == 0.0 || q >= 1)
            val f = sqrt(-2 * ln(q) / q); spare = y * f; return x * f }
        fun pick(w: DoubleArray): Int { var x = r.nextDouble(); for (i in 0 until w.size - 1) { x -= w[i]; if (x < 0) return i }; return w.size - 1 }
    }
    private fun draw(R: Rng, m: DoubleArray, L: Array<DoubleArray>): DoubleArray {
        val e = DoubleArray(m.size) { R.n() }
        return DoubleArray(m.size) { r -> var s = m[r]; for (c in 0..r) s += L[r][c] * e[c]; s }
    }

    private fun toModel(k: String, v: Double) = if (k in logs) ln(v + (shift[k] ?: 0.0)) else v
    private fun fromModel(k: String, z: Double) = if (k in logs) max(0.0, exp(z) - (shift[k] ?: 0.0)) else z

    // ------------------------------------------------------------ the questions
    private fun modelFlag(m: OrganModel, organ: String, G: Map<String, Double?>, r: Report): Boolean {
        val male = r.v("sex")
        val x: Map<String, Double?> = when (organ) {
            "liver" -> mapOf("age" to G["age"], "male" to male, "tbil" to G["tbil"], "dbil" to r.v("dbil"), "alp" to G["alp"], "alt" to G["alt"], "ast" to G["ast"], "tp" to G["tp"], "alb" to G["alb"])
            "kidney" -> mapOf("age" to G["age"], "bp" to G["dbp"], "glu" to G["fglu"], "urea" to G["urea"], "creat" to G["creat"], "na" to G["na"], "k" to G["k"], "hb" to G["hb"], "htn" to r.v("htn"), "dm" to r.v("dm"))
            "thyroid" -> mapOf("age" to G["age"], "male" to male, "tsh" to G["tsh"], "t3" to G["t3"], "tt4" to G["t4"], "on_thyroxine" to r.v("thx"))
            else -> {
                val sm = r.v("smoke")
                G + mapOf("male" to male, "weight" to r.v("weight"), "height" to r.v("height"), "dm" to r.v("dm"), "fracture" to r.v("fracture"), "asthma" to r.v("asthma"),
                    "noisejob" to r.v("noise"), "firearms" to r.v("guns"), "smoker" to sm?.let { if (it == 2.0) 1.0 else 0.0 }, "exsmoker" to sm?.let { if (it == 1.0) 1.0 else 0.0 })
            }
        }
        var z = m.intercept
        m.features.forEachIndexed { i, f ->
            var a = x[f.key] ?: f.median
            if (f.kind == "num" && f.lo != null && f.hi != null) a = min(f.hi, max(f.lo, a))
            if (f.transform == "log") a = ln(max(a, 1e-3))
            z += m.coef[i] * (a - m.mean[i]) / m.scale[i]
        }
        return 1 / (1 + exp(-z)) >= m.threshold
    }

    fun run(r: Report, nOut: Int = 32, nIn: Int = 48, seed: Int = 7): NextTestResult? {
        val sex = r.v("sex")?.toInt() ?: return null
        val age = r.v("age") ?: return null
        if (!ready) return null
        val mix = mixes.getValue(sex)
        val obs = vars.associateWith { k -> if (k == "bmi") r.bmi() else r.v(k) }
        val z = DoubleArray(vars.size) { i -> obs[vars[i]]?.let { (toModel(vars[i], it) - mu[i]) / sd[i] } ?: Double.NaN }
        val o = vars.indices.filter { !z[it].isNaN() }; val m = vars.indices.filter { z[it].isNaN() }
        val K = mix.pi.size
        // condition the mixture on what is known
        val lw = DoubleArray(K); val means = ArrayList<DoubleArray>(); val covs = ArrayList<Array<DoubleArray>>()
        for (k in 0 until K) {
            val Mu = mix.mu[k]; val S = mix.S[k]
            if (o.isNotEmpty()) {
                val L = chol(sub(S, o, o)); val d = DoubleArray(o.size) { z[o[it]] - Mu[o[it]] }
                val a = solve(L, d); val Smo = sub(S, m, o)
                means += DoubleArray(m.size) { Mu[m[it]] + dot(Smo[it], a) }
                val X = Array(m.size) { solve(L, Smo[it]) }
                covs += Array(m.size) { i -> DoubleArray(m.size) { j -> S[m[i]][m[j]] - dot(Smo[i], X[j]) } }
                val y = fwd(L, d); lw[k] = ln(mix.pi[k]) - 0.5 * dot(y, y) - logdet(L)
            } else { means += DoubleArray(m.size) { Mu[m[it]] }; covs += sub(S, m, m); lw[k] = ln(mix.pi[k]) }
        }
        val mx = lw.max(); val w = DoubleArray(K) { exp(lw[it] - mx) }.let { a -> val s = a.sum(); DoubleArray(K) { a[it] / s } }
        val models = Data.models.filter { (o2, mm) -> o2 != "heart" && o2 != "pancreas" && mm.features.firstOrNull { it.key == "age" }.let { fa -> fa?.lo == null || fa.hi == null || age in fa.lo..fa.hi } }
        val labT = Data.tests.filter { it.key in vars && it.key !in free && obs[it.key] == null }
        val male = sex
        fun answers(d: DoubleArray): Map<String, Boolean> {
            val G = HashMap<String, Double?>(obs); m.forEachIndexed { j, i -> G[vars[i]] = fromModel(vars[i], d[j] * sd[i] + mu[i]) }
            val a = HashMap<String, Boolean>()
            for ((org, mm) in models) a["model:$org"] = modelFlag(mm, org, G, r)
            for (t in labT) { val v = G[t.key] ?: continue; if (!v.isFinite()) continue
                val c = Engine.classify(t, max(0.0, v), male, age) ?: continue; if (c.first != "na") a["lab:${t.key}"] = c.first != "low" }
            return a
        }
        val R = Rng(seed)
        val Lk = covs.map { C -> chol(Array(C.size) { i -> DoubleArray(C.size) { j -> C[i][j] + if (i == j) 1e-9 else 0.0 } }) }
        val base = List(nOut * nIn) { val k = R.pick(w); draw(R, means[k], Lk[k]) }
        val tally = HashMap<String, IntArray>()
        for (d in base) for ((q, y) in answers(d)) tally.getOrPut(q) { IntArray(2) }.let { it[0] += if (y) 1 else 0; it[1]++ }
        val Q0 = tally.mapValues { it.value[0].toDouble() / it.value[1] }
        fun unc(q: Double) = min(q, 1 - q)
        val U0 = Q0.values.sumOf { unc(it) }
        val est = HashMap<String, Estimate>()
        m.forEachIndexed { j, i -> val k = vars[i]; if (k in free) return@forEachIndexed
            val v = base.map { fromModel(k, it[j] * sd[i] + mu[i]) }.sorted()
            fun q(p: Double) = v[min(v.size - 1, (p * v.size).toInt())]
            est[k] = Estimate(q(0.5), q(0.1), q(0.9), Q0["lab:$k"]) }
        val ranked = ArrayList<PanelRank>()
        for ((pk, label, tests) in panels) {
            val tpos = m.indices.filter { vars[m[it]] in tests }; if (tpos.isEmpty()) continue
            val rpos = m.indices.filter { it !in tpos }
            class Comp(val mT: DoubleArray, val mR: DoubleArray, val LT: Array<DoubleArray>, val B: Array<DoubleArray>, val LR: Array<DoubleArray>)
            val comp = covs.mapIndexed { k, C ->
                val LT = chol(sub(C, tpos, tpos)); val CRT = sub(C, rpos, tpos)
                val B = Array(rpos.size) { solve(LT, CRT[it]) }
                val CRR = Array(rpos.size) { a -> DoubleArray(rpos.size) { b -> C[rpos[a]][rpos[b]] - dot(CRT[a], B[b]) + if (a == b) 1e-9 else 0.0 } }
                Comp(DoubleArray(tpos.size) { means[k][tpos[it]] }, DoubleArray(rpos.size) { means[k][rpos[it]] }, LT, B, if (rpos.isEmpty()) emptyArray() else chol(CRR))
            }
            val perQ = HashMap<String, Double>(); var U = 0.0
            repeat(nOut) {
                val k0 = R.pick(w); val xT = draw(R, comp[k0].mT, comp[k0].LT)
                val lw2 = DoubleArray(K) { k -> val c = comp[k]; val y = fwd(c.LT, DoubleArray(xT.size) { xT[it] - c.mT[it] }); ln(w[k] + 1e-300) - 0.5 * dot(y, y) - logdet(c.LT) }
                val mx2 = lw2.max(); val pw = DoubleArray(K) { exp(lw2[it] - mx2) }.let { a -> val s = a.sum(); DoubleArray(K) { a[it] / s } }
                val tl = HashMap<String, IntArray>()
                repeat(nIn) {
                    val k = R.pick(pw); val c = comp[k]
                    val dT = DoubleArray(xT.size) { xT[it] - c.mT[it] }
                    val xR = if (rpos.isEmpty()) DoubleArray(0) else draw(R, DoubleArray(rpos.size) { c.mR[it] + dot(c.B[it], dT) }, c.LR)
                    val d = DoubleArray(m.size); tpos.forEachIndexed { i, j -> d[j] = xT[i] }; rpos.forEachIndexed { i, j -> d[j] = xR[i] }
                    for ((q, y) in answers(d)) tl.getOrPut(q) { IntArray(2) }.let { it[0] += if (y) 1 else 0; it[1]++ }
                }
                for (q in Q0.keys) { val v = tl[q]?.let { unc(it[0].toDouble() / it[1]) } ?: 0.0; U += v; perQ[q] = (perQ[q] ?: 0.0) + v }
            }
            U /= nOut
            val settles = Q0.keys.map { it to unc(Q0.getValue(it)) - (perQ[it] ?: 0.0) / nOut }.filter { it.second > 0.05 }.sortedByDescending { it.second }.take(4).map { it.first }
            ranked += PanelRank(pk, label, U0 - U, tpos.map { vars[m[it]] }, tpos.size < tests.size, settles)
        }
        ranked.sortByDescending { it.value }
        return NextTestResult(U0, ranked, est)
    }
}
