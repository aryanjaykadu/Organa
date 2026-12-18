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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.drawText
import androidx.core.content.ContextCompat
import com.organa.app.engine.Care
import com.organa.app.engine.Near
import com.organa.app.engine.Places
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

private fun hasLocation(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

fun directions(ctx: Context, n: Near) {
    val p = n.place
    val uri = "geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(p.name)})"
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
    // no map app: any browser can show the route (the browser goes online, Organa itself never does)
    val web = "https://www.openstreetmap.org/directions?to=${p.lat}%2C${p.lon}#map=16/${p.lat}/${p.lon}"
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: Exception) { android.widget.Toast.makeText(ctx, "No map app on this phone. ${p.name}: ${"%.5f, %.5f".format(p.lat, p.lon)}", android.widget.Toast.LENGTH_LONG).show() }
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
    LaunchedEffect(s.nearNeed) { s.nearNeed?.let { k -> if (k in needs) need = k; s.nearNeed = null } }
    var found by remember { mutableStateOf<List<Near>?>(null) }
    var around by remember { mutableStateOf<List<com.organa.app.engine.Place>>(emptyList()) }
    var picked by remember { mutableStateOf<Int?>(null) }
    var cityQ by remember { mutableStateOf("") }
    var cityHits by remember { mutableStateOf<List<Pair<String, Pair<Double, Double>>>>(emptyList()) }
    var cityOpen by remember { mutableStateOf(false) }

    fun refresh() {
        val loc = s.here ?: return
        scope.launch {
            found = withContext(Dispatchers.Default) { Places.nearest(ctx, loc.latitude, loc.longitude, need) }
            around = withContext(Dispatchers.Default) { Places.around(ctx, loc.latitude, loc.longitude) }
            picked = null
        }
    }
    fun locate() {
        s.locating = true; s.locNote = null
        scope.launch {
            val l = withContext(Dispatchers.IO) { runCatching { Places.locate(ctx) }.getOrNull() }
            s.locating = false
            if (l == null) { s.locNote = "Could not get your position. Turn on Location in quick settings and step near a window, or type your city below."; cityOpen = true }
            else { s.here = l; haptic.success(); refresh() }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) locate() else { s.locNote = "Location permission is off. Type your city below instead."; cityOpen = true }
    }
    LaunchedEffect(need, s.here) { refresh() }
    LaunchedEffect(Unit) { if (s.here == null && hasLocation(ctx)) locate() }

    Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Near you", style = MaterialTheme.typography.headlineSmall)
                Text(s.here?.let { if (it.provider == "manual") "Around ${s.hereName ?: "the place you chose"}. Works offline." else "Located to about ${it.accuracy.toInt().coerceAtLeast(5)} m. Works offline." } ?: "Uses your phone's GPS. Works with no internet.",
                    style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { haptic.tick(); cityOpen = !cityOpen }) { Text("City") }
            if (s.here != null) TextButton(onClick = { haptic.tick(); locate() }) { Text("GPS") }
        }
        if (cityOpen) {
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            fun choose(name: String, ll: Pair<Double, Double>) {
                haptic.tick(); focus.clearFocus(); s.here = Places.manual(ll.first, ll.second); s.hereName = name; s.locNote = null
                cityOpen = false; cityQ = ""; cityHits = emptyList(); refresh()
            }
            OutlinedTextField(value = cityQ, onValueChange = { q -> cityQ = q; scope.launch { cityHits = withContext(Dispatchers.Default) { Places.searchArea(ctx, q) } } },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { cityHits.firstOrNull()?.let { (n, ll) -> choose(n, ll) } }),
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), placeholder = { Text("Type your city or district, e.g. Pune, North Goa") })
            cityHits.forEach { (name, ll) ->
                Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { choose(name, ll) }.background(Ink.paper).padding(horizontal = 12.dp, vertical = 10.dp))
            }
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
                    s.here?.let { OfflineMap(it, list, around, picked) { i -> haptic.tick(); picked = i } }
                    list.forEachIndexed { i, n -> PlaceRow(i + 1, n, picked == i) { haptic.tick(); picked = i } }
                }
            }
        }
        s.locNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.roseDeep) }
        Text("Places: © OpenStreetMap contributors (ODbL). Check opening hours by phone before you go.", style = MaterialTheme.typography.labelSmall, color = Ink.soft)
    }
}

