package com.thundershot

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.thundershot.state.ThunderViewModel
import com.thundershot.ui.CaptureScreen
import com.thundershot.ui.DiagnosticsScreen
import com.thundershot.ui.PermissionScreen
import com.thundershot.ui.SettingsScreen
import com.thundershot.ui.theme.ThunderShotTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // La veille dure des heures, appareil posé : l'écran ne doit pas éteindre la session.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        goImmersive()

        setContent {
            ThunderShotTheme {
                ThunderShotApp(rotationDegrees = ::currentRotationDegrees)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Les barres reviennent après chaque interaction système ; sans ce rappel le plein écran
        // ne tient pas au-delà de la première notification.
        if (hasFocus) goImmersive()
    }

    private fun goImmersive() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    @Suppress("DEPRECATION")
    private fun currentRotationDegrees(): Int {
        val rotation = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            windowManager.defaultDisplay.rotation
        }
        return when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }
}

private enum class Screen { CAPTURE, SETTINGS, DIAGNOSTICS }

@Composable
private fun ThunderShotApp(rotationDegrees: () -> Int) {
    val vm: ThunderViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()

    var screen by remember { mutableStateOf(Screen.CAPTURE) }
    var granted by remember { mutableStateOf(false) }

    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    val askPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted = it }

    if (!granted) {
        PermissionScreen(onRequest = { askPermission.launch(Manifest.permission.CAMERA) })
        return
    }

    BackHandler(enabled = screen != Screen.CAPTURE) { screen = Screen.CAPTURE }
    BackHandler(enabled = state.blackout) { vm.setBlackout(false) }

    // Un appui distrait ne doit pas emporter une veille lancée depuis des heures.
    var lastBackMs by remember { mutableLongStateOf(0L) }
    val activity = LocalContext.current as? android.app.Activity
    BackHandler(enabled = state.watching && screen == Screen.CAPTURE && !state.blackout) {
        val now = System.currentTimeMillis()
        if (now - lastBackMs < 2_500) {
            activity?.finish()
        } else {
            lastBackMs = now
            vm.notify("Veille en cours — appuyer à nouveau pour quitter")
        }
    }

    // Les autres écrans se superposent : sortir CaptureScreen de la composition détruirait la
    // surface d'aperçu, donc la session caméra, donc la veille en cours.
    Box(Modifier.fillMaxSize()) {
        CaptureScreen(
            state = state,
            onSurface = { vm.attachSurface(it, rotationDegrees()) },
            onToggleWatch = { if (state.watching) vm.stop() else vm.start() },
            onBlackout = vm::setBlackout,
            onOpenSettings = { screen = Screen.SETTINGS },
            onOpenDiagnostics = { screen = Screen.DIAGNOSTICS },
            onDismissMessage = vm::dismissMessage,
        )

        when (screen) {
            Screen.CAPTURE -> Unit

            Screen.SETTINGS -> SettingsScreen(
                state = state,
                onChange = vm::updateSettings,
                onBack = { screen = Screen.CAPTURE },
            )

            Screen.DIAGNOSTICS -> DiagnosticsScreen(
                state = state,
                onSelectCamera = vm::selectCamera,
                onBack = { screen = Screen.CAPTURE },
            )
        }
    }
}
