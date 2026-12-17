package com.organa.app.ui

import androidx.compose.ui.draw.clip
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.organa.app.engine.Care
import com.organa.app.engine.Data

// ---------------------------------------------------------------- Talk: two-way voice in 12 languages
@Composable
fun TalkScreen(s: AppState) {
    val ctx = LocalContext.current
    var typed by remember { mutableStateOf("") }
    var packs by remember { mutableStateOf(false) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) listen(s) else s.note = "Microphone permission is off. You can type instead." }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { if (s.chat.isEmpty()) s.chooseLang(s.lang) }
    LaunchedEffect(s.chat.size) { if (s.chat.isNotEmpty()) list.animateScrollToItem(s.chat.size - 1) }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 104.dp)) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Talk to Organa", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { packs = true }) { Text("Language packs") }
            }
            Text("Say a test and its value, like “sugar 140, BP 150 by 95”, or ask “how is my liver?”, “which doctor?”, “read my report”.",
                style = MaterialTheme.typography.bodySmall)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Data.langs) { l ->
                FilterChip(selected = s.lang == l.code, onClick = { s.chooseLang(l.code) }, label = { Text(l.name) })
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.chat) { m ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.fromMe) Arrangement.End else Arrangement.Start) {
                    Column(Modifier.widthIn(max = 300.dp).background(if (m.fromMe) Ink.lavender else Ink.card, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(m.text, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
                        if (m.byModel) Text("Worded by the on-device language model from your report; numbers checked.", style = MaterialTheme.typography.labelSmall, color = Ink.soft, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (s.thinking) item { Text("Thinking on this phone…", style = MaterialTheme.typography.bodyLarge, color = Ink.soft) }
            if (s.listener.listening) item { Text(s.listener.partial.ifEmpty { "Listening…" }, style = MaterialTheme.typography.bodyLarge, color = Ink.soft) }
        }
        s.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.roseDeep, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) }
        Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = typed, onValueChange = { typed = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Or type here") },
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (typed.isNotBlank()) { s.hear(typed); typed = "" } }),
                trailingIcon = { if (typed.isNotBlank()) TextButton(onClick = { s.hear(typed); typed = "" }) { Text("Send") } })
            Spacer(Modifier.width(10.dp))
            MicButton(s.listener.listening) {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen(s) else mic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        TextButton(onClick = { s.readAloud() }, modifier = Modifier.padding(horizontal = 10.dp)) { Text("Read my report aloud") }
    }
    if (packs) LanguagePacks(s) { packs = false }
}

private fun listen(s: AppState) {
    s.speaker.stop(); s.note = null
    if (!s.listener.available) { s.note = "This phone has no speech recogniser. Install Google or Speech Services from the Play Store, or type instead."; return }
    s.listener.start(s.lang, onText = { s.hear(it) }, onError = { s.note = it })
}

@Composable
private fun MicButton(on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(58.dp).clip(CircleShape).background(if (on) Ink.roseDeep else Ink.lavenderDeep).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(26.dp)) {
            val w = size.width; val h = size.height
            drawRoundRect(Color.White, Offset(w * 0.33f, 0f), Size(w * 0.34f, h * 0.62f), CornerRadius(w * 0.17f))
            drawArc(Color.White, 0f, 180f, false, Offset(w * 0.16f, h * 0.22f), Size(w * 0.68f, h * 0.56f), style = Stroke(width = w * 0.08f))
            drawLine(Color.White, Offset(w / 2, h * 0.78f), Offset(w / 2, h * 0.96f), strokeWidth = w * 0.08f)
        }
    }
}

