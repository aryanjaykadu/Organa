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
import com.organa.app.engine.OcrLine
import com.organa.app.engine.ReadResult
import com.organa.app.engine.ReportReader

// Camera report reading. Everything runs on the phone: CameraX takes the photo, ML Kit's bundled models read the
// text (Latin, and Devanagari for Hindi/Marathi reports), and ReportReader turns rows into values.

private fun lines(t: Text) = t.textBlocks.flatMap { b -> b.lines.map { OcrLine(it.text, it.boundingBox ?: Rect()) } }

private fun recognise(img: InputImage, aliases: Map<String, String>, done: (ReadResult?, String?) -> Unit) {
    val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    val deva = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    latin.process(img).addOnSuccessListener { a ->
        deva.process(img).addOnCompleteListener { b ->
            val textA = ReportReader.rows(lines(a))
            val textB = if (b.isSuccessful) ReportReader.rows(lines(b.result)) else ""
            val ra = ReportReader.parse(textA, aliases); val rb = ReportReader.parse(textB, aliases)
            // Latin wins for each value; the Devanagari pass adds what only it could read
            done(ReadResult(rb.values + ra.values, rb.shown + ra.shown, (ra.unknown + rb.unknown).distinctBy { it.first }), textA)
            latin.close(); deva.close()
        }
    }.addOnFailureListener { done(null, it.message); latin.close(); deva.close() }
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
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }

    fun handle(r: ReadResult?, err: String?) { busy = false; if (r == null) error = "Could not read the photo: $err" else result = r }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { busy = true; error = null; recognise(InputImage.fromFilePath(ctx, uri), s.aliases.all(), ::handle) }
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
            // page guide
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.62f).align(Alignment.Center).padding(horizontal = 28.dp)
                .border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(18.dp)))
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
            Box(Modifier.size(78.dp).border(4.dp, Color.White, CircleShape).padding(7.dp).background(if (busy) Ink.lavender else Color.White, CircleShape)
                .clickable(enabled = granted && !busy) {
                    busy = true; error = null
                    capture.takePicture(ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val bmp = image.toBitmap(); val rot = image.imageInfo.rotationDegrees; image.close()
                            recognise(InputImage.fromBitmap(bmp, rot), s.aliases.all(), ::handle)
                        }
                        override fun onError(e: ImageCaptureException) { busy = false; error = "The camera could not take a photo: ${e.message}" }
                    })
                })
            TextButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Gallery", color = Color.White) }
        }
        if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
    }
}

@Composable
private fun Review(s: AppState, r: ReadResult, close: () -> Unit, retake: () -> Unit) {
    var keep by remember { mutableStateOf(r.values.keys.toSet()) }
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
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).card().clickable { keep = if (k in keep) keep - k else keep + k }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = k in keep, onCheckedChange = { keep = if (it) keep + k else keep - k })
                Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(shown, style = MaterialTheme.typography.bodyMedium)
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
                    s.setValues(add); s.tab = Tab.Report; close()
                }, modifier = Modifier.weight(1f), enabled = keep.isNotEmpty() || taught.isNotEmpty()) { Text("Add to my report") }
            }
        }
    }
}
