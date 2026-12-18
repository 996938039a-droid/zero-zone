package com.zerozone.game

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val vm: GameViewModel by viewModels()
    private lateinit var hub: SensorHub

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hub = SensorHub(applicationContext)
        vm.sensors = hub
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { App(vm, hub) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (hasPermissions(this)) hub.start()
    }

    override fun onStop() {
        super.onStop()
        hub.stop()
    }
}

private fun hasPermissions(ctx: Context): Boolean =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Composable
fun App(vm: GameViewModel, hub: SensorHub) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasPermissions(ctx)) }
    val launcher = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasPermissions(ctx)
        if (granted) hub.start()
    }
    val wanted = arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)
    LaunchedEffect(Unit) {
        if (granted) hub.start() else launcher.launch(wanted)
    }

    // Keep the screen on during a match.
    val activity = ctx as? ComponentActivity
    DisposableEffect(vm.screen) {
        val keepOn = vm.screen == Screen.LOBBY || vm.screen == Screen.GAME
        if (keepOn) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Box(Modifier.fillMaxSize()) {
        if (!granted) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Zero Zone needs the camera and precise location.", style = MaterialTheme.typography.titleMedium)
                Text("Choose \"Precise\" when asked about location. Your camera is only shown on screen, never recorded.")
                Button(onClick = { launcher.launch(wanted) }, modifier = Modifier.padding(top = 16.dp)) {
                    Text("Allow access")
                }
            }
        } else {
            when (vm.screen) {
                Screen.HOME -> HomeScreen(vm)
                Screen.LOBBY -> LobbyScreen(vm)
                Screen.GAME -> GameScreen(vm)
                Screen.RESULT -> ResultScreen(vm)
            }
        }
        val msg = vm.message
        if (msg != null) {
            LaunchedEffect(msg) {
                delay(2500)
                if (vm.message == msg) vm.message = null
            }
            Text(
                msg,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 140.dp)
                    .background(Color(0xCC000000))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}
