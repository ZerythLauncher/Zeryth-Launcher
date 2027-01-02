package io.github.juanluci.starling

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.zeryth.launcher.R
import android.zeryth.launcher.game.engine.EngineBridgeHost
import android.zeryth.launcher.game.recorder.RustRecorderHost
import android.zeryth.launcher.ui.screens.content.versions.RustHubContent
import android.zeryth.launcher.ui.theme.ZalithLauncherTheme
import android.zeryth.launcher.ui.toAndroidString
import java.io.File

/**
 * In-game Control Hub replacement: ZL2 Compose overlay in the :game process
 * (so the touch-reload/editor JNI calls reach the running engine), shown
 * instead of the engine's Rust hub. Closing it requests a touch-settings
 * reload so edits apply live; Customize Controls delegates to the Rust
 * layout editor.
 */
open class RustHubOverlayActivity : ComponentActivity() {

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        hideSystemBars()
        val routedHome = intent?.getStringExtra("zeryth_rust_home")
        if (routedHome.isNullOrEmpty()) {
            finish()
            return
        }
        val gameHome = File(routedHome)

        setContent {
            var errorMessage by remember { mutableStateOf<String?>(null) }

            ZalithLauncherTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color.Black.copy(alpha = 0.6f)
                ) {
                    RustHubContent(
                        gameHome = gameHome,
                        onClose = { finish() },
                        onCustomize = {
                            EngineBridgeHost.active.requestHubEditor()
                            finish()
                        },
                        submitError = {
                            errorMessage = it.message.toAndroidString(applicationContext)
                        },
                        onForceClose = {
                            // Zeryth H10a: close the engine this hub is hosted by,
                            // whichever engine process the subclass runs in.
                            EngineBridgeHost.active.setZerythHubOpen(false)
                            EngineBridgeHost.active.finishCurrentGame()
                            finish()
                        }
                    )
                }
                errorMessage?.let { message ->
                    AlertDialog(
                        onDismissRequest = { errorMessage = null },
                        text = { Text(text = message) },
                        confirmButton = {
                            TextButton(onClick = { errorMessage = null }) {
                                Text(text = stringResource(R.string.generic_close))
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        // Zeryth H10b: the hub is closed again, unless the recorder start
        // flow it just launched is holding hub-open through permissions /
        // consent / countdown (it clears on the engine's Focused(true)).
        if (!RustRecorderHost.isStartInFlight()) {
            EngineBridgeHost.active.setZerythHubOpen(false)
        }
        // The engine reloads its touch settings before the next touch frame.
        EngineBridgeHost.active.requestTouchReload()
        super.onDestroy()
    }
}
