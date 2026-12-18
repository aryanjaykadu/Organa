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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.*
import androidx.compose.animation.animateColorAsState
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
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { s.hear(it) }
    }
    val haptic = rememberHaptics()
    val openScreen: () -> Unit = {
        try { screen.launch(s.listener.intent(s.lang)) }
        catch (_: Exception) { s.note = "This phone has no speech recogniser. Install Speech Services by Google from the Play Store, or type instead." }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) listen(s, openScreen) else s.note = "Microphone permission is off. You can type instead." }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { if (s.chat.isEmpty()) s.chooseLang(s.lang); s.listener.preload() }
    LaunchedEffect(s.chat.size) { if (s.chat.isNotEmpty()) list.animateScrollToItem(s.chat.size - 1) }
    // hands-free: when Organa has finished saying its reply, the microphone opens again by itself
    LaunchedEffect(s.chat.size, s.handsFree) {
        if (!s.handsFree || s.chat.lastOrNull()?.fromMe != false) return@LaunchedEffect
        kotlinx.coroutines.withTimeoutOrNull(1500) { snapshotFlow { s.speaker.speaking }.first { it } }
        snapshotFlow { s.speaker.speaking || s.thinking || s.listener.listening || s.listener.decoding }.first { !it }
        kotlinx.coroutines.delay(350)
        if (s.handsFree && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen(s, openScreen)
    }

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
                val pop = remember { androidx.compose.animation.core.Animatable(0f) }
                LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 420f)) }
                Row(Modifier.fillMaxWidth().graphicsLayer {
                    alpha = pop.value.coerceIn(0f, 1f); translationY = (1 - pop.value) * 40f
                    scaleX = 0.9f + 0.1f * pop.value; scaleY = scaleX
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (m.fromMe) 1f else 0f, 1f)
                }, horizontalArrangement = if (m.fromMe) Arrangement.End else Arrangement.Start) {
                    val shape = RoundedCornerShape(22.dp, 22.dp, if (m.fromMe) 6.dp else 22.dp, if (m.fromMe) 22.dp else 6.dp)
                    Column(Modifier.widthIn(max = 300.dp)
                        .then(if (m.fromMe) Modifier.background(Brush.linearGradient(listOf(Ink.lavender, Ink.sky)), shape) else Modifier.card(Ink.card, shape))
                        .padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(m.text, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
                        if (m.byModel) Text(if (s.lang.startsWith("en")) "Worded by on-device AI from your report, offline. Numbers checked." else "On-device AI, in English: the offline model writes English only. Numbers checked.", style = MaterialTheme.typography.labelSmall, color = Ink.soft, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (s.thinking) item { TypingDots("Thinking on this phone") }
            if (s.listener.listening) item { Text(s.listener.partial.ifEmpty { if (s.listener.own) "Listening on this phone… just stop talking when you are done" else "Listening…" }, style = MaterialTheme.typography.bodyLarge, color = Ink.soft) }
            if (s.listener.decoding) item { TypingDots("Understanding your voice on this phone") }
        }
        s.aiNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.soft, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) }
        s.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.roseDeep, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) }
        Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = typed, onValueChange = { typed = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Or type here") },
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (typed.isNotBlank()) { s.hear(typed); typed = "" } }),
                trailingIcon = { if (typed.isNotBlank()) TextButton(onClick = { s.hear(typed); typed = "" }) { Text("Send") } })
            Spacer(Modifier.width(10.dp))
            MicButton(s.listener.listening, s.listener.level) {
                haptic.tick()
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen(s, openScreen) else mic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = s.handsFree, onClick = {
                haptic.tick(); s.handsFree = !s.handsFree
                if (s.handsFree) { if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen(s, openScreen) else mic.launch(Manifest.permission.RECORD_AUDIO) }
                else { s.listener.destroy() }
            }, label = { Text(if (s.handsFree) "Conversation on" else "Conversation") }, modifier = Modifier.padding(start = 8.dp))
            TextButton(onClick = { s.readAloud() }) { Text("Read my report aloud") }
            if (!s.speechPack) TextButton(onClick = { packs = true }) { Text("Listen without Google") }
        }
    }
    if (packs) LanguagePacks(s) { packs = false }
}

private fun listen(s: AppState, openScreen: () -> Unit) {
    s.speaker.stop(); s.note = null
    s.listener.start(s.lang, onText = { s.hear(it) }, onError = { s.note = it; s.handsFree = false }, useScreen = { s.handsFree = false; openScreen() })
}

@Composable
private fun TypingDots(label: String) {
    val t by rememberInfiniteTransition(label = "dots").animateFloat(0f, 3f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "t")
    Row(Modifier.card(Ink.card, RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val k = (1f - kotlin.math.abs(((t - i + 3f) % 3f) - 1f)).coerceIn(0f, 1f)
            Box(Modifier.padding(end = 5.dp).size(8.dp).graphicsLayer { translationY = -6f * k; alpha = 0.35f + 0.65f * k }.background(Ink.lavenderDeep, CircleShape))
        }
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Ink.soft)
    }
}

