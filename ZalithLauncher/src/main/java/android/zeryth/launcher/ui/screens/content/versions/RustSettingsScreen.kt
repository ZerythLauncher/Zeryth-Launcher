package android.zeryth.launcher.ui.screens.content.versions

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.account.AccountsManager
import android.zeryth.launcher.game.account.isLocalAccount
import android.zeryth.launcher.game.account.isMicrosoftAccount
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.rustengine.RustEngineLauncher
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.AnimatedColumn
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private enum class RustSettingsCategory {
    OVERVIEW, VIDEO, LAUNCHER, CONTROLS, EXPERIMENTAL, DIAGNOSTICS, ACCOUNT
}

/**
 * The Sunrise launcher's "Settings" page inside Zeryth's version manager:
 * Video/Controls edit the instance's `options.txt`, Launcher/Theme/
 * Experimental edit `android-launcher.json` (the engine's `catalog::Config`,
 * unknown keys preserved), Diagnostics reports device/engine facts, and
 * Account reflects the federated Zeryth account the engine launches with.
 */
@Composable
fun RustSettingsScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    backToMainScreen: () -> Unit,
    version: Version,
    eventViewModel: EventViewModel
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gameHome = remember(version) { version.getGameDir() }
    var category by remember { mutableStateOf(RustSettingsCategory.OVERVIEW) }
    var options by remember { mutableStateOf(RustContentStore.readOptions(gameHome)) }
    val launcherConfig = remember { RustContentStore.readLauncherConfig(gameHome) }
    var configTick by remember { mutableIntStateOf(0) }
    val currentAccount by AccountsManager.currentAccountFlow.collectAsStateWithLifecycle()

    fun putOption(key: String, value: String) {
        val updated = LinkedHashMap(options).apply { put(key, value) }
        options = updated
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { RustContentStore.writeOptions(gameHome, updated) }
            }
        }
    }

    fun putConfig(block: JSONObject.() -> Unit) {
        launcherConfig.block()
        configTick++
        val snapshot = launcherConfig.toString()
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    RustContentStore.writeLauncherConfig(
                        gameHome,
                        JSONObject(snapshot)
                    )
                }
            }
        }
    }

    fun optInt(key: String, default: Int): Int = options[key]?.toIntOrNull() ?: default
    fun optDouble(key: String, default: Double): Double = options[key]?.toDoubleOrNull() ?: default
    fun optBool(key: String, default: Boolean): Boolean =
        options[key]?.let { it == "true" } ?: default
    fun cfgBool(key: String, default: Boolean): Boolean =
        if (launcherConfig.has(key)) launcherConfig.optBoolean(key, default) else default
    fun cfgString(key: String, default: String): String =
        launcherConfig.optString(key, default).ifBlank { default }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.RustSettings, versionsScreenKey, false)
    ) { isVisible ->
        // Reference so config edits recompose.
        val tick = configTick

        val containerCtx = rememberAnimatedContext(isVisible = isVisible)
        VersionChunkBackground(
            modifier = Modifier
                .fillMaxSize()
                .padding(all = 12.dp)
                .animated(containerCtx),
            paddingValues = PaddingValues()
        ) {
        Column(modifier = Modifier.fillMaxSize()) {
            CardTitleLayout(
                modifier = Modifier.fillMaxWidth()
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .padding(top = 4.dp, bottom = 8.dp)
                ) {
                    if (category != RustSettingsCategory.OVERVIEW) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 12.dp),
                            onClick = { category = RustSettingsCategory.OVERVIEW }
                        ) {
                            Text(text = stringResource(R.string.rust_settings_back))
                        }
                    }
                    Text(
                        text = stringResource(
                            when (category) {
                                RustSettingsCategory.OVERVIEW -> R.string.rust_settings_title
                                RustSettingsCategory.VIDEO -> R.string.rust_settings_video
                                RustSettingsCategory.LAUNCHER -> R.string.rust_settings_launcher
                                RustSettingsCategory.CONTROLS -> R.string.rust_settings_controls
                                RustSettingsCategory.EXPERIMENTAL -> R.string.rust_settings_experimental
                                RustSettingsCategory.DIAGNOSTICS -> R.string.rust_settings_diagnostics
                                RustSettingsCategory.ACCOUNT -> R.string.rust_settings_account
                            }
                        ),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        AnimatedColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(all = 4.dp),
            isVisible = isVisible
        ) {

            when (category) {
                RustSettingsCategory.OVERVIEW -> {
                    val cards = listOf(
                        RustSettingsCategory.VIDEO to (R.string.rust_settings_video to R.string.rust_settings_video_desc),
                        RustSettingsCategory.LAUNCHER to (R.string.rust_settings_launcher to R.string.rust_settings_launcher_desc),
                        RustSettingsCategory.CONTROLS to (R.string.rust_settings_controls to R.string.rust_settings_controls_desc),
                        RustSettingsCategory.EXPERIMENTAL to (R.string.rust_settings_experimental to R.string.rust_settings_experimental_desc),
                        RustSettingsCategory.DIAGNOSTICS to (R.string.rust_settings_diagnostics to R.string.rust_settings_diagnostics_desc),
                        RustSettingsCategory.ACCOUNT to (R.string.rust_settings_account to R.string.rust_settings_account_desc)
                    )
                    cards.forEach { (cat, texts) ->
                        AnimatedItem { ctx ->
                            VersionChunkBackground(
                                modifier = Modifier.animated(ctx),
                                paddingValues = PaddingValues(all = 8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                                ) {
                                    Text(
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                        text = stringResource(texts.first),
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                        text = stringResource(texts.second),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    FlowRow(
                                        modifier = Modifier.padding(
                                            start = 8.dp, top = 8.dp, end = 8.dp, bottom = 4.dp
                                        )
                                    ) {
                                        OutlinedButton(onClick = { category = cat }) {
                                            Text(text = stringResource(texts.first))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                RustSettingsCategory.VIDEO -> {
                    AnimatedItem { ctx ->
                        VersionChunkBackground(
                            modifier = Modifier.animated(ctx),
                            paddingValues = PaddingValues(all = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.rust_settings_video),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_render_distance),
                                    valueText = stringResource(
                                        R.string.rust_settings_chunks,
                                        optInt("renderDistance", 12).coerceIn(2, 32)
                                    ),
                                    onMinus = {
                                        putOption(
                                            "renderDistance",
                                            (optInt("renderDistance", 12) - 1).coerceIn(2, 32).toString()
                                        )
                                    },
                                    onPlus = {
                                        putOption(
                                            "renderDistance",
                                            (optInt("renderDistance", 12) + 1).coerceIn(2, 32).toString()
                                        )
                                    }
                                )
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_simulation_distance),
                                    valueText = stringResource(
                                        R.string.rust_settings_chunks,
                                        optInt("simulationDistance", 12).coerceIn(2, 32)
                                    ),
                                    onMinus = {
                                        putOption(
                                            "simulationDistance",
                                            (optInt("simulationDistance", 12) - 1).coerceIn(2, 32).toString()
                                        )
                                    },
                                    onPlus = {
                                        putOption(
                                            "simulationDistance",
                                            (optInt("simulationDistance", 12) + 1).coerceIn(2, 32).toString()
                                        )
                                    }
                                )
                                val fpsValues = listOf(60, 120, 260)
                                val fps = optInt("maxFps", 260)
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_max_fps),
                                    valueText = if (fps >= 260) {
                                        stringResource(R.string.rust_settings_unlimited)
                                    } else {
                                        "$fps FPS"
                                    },
                                    onClick = {
                                        val next = fpsValues[(fpsValues.indexOf(fps.coerceAtMost(260))
                                            .let { if (it < 0) 2 else it } + 1) % fpsValues.size]
                                        putOption("maxFps", next.toString())
                                    }
                                )
                                val presets = listOf("fast", "fancy", "fabulous")
                                val preset = options["graphicsPreset"] ?: "fancy"
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_graphics),
                                    valueText = preset.replaceFirstChar { it.uppercase() },
                                    onClick = {
                                        val next = presets[(presets.indexOf(preset) + 1).mod(presets.size)]
                                        putOption("graphicsPreset", next)
                                    }
                                )
                                val particles = optInt("particles", 0)
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_particles),
                                    valueText = listOf("All", "Decreased", "Minimal")[particles.coerceIn(0, 2)],
                                    onClick = { putOption("particles", ((particles + 1) % 3).toString()) }
                                )
                                val cloudsValues = listOf("false", "fast", "true")
                                val clouds = options["renderClouds"] ?: "true"
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_clouds),
                                    valueText = when (clouds) {
                                        "false" -> "Off"
                                        "fast" -> "Fast"
                                        else -> "Fancy"
                                    },
                                    onClick = {
                                        val next = cloudsValues[(cloudsValues.indexOf(clouds) + 1).mod(cloudsValues.size)]
                                        putOption("renderClouds", next)
                                    }
                                )
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_mipmap),
                                    valueText = optInt("mipmapLevels", 4).coerceIn(0, 4).toString(),
                                    onMinus = {
                                        putOption(
                                            "mipmapLevels",
                                            (optInt("mipmapLevels", 4) - 1).coerceIn(0, 4).toString()
                                        )
                                    },
                                    onPlus = {
                                        putOption(
                                            "mipmapLevels",
                                            (optInt("mipmapLevels", 4) + 1).coerceIn(0, 4).toString()
                                        )
                                    }
                                )
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_gui_scale),
                                    valueText = optInt("guiScale", 0).toString(),
                                    onClick = {
                                        putOption("guiScale", ((optInt("guiScale", 0) + 1) % 5).toString())
                                    }
                                )
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_fov),
                                    valueText = optInt("fov", 70).coerceIn(30, 110).toString(),
                                    onMinus = {
                                        putOption("fov", (optInt("fov", 70) - 5).coerceIn(30, 110).toString())
                                    },
                                    onPlus = {
                                        putOption("fov", (optInt("fov", 70) + 5).coerceIn(30, 110).toString())
                                    }
                                )
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_gamma),
                                    valueText = "%.1f".format(optDouble("gamma", 0.5)),
                                    onMinus = {
                                        putOption(
                                            "gamma",
                                            "%.1f".format((optDouble("gamma", 0.5) - 0.1).coerceIn(0.0, 1.0))
                                        )
                                    },
                                    onPlus = {
                                        putOption(
                                            "gamma",
                                            "%.1f".format((optDouble("gamma", 0.5) + 0.1).coerceIn(0.0, 1.0))
                                        )
                                    }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_settings_vsync),
                                    checked = optBool("enableVsync", true),
                                    onChange = { putOption("enableVsync", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_settings_smooth_lighting),
                                    checked = optBool("ao", true),
                                    onChange = { putOption("ao", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_settings_entity_shadows),
                                    checked = optBool("entityShadows", true),
                                    onChange = { putOption("entityShadows", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_settings_vignette),
                                    checked = optBool("vignette", true),
                                    onChange = { putOption("vignette", it.toString()) }
                                )
                            }
                        }
                    }
                }

                RustSettingsCategory.LAUNCHER -> {
                    AnimatedItem { ctx ->
                        VersionChunkBackground(
                            modifier = Modifier.animated(ctx),
                            paddingValues = PaddingValues(all = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.rust_settings_launcher),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                val renderers = listOf(
                                    "vulkan-compatibility" to "Vulkan / compatibility",
                                    "vulkan" to "Vulkan / GPU batching",
                                    "open-gl" to "OpenGL ES / experimental"
                                )
                                val renderer = cfgString("renderer", "vulkan-compatibility")
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_renderer),
                                    valueText = renderers.firstOrNull { it.first == renderer }?.second ?: renderer,
                                    onClick = {
                                        val next = renderers[(renderers.indexOfFirst { it.first == renderer } + 1)
                                            .mod(renderers.size)].first
                                        putConfig { put("renderer", next) }
                                    }
                                )
                                val orientations = listOf(
                                    "landscape", "portrait", "reverse-landscape",
                                    "reverse-portrait", "auto"
                                )
                                val orientation = cfgString("orientation", "landscape")
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_orientation),
                                    valueText = orientation.replaceFirstChar { it.uppercase() },
                                    onClick = {
                                        val next = orientations[(orientations.indexOf(orientation) + 1)
                                            .mod(orientations.size)]
                                        putConfig { put("orientation", next) }
                                    }
                                )
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_settings_profile) +
                                        ": " + launcherConfig.optInt("profile", 0),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                val uiScale = launcherConfig.optInt("ui_scale_percent", 0)
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_ui_scale),
                                    valueText = "${if (uiScale == 0) 100 else uiScale}%",
                                    onMinus = {
                                        val v = (if (uiScale == 0) 100 else uiScale) - 10
                                        putConfig { put("ui_scale_percent", v.coerceIn(50, 200)) }
                                    },
                                    onPlus = {
                                        val v = (if (uiScale == 0) 100 else uiScale) + 10
                                        putConfig { put("ui_scale_percent", v.coerceIn(50, 200)) }
                                    }
                                )
                                val theme = launcherConfig.optJSONObject("theme") ?: JSONObject()
                                val presets = listOf(
                                    "obsidian-violet", "cyber-cyan", "emerald-forest",
                                    "crimson-ember", "solar-gold", "sakura-rose",
                                    "daylight-frost", "custom"
                                )
                                val preset = theme.optString("preset", "obsidian-violet")
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_theme_preset),
                                    valueText = preset.replace('-', ' ')
                                        .replaceFirstChar { it.uppercase() },
                                    onClick = {
                                        val next = presets[(presets.indexOf(preset) + 1).mod(presets.size)]
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("preset", next)
                                            put("theme", t)
                                        }
                                    }
                                )
                                val appearances = listOf("dark", "light")
                                val appearance = theme.optString("appearance", "dark")
                                SettingsCycleRow(
                                    label = stringResource(R.string.rust_settings_theme_appearance),
                                    valueText = appearance.replaceFirstChar { it.uppercase() } + " Mode",
                                    onClick = {
                                        val next = appearances[(appearances.indexOf(appearance) + 1)
                                            .mod(appearances.size)]
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("appearance", next)
                                            put("theme", t)
                                        }
                                    }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_settings_keypad),
                                    checked = cfgBool("keypad_controls", false),
                                    onChange = { putConfig { put("keypad_controls", it) } }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_settings_record_performance),
                                    checked = cfgBool("record_performance", false),
                                    onChange = { putConfig { put("record_performance", it) } }
                                )
                                val workers = launcherConfig.optInt("worker_limit", 0)
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_worker_limit),
                                    valueText = if (workers == 0) "Auto" else workers.toString(),
                                    onMinus = {
                                        putConfig { put("worker_limit", (workers - 1).coerceAtLeast(0)) }
                                    },
                                    onPlus = {
                                        putConfig { put("worker_limit", (workers + 1).coerceAtMost(16)) }
                                    }
                                )
                            }
                        }
                    }
                }

                RustSettingsCategory.CONTROLS -> {
                    AnimatedItem { ctx ->
                        VersionChunkBackground(
                            modifier = Modifier.animated(ctx),
                            paddingValues = PaddingValues(all = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.rust_settings_controls),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_settings_touch_note),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                val sensitivity = optDouble("mouseSensitivity", 0.5)
                                SettingsStepperRow(
                                    label = stringResource(R.string.rust_settings_sensitivity),
                                    valueText = "${(sensitivity * 200).toInt()}%",
                                    onMinus = {
                                        putOption(
                                            "mouseSensitivity",
                                            "%.2f".format((sensitivity - 0.05).coerceIn(0.0, 1.0))
                                        )
                                    },
                                    onPlus = {
                                        putOption(
                                            "mouseSensitivity",
                                            "%.2f".format((sensitivity + 0.05).coerceIn(0.0, 1.0))
                                        )
                                    }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_controls_toggle_crouch),
                                    checked = optBool("toggleCrouch", false),
                                    onChange = { putOption("toggleCrouch", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_controls_toggle_sprint),
                                    checked = optBool("toggleSprint", false),
                                    onChange = { putOption("toggleSprint", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_controls_toggle_attack),
                                    checked = optBool("toggleAttack", false),
                                    onChange = { putOption("toggleAttack", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_controls_toggle_use),
                                    checked = optBool("toggleUse", false),
                                    onChange = { putOption("toggleUse", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_controls_auto_jump),
                                    checked = optBool("autoJump", false),
                                    onChange = { putOption("autoJump", it.toString()) }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_controls_invert_y),
                                    checked = optBool("invertYMouse", false),
                                    onChange = { putOption("invertYMouse", it.toString()) }
                                )
                            }
                        }
                    }
                }

                RustSettingsCategory.EXPERIMENTAL -> {
                    AnimatedItem { ctx ->
                        VersionChunkBackground(
                            modifier = Modifier.animated(ctx),
                            paddingValues = PaddingValues(all = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.rust_settings_experimental),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_exp_leaf_culling),
                                    checked = cfgBool("experimental_leaf_culling", false),
                                    onChange = { putConfig { put("experimental_leaf_culling", it) } }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_exp_super_perf),
                                    checked = cfgBool("super_perf_mode", false),
                                    onChange = { putConfig { put("super_perf_mode", it) } }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_exp_battery_perf),
                                    checked = cfgBool("battery_perf_mode", false),
                                    onChange = { putConfig { put("battery_perf_mode", it) } }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_exp_max_fps_mode),
                                    checked = cfgBool("max_fps_mode", false),
                                    onChange = { putConfig { put("max_fps_mode", it) } }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_exp_fast_chunk_upload),
                                    checked = cfgBool("fast_chunk_upload", true),
                                    onChange = { putConfig { put("fast_chunk_upload", it) } }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_exp_disable_launcher_anim),
                                    checked = cfgBool("disable_launcher_animations", false),
                                    onChange = { putConfig { put("disable_launcher_animations", it) } }
                                )
                                SettingsToggleRow(
                                    label = stringResource(R.string.rust_exp_disable_game_anim),
                                    checked = cfgBool("disable_game_animations", false),
                                    onChange = { putConfig { put("disable_game_animations", it) } }
                                )
                            }
                        }
                    }
                }

                RustSettingsCategory.DIAGNOSTICS -> {
                    AnimatedItem { ctx ->
                        VersionChunkBackground(
                            modifier = Modifier.animated(ctx),
                            paddingValues = PaddingValues(all = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.rust_settings_diagnostics),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                val metrics = context.resources.displayMetrics
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_diag_device) + ": " +
                                        "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · " +
                                        "${metrics.widthPixels}×${metrics.heightPixels}",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_diag_vulkan) + ": " +
                                        stringResource(
                                            if (RustEngineLauncher.supportsVulkan(context))
                                                R.string.rust_diag_yes else R.string.rust_diag_no
                                        ),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_diag_game_folder) + ": " +
                                        gameHome.absolutePath,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                FlowRow(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                    OutlinedButton(
                                        modifier = Modifier.padding(end = 12.dp),
                                        onClick = {
                                            eventViewModel.sendEvent(
                                                EventViewModel.Event.OpenFileManager(
                                                    rootPath = gameHome.absolutePath,
                                                    currentPath = gameHome.absolutePath
                                                )
                                            )
                                        }
                                    ) {
                                        Text(text = stringResource(R.string.rust_diag_open_folder))
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val logs = PathManager.getLauncherLogsDir(context)
                                            eventViewModel.sendEvent(
                                                EventViewModel.Event.OpenFileManager(
                                                    rootPath = logs.absolutePath,
                                                    currentPath = logs.absolutePath
                                                )
                                            )
                                        }
                                    ) {
                                        Text(text = stringResource(R.string.rust_diag_open_logs))
                                    }
                                }
                            }
                        }
                    }
                }

                RustSettingsCategory.ACCOUNT -> {
                    AnimatedItem { ctx ->
                        VersionChunkBackground(
                            modifier = Modifier.animated(ctx),
                            paddingValues = PaddingValues(all = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.rust_settings_account),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                val account = currentAccount
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_account_current) + ": " +
                                        (account?.username ?: "Steve") +
                                        if (account != null && account.isMicrosoftAccount()) " (Microsoft)"
                                        else if (account != null && !account.isLocalAccount()) " (Ely)"
                                        else " (Offline)",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                val engineProfile = remember(account?.username, tick) {
                                    runCatching {
                                        val index = File(context.filesDir, "accounts/accounts.json")
                                        if (!index.isFile) {
                                            null
                                        } else {
                                            val json = JSONObject(index.readText())
                                            val arr = json.optJSONArray("accounts") ?: return@runCatching null
                                            val selected = json.optString("selected")
                                            var found: String? = null
                                            for (i in 0 until arr.length()) {
                                                val e = arr.optJSONObject(i) ?: continue
                                                val name = e.optString("name")
                                                val provider = e.optString("provider")
                                                val uuid = e.optString("uuid")
                                                val key = if (provider == "ely") "ely$uuid" else uuid
                                                if (name == account?.username || key == selected) {
                                                    found = "$name ($provider)"
                                                }
                                            }
                                            found
                                        }
                                    }.getOrNull()
                                }
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_account_engine_profile) + ": " +
                                        (engineProfile ?: stringResource(R.string.rust_account_engine_none)),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    text = stringResource(R.string.rust_account_manage_note),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        } // Column + VersionChunkBackground container
    }
}

@Composable
private fun SettingsToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    FlowRow(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            modifier = Modifier.padding(end = 12.dp),
            text = label,
            style = MaterialTheme.typography.bodyMedium
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingsStepperRow(
    label: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    FlowRow(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            modifier = Modifier.padding(end = 12.dp),
            text = "$label: $valueText",
            style = MaterialTheme.typography.bodyMedium
        )
        OutlinedButton(modifier = Modifier.padding(end = 8.dp), onClick = onMinus) {
            Text(text = "−")
        }
        OutlinedButton(onClick = onPlus) {
            Text(text = "+")
        }
    }
}

@Composable
private fun SettingsCycleRow(label: String, valueText: String, onClick: () -> Unit) {
    FlowRow(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            modifier = Modifier.padding(end = 12.dp),
            text = "$label: $valueText",
            style = MaterialTheme.typography.bodyMedium
        )
        OutlinedButton(onClick = onClick) {
            Text(text = "›")
        }
    }
}
