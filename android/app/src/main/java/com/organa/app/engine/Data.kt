package com.organa.app.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// Data tables exported from the web app by tools/export_mobile_assets.mjs, so web and phone share one source.

data class Band(val lo: Double, val hi: Double, val level: String, val text: String)

data class TestDef(
    val key: String, val label: String, val unit: String, val group: String,
    val range: DoubleArray?, val rangeM: DoubleArray?, val rangeF: DoubleArray?,
    val bands: List<Band>?, val ageBands: Boolean, val maleOnly: Boolean,
    val units: List<Pair<String, Double>>, val direct: List<String>,
    val low: String?, val high: String?, val src: String?, val note: String?,
)

data class Feature(
    val key: String, val label: String, val unit: String, val kind: String, val transform: String?,
    val lo: Double?, val hi: Double?, val median: Double, val p01: Double?, val p99: Double?,
)

data class OrganModel(
    val key: String, val name: String, val features: List<Feature>, val intercept: Double,
    val coef: DoubleArray, val mean: DoubleArray, val scale: DoubleArray, val boot: List<DoubleArray>,
    val threshold: Double, val medianSbp: Double, val evaluation: JSONObject?,
    val conformal: DoubleArray? = null,
)

data class Lang(val code: String, val name: String, val en: String)

object Data {
    lateinit var tests: List<TestDef>; private set
    lateinit var test: Map<String, TestDef>; private set
    lateinit var groups: List<Pair<String, String>>; private set
    lateinit var regions: Map<String, String>; private set
    lateinit var models: Map<String, OrganModel>; private set
    lateinit var syn: List<Pair<String, Regex>>; private set
    lateinit var num: Regex; private set
    lateinit var voice: JSONObject; private set
    lateinit var i18n: JSONObject; private set
    lateinit var langs: List<Lang>; private set
    lateinit var demos: List<Pair<String, Map<String, Double>>>; private set
    private var ready = false

    val ORGANS = listOf("heart", "liver", "fattyliver", "fibrosis", "kidney", "pancreas", "thyroid", "bones", "lungs", "gallbladder", "hearing", "gums")

    @Synchronized
    /** a value written in a test's first (report) unit -> its canonical unit, as web cv() does */
    fun canon(values: Map<String, Double>): Map<String, Double> =
        values.mapValues { (k, v) -> v * (test[k]?.units?.firstOrNull()?.second ?: 1.0) }

    @Synchronized fun load(ctx: Context) {
        if (ready) return
        fun read(name: String) = ctx.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

        val t = JSONObject(read("tests.json"))
        groups = t.getJSONArray("groups").let { a -> List(a.length()) { a.getJSONArray(it).let { g -> g.getString(0) to g.getString(1) } } }
        tests = t.getJSONArray("tests").let { a -> List(a.length()) { parseTest(a.getJSONObject(it)) } }
        test = tests.associateBy { it.key }
        regions = t.getJSONObject("regions").let { o -> o.keys().asSequence().associateWith { o.getJSONObject(it).getString("label") } }

        models = ORGANS.associateWith { parseModel(it, JSONObject(read("organs/$it.json"))) }

        val r = JSONObject(read("report_syn.json"))
        syn = r.getJSONArray("syn").let { a -> List(a.length()) { a.getJSONArray(it).let { p -> p.getString(0) to Regex(p.getString(1)) } } }
        num = Regex(r.getString("num"))

        voice = JSONObject(read("voice.json"))
        i18n = JSONObject(read("i18n.json"))
        langs = i18n.getJSONArray("langs").let { a -> List(a.length()) { a.getJSONObject(it).let { l -> Lang(l.getString("code"), l.getString("name"), l.getString("en")) } } }

        demos = JSONArray(read("demos.json")).let { a ->
            List(a.length()) { i ->
                val d = a.getJSONArray(i); val o = d.getJSONObject(1)
                d.getString(0) to o.keys().asSequence().associateWith { k -> o.get(k).toString().toDouble() }
            }
        }
        ready = true
    }

    private fun JSONObject.optD(k: String): Double? = if (!has(k) || isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }
    private fun arr(a: JSONArray) = doubleArrayOf(a.optDouble(0), if (a.isNull(1)) Double.POSITIVE_INFINITY else a.optDouble(1))
    private fun strs(a: JSONArray?) = if (a == null) emptyList() else List(a.length()) { a.getString(it) }

    private fun parseTest(o: JSONObject): TestDef {
        var range: DoubleArray? = null; var m: DoubleArray? = null; var f: DoubleArray? = null
        when (val r = o.opt("r")) {
            is JSONArray -> range = arr(r)
            is JSONObject -> { r.optJSONArray("m")?.let { m = arr(it) }; r.optJSONArray("f")?.let { f = arr(it) } }
        }
        val bands = o.optJSONArray("bands")?.let { a ->
            List(a.length()) { a.getJSONArray(it).let { b -> Band(b.optDouble(0), if (b.isNull(1)) Double.POSITIVE_INFINITY else b.optDouble(1), b.getString(2), b.getString(3)) } }
        }
        val units = o.optJSONArray("units")?.let { a -> List(a.length()) { a.getJSONArray(it).let { u -> u.getString(0) to u.getDouble(1) } } }
            ?: listOf(o.getString("unit") to 1.0)
        return TestDef(
            o.getString("key"), o.getString("label"), o.getString("unit"), o.optString("g"),
            range, m, f, bands, o.optBoolean("ageBands"), o.optBoolean("male"), units, strs(o.optJSONArray("direct")),
            o.optString("low").ifEmpty { null }, o.optString("high").ifEmpty { null }, o.optString("src").ifEmpty { null }, o.optString("note").ifEmpty { null },
        )
    }

    private fun parseModel(key: String, o: JSONObject): OrganModel {
        val fa = o.getJSONArray("features")
        val feats = List(fa.length()) { i ->
            when (val f = fa.get(i)) {
                is JSONObject -> Feature(f.getString("key"), f.optString("label"), f.optString("unit"), f.optString("kind", "num"),
                    f.optString("transform").takeIf { it == "log" }, f.optD("lo"), f.optD("hi"), f.optD("median") ?: 0.0, f.optD("p01"), f.optD("p99"))
                else -> Feature(f.toString(), f.toString(), "", "num", null, null, null, 0.0, null, null) // heart: plain names
            }
        }
        fun da(n: String) = o.getJSONArray(n).let { a -> DoubleArray(a.length()) { a.getDouble(it) } }
        val boot = when (val b = o.opt("boot")) {
            is JSONArray -> List(b.length()) { i -> b.getJSONArray(i).let { r -> DoubleArray(r.length()) { r.getDouble(it) } } }
            is String -> JSONArray(b).let { a -> List(a.length()) { i -> a.getJSONArray(i).let { r -> DoubleArray(r.length()) { r.getDouble(it) } } } }
            else -> emptyList()
        }
        val ev = o.opt("evaluation").let { if (it is JSONObject) it else null }
        return OrganModel(
            key, ev?.optString("name")?.ifEmpty { null } ?: o.optString("name", key), feats, o.getDouble("intercept"), da("coef"), da("mean"), da("scale"), boot,
            o.optD("threshold") ?: o.optD("rule_out_threshold") ?: 0.5, o.optJSONObject("medians")?.optDouble("sbp") ?: 130.0, ev,
            o.optJSONObject("conformal")?.getJSONArray("q")?.let { q -> doubleArrayOf(q.getDouble(0), q.getDouble(1)) },
        )
    }
}