@Composable
private fun MicButton(on: Boolean, level: Float, onClick: () -> Unit) {
    val lv by animateFloatAsState(if (on) level else 0f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "lv")
    val breathe by rememberInfiniteTransition(label = "b").animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "br")
    val bg by animateColorAsState(if (on) Ink.roseDeep else Ink.lavenderDeep, label = "bg")
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        if (on) Canvas(Modifier.fillMaxSize()) {
            drawCircle(bg.copy(alpha = 0.16f), size.minDimension / 2 * (0.78f + 0.22f * maxOf(lv, breathe * 0.4f)))
            drawCircle(bg.copy(alpha = 0.22f), size.minDimension / 2 * (0.7f + 0.14f * lv))
        }
        Box(Modifier.size(58.dp).pressScale(0.88f).clip(CircleShape).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(26.dp)) {
                val w = size.width; val h = size.height
                drawRoundRect(Color.White, Offset(w * 0.33f, 0f), Size(w * 0.34f, h * 0.62f), CornerRadius(w * 0.17f))
                drawArc(Color.White, 0f, 180f, false, Offset(w * 0.16f, h * 0.22f), Size(w * 0.68f, h * 0.56f), style = Stroke(width = w * 0.08f))
                drawLine(Color.White, Offset(w / 2, h * 0.78f), Offset(w / 2, h * 0.96f), strokeWidth = w * 0.08f)
            }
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
                Text("Organa's own speech model", style = MaterialTheme.typography.titleSmall)
                val builtIn = com.organa.app.engine.SpeechPack.bundled(ctx)
                Text(if (builtIn) "Built into Organa (${com.organa.app.engine.SpeechPack.sizeMb(ctx)} MB). Listening in all 12 languages happens inside the app, with no Google service and no internet. Nothing to set up."
                    else if (s.speechPack) "Installed (${com.organa.app.engine.SpeechPack.sizeMb(ctx)} MB). Listening in all 12 languages happens inside Organa, with no Google service and no internet."
                    else "Add it once and Organa understands all 12 languages itself, with no Google service and no internet: copy organa-speech-omnilingual.zip (350 MB, Meta Omnilingual ASR, Apache-2.0) to this phone, then pick it here.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
                val pickSpeech = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) s.importSpeech(uri) }
                s.speechBusy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.soft, modifier = Modifier.padding(top = 4.dp)) }
                if (builtIn) Unit
                else if (s.speechPack) TextButton(onClick = { s.removeSpeech() }) { Text("Remove speech model") }
                else OutlinedButton(onClick = { pickSpeech.launch(arrayOf("*/*")) }, enabled = s.speechBusy?.startsWith("Copying") != true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Add speech model") }
                Spacer(Modifier.height(14.dp))
                Text("Phone's own recogniser and voices", style = MaterialTheme.typography.titleSmall)
                Text(if (s.speechPack) "Not used for listening while Organa's speech model is installed. Spoken replies use the phone's voices, which work offline once installed."
                    else "Used for listening until Organa's speech model is added. Voices are installed in Android's text-to-speech settings.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Data.langs.forEach { l ->
                    val p = status[l.code]
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${l.name}  ${if (l.name != l.en) l.en else ""}", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                (when { s.speechPack -> "Listening: Organa's own model"; p == null -> "Checking listening…"; !p.known -> "Listening: uses the phone's recogniser"; p.installed -> "Listening: offline pack installed"; p.downloadable -> "Listening: pack available"; else -> "Listening: online only" }) +
                                    if (s.speaker.has(l.code)) ". Voice installed" else ". No voice yet",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (!s.speechPack && p != null && p.downloadable && !p.installed) TextButton(onClick = { s.listener.downloadPack(l.code) }) { Text("Get") }
                    }
                }
                OutlinedButton(onClick = { installVoiceData(ctx) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Install voices") }
                Spacer(Modifier.height(14.dp))
                Text("On-device AI", style = MaterialTheme.typography.titleSmall)
                Text("Now answering: ${s.aiTier.label}.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
                Text("Organa has no internet access at all. Phones with Gemini Nano use it automatically. On any other phone, add a free model once: copy organa-qwen2.5-1.5b-q8.task (1.6 GB, best answers, phones with 6 GB RAM or more) or organa-qwen2.5-0.5b-q8.task (547 MB, any phone) to this phone, then pick it here. Both are Qwen2.5, Apache-2.0. The model only sees your results, and Organa checks every answer against your report before showing it.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) s.importPack(uri) }
                s.packBusy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.soft, modifier = Modifier.padding(top = 4.dp)) }
                if (com.organa.app.engine.ChatPack.installed(ctx)) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text("${com.organa.app.engine.ChatPack.modelName(ctx)} (${com.organa.app.engine.ChatPack.sizeMb(ctx)} MB)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { s.removePack() }) { Text("Remove") }
                } else OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, enabled = s.packBusy?.startsWith("Copying") != true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Add model file") }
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
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    // "find nearby" opens Organa's own offline list (a map app's search needs the internet)
    val showNear: (String) -> Unit = { k -> s.nearNeed = k; scope.launch { scroll.animateScrollTo(scroll.maxValue) } }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).statusBarsPadding().padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Care near me", style = MaterialTheme.typography.headlineMedium)
        TriageCard(s) {}
        if (t.sev == "emergency" || t.sev == "urgent") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { dial(ctx, "108") }, colors = ButtonDefaults.buttonColors(containerColor = Ink.roseDeep), modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Call 108") }
                OutlinedButton(onClick = { showNear("emergency") }, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Nearest emergency") }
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
                OutlinedButton(onClick = { showNear(sp.key) }, shape = RoundedCornerShape(14.dp)) { Text("Find a ${spec.label.substringBefore(" /").lowercase()} nearby") }
            }
        }
        NearMe(s)
        if (t.sev == "empty") Button(onClick = { s.scanning = true }, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("Scan a report") }
        Text("Your location stays on this phone. Emergency numbers: 108 ambulance, 112 all emergencies.", style = MaterialTheme.typography.bodySmall)
    }
}
