package android.zeryth.launcher.ui.screens.content.versions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import android.zeryth.launcher.game.rustengine.RustEngineKind
import android.zeryth.launcher.game.rustengine.RustEngineLauncher
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel

/**
 * Version-manager entry for the Rust mod store. The store UI itself is
 * [RustModStoreContent], shared with the in-game catalog overlay activity.
 * A Horizon version opens the Horizon catalog/Mod Lab (engineHome is its
 * `--game-dir`); a Starling version opens the Starling store as before.
 */
@Composable
fun SunriseModsScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    backToMainScreen: () -> Unit,
    version: Version,
    eventViewModel: EventViewModel,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    val gameHome = remember(version) { version.getGameDir() }
    val versionDir = remember(version) { version.getVersionPath() }
    val engineHome = remember(gameHome, versionDir) {
        RustEngineLauncher.resolveEngineHome(gameHome, versionDir)
    }
    val isHorizon = remember(version) {
        val config = version.getVersionConfig()
        val kind = config.effectiveRustEngineKind(
            if (config.rustEngine && config.rustEngineKind == null) {
                version.getVersionInfo()?.minecraftVersion ?: version.getVersionName()
            } else {
                null
            }
        )
        kind == RustEngineKind.HORIZON
    }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.ModsManager, versionsScreenKey, false)
    ) {
        RustModStoreContent(
            gameHome = gameHome,
            eventViewModel = eventViewModel,
            submitError = submitError,
            engineKind = if (isHorizon) "horizon" else "starling",
            engineHome = engineHome
        )
    }
}
