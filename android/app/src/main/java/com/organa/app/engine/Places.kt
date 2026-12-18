package com.organa.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A hospital, clinic, doctor or lab from OpenStreetMap, bundled in the app so "near me" works with no internet. */
data class Place(val lat: Double, val lon: Double, val kind: Char, val emergency: Boolean, val name: String, val phone: String, val spec: String, val area: String) {
    val kindLabel get() = when (kind) { 'H' -> "Hospital"; 'C' -> "Clinic"; 'D' -> "Doctor"; 'L' -> "Lab"; else -> "" }
}

data class Near(val place: Place, val km: Double, val bearing: Double)

object Places {
    @Volatile private var all: List<Place>? = null

    /** OSM healthcare:speciality words for each kind of specialist Organa recommends. */
    private val SPEC_WORDS = mapOf(
        "cardio" to listOf("cardio"), "nephro" to listOf("nephro", "dialysis"), "gastro" to listOf("gastro", "hepat"),
        "endo" to listOf("endocrin", "diabet"), "ortho" to listOf("ortho"), "pulmo" to listOf("pulmo", "chest"), "ent" to listOf("otolaryng", "ent"),
        "dental" to listOf("dent"), "haem" to listOf("haemat", "hemat"), "uro" to listOf("urolog"), "gyn" to listOf("gyn", "obstet"),
        "eye" to listOf("ophthal", "eye"), "derm" to listOf("dermat"), "neuro" to listOf("neuro"),
    )
    private val NAME_WORDS = mapOf(
        "cardio" to listOf("heart", "cardiac", "cardio"), "nephro" to listOf("kidney", "nephro", "dialysis"), "gastro" to listOf("gastro", "liver", "digestive"),
        "endo" to listOf("diabet", "endocrin", "thyroid"), "ortho" to listOf("ortho", "bone", "joint"), "pulmo" to listOf("chest", "lung", "pulmo", "tb "),
        "ent" to listOf("ent ", "ear"), "dental" to listOf("dental", "dentist", "teeth"), "eye" to listOf("eye", "netra", "vision"), "derm" to listOf("skin", "derma"),
        "neuro" to listOf("neuro", "brain"), "gyn" to listOf("women", "maternity", "gynae", "nursing home"), "uro" to listOf("urolog", "kidney stone"),
        "haem" to listOf("blood", "haemat"),
    )

    @Synchronized fun load(ctx: Context): List<Place> = all ?: run {
        val out = ArrayList<Place>(100_000)
        // the build unpacks .gz assets and drops the extension, so the APK holds places.tsv; a raw .gz is read too
        val raw = runCatching { ctx.assets.open("places.tsv") }.getOrNull() ?: GZIPInputStream(ctx.assets.open("places.tsv.gz"))
        raw.bufferedReader().useLines { seq ->
            for (line in seq) {
                val f = line.split('\t'); if (f.size < 8) continue
                out += Place(f[0].toDouble(), f[1].toDouble(), f[2][0], f[3] == "1", f[4], f[5], f[6].lowercase(), f[7])
            }
        }
        out.also { all = it }
    }

