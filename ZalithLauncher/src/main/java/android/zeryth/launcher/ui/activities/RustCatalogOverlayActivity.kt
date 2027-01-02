package android.zeryth.launcher.ui.activities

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
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.zeryth.launcher.R
import android.zeryth.launcher.game.rustengine.RustEngineLauncher
import android.zeryth.launcher.ui.toAndroidString
import android.zeryth.launcher.ui.screens.content.versions.RustModStoreContent
import android.zeryth.launcher.ui.theme.ZalithLauncherTheme
import java.io.File

/**
 * In-game Catalog replacement: a translucent ZL2-styled Compose overlay
 * hosted over the running game (launched from the engine's catalog button
 * via StarlingActivity.openZerythCatalog). Shows the same store UI as the
 * version manager's Mods tab; finishing returns to the game.
 */
class RustCatalogOverlayActivity : ComponentActivity() {

    companion object {
        /** Zeryth H10b: which engine launched the catalog ("starling" when absent). */
        const val EXTRA_ENGINE_KIND = "zeryth_engine_kind"
        const val ENGINE_KIND_STARLING = "starling"
        const val ENGINE_KIND_HORIZON = "horizon"
    }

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
        // Fullscreen over the game: draw behind system bars and hide them
        // (transient on swipe), so no status/nav bar or black lip remains.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // The manifest attribute alone didn't take on this device (window
        // still avoided the cutout safe area, leaving a black strip on the
        // punch-hole side); set it at runtime as well.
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
        val engineKind = intent?.getStringExtra(EXTRA_ENGINE_KIND)
            ?.takeIf { it.isNotEmpty() } ?: ENGINE_KIND_STARLING
        val versionDir = intent?.getStringExtra(RustEngineLauncher.EXTRA_VERSION_DIR)
            ?.takeIf { it.isNotEmpty() }
            ?.let { File(it) }
        val engineHome = versionDir?.let { RustEngineLauncher.resolveEngineHome(gameHome, it) }
            ?: gameHome

        setContent {
            var errorMessage by remember { mutableStateOf<String?>(null) }

            ZalithLauncherTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f)
                ) {
                    RustModStoreContent(
                        gameHome = gameHome,
                        eventViewModel = null,
                        submitError = {
                            errorMessage = it.message.toAndroidString(applicationContext)
                        },
                        onClose = { finish() },
                        embedded = true,
                        engineKind = engineKind,
                        engineHome = engineHome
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
}
