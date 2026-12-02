package com.makancamara.teleprompteur

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.view.Surface
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private suspend fun Context.cameraProvider(): ProcessCameraProvider = suspendCoroutine { cont ->
    val future = ProcessCameraProvider.getInstance(this)
    future.addListener({ cont.resume(future.get()) }, ContextCompat.getMainExecutor(this))
}

@Suppress("DEPRECATION")
private fun Activity.displayRotation(): Int = windowManager.defaultDisplay.rotation

@SuppressLint("MissingPermission")
@Composable
fun PrompterScreen(prefs: Prefs, onEditText: () -> Unit, onOpenSon: () -> Unit) {
    val context = LocalContext.current
    val activity = context as MainActivity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val landscape = prefs.landscape
    val rotation = remember { activity.displayRotation() }
    // En paysage, le texte se place du côté de la caméra avant.
    val cameraOnLeft = rotation == Surface.ROTATION_90

    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }
    var speed by remember { mutableIntStateOf(prefs.speed) }
    var countdownSetting by remember { mutableIntStateOf(prefs.countdown) }
    var front by remember { mutableStateOf(prefs.frontCamera) }
    var showSettings by remember { mutableStateOf(false) }

    // Défilement
    var offset by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(false) }
    var textHeight by remember { mutableIntStateOf(1) }

    // Caméra
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }
    val videoCapture = remember {
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))
            .build()
        VideoCapture.withOutput(recorder)
    }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var recordStartMs by remember { mutableStateOf(0L) }
    var elapsed by remember { mutableIntStateOf(0) }
    var countdownValue by remember { mutableStateOf<Int?>(null) }
    var countdownJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(front) {
        val provider = context.cameraProvider()
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        videoCapture.targetRotation = rotation
        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, videoCapture)
        } catch (e: Exception) {
            Toast.makeText(context, "Caméra indisponible : ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    DisposableEffect(Unit) {
        onDispose { recording?.stop() }
    }

    LaunchedEffect(playing) {
        if (playing) {
            var last = 0L
            while (playing) {
                withFrameNanos { t ->
                    if (last != 0L) {
                        val pxPerSec = with(density) { (speed * 12).dp.toPx() }
                        offset = (offset + pxPerSec * (t - last) / 1_000_000_000f).coerceAtMost(textHeight.toFloat())
                        if (offset >= textHeight) playing = false
                    }
                    last = t
                }
            }
        }
    }

    LaunchedEffect(isRecording) {
        while (isRecording) {
            elapsed = ((System.currentTimeMillis() - recordStartMs) / 1000).toInt()
            delay(500)
        }
    }

    fun startRecording() {
        val name = "Teleprompteur_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Teleprompteur")
        }
        val options = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values).build()
        recording = videoCapture.output.prepareRecording(context, options)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(context)) { ev ->
                when (ev) {
                    is VideoRecordEvent.Start -> {
                        isRecording = true
                        recordStartMs = System.currentTimeMillis()
                        elapsed = 0
                        playing = true
                    }
                    is VideoRecordEvent.Finalize -> {
                        isRecording = false
                        playing = false
                        recording = null
                        if (ev.hasError()) {
                            Toast.makeText(context, "Erreur d'enregistrement (${ev.error})", Toast.LENGTH_LONG).show()
                        } else {
                            prefs.lastVideo = ev.outputResults.outputUri.toString()
                            Toast.makeText(context, "Vidéo enregistrée dans Films/Teleprompteur", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
    }

    fun onRecordTapped() {
        when {
            isRecording -> recording?.stop()
            countdownValue != null -> { countdownJob?.cancel(); countdownValue = null }
            else -> {
                offset = 0f; playing = false
                countdownJob = scope.launch {
                    for (n in countdownSetting downTo 1) { countdownValue = n; delay(1000) }
                    countdownValue = null
                    startRecording()
                }
            }
        }
    }

    // ---------- Interface ----------

    val prompter: @Composable (Modifier) -> Unit = { mod ->
        BoxWithConstraints(
            mod.background(Color.Black).clipToBounds()
                .pointerInput(Unit) { detectTapGestures { playing = !playing } }
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dy -> offset = (offset - dy).coerceIn(0f, textHeight.toFloat()) }
                }
        ) {
            val guide = maxHeight * 0.2f
            Text(
                text = prefs.script,
                color = Color.White,
                fontSize = fontSize.sp,
                lineHeight = (fontSize * 1.3f).sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Top, unbounded = true)
                    .padding(horizontal = 16.dp)
                    .onSizeChanged { textHeight = it.height.coerceAtLeast(1) }
                    .graphicsLayer { translationY = guide.toPx() - offset }
            )
            // Repère de lecture
            Row(Modifier.fillMaxWidth().offset(y = guide + (fontSize * 0.5f).dp - 6.dp)) {
                Text("▶", color = Color(0xCCFF3B30), fontSize = 12.sp)
                Box(Modifier.weight(1f))
                Text("◀", color = Color(0xCCFF3B30), fontSize = 12.sp)
            }
            // Fondu haut / bas
            Box(Modifier.fillMaxWidth().height(24.dp).background(Brush.verticalGradient(listOf(Color.Black, Color.Transparent))))
            Box(
                Modifier.fillMaxWidth().height(40.dp).align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            )
        }
    }

    val cameraArea: @Composable (Modifier) -> Unit = { mod ->
        Box(mod.clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            if (isRecording) {
                Row(
                    Modifier.align(Alignment.TopEnd).padding(8.dp)
                        .background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(8.dp).background(Color.Red, CircleShape))
                    Text(
                        " %02d:%02d".format(elapsed / 60, elapsed % 60),
                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
            countdownValue?.let {
                Text("$it", color = Color.White, fontSize = 96.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
            }
        }
    }

    val controls: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Chip(if (landscape) "Paysage" else "Portrait", enabled = !isRecording) {
                    prefs.landscape = !landscape
                    activity.applyOrientation(!landscape)
                }
                Chip(if (front) "Caméra avant" else "Caméra arrière", enabled = !isRecording) {
                    front = !front; prefs.frontCamera = front
                }
                Chip("−") { speed = (speed - 1).coerceAtLeast(1); prefs.speed = speed }
                Text("Vitesse $speed", color = Color.White, fontSize = 13.sp)
                Chip("+") { speed = (speed + 1).coerceAtMost(20); prefs.speed = speed }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Chip("Texte", enabled = !isRecording) { onEditText() }
                Chip("Début") { offset = 0f; playing = false }
                Box(
                    Modifier.size(68.dp).border(4.dp, Color.White, CircleShape).padding(7.dp)
                        .clip(if (isRecording) RoundedCornerShape(8.dp) else CircleShape)
                        .background(Color.Red)
                        .clickable { onRecordTapped() }
                )
                Chip(if (playing) "Pause" else "Lire") { playing = !playing }
                Chip("Réglages", enabled = !isRecording) { showSettings = true }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                Chip("🎙  Remplacer le son (iPhone)", enabled = !isRecording) { onOpenSon() }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        if (!landscape) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val h = maxHeight
                Column(Modifier.fillMaxSize()) {
                    prompter(Modifier.fillMaxWidth().height(h * 0.4f))
                    cameraArea(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 6.dp))
                    controls()
                }
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                val textPart: @Composable () -> Unit = {
                    prompter(Modifier.fillMaxHeight().weight(0.48f))
                }
                if (cameraOnLeft) textPart()
                Column(Modifier.fillMaxHeight().weight(0.52f).padding(horizontal = 6.dp)) {
                    cameraArea(Modifier.fillMaxWidth().weight(1f))
                    controls()
                }
                if (!cameraOnLeft) textPart()
            }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("OK") } },
            title = { Text("Réglages") },
            text = {
                Column {
                    Text("Taille du texte : ${fontSize.toInt()}")
                    Slider(value = fontSize, onValueChange = { fontSize = it; prefs.fontSize = it }, valueRange = 18f..72f)
                    Text("Vitesse : $speed")
                    Slider(
                        value = speed.toFloat(),
                        onValueChange = { speed = it.toInt(); prefs.speed = speed },
                        valueRange = 1f..20f, steps = 18
                    )
                    Text("Compte à rebours : ${if (countdownSetting == 0) "aucun" else "$countdownSetting s"}")
                    Row {
                        listOf(0, 3, 5).forEach { v ->
                            TextButton(onClick = { countdownSetting = v; prefs.countdown = v }) {
                                Text(if (v == 0) "Aucun" else "$v s")
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
fun Chip(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Color.White else Color.Gray,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x22FFFFFF))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}
