package com.organa.app.ui

import kotlin.math.roundToInt
import com.organa.app.engine.fmt
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.organa.app.engine.Care
import com.organa.app.engine.Data
import com.organa.app.engine.worst

val SHORT = mapOf("cbc" to "Blood", "sugar" to "Sugar", "lipid" to "Lipids", "liver" to "Liver", "kidney" to "Kidney", "lytes" to "Salts",
    "vit" to "Vitamins", "thyroid" to "Thyroid", "horm" to "Hormones", "heart" to "Heart", "panc" to "Pancreas")

@Composable
fun HomeScreen(s: AppState) {
    val e = s.eval
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = 120.dp)) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 18.dp)) {
            Text("Organa", style = MaterialTheme.typography.titleMedium, color = Ink.lavenderDeep)
            Spacer(Modifier.height(14.dp))
            Text(if (s.report.isEmpty) "What does your blood test say?" else "Here is what your report says.", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(10.dp))
            Text("Photograph the report, or say the values in your language. Organa explains each one, tells you how soon to see a doctor, and which kind.",
                style = MaterialTheme.typography.bodyLarge, color = Ink.soft)
        }

        TubeRack(s)

        Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { s.scanning = true }, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Scan a report") }
                OutlinedButton(onClick = { s.tab = Tab.Talk }, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Say the values") }
            }
            if (!s.report.isEmpty) TriageCard(s) { s.tab = Tab.Care }
            if (!s.report.isEmpty) NextTestCard(s)
            if (s.report.isEmpty || s.report.values.size < 6) Samples(s)
            Text("A research prototype, not a diagnosis. Your values stay on this phone.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun TubeRack(s: AppState) {
    val e = s.eval
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((g, _) in Data.groups) {
            val tests = Data.tests.filter { it.group == g }
            val got = e.labs.filter { it.t.group == g }
            val fill = if (tests.isEmpty()) 0f else got.size.toFloat() / tests.size
            val lv = got.fold("na") { a, l -> worst(a, l.level) }
            Column(Modifier.width(54.dp).clip(RoundedCornerShape(12.dp)).clickable { s.tab = Tab.Report }, horizontalAlignment = Alignment.CenterHorizontally) {
                Tube(tubeOf(g), fill, if (got.isEmpty()) null else levelColor(lv).second)
                Spacer(Modifier.height(6.dp))
                Text(SHORT[g] ?: g, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                Text(if (got.isEmpty()) "–" else "${got.size}/${tests.size}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** One collection tube: coloured cap, glass body, blood filled to how much of that panel has been read, and a result band. */
@Composable
fun Tube(cap: Pair<Color, Color>, fill: Float, band: Color?, modifier: Modifier = Modifier.size(width = 40.dp, height = 132.dp)) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val capH = h * 0.16f; val bodyW = w * 0.72f; val x0 = (w - bodyW) / 2
        // cap
        drawRoundRect(cap.first, Offset(0f, 0f), Size(w, capH), CornerRadius(w * 0.18f))
        drawRoundRect(cap.second.copy(alpha = 0.35f), Offset(0f, capH * 0.72f), Size(w, capH * 0.28f), CornerRadius(w * 0.1f))
        // body with a round bottom
        val top = capH; val r = bodyW / 2
        val body = Path().apply {
            moveTo(x0, top); lineTo(x0, h - r); quadraticTo(x0, h, x0 + r, h); quadraticTo(x0 + bodyW, h, x0 + bodyW, h - r); lineTo(x0 + bodyW, top); close()
        }
        drawPath(body, Color.White)
        if (fill > 0f) {
            val level = top + (h - top) * (1 - fill.coerceIn(0f, 1f)) + 2f
            val blood = Path().apply {
                moveTo(x0, level); lineTo(x0, h - r); quadraticTo(x0, h, x0 + r, h); quadraticTo(x0 + bodyW, h, x0 + bodyW, h - r); lineTo(x0 + bodyW, level); close()
            }
            drawPath(blood, Color(0xFFE9A3AE))
        }
        band?.let { drawRect(it, Offset(x0, top + (h - top) * 0.18f), Size(bodyW, (h - top) * 0.07f)) } // label band: result colour
        drawPath(body, Ink.ink.copy(alpha = 0.55f), style = Stroke(width = 1.6f))
    }
}

@Composable
fun TriageCard(s: AppState, onOpen: () -> Unit) {
    val t = s.eval.triage
    val info = Care.SEV_INFO.getValue(t.sev)
    val (bg, deep) = sevColor(t.sev)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(bg).clickable(onClick = onOpen).padding(20.dp)) {
        if (info.whenText.isNotEmpty()) Text(info.whenText, style = MaterialTheme.typography.labelLarge, color = deep)
        Text(info.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(6.dp))
        Text(info.text, style = MaterialTheme.typography.bodyMedium)
        val specs = t.specs.filter { it.key != "emergency" }.take(3)
        if (specs.isNotEmpty() && t.sev != "none") {
            Spacer(Modifier.height(10.dp))
            Text("Who to see: " + specs.joinToString(", ") { Care.SPECS.getValue(it.key).label.lowercase() }, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun Samples(s: AppState) {
    Column(Modifier.fillMaxWidth().card().padding(18.dp)) {
        Text("No report with you?", style = MaterialTheme.typography.titleMedium)
        Text("Open a sample. These are illustrative values, not real patients.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Data.demos.forEachIndexed { i, (name, _) ->
                Box(Modifier.clip(RoundedCornerShape(14.dp)).background(Ink.paper).clickable { s.loadDemo(i); s.tab = Tab.Report }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(name, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}


@Composable
fun NextTestCard(s: AppState) {
    val r = s.next
    Column(Modifier.fillMaxWidth().card().padding(18.dp)) {
        Text("Which test next?", style = MaterialTheme.typography.titleMedium)
        when {
            r == null -> Text(if (s.nextBusy) "Working it out…" else "Add your age and sex, and Organa will suggest which test would tell you the most.", style = MaterialTheme.typography.bodySmall)
            r.ranked.none { it.value >= 0.05 } -> Text("Your report already answers nearly everything Organa can ask.", style = MaterialTheme.typography.bodySmall)
            else -> {
                Text("About ${"%.1f".format(r.uncertainty)} open questions left. These would settle the most.", style = MaterialTheme.typography.bodySmall)
                val top = r.ranked.filter { it.value >= 0.05 }.take(3); val mx = top.maxOf { it.value }
                top.forEach { p ->
                    Spacer(Modifier.height(10.dp))
                    val name = if (p.partial) p.tests.joinToString(", ") { Data.test[it]?.label ?: it } else p.label
                    Row(Modifier.fillMaxWidth()) {
                        Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text("settles ${"%.1f".format(p.value)}", style = MaterialTheme.typography.bodySmall)
                    }
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(8.dp).background(Ink.paper, RoundedCornerShape(4.dp))) {
                        Box(Modifier.fillMaxWidth((p.value / mx).toFloat()).height(8.dp).background(Ink.lavenderDeep, RoundedCornerShape(4.dp)))
                    }
                    if (p.settles.isNotEmpty()) Text("Mostly: " + p.settles.joinToString(", ") { q ->
                        val (kind, k) = q.split(":"); if (kind == "model") "${Data.models[k]?.name ?: k} flag" else "${Data.test[k]?.label ?: k} range"
                    }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
                }
                val guesses = r.estimates.filter { (k, e) -> (e.pOff ?: 0.0) >= 0.25 && Data.test[k] != null }.entries.sortedByDescending { it.value.pOff }.take(3)
                if (guesses.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text("Educated guesses, not measured", style = MaterialTheme.typography.titleSmall)
                    guesses.forEach { (k, e) ->
                        val t = Data.test.getValue(k)
                        Text("${t.label}: likely ${fmt(e.lo)}–${fmt(e.hi)} ${t.unit}, ${((e.pOff ?: 0.0) * 100).roundToInt()}% chance outside range", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
    }
}
