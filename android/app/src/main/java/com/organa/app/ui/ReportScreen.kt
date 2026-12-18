package com.organa.app.ui

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.organa.app.engine.Data
import com.organa.app.engine.TestDef
import com.organa.app.engine.fmt
import kotlin.math.roundToInt

private data class Edit(val key: String, val label: String, val units: List<Pair<String, Double>>)

private val PROFILE = listOf(
    Edit("age", "Age", listOf("years" to 1.0)), Edit("height", "Height", listOf("cm" to 1.0)), Edit("weight", "Weight", listOf("kg" to 1.0)),
    Edit("sbp", "Blood pressure, top number", listOf("mmHg" to 1.0)), Edit("dbp", "Blood pressure, bottom number", listOf("mmHg" to 1.0)),
)

@Composable
fun ReportScreen(s: AppState) {
    var editing by remember { mutableStateOf<Edit?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    val e = s.eval
    val haptic = rememberHaptics()

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 130.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your report", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                if (!s.report.isEmpty) TextButton(onClick = { s.clear() }) { Text("Clear all") }
            }
            Text("Tap any value to change it. Ranges are typical adult values; the range printed on your report takes precedence.", style = MaterialTheme.typography.bodySmall)
        }
        item { Box(Modifier.enter(1)) { Profile(s) { editing = it } } }
        item { SelfCheckCard(s) }
        if (!s.report.isEmpty) item { Box(Modifier.enter(2)) { HistoryCard(s) } }
        for ((g, title) in Data.groups) {
            val tests = Data.tests.filter { it.group == g }
            val rows = e.labs.filter { it.t.group == g }
            item(key = g) {
                Column(Modifier.fillMaxWidth().enter(3).card().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(14.dp).background(tubeOf(g).first, CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { adding = g }) { Text("Add") }
                    }
                    if (rows.isEmpty()) Text("Nothing from this panel yet.", style = MaterialTheme.typography.bodySmall)
                    rows.forEach { l ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { haptic.tick(); editing = Edit(l.t.key, l.t.label, l.t.units) }.padding(vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(l.t.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                Text("${fmt(l.v)} ${l.t.unit}", style = MaterialTheme.typography.titleSmall)
                                Spacer(Modifier.width(10.dp))
                                Pill(l.level, when (l.level) { "low" -> "in range"; "mid" -> "borderline"; "high" -> if (l.dir < 0) "low" else "high"; else -> "no range" })
                            }
                            trendOf(s, l)?.let { (txt, better) ->
                                Text(txt + if (better) " · better" else " · further from range", style = MaterialTheme.typography.labelMedium,
                                    color = if (better) Ink.mintDeep else Ink.roseDeep, modifier = Modifier.padding(top = 2.dp))
                            }
                            val why = if (l.level == "low" || l.level == "na") null else if (l.dir < 0) l.t.low ?: l.t.high else l.t.high ?: l.t.low
                            Text(l.text + (why?.let { ". $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item { Scores(s) }
        item { Models(s) }
        item { WhatIfCard(s) }
    }

    editing?.let { ed -> ValueDialog(ed, s.report.v(ed.key), onDone = { v -> if (v == null) s.remove(ed.key) else s.setValues(mapOf(ed.key to v)); editing = null }, onDismiss = { editing = null }) }
    adding?.let { g ->
        val free = Data.tests.filter { it.group == g && s.report.v(it.key) == null }
        AlertDialog(onDismissRequest = { adding = null }, confirmButton = { TextButton(onClick = { adding = null }) { Text("Close") } },
            title = { Text("Add a value") },
            text = {
                LazyColumn { items(free) { t: TestDef -> Text(t.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clickable { adding = null; editing = Edit(t.key, t.label, t.units) }.padding(vertical = 12.dp)) } }
            })
    }
}

@Composable
fun Pill(level: String, text: String) {
    val (bg, fg) = levelColor(level)
    Box(Modifier.background(bg, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 3.dp)) { Text(text, style = MaterialTheme.typography.labelMedium, color = fg) }
}

@Composable
private fun Profile(s: AppState, edit: (Edit) -> Unit) {
    Column(Modifier.fillMaxWidth().card().padding(16.dp)) {
        Text("About you", style = MaterialTheme.typography.titleMedium)
        Text("Ranges and models depend on these.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Choice("Sex", listOf("Female" to 0.0, "Male" to 1.0), s.report.v("sex")) { s.setValues(mapOf("sex" to it)) }
        PROFILE.forEach { p ->
            Row(Modifier.fillMaxWidth().clickable { edit(p) }.padding(vertical = 10.dp)) {
                Text(p.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(s.report.v(p.key)?.let { "${fmt(it)} ${p.units[0].first}" } ?: "Add", style = MaterialTheme.typography.titleSmall, color = if (s.report.v(p.key) == null) Ink.lavenderDeep else Ink.ink)
            }
        }
        Choice("Smoking", listOf("Never" to 0.0, "In the past" to 1.0, "Now" to 2.0), s.report.v("smoke")) { s.setValues(mapOf("smoke" to it)) }
        Choice("Diabetes", listOf("No" to 0.0, "Yes" to 1.0), s.report.v("dm")) { s.setValues(mapOf("dm" to it)) }
        Choice("Chest pain", listOf("None" to 0.0, "With exertion" to 1.0, "Atypical" to 2.0, "Other" to 3.0), s.report.v("cp")) { s.setValues(mapOf("cp" to it)) }
    }
}

@Composable
private fun Choice(label: String, opts: List<Pair<String, Double>>, cur: Double?, set: (Double) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            opts.forEach { (t, v) -> FilterChip(selected = cur == v, onClick = { set(v) }, label = { Text(t) }) }
        }
    }
}

@Composable
private fun ValueDialog(ed: Edit, current: Double?, onDone: (Double?) -> Unit, onDismiss: () -> Unit) {
    var unit by remember { mutableStateOf(0) }
    var text by remember { mutableStateOf(current?.let { fmt(it) } ?: "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(ed.label) },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it.replace(',', '.') }, singleLine = true, label = { Text("Value in ${ed.units[unit].first}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (ed.units.size > 1) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ed.units.forEachIndexed { i, (u, _) -> FilterChip(selected = unit == i, onClick = { unit = i }, label = { Text(u) }) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(text.toDoubleOrNull()?.times(ed.units[unit].second)) }) { Text("Save") } },
        dismissButton = { if (current != null) TextButton(onClick = { onDone(null) }) { Text("Remove") } else TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun Scores(s: AppState) {
    val e = s.eval
    if (e.scores.isEmpty() && e.pheno == null) return
    Column(Modifier.fillMaxWidth().card().padding(16.dp)) {
        Text("Published scores", style = MaterialTheme.typography.titleMedium)
        Text("Calculated with the original equations.", style = MaterialTheme.typography.bodySmall)
        e.scores.values.forEach { sc ->
            Column(Modifier.padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(sc.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(sc.value, style = MaterialTheme.typography.titleSmall); Spacer(Modifier.width(8.dp)); Pill(sc.level, when (sc.level) { "low" -> "fine"; "mid" -> "watch"; else -> "act" })
                }
                Text("${sc.text}. ${sc.src}", style = MaterialTheme.typography.bodySmall)
            }
        }
        e.pheno?.let { (pa, diff) ->
            Column(Modifier.padding(top = 12.dp)) {
                Text("Biological age (PhenoAge): ${pa.roundToInt()} years", style = MaterialTheme.typography.bodyLarge)
                Text("${if (diff >= 0) "+" else ""}${diff.roundToInt()} years compared with your age. Levine et al., Aging 2018", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal val ORGAN_NAME = mapOf("heart" to "Heart (coronary disease)", "liver" to "Liver disease", "fattyliver" to "Fatty liver", "fibrosis" to "Liver scarring",
    "kidney" to "Kidney disease", "pancreas" to "Diabetes", "thyroid" to "Underactive thyroid", "bones" to "Bone thinning", "lungs" to "Lung airflow",
    "gallbladder" to "Gallstones", "hearing" to "Hearing loss", "gums" to "Gum disease")

@Composable
private fun Models(s: AppState) {
    Column(Modifier.fillMaxWidth().card().padding(16.dp)) {
        Text("Twelve organ models", style = MaterialTheme.typography.titleMedium)
        Text("Each was tested on people it never saw and compared with the test doctors use today. They run on this phone.", style = MaterialTheme.typography.bodySmall)
        Data.ORGANS.forEach { o ->
            val m = s.eval.models.getValue(o)
            Column(Modifier.padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ORGAN_NAME[o] ?: o, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (m.ran) { Text("${(m.p * 100).roundToInt()}%", style = MaterialTheme.typography.titleSmall); Spacer(Modifier.width(8.dp)); Pill(m.level, if (m.level == "low") "below flag" else "flagged") }
                }
                Text(if (m.ran) "90% interval ${(m.lo * 100).roundToInt()}–${(m.hi * 100).roundToInt()}%. Flag line ${(m.thr * 100).roundToInt()}%." +
                        (m.contrib.maxByOrNull { it.c }?.takeIf { it.c > 0.2 }?.let { " Pushed up most by ${it.label.lowercase()}." } ?: "")
                else "Needs " + m.missing.joinToString(", ") { Data.test[it]?.label ?: it }, style = MaterialTheme.typography.bodySmall)
                if (m.ran && m.conf != null) Text(when (m.conf) { "yes" -> "Likely: worth a follow-up"; "no" -> "Likely clear"; else -> "Can’t tell from these tests. See Which test next on Home." } +
                        if (m.conf != "unsure") " (right for 9 in 10 people it never saw)" else "",
                    style = MaterialTheme.typography.labelLarge, color = when (m.conf) { "yes" -> Ink.roseDeep; "no" -> Ink.mintDeep; else -> Ink.soft })
            }
        }
    }
}
