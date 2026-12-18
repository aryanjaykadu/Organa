package com.organa.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.organa.app.engine.Care
import com.organa.app.engine.Data
import com.organa.app.engine.LabResult
import com.organa.app.engine.fmt
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

// ---------------------------------------------------------------- questions for the doctor
private val GROUP_Q = mapOf(
    "sugar" to "Does this mean diabetes or prediabetes, and should I repeat the test or check HbA1c?",
    "lipid" to "What is my heart risk overall, and do I need diet changes or a statin?",
    "liver" to "What could be stressing my liver (fatty liver, alcohol, medicines), and do I need an ultrasound?",
    "kidney" to "How well are my kidneys filtering (eGFR), and should I see a kidney specialist?",
    "cbc" to "What could cause this blood count result, and do I need iron, B12 or other tests?",
    "thyroid" to "Is my thyroid under- or over-active, and do I need treatment or a repeat test?",
    "lytes" to "Is this salt level dangerous, and could any of my medicines be causing it?",
    "vit" to "Should I take a supplement, at what dose, and when should I re-test?",
)

/** Questions worth asking, built from what is actually off in the report (most serious first). Deterministic: no model involved. */
fun doctorQuestions(s: AppState): List<String> {
    val e = s.eval
    val off = e.labs.filter { it.level == "high" || it.level == "mid" }.sortedByDescending { if (it.level == "high") 2 else 1 }
    val out = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    for (l in off) {
        val g = l.t.group
        val q = GROUP_Q[g] ?: "What does this result mean for me, and what should we do next?"
        if (g in seen) continue
        seen += g
        out += "My ${l.t.label} is ${fmt(l.v)} ${l.t.unit} (${if (l.dir < 0) "low" else "high"}). $q"
        if (out.size >= 4) break
    }
    e.models.values.filter { it.ran && it.level != "low" }.sortedByDescending { it.p }.take(2).forEach { m ->
        val name = Data.models[m.organ]?.name ?: m.organ
        out += "A screening model flagged my $name (${(m.p * 100).toInt()}%). Which test would confirm or rule this out?"
    }
    if (e.triage.sev == "emergency" || e.triage.sev == "urgent") out.add(0, "Do I need to be seen today, or go to an emergency department?")
    if (out.isNotEmpty()) out += "When should I repeat these tests?"
    return out
}

/** A plain-text summary to send to a doctor or family (shared through the phone's own share sheet; nothing is uploaded by Organa). */
fun summaryText(s: AppState): String {
    val e = s.eval
    val sb = StringBuilder("Organa summary, ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date())}\n")
    s.report.v("age")?.let { sb.append("Age ${it.toInt()}") }
    s.report.v("sex")?.let { sb.append(if (it == 1.0) ", male" else ", female") }
    sb.append("\n\n")
    Care.SEV_INFO[e.triage.sev]?.let { sb.append("Follow-up: ${it.title} (${it.whenText})\n") }
    val specs = e.triage.specs.filter { it.key != "emergency" }.take(3).joinToString(", ") { Care.SPECS.getValue(it.key).label }
    if (specs.isNotEmpty()) sb.append("Suggested: $specs\n")
    sb.append("\nResults outside the usual range:\n")
    val off = e.labs.filter { it.level == "high" || it.level == "mid" }
    if (off.isEmpty()) sb.append("  none\n")
    off.forEach { l -> sb.append("  • ${l.t.label}: ${fmt(l.v)} ${l.t.unit} (${if (l.dir < 0) "low" else "high"}${if (l.level == "mid") ", borderline" else ""})\n") }
    val ok = e.labs.filter { it.level == "low" }
    if (ok.isNotEmpty()) sb.append("\nIn range: ").append(ok.joinToString(", ") { "${it.t.label} ${fmt(it.v)}" }).append('\n')
    val flags = e.models.values.filter { it.ran && it.level != "low" }
    if (flags.isNotEmpty()) sb.append("\nScreening model flags: ").append(flags.joinToString(", ") { "${Data.models[it.organ]?.name ?: it.organ} ${(it.p * 100).toInt()}%" }).append('\n')
    val qs = doctorQuestions(s)
    if (qs.isNotEmpty()) { sb.append("\nQuestions:\n"); qs.forEachIndexed { i, q -> sb.append("  ${i + 1}. $q\n") } }
    sb.append("\nMade with Organa on my phone. A research prototype, not a diagnosis.")
    return sb.toString()
}

