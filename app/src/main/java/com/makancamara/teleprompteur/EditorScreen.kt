package com.makancamara.teleprompteur

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun EditorScreen(prefs: Prefs, onDone: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(prefs.script) }
    val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
    val secondes = (words / 140.0 * 60).toInt()
    val duree = if (secondes < 60) "$secondes s" else "${secondes / 60} min ${secondes % 60} s"

    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().imePadding().padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Mon texte", color = Color.White, fontSize = 20.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let { text = it }
            }) { Text("Coller") }
            TextButton(onClick = { text = "" }) { Text("Effacer") }
            Button(onClick = { prefs.script = text; onDone() }) { Text("OK") }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)
        )
        Spacer(Modifier.padding(4.dp))
        Text("$words mots · environ $duree", color = Color.Gray, fontSize = 13.sp)
    }
}
