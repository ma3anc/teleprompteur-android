package com.makancamara.teleprompteur

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val prefs = Prefs(this)
        applyOrientation(prefs.landscape)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                App(prefs)
            }
        }
    }

    fun applyOrientation(landscape: Boolean) {
        val wanted = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != wanted) requestedOrientation = wanted
    }
}

enum class Screen { PROMPTER, TEXTE, SON }

@Composable
fun App(prefs: Prefs) {
    val context = LocalContext.current
    var screen by rememberSaveable { mutableStateOf(Screen.PROMPTER) }
    var granted by remember {
        mutableStateOf(
            listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res.values.all { it }
    }
    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    BackHandler(enabled = screen != Screen.PROMPTER) { screen = Screen.PROMPTER }

    when (screen) {
        Screen.PROMPTER ->
            if (granted) {
                PrompterScreen(prefs, onEditText = { screen = Screen.TEXTE }, onOpenSon = { screen = Screen.SON })
            } else {
                Column(
                    Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("L'application a besoin de la caméra et du micro.", color = Color.White)
                    Button(
                        onClick = { launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                        modifier = Modifier.padding(top = 16.dp)
                    ) { Text("Autoriser") }
                    Button(onClick = { screen = Screen.SON }, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Remplacer le son")
                    }
                }
            }
        Screen.TEXTE -> EditorScreen(prefs, onDone = { screen = Screen.PROMPTER })
        Screen.SON -> SonScreen(prefs, onBack = { screen = Screen.PROMPTER })
    }
}
