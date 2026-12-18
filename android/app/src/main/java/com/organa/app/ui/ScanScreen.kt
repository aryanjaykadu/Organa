package com.organa.app.ui

import androidx.compose.ui.draw.clip
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Rect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.organa.app.engine.Data
import kotlinx.coroutines.launch
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import com.organa.app.engine.OcrLine
import com.organa.app.engine.ReadResult
import com.organa.app.engine.ReportReader

// Camera report reading. Everything runs on the phone: CameraX takes the photo, ML Kit's bundled models read the
// text (Latin, and Devanagari for Hindi/Marathi reports), and ReportReader turns rows into values.

private fun recognise(scope: kotlinx.coroutines.CoroutineScope, img: InputImage, aliases: Map<String, String>, done: (ReadResult?, String?) -> Unit) {
    scope.launch {
        try { val (r, text) = com.organa.app.engine.Scan.read(img, aliases); done(r, text) } catch (e: Exception) { done(null, e.message) }
    }
}

@Composable
fun ScanScreen(s: AppState, close: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ReadResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }

    val haptic = rememberHaptics()
    fun handle(r: ReadResult?, err: String?) {
        busy = false
        when {
            r == null -> { error = "Could not read the photo: $err"; haptic.warn() }
            r.values.keys.none { it != "age" && it != "sex" } && r.unknown.isEmpty() -> { error = "No lab values found. Fill the frame with the results table, flat and well lit."; haptic.warn() }
            else -> { result = r; haptic.success() }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { busy = true; error = null; recognise(scope, InputImage.fromFilePath(ctx, uri), s.aliases.all(), ::handle) }
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().background(Ink.ink)) {
        val r = result
        if (r != null) { Review(s, r, close, retake = { result = null }); return@Box }

        if (granted) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                PreviewView(c).also { pv ->
                    val f = ProcessCameraProvider.getInstance(c)
                    f.addListener({
                        val provider = f.get()
                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
                        provider.unbindAll()
                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                    }, ContextCompat.getMainExecutor(c))
                }
            })
            // page guide: corner brackets that breathe, and a light that sweeps down the page while reading
            val inf = rememberInfiniteTransition(label = "scan")
            val sweep by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "s")
            val breathe by inf.animateFloat(0.96f, 1f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "b")
            Canvas(Modifier.fillMaxWidth().fillMaxHeight(0.62f).align(Alignment.Center).padding(horizontal = 28.dp).graphicsLayer { scaleX = breathe; scaleY = breathe }) {
                val w = size.width; val h = size.height; val L = 34.dp.toPx(); val st = 4.dp.toPx(); val c = Color.White
                fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                    drawLine(c, Offset(x, y), Offset(x + dx * L, y), st, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(c, Offset(x, y), Offset(x, y + dy * L), st, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
                corner(0f, 0f, 1f, 1f); corner(w, 0f, -1f, 1f); corner(0f, h, 1f, -1f); corner(w, h, -1f, -1f)
                if (busy) {
                    val y = h * sweep
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Ink.lavender.copy(alpha = 0.45f)), startY = y - 120f, endY = y), Offset(0f, (y - 120f).coerceAtLeast(0f)), androidx.compose.ui.geometry.Size(w, minOf(120f, y)))
                    drawLine(Ink.lavender, Offset(0f, y), Offset(w, y), 3.dp.toPx())
                }
            }
        } else {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Camera permission is off", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Spacer(Modifier.height(8.dp))
                Text("You can still choose a photo of a report from your gallery.", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
            }
        }

        Column(Modifier.fillMaxWidth().align(Alignment.TopCenter).statusBarsPadding().padding(20.dp)) {
            Text("Scan a report", style = MaterialTheme.typography.headlineMedium, color = Color.White)
            Text("Fit one page inside the frame, flat and well lit. Nothing leaves your phone.", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
            error?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.bodyMedium, color = Ink.rose) }
        }

        Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close) { Text("Close", color = Color.White) }
            Box(Modifier.size(78.dp).pressScale(0.86f).border(4.dp, Color.White, CircleShape).padding(7.dp).background(if (busy) Ink.lavender else Color.White, CircleShape)
                .clickable(enabled = granted && !busy) {
                    busy = true; error = null
                    capture.takePicture(ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val bmp = image.toBitmap(); val rot = image.imageInfo.rotationDegrees; image.close()
                            val warn = com.organa.app.engine.Scan.quality(bmp)
                            if (warn != null) { busy = false; error = warn; haptic.warn(); return }
                            haptic.soft()
                            recognise(scope, InputImage.fromBitmap(bmp, rot), s.aliases.all(), ::handle)
                        }
                        override fun onError(e: ImageCaptureException) { busy = false; error = "The camera could not take a photo: ${e.message}" }
                    })
                })
            TextButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Gallery", color = Color.White) }
        }
        if (busy) Text("Reading on this phone…", style = MaterialTheme.typography.titleMedium, color = Color.White,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 130.dp))
    }
}