@Composable
private fun LanguagePacks(s: AppState, close: () -> Unit) {
    val ctx = LocalContext.current
    val status = remember { mutableStateMapOf<String, Listener.Pack>() }
    LaunchedEffect(Unit) { Data.langs.forEach { l -> s.listener.packStatus(l.code) { status[l.code] = it } } }
    AlertDialog(onDismissRequest = close, confirmButton = { TextButton(onClick = close) { Text("Done") } },
        title = { Text("Language packs") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("With a pack installed, listening and speaking work with no internet. Voices are installed in Android's text-to-speech settings.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Data.langs.forEach { l ->
                    val p = status[l.code]
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${l.name}  ${if (l.name != l.en) l.en else ""}", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                (when { p == null -> "Checking listening…"; !p.known -> "Listening: uses the phone's recogniser"; p.installed -> "Listening: offline pack installed"; p.downloadable -> "Listening: pack available"; else -> "Listening: online only" }) +
                                    if (s.speaker.has(l.code)) ". Voice installed" else ". No voice yet",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (p != null && p.downloadable && !p.installed) TextButton(onClick = { s.listener.downloadPack(l.code) }) { Text("Get") }
                    }
                }
                OutlinedButton(onClick = { installVoiceData(ctx) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Install voices") }
                Spacer(Modifier.height(14.dp))
                Text("Chat model (optional)", style = MaterialTheme.typography.titleSmall)
                Text("Lets Organa answer free questions about your report, in your language, with no internet. It only sees your results, and an answer that mentions a number not in your report is thrown away. Download a MediaPipe .task model yourself (for example Gemma 3 1B int4, about 550 MB, from Kaggle or Hugging Face after accepting its licence), then pick the file here.",
                    style = MaterialTheme.typography.bodySmall)
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) s.importPack(uri) }
                s.packBusy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.soft, modifier = Modifier.padding(top = 4.dp)) }
                if (s.chatPack) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Installed (${com.organa.app.engine.ChatPack.sizeMb(ctx)} MB)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { s.removePack() }) { Text("Remove") }
                } else OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, enabled = s.packBusy?.startsWith("Copying") != true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Choose model file") }
            }
        })
}

// ---------------------------------------------------------------- Care: how soon, who, where
private fun open(ctx: Context, uri: String, fallback: String? = null) {
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: ActivityNotFoundException) { fallback?.let { open(ctx, it) } }
}
fun findNearby(ctx: Context, search: String) =
    open(ctx, "geo:0,0?q=" + Uri.encode("$search near me"), "https://www.google.com/maps/search/?api=1&query=" + Uri.encode("$search near me"))
fun dial(ctx: Context, n: String) = try { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$n")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}

@Composable
fun CareScreen(s: AppState) {
    val ctx = LocalContext.current
    val t = s.eval.triage
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Care near me", style = MaterialTheme.typography.headlineMedium)
        TriageCard(s) {}
        if (t.sev == "emergency" || t.sev == "urgent") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { dial(ctx, "108") }, colors = ButtonDefaults.buttonColors(containerColor = Ink.roseDeep), modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Call 108") }
                OutlinedButton(onClick = { findNearby(ctx, "hospital emergency") }, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Nearest emergency") }
            }
        }
        t.alerts.forEach { a ->
            val (bg, fg) = sevColor(a.sev)
            Text(a.text, style = MaterialTheme.typography.bodyMedium, color = Ink.ink, modifier = Modifier.fillMaxWidth().background(bg.copy(alpha = 0.55f), RoundedCornerShape(16.dp)).padding(14.dp))
        }
        if (t.specs.isNotEmpty()) Text("Who to see", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 6.dp))
        t.specs.forEach { sp ->
            val spec = Care.SPECS.getValue(sp.key)
            Column(Modifier.fillMaxWidth().card().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(spec.label, style = MaterialTheme.typography.titleMedium)
                        Text(spec.plain, style = MaterialTheme.typography.bodySmall)
                    }
                    Pill(if (sp.sev == "emergency" || sp.sev == "urgent") "high" else if (sp.sev == "none") "low" else "mid", Care.SEV_INFO[sp.sev]?.whenText?.lowercase()?.ifEmpty { null } ?: sp.sev)
                }
                Text("Because of: " + sp.reasons.take(4).joinToString("; "), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
                OutlinedButton(onClick = { findNearby(ctx, spec.search) }, shape = RoundedCornerShape(14.dp)) { Text("Find a ${spec.label.substringBefore(" /").lowercase()} nearby") }
            }
        }
        if (t.sev == "empty") Button(onClick = { s.scanning = true }, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Scan a report") }
        Text("Organa does not see your location: the map app does the search. Emergency numbers: 108 ambulance, 112 all emergencies.", style = MaterialTheme.typography.bodySmall)
    }
}
