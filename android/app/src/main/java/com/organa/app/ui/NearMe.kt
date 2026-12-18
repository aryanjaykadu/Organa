package com.organa.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.organa.app.engine.Care
import com.organa.app.engine.Near
import com.organa.app.engine.Places
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

private fun hasLocation(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

fun directions(ctx: Context, n: Near) {
    val p = n.place
    val uri = "geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(p.name)})"
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: Exception) { }
}

private fun dir(b: Double) = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[(((b + 22.5) % 360) / 45).toInt()]
private fun dist(km: Double) = if (km < 1) "${(km * 1000 / 10).toInt() * 10} m" else "%.1f km".format(km)

/**
 * Care near you, with no internet: the phone's GPS gives the position, and the nearest hospitals, clinics and
 * specialists come from the OpenStreetMap list bundled in the app. Directions open the phone's map app.
 */
@Composable
fun NearMe(s: AppState) {
    val ctx = LocalContext.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val t = s.eval.triage
    val needs = remember(t) {
        buildList {
            if (t.sev == "emergency" || t.sev == "urgent") add("emergency")
            t.specs.forEach { add(it.key) }
            if ("gp" !in this) add("gp")
            add("lab")
        }.distinct()
    }
    var need by remember(needs) { mutableStateOf(needs.first()) }
    var found by remember { mutableStateOf<List<Near>?>(null) }

    fun refresh() {
        val loc = s.here ?: return
        scope.launch { found = withContext(Dispatchers.Default) { Places.nearest(ctx, loc.latitude, loc.longitude, need) } }
    }
    fun locate() {
        s.locating = true; s.locNote = null
        scope.launch {
            val l = withContext(Dispatchers.IO) { runCatching { Places.locate(ctx) }.getOrNull() }
            s.locating = false
            if (l == null) s.locNote = "Could not get your position. Turn on Location in quick settings and step near a window, then try again."
            else { s.here = l; haptic.success(); refresh() }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) locate() else s.locNote = "Location permission is off. You can still call 108 or search in your map app."
    }
    LaunchedEffect(need, s.here) { refresh() }
    LaunchedEffect(Unit) { if (s.here == null && hasLocation(ctx)) locate() }

    Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Near you", style = MaterialTheme.typography.headlineSmall)
                Text(s.here?.let { "Located to about ${it.accuracy.toInt().coerceAtLeast(5)} m. Works offline." } ?: "Uses your phone's GPS. Works with no internet.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (s.here != null) TextButton(onClick = { haptic.tick(); locate() }) { Text("Refresh") }
        }
        // what to look for
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            needs.forEach { k ->
                val label = when (k) { "emergency" -> "Emergency"; "lab" -> "Labs"; else -> Care.SPECS[k]?.label?.substringBefore(" /") ?: k }
                FilterChip(selected = need == k, onClick = { haptic.tick(); need = k }, label = { Text(label) })
            }
        }
        AnimatedContent(targetState = Triple(s.here == null, s.locating, found), transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) }, label = "near") { (none, busy, list) ->
            when {
                busy -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 18.dp)) {
                    Pulse(); Spacer(Modifier.width(14.dp)); Text("Finding your position…", style = MaterialTheme.typography.bodyLarge)
                }
                none -> Button(onClick = {
                    haptic.tick()
                    if (hasLocation(ctx)) locate() else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }, modifier = Modifier.fillMaxWidth().height(54.dp).pressScale(), shape = RoundedCornerShape(18.dp)) { Text("Use my location") }
                list.isNullOrEmpty() -> Text("Nothing of this kind within 40 km in the offline list. Try Hospitals or your map app.", style = MaterialTheme.typography.bodyMedium)
                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Radar(list)
                    list.forEachIndexed { i, n -> PlaceRow(i + 1, n) }
                }
            }
        }
        s.locNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.roseDeep) }
        Text("Places: © OpenStreetMap contributors (ODbL). Check opening hours by phone before you go.", style = MaterialTheme.typography.labelSmall, color = Ink.soft)
    }
}

@Composable
private fun PlaceRow(i: Int, n: Near) {
    val ctx = LocalContext.current
    val haptic = rememberHaptics()
    val p = n.place
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Ink.paper).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).background(if (p.emergency) Ink.rose else Ink.lavender, CircleShape), contentAlignment = Alignment.Center) {
                Text("$i", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                Text(listOfNotNull(p.kindLabel, if (p.emergency) "24h emergency" else null, p.area.ifEmpty { null }, "${dist(n.km)} ${dir(n.bearing)}").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { haptic.tick(); directions(ctx, n) }, modifier = Modifier.pressScale()) { Text("Directions") }
            if (p.phone.isNotBlank()) OutlinedButton(onClick = { haptic.tick(); dial(ctx, p.phone.replace(Regex("[^0-9+]"), "")) }, modifier = Modifier.pressScale()) { Text("Call") }
        }
    }
}

/** A radar of the places around you: distance on a log scale, direction as on a map (north up). Sweeps once a few seconds. */
@Composable
private fun Radar(list: List<Near>) {
    val sweep by rememberInfiniteTransition(label = "sweep").animateFloat(0f, 360f, infiniteRepeatable(tween(3600, easing = LinearEasing)), label = "a")
    val appear = remember(list) { Animatable(0f) }
    LaunchedEffect(list) { appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow)) }
    val far = list.maxOf { it.km }.coerceAtLeast(1.0)
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(210.dp)) {
            val c = center; val r = size.minDimension / 2
            for (k in 1..3) drawCircle(Ink.lavenderDeep.copy(alpha = 0.12f), r * k / 3, c, style = Stroke(1.5f))
            rotate(sweep, c) {
                drawArc(Brush.sweepGradient(listOf(Color.Transparent, Ink.lavenderDeep.copy(alpha = 0.22f)), c), -60f, 60f, true,
                    topLeft = Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r))
            }
            list.forEachIndexed { i, n ->
                val rr = (ln(1 + n.km) / ln(1 + far)).toFloat() * r * 0.92f * appear.value
                val a = Math.toRadians(n.bearing - 90)
                val pt = Offset(c.x + rr * cos(a).toFloat(), c.y + rr * sin(a).toFloat())
                drawCircle(Color.White, 9f, pt); drawCircle(if (n.place.emergency) Ink.roseDeep else Ink.lavenderDeep, 7f, pt)
            }
            drawCircle(Ink.skyDeep, 9f, c); drawCircle(Ink.skyDeep.copy(alpha = 0.25f), 20f, c)
        }
        Text("N", style = MaterialTheme.typography.labelMedium, color = Ink.soft, modifier = Modifier.align(Alignment.TopCenter))
    }
}

@Composable
fun Pulse(color: Color = Ink.lavenderDeep) {
    val t by rememberInfiniteTransition(label = "pulse").animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing)), label = "p")
    Canvas(Modifier.size(28.dp)) {
        drawCircle(color.copy(alpha = (1 - t) * 0.4f), size.minDimension / 2 * t)
        drawCircle(color, size.minDimension / 6)
    }
}
