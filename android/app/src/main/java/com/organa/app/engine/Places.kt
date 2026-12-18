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
        GZIPInputStream(ctx.assets.open("places.tsv.gz")).bufferedReader().useLines { seq ->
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

    /** The phone's position from GPS or the network, with no internet needed for GPS. Null if none within 20 s. */
    @SuppressLint("MissingPermission")
    suspend fun locate(ctx: Context): Location? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = lm.getProviders(true)
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 10 * 60_000) return last
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { it in providers }
            ?: return last
        val fresh = withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine<Location?> { k ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val cancel = android.os.CancellationSignal()
                    k.invokeOnCancellation { cancel.cancel() }
                    lm.getCurrentLocation(provider, cancel, ContextCompat.getMainExecutor(ctx)) { k.resume(it) }
                } else {
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(provider, { k.resume(it) }, android.os.Looper.getMainLooper())
                }
            }
        }
        return fresh ?: last
    }
}