@Composable
private fun PlaceRow(i: Int, n: Near, on: Boolean = false, pick: () -> Unit = {}) {
    val ctx = LocalContext.current
    val haptic = rememberHaptics()
    val p = n.place
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (on) Ink.lavender.copy(alpha = 0.55f) else Ink.paper).clickable(onClick = pick).padding(12.dp)) {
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

/**
 * An offline map: drawn on the phone from the bundled OpenStreetMap list, with no map tiles and no internet.
 * The faint dots are every health place nearby, so built-up streets show as dense clusters; numbered pins are
 * the matches, the blue dot is you. Drag to move, pinch to zoom, tap a pin to see its name.
 */
@Composable
private fun OfflineMap(here: android.location.Location, list: List<Near>, around: List<com.organa.app.engine.Place>, picked: Int?, pick: (Int) -> Unit) {
    val lat0 = here.latitude; val lon0 = here.longitude
    val kx = 111.32 * cos(Math.toRadians(lat0)); val ky = 110.57
    val far = (list.maxOfOrNull { it.km } ?: 2.0).coerceIn(0.6, 40.0) * 1.25
    var zoom by remember(list) { mutableFloatStateOf(1f) }
    var pan by remember(list) { mutableStateOf(Offset.Zero) }
    val appear = remember(list) { Animatable(0f) }
    LaunchedEffect(list) { appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow)) }
    val pulse by rememberInfiniteTransition(label = "me").animateFloat(0f, 1f, infiniteRepeatable(tween(1800)), label = "p")
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val label = MaterialTheme.typography.labelSmall
    Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFFF4F1FA))) {
        Canvas(Modifier.fillMaxSize()
            .pointerInput(list) { detectTransformGestures { _, p, z, _ -> zoom = (zoom * z).coerceIn(0.3f, 12f); pan += p } }
            .pointerInput(list, zoom, pan) {
                detectTapGestures { t ->
                    val pxKm = size.width / 2f / far.toFloat() * zoom
                    val c = Offset(size.width / 2f, size.height / 2f) + pan
                    list.indices.minByOrNull { i ->
                        val p = list[i].place
                        (Offset(c.x + ((p.lon - lon0) * kx).toFloat() * pxKm, c.y - ((p.lat - lat0) * ky).toFloat() * pxKm) - t).getDistance()
                    }?.let { i ->
                        val p = list[i].place
                        val d = (Offset(c.x + ((p.lon - lon0) * kx).toFloat() * pxKm, c.y - ((p.lat - lat0) * ky).toFloat() * pxKm) - t).getDistance()
                        if (d < 70f) pick(i)
                    }
                }
            }) {
            val pxKm = size.width / 2f / far.toFloat() * zoom
            val c = center + pan
            fun at(la: Double, lo: Double) = Offset(c.x + ((lo - lon0) * kx).toFloat() * pxKm, c.y - ((la - lat0) * ky).toFloat() * pxKm)
            // distance rings at round numbers
            val step = listOf(0.25, 0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0).first { it * pxKm > size.width / 7 }
            for (k in 1..6) {
                val r = (step * k).toFloat() * pxKm
                drawCircle(Ink.lavenderDeep.copy(alpha = 0.10f), r, c, style = Stroke(1.5f))
                val txt = if (step * k < 1) "${(step * k * 1000).toInt()} m" else "${fmtKm(step * k)} km"
                drawText(measurer, txt, Offset(c.x + 4f, c.y - r - 30f), label.copy(color = Ink.soft))
            }
            // every health place nearby, faint: shows where the town is
            around.forEach { p -> val o = at(p.lat, p.lon); if (o.x in -5f..size.width + 5f && o.y in -5f..size.height + 5f) drawCircle(Ink.lavenderDeep.copy(alpha = 0.16f), 3.2f, o) }
            // you
            drawCircle(Ink.skyDeep.copy(alpha = 0.10f), (here.accuracy / 1000f * pxKm).coerceAtLeast(14f), c)
            drawCircle(Ink.skyDeep.copy(alpha = (1 - pulse) * 0.35f), 12f + 26f * pulse, c)
            drawCircle(Color.White, 12f, c); drawCircle(Ink.skyDeep, 8.5f, c)
            // matches, numbered
            list.forEachIndexed { i, n ->
                val o = at(n.place.lat, n.place.lon)
                val end = c + (o - c) * appear.value
                val sel = picked == i
                val col = if (n.place.emergency) Ink.roseDeep else Ink.lavenderDeep
                drawCircle(Color.Black.copy(alpha = 0.12f), if (sel) 24f else 19f, end + Offset(0f, 3f))
                drawCircle(Color.White, if (sel) 24f else 19f, end); drawCircle(col, if (sel) 20f else 15.5f, end)
                val num = measurer.measure("${i + 1}", label.copy(color = Color.White))
                drawText(num, topLeft = end - Offset(num.size.width / 2f, num.size.height / 2f))
                if (sel) {
                    val name = measurer.measure(n.place.name.take(34), label.copy(color = Ink.ink), constraints = androidx.compose.ui.unit.Constraints(maxWidth = (size.width * 0.6f).toInt()))
                    val tl = Offset((end.x - name.size.width / 2f).coerceIn(8f, size.width - name.size.width - 8f), end.y - 34f - name.size.height)
                    drawRoundRect(Color.White, tl - Offset(10f, 6f), androidx.compose.ui.geometry.Size(name.size.width + 20f, name.size.height + 12f), androidx.compose.ui.geometry.CornerRadius(18f))
                    drawText(name, topLeft = tl)
                }
            }
        }
        Text("N ↑", style = MaterialTheme.typography.labelMedium, color = Ink.soft, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp))
        Text("Offline map · drag, pinch, tap a pin", style = MaterialTheme.typography.labelSmall, color = Ink.soft, modifier = Modifier.align(Alignment.BottomStart).padding(10.dp))
        if (zoom != 1f || pan != Offset.Zero) TextButton(onClick = { zoom = 1f; pan = Offset.Zero }, modifier = Modifier.align(Alignment.BottomEnd)) { Text("Recentre") }
    }
}
private fun fmtKm(k: Double) = if (k == k.toInt().toDouble()) k.toInt().toString() else "%.1f".format(k)

@Composable
fun Pulse(color: Color = Ink.lavenderDeep) {
    val t by rememberInfiniteTransition(label = "pulse").animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing)), label = "p")
    Canvas(Modifier.size(28.dp)) {
        drawCircle(color.copy(alpha = (1 - t) * 0.4f), size.minDimension / 2 * t)
        drawCircle(color, size.minDimension / 6)
    }
}