@Composable
private fun Review(s: AppState, r: ReadResult, close: () -> Unit, retake: () -> Unit) {
    val haptic = rememberHaptics()
    var keep by remember { mutableStateOf(r.values.keys.toSet() - r.doubt) }
    var taught by remember { mutableStateOf(mapOf<String, String>()) } // unknown name -> test key
    val testKeys = remember { Data.tests.map { it.key to it.label } }

    LazyColumn(Modifier.fillMaxSize().background(Ink.paper).statusBarsPadding(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(if (r.values.isEmpty()) "No values found" else "${r.values.size} values found", style = MaterialTheme.typography.headlineMedium)
            Text("Check each one against the paper before adding it. Untick anything that was misread.", style = MaterialTheme.typography.bodyMedium, color = Ink.soft)
        }
        items(r.values.keys.toList()) { k ->
            val label = when (k) { "age" -> "Age"; "sex" -> "Sex"; else -> Data.test[k]?.label ?: k }
            val shown = when (k) { "sex" -> if (r.values[k] == 1.0) "male" else "female"; "age" -> "${r.values[k]?.toInt()} years"; else -> r.shown[k] ?: "" }
            val doubt = k in r.doubt
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).card(if (doubt) Ink.rose.copy(alpha = 0.35f) else Ink.card)
                .clickable { haptic.tick(); keep = if (k in keep) keep - k else keep + k }.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = k in keep, onCheckedChange = { haptic.tick(); keep = if (it) keep + k else keep - k })
                    Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(shown, style = MaterialTheme.typography.titleSmall)
                }
                if (doubt) Text("This looks too far from anything a body makes. Check it on the paper: a digit or decimal point may be misread.",
                    style = MaterialTheme.typography.bodySmall, color = Ink.roseDeep, modifier = Modifier.padding(start = 48.dp, top = 2.dp))
                r.source[k]?.let { Text("Read from: “$it”", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 48.dp, top = 2.dp), maxLines = 2) }
            }
        }
        if (r.unknown.isNotEmpty()) {
            item {
                Spacer(Modifier.height(10.dp))
                Text("Teach Organa", style = MaterialTheme.typography.headlineSmall)
                Text("These rows have a number but a name Organa does not know. Pick the test each one is; your phone remembers it for next time.",
                    style = MaterialTheme.typography.bodyMedium, color = Ink.soft)
            }
            items(r.unknown) { (name, v) ->
                var open by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().card().padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("“$name”  ${com.organa.app.engine.fmt(v)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { open = true }) { Text(taught[name]?.let { Data.test[it]?.label } ?: "Which test?") }
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        testKeys.forEach { (k, l) -> DropdownMenuItem(text = { Text(l) }, onClick = { taught = taught + (name to k); open = false }) }
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = retake, modifier = Modifier.weight(1f)) { Text("Retake") }
                Button(onClick = {
                    val add = r.values.filterKeys { it in keep }.toMutableMap()
                    r.unknown.forEach { (name, v) -> taught[name]?.let { k -> s.aliases.teach(name, k); add[k] = v } }
                    haptic.success(); s.setValues(add); s.saveSnapshot(); s.tab = Tab.Report; close()
                }, modifier = Modifier.weight(1f), enabled = keep.isNotEmpty() || taught.isNotEmpty()) { Text("Add to my report") }
            }
        }
    }
}