    fun km(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = 6371.0; val dLat = Math.toRadians(bLat - aLat); val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2).let { it * it } + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).let { it * it }
        return 2 * r * atan2(sqrt(h), sqrt(1 - h))
    }

    private fun bearing(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val y = sin(Math.toRadians(bLon - aLon)) * cos(Math.toRadians(bLat))
        val x = cos(Math.toRadians(aLat)) * sin(Math.toRadians(bLat)) - sin(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * cos(Math.toRadians(bLon - aLon))
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /**
     * The nearest places for a kind of care. A specialist is matched on OSM's speciality tag or a telling name;
     * when none is within reach, hospitals are listed instead (they have most specialists). "emergency" lists
     * hospitals, those marked with an emergency department first.
     */
    fun nearest(ctx: Context, lat: Double, lon: Double, need: String, n: Int = 8, reach: Double = 40.0): List<Near> {
        val ps = load(ctx)
        // a cheap box first: one degree is about 111 km
        val d = reach / 111.0 / cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        val box = ps.filter { kotlin.math.abs(it.lat - lat) < reach / 111.0 && kotlin.math.abs(it.lon - lon) < d }
            .map { Near(it, km(lat, lon, it.lat, it.lon), bearing(lat, lon, it.lat, it.lon)) }
            .filter { it.km <= reach }
        fun matches(p: Place): Boolean = when (need) {
            "emergency" -> p.kind == 'H'
            "gp", "" -> true
            "lab" -> p.kind == 'L' || "lab" in p.name.lowercase() || "diagnos" in p.name.lowercase() || "patho" in p.name.lowercase()
            else -> SPEC_WORDS[need].orEmpty().any { it in p.spec } || NAME_WORDS[need].orEmpty().any { it in p.name.lowercase() + " " }
        }
        var hits = box.filter { matches(it.place) }
        if (need == "emergency") hits = hits.sortedWith(compareBy({ !it.place.emergency || it.km > 15 }, { it.km }))
        else hits = hits.sortedBy { it.km }
        if (hits.size < 3 && need != "emergency" && need != "gp") hits = (hits + box.filter { it.place.kind == 'H' }.sortedBy { it.km }).distinct()
        return hits.take(n)
    }

    /** Every place in a box around a point (for the map's background: where the city is built up). */
    fun around(ctx: Context, lat: Double, lon: Double, reach: Double = 25.0, max: Int = 6000): List<Place> {
        val dLat = reach / 111.0; val dLon = reach / 111.0 / cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        val box = load(ctx).filter { kotlin.math.abs(it.lat - lat) < dLat && kotlin.math.abs(it.lon - lon) < dLon }
        return if (box.size <= max) box else box.shuffled(java.util.Random(7)).take(max)
    }

    /** Districts and cities, with their centre, from the bundled list: lets someone pick a place when GPS cannot fix. */
    @Volatile private var areaIndex: List<Pair<String, Pair<Double, Double>>>? = null
    @Synchronized fun areas(ctx: Context): List<Pair<String, Pair<Double, Double>>> = areaIndex ?: run {
        load(ctx).filter { it.area.isNotBlank() }.groupBy { it.area }.filter { it.value.size >= 3 }.map { (name, ps) ->
            val la = ps.map { it.lat }.sorted(); val lo = ps.map { it.lon }.sorted()
            Triple(name, la[la.size / 2] to lo[lo.size / 2], ps.size)
        }.sortedByDescending { it.third }.map { it.first to it.second }.also { areaIndex = it }
    }
    fun searchArea(ctx: Context, q: String): List<Pair<String, Pair<Double, Double>>> {
        val k = q.trim().lowercase(); if (k.length < 2) return emptyList()
        val all = areas(ctx)
        fun rank(n: String): Int { val l = n.lowercase(); return when { l == k -> 0; l.split(' ', '-').any { it == k } -> 1; l.startsWith(k) -> 2; l.split(' ', '-').any { it.startsWith(k) } -> 3; k in l -> 4; else -> 9 } }
        return all.map { it to rank(it.first) }.filter { it.second < 9 }.sortedBy { it.second }.map { it.first }.take(6)
    }

    /**
     * The phone's position, with no internet needed: every enabled source (GPS, network, fused) is asked at once
     * and the first answer wins. A recent saved fix is used straight away; an older one only if nothing answers.
     */
    @SuppressLint("MissingPermission")
    suspend fun locate(ctx: Context): Location? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = lm.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
        val last = lm.getProviders(false).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 5 * 60_000) return last
        if (providers.isEmpty()) return last
        val fresh = withTimeoutOrNull(25_000) {
            suspendCancellableCoroutine<Location?> { k ->
                val done = java.util.concurrent.atomic.AtomicBoolean(false)
                var left = providers.size
                val cancels = mutableListOf<android.os.CancellationSignal>()
                val listeners = mutableListOf<android.location.LocationListener>()
                fun finish(l: Location?) {
                    if (l == null) { synchronized(done) { left-- }; if (left > 0) return }
                    if (done.compareAndSet(false, true)) {
                        cancels.forEach { it.cancel() }; listeners.forEach { runCatching { lm.removeUpdates(it) } }
                        k.resume(l)
                    }
                }
                k.invokeOnCancellation { cancels.forEach { it.cancel() }; listeners.forEach { runCatching { lm.removeUpdates(it) } } }
                providers.forEach { p ->
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val c = android.os.CancellationSignal(); cancels += c
                            lm.getCurrentLocation(p, c, ContextCompat.getMainExecutor(ctx)) { finish(it) }
                        } else {
                            val l = android.location.LocationListener { finish(it) }; listeners += l
                            @Suppress("DEPRECATION") lm.requestSingleUpdate(p, l, android.os.Looper.getMainLooper())
                        }
                    }.onFailure { finish(null) }
                }
            }
        }
        return fresh ?: last
    }

    /** A position the person chose by name (when GPS cannot fix indoors). */
    fun manual(lat: Double, lon: Double): Location = Location("manual").apply { latitude = lat; longitude = lon; accuracy = 3000f; time = System.currentTimeMillis() }
}