fun share(ctx: Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, "My lab report summary")
    ctx.startActivity(Intent.createChooser(i, "Share summary").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun DoctorQuestions(s: AppState) {
    val ctx = LocalContext.current
    val haptic = rememberHaptics()
    val qs = remember(s.eval) { doctorQuestions(s) }
    var open by remember { mutableStateOf(false) }
    if (qs.isEmpty()) return
    Column(Modifier.fillMaxWidth().card().animateContentSize(spring(dampingRatio = 0.8f, stiffness = 300f)).padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { haptic.tick(); open = !open }) {
            Column(Modifier.weight(1f)) {
                Text("Questions for your doctor", style = MaterialTheme.typography.titleMedium)
                Text("${qs.size} questions, built from your results", style = MaterialTheme.typography.bodySmall)
            }
            Text(if (open) "Hide" else "Show", style = MaterialTheme.typography.labelLarge, color = Ink.lavenderDeep)
        }
        if (open) {
            qs.forEachIndexed { i, q ->
                Row(Modifier.padding(top = 10.dp)) {
                    Box(Modifier.size(24.dp).background(Ink.lavender, CircleShape), contentAlignment = Alignment.Center) { Text("${i + 1}", style = MaterialTheme.typography.labelMedium) }
                    Spacer(Modifier.width(10.dp))
                    Text(q, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { haptic.success(); share(ctx, summaryText(s)) }, modifier = Modifier.pressScale(), shape = RoundedCornerShape(16.dp)) { Text("Share summary") }
                OutlinedButton(onClick = { haptic.tick(); s.speak(qs.joinToString(". ")) }, modifier = Modifier.pressScale(), shape = RoundedCornerShape(16.dp)) { Text("Read aloud") }
            }
        }
    }
}

// ---------------------------------------------------------------- history and trends
/** How a value moved since the last saved report: "↑ from 7.2 (12 Mar)". Null if it was not measured before or did not change. */
fun trendOf(s: AppState, l: LabResult): Pair<String, Boolean>? {
    val prev = s.history.lastOrNull { it.values.containsKey(l.t.key) } ?: return null
    val pv = prev.values.getValue(l.t.key)
    if (kotlin.math.abs(pv - l.v) < 1e-9) return null
    val (lo, hi) = (l.t.range ?: l.t.rangeM ?: l.t.rangeF)?.let { it[0] to it[1] } ?: (Double.NaN to Double.NaN)
    val mid = if (lo.isFinite() && hi.isFinite()) (lo + hi) / 2 else if (lo.isFinite()) lo else hi
    // better = moved toward the middle of the normal range
    val better = mid.isFinite() && kotlin.math.abs(l.v - mid) < kotlin.math.abs(pv - mid)
    val arrow = if (l.v > pv) "↑" else "↓"
    return "$arrow from ${fmt(pv)} (${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(prev.time))})" to better
}

@Composable
fun HistoryCard(s: AppState) {
    val haptic = rememberHaptics()
    Column(Modifier.fillMaxWidth().card().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Track over time", style = MaterialTheme.typography.titleMedium)
                Text(if (s.history.isEmpty()) "Save this report, and next time each value shows whether it went up or down."
                    else "${s.history.size} saved report${if (s.history.size > 1) "s" else ""}. Arrows compare with the latest one.", style = MaterialTheme.typography.bodySmall)
            }
            FilledTonalButton(onClick = { haptic.success(); s.saveSnapshot() }, enabled = !s.report.isEmpty, modifier = Modifier.pressScale()) { Text("Save") }
        }
        s.history.takeLast(4).reversed().forEach { h ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Ink.paper).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(h.time)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("${h.values.count { Data.test.containsKey(it.key) }} values", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ---------------------------------------------------------------- report self-check (catches misread values)
@Composable
fun SelfCheckCard(s: AppState) {
    val checks = remember(s.report) { com.organa.app.engine.Insight.selfCheck(s.report) }
    if (checks.isEmpty()) return
    val haptic = rememberHaptics()
    Column(Modifier.fillMaxWidth().animateContentSize(spring()).card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Self-check: ${checks.size} value${if (checks.size > 1) "s" else ""} to look at", style = MaterialTheme.typography.titleMedium)
        Text("Lab values are tied to each other by chemistry. These break those ties, so they were probably misread or mistyped.", style = MaterialTheme.typography.bodySmall)
        checks.forEach { c ->
            Column(Modifier.fillMaxWidth().background((if (c.sev == "fix") Ink.rose else Ink.paper).copy(alpha = 0.55f), RoundedCornerShape(14.dp)).padding(12.dp)) {
                Text(c.text, style = MaterialTheme.typography.bodyMedium)
                if (c.key != null && c.fix != null) TextButton(onClick = { haptic.success(); s.setValues(mapOf(c.key to c.fix)) }) {
                    Text("Use ${fmt(c.fix)} ${Data.test[c.key]?.unit ?: ""}".trim())
                }
            }
        }
    }
}

// ---------------------------------------------------------------- what would change my result (counterfactuals)
@Composable
fun WhatIfCard(s: AppState) {
    val list = s.whatIfs
    if (list.isEmpty()) return
    Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("What would change the result", style = MaterialTheme.typography.titleMedium)
        Text("Organa re-ran its own organ models on this phone with one value changed at a time. Goals to discuss with your doctor, not a treatment plan.",
            style = MaterialTheme.typography.bodySmall)
        list.groupBy { it.key }.values.take(5).forEach { group ->
            val w0 = group.first()
            val change = if (w0.key == "smoke") "Stopping smoking" else "${w0.label} at ${fmt(group.maxOf { it.to }.takeIf { w0.from < w0.to } ?: group.minOf { it.to })} ${w0.unit}".trim() + " (now ${fmt(w0.from)})"
            Column(Modifier.fillMaxWidth().background(Ink.paper, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(change, style = MaterialTheme.typography.titleSmall)
                group.forEach { w ->
                    Text("${ORGAN_NAME[w.organ] ?: w.organ}: ${(w.p0 * 100).roundToInt()}% → ${(w.p1 * 100).roundToInt()}%" + if (w.flips) ", below the flag line" else "",
                        style = MaterialTheme.typography.bodyMedium, color = if (w.flips) Ink.mintDeep else Ink.ink)
                    Box(Modifier.fillMaxWidth().height(8.dp).background(Ink.lavender.copy(alpha = 0.35f), RoundedCornerShape(4.dp))) {
                        Box(Modifier.fillMaxWidth(w.p0.toFloat().coerceIn(0.02f, 1f)).height(8.dp).background(Ink.rose, RoundedCornerShape(4.dp)))
                        Box(Modifier.fillMaxWidth(w.p1.toFloat().coerceIn(0.02f, 1f)).height(8.dp).background(Ink.mintDeep, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}
