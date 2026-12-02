package com.makancamara.teleprompteur

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.fileName(uri: Uri): String {
    return try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "fichier"
    } catch (_: Exception) {
        uri.lastPathSegment ?: "fichier"
    }
}

@Composable
fun SonScreen(prefs: Prefs, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var videoUri by remember { mutableStateOf(prefs.lastVideo?.let { Uri.parse(it) }) }
    var phoneUri by remember { mutableStateOf<Uri?>(null) }
    var offsetMs by remember { mutableStateOf<Long?>(null) }
    var confidence by remember { mutableStateOf(0.0) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }

    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { videoUri = uri; offsetMs = null; resultUri = null }
    }
    val pickPhone = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { phoneUri = uri; offsetMs = null; resultUri = null }
    }

    fun create(useOffset: Long?) {
        val v = videoUri ?: return
        val p = phoneUri ?: return
        busy = true; progress = 0f; resultUri = null
        scope.launch {
            try {
                val off = useOffset ?: run {
                    status = "Recherche du clap et calage du son…"
                    val m = withContext(Dispatchers.Default) { AudioReplacer.findOffset(context, v, p) }
                    confidence = m.confidence
                    m.offsetMs
                }
                offsetMs = off
                status = "Création de la vidéo…"
                val out = withContext(Dispatchers.Default) {
                    AudioReplacer.replace(context, v, p, off) { f -> progress = f }
                }
                resultUri = out
                status = "Terminé ✓ Vidéo enregistrée dans Films/Teleprompteur"
            } catch (e: Exception) {
                status = "Erreur : ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, enabled = !busy) { Text("‹ Retour") }
            Text("Remplacer le son", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        Text(
            "1. Filmez avec ce téléphone pendant que l'iPhone enregistre le son.\n" +
                "2. Frappez une fois dans vos mains au début.\n" +
                "3. Envoyez le fichier son de l'iPhone sur ce téléphone, puis choisissez-le ici.",
            color = Color.LightGray, fontSize = 14.sp
        )

        Card("Vidéo (filmée sur ce téléphone)") {
            Text(videoUri?.let { context.fileName(it) } ?: "Aucune vidéo choisie", color = Color.White)
            OutlinedButton(onClick = { pickVideo.launch(arrayOf("video/*")) }, enabled = !busy) { Text("Choisir une autre vidéo") }
        }

        Card("Son de l'iPhone") {
            Text(phoneUri?.let { context.fileName(it) } ?: "Aucun fichier choisi", color = Color.White)
            OutlinedButton(onClick = { pickPhone.launch(arrayOf("audio/*", "video/*")) }, enabled = !busy) {
                Text("Choisir le fichier son (ou vidéo) de l'iPhone")
            }
        }

        Button(
            onClick = { create(null) },
            enabled = !busy && videoUri != null && phoneUri != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Synchroniser et créer la vidéo") }

        if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status, color = Color.White)

        offsetMs?.let { off ->
            Card("Calage") {
                Text("Décalage : ${"%.3f".format(off / 1000.0)} s", color = Color.White)
                if (confidence in 0.0..1.15 && confidence > 0) {
                    Text(
                        "⚠ Calage peu sûr. Vérifiez la vidéo ; si la voix est décalée, ajustez ci-dessous.",
                        color = Color(0xFFFFC107), fontSize = 13.sp
                    )
                }
                Text(
                    "Si la voix arrive EN RETARD sur les lèvres, appuyez sur « + » ; si elle arrive EN AVANCE, sur « − ».",
                    color = Color.LightGray, fontSize = 13.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(-100L, -20L, 20L, 100L).forEach { d ->
                        OutlinedButton(onClick = { offsetMs = off + d }, enabled = !busy) {
                            Text((if (d > 0) "+" else "−") + "${kotlin.math.abs(d)} ms", fontSize = 12.sp)
                        }
                    }
                }
                Button(onClick = { create(offsetMs) }, enabled = !busy) { Text("Recréer avec ce décalage") }
            }
        }

        resultUri?.let { uri ->
            Button(onClick = {
                val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(i)
            }, modifier = Modifier.fillMaxWidth()) { Text("▶ Regarder la vidéo") }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color(0x1FFFFFFF), RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, color = Color.Gray, fontSize = 13.sp)
        content()
    }
}
