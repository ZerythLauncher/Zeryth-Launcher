package android.zeryth.launcher.ui.screens.content.versions

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.rustengine.applyModBuildServer
import android.zeryth.launcher.game.rustengine.RustEngineLauncher
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.AnimatedColumn
import android.zeryth.launcher.ui.components.AnimatedDirection
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.settings.layouts.CardPosition
import android.zeryth.launcher.ui.screens.content.settings.layouts.IntSliderSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.ListSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCardColumn
import android.zeryth.launcher.ui.screens.content.settings.layouts.SwitchSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.TextInputSettingsCard
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private enum class RustSettingsCategory {
    OVERVIEW, VIDEO, LAUNCHER, THEME, CONTROLS, EXPERIMENTAL, DIAGNOSTICS
}

private data class SettingsSearchEntry(val titleRes: Int, val category: RustSettingsCategory)

/** Every searchable option title across all sub-pages (header search). */
private val SETTINGS_SEARCH_INDEX = listOf(
    // Video
    SettingsSearchEntry(R.string.rust_settings_resolution_scale, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_render_distance, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_simulation_distance, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_max_fps, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_graphics, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_particles, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_clouds, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_mipmap, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_gui_scale, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_fov, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_gamma, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_vsync, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_menu_blur, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_smooth_lighting, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_entity_shadows, RustSettingsCategory.VIDEO),
    SettingsSearchEntry(R.string.rust_settings_vignette, RustSettingsCategory.VIDEO),
    // Launcher
    SettingsSearchEntry(R.string.rust_settings_renderer, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_mod_compiler, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_orientation, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_profile, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_open_directly, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_input_host, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_ui_scale, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_keypad, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_record_performance, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_worker_limit, RustSettingsCategory.LAUNCHER),
    SettingsSearchEntry(R.string.rust_settings_game_folders, RustSettingsCategory.LAUNCHER),
    // Theme
    SettingsSearchEntry(R.string.rust_settings_theme_title, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_settings_theme_preset, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_settings_theme_appearance, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_background_mode, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_accent, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_bg, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_surface, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_direction, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_start, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_mid, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_end, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_mid_pos, RustSettingsCategory.THEME),
    SettingsSearchEntry(R.string.rust_theme_three_stops, RustSettingsCategory.THEME),
    // Controls
    SettingsSearchEntry(R.string.rust_settings_sensitivity, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_touch_sensitivity, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_split_controls, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_hud_scale, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_control_style, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_joystick_zone, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_left_handed, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_inventory_controls, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_settings_control_hub, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_controls_toggle_crouch, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_controls_toggle_sprint, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_controls_toggle_attack, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_controls_toggle_use, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_controls_auto_jump, RustSettingsCategory.CONTROLS),
    SettingsSearchEntry(R.string.rust_controls_invert_y, RustSettingsCategory.CONTROLS),
    // Experimental
    SettingsSearchEntry(R.string.rust_exp_super_perf, RustSettingsCategory.EXPERIMENTAL),
    SettingsSearchEntry(R.string.rust_exp_battery_perf, RustSettingsCategory.EXPERIMENTAL),
    SettingsSearchEntry(R.string.rust_exp_max_fps_mode, RustSettingsCategory.EXPERIMENTAL),
    SettingsSearchEntry(R.string.rust_exp_fast_chunk_upload, RustSettingsCategory.EXPERIMENTAL),
    SettingsSearchEntry(R.string.rust_settings_gpu_profile, RustSettingsCategory.EXPERIMENTAL),
    SettingsSearchEntry(R.string.rust_exp_leaf_culling, RustSettingsCategory.EXPERIMENTAL),
    SettingsSearchEntry(R.string.rust_exp_disable_launcher_anim, RustSettingsCategory.EXPERIMENTAL),
    SettingsSearchEntry(R.string.rust_exp_disable_game_anim, RustSettingsCategory.EXPERIMENTAL),
    // Diagnostics
    SettingsSearchEntry(R.string.rust_diag_device, RustSettingsCategory.DIAGNOSTICS),
    SettingsSearchEntry(R.string.rust_diag_vulkan, RustSettingsCategory.DIAGNOSTICS),
    SettingsSearchEntry(R.string.rust_diag_open_folder, RustSettingsCategory.DIAGNOSTICS),
    SettingsSearchEntry(R.string.rust_settings_world_files, RustSettingsCategory.DIAGNOSTICS),
    SettingsSearchEntry(R.string.rust_diag_open_logs, RustSettingsCategory.DIAGNOSTICS)
)

private fun RustSettingsCategory.titleRes(): Int = when (this) {
    RustSettingsCategory.OVERVIEW -> R.string.rust_settings_title
    RustSettingsCategory.VIDEO -> R.string.rust_settings_video
    RustSettingsCategory.LAUNCHER -> R.string.rust_settings_launcher
    RustSettingsCategory.THEME -> R.string.rust_settings_theme_title
    RustSettingsCategory.CONTROLS -> R.string.rust_settings_controls
    RustSettingsCategory.EXPERIMENTAL -> R.string.rust_settings_experimental
    RustSettingsCategory.DIAGNOSTICS -> R.string.rust_settings_diagnostics
}

/**
 * Engine settings for Rust instances, built with the exact same layout as
 * the Java version settings (see VersionConfigScreen): AnimatedColumn on the
 * page background (no outer container, so the group stands out; the
 * overview keeps standalone Single cards) of
 * SwitchSettingsCard / IntSliderSettingsCard / ListSettingsCard.
 * Video/Controls edit `options.txt`; Launcher/Experimental edit
 * `android-launcher.json` (unknown keys preserved).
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
    var settingsQuery by remember { mutableStateOf("") }
    var pageVisible by remember { mutableStateOf(true) }
    var options by remember { mutableStateOf(RustContentStore.readOptions(gameHome)) }
    var graphics by remember { mutableStateOf(RustContentStore.readGraphics(gameHome)) }
    val launcherConfig = remember { RustContentStore.readLauncherConfig(gameHome) }
    val touchConfig = remember { RustContentStore.readTouchConfig(gameHome) }
    var configTick by remember { mutableIntStateOf(0) }
    var touchTick by remember { mutableIntStateOf(0) }

    fun putOption(key: String, value: String) {
        val updated = LinkedHashMap(options).apply { put(key, value) }
        options = updated
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { RustContentStore.writeOptions(gameHome, updated) }
            }
        }
    }

    fun putGraphics(key: String, value: String) {
        val updated = LinkedHashMap(graphics).apply { put(key, value) }
        graphics = updated
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { RustContentStore.writeGraphics(gameHome, updated) }
            }
        }
    }

    fun putTouch(block: JSONObject.() -> Unit) {
        touchConfig.block()
        touchTick++
        val snapshot = touchConfig.toString()
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    RustContentStore.writeTouchConfig(gameHome, JSONObject(snapshot))
                }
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
    fun touchBool(key: String, default: Boolean): Boolean =
        if (touchConfig.has(key)) touchConfig.optBoolean(key, default) else default
    fun touchDouble(key: String, default: Double): Double =
        if (touchConfig.has(key)) touchConfig.optDouble(key, default) else default
    fun touchString(key: String, default: String): String =
        touchConfig.optString(key, default).ifBlank { default }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.RustSettings, versionsScreenKey, false)
    ) { isVisible ->
        val tick = configTick
        val touchTickRef = touchTick

        // ZL2 sub-page transition: replay the animated context on every
        // category switch (forward slides in from the right, back to the
        // overview from the left), the same system the other screens use
        // for enter/exit (rememberAnimatedContext + Modifier.animated).
        LaunchedEffect(category) {
            pageVisible = false
            withFrameNanos { }
            pageVisible = true
        }
        val pageCtx = rememberAnimatedContext(isVisible = pageVisible && isVisible)
        val pageDirection = if (category == RustSettingsCategory.OVERVIEW) {
            AnimatedDirection.Left
        } else {
            AnimatedDirection.Right
        }

        AnimatedColumn(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScrollWithBar(state = rememberScrollState())
                .padding(all = 12.dp),
            isVisible = isVisible
        ) {
            AnimatedItem { ctx ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animated(ctx)
                        .animated(pageCtx, from = pageDirection),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (category != RustSettingsCategory.OVERVIEW) {
                        IconButton(
                            onClick = {
                                category = if (category == RustSettingsCategory.THEME) {
                                    RustSettingsCategory.LAUNCHER
                                } else {
                                    RustSettingsCategory.OVERVIEW
                                }
                            }
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_left_rounded),
                                contentDescription = stringResource(R.string.rust_settings_back)
                            )
                        }
                    }
                    SimpleTextInputField(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 4.dp),
                        value = settingsQuery,
                        onValueChange = { query -> settingsQuery = query },
                        hint = {
                            Text(
                                text = stringResource(R.string.generic_search),
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        singleLine = true
                    )
                }
            }

            AnimatedItem { ctx ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animated(ctx)
                        .animated(pageCtx, from = pageDirection),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (settingsQuery.isNotBlank()) {
                        val q = settingsQuery.trim().lowercase()
                        val results = SETTINGS_SEARCH_INDEX
                            .filter { entry ->
                                context.getString(entry.titleRes).lowercase().contains(q)
                            }
                            .distinctBy { it.titleRes }
                        if (results.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                ScalingLabel(text = stringResource(R.string.generic_no_matching_items))
                            }
                        } else {
                            results.forEach { entry ->
                                SettingsCard(
                                    position = CardPosition.Single,
                                    title = stringResource(entry.titleRes),
                                    summary = stringResource(entry.category.titleRes()),
                                    onClick = {
                                        category = entry.category
                                        settingsQuery = ""
                                    },
                                    trailingIcon = {
                                        Icon(
                                            modifier = Modifier.size(34.dp),
                                            painter = painterResource(R.drawable.ic_arrow_right_rounded),
                                            contentDescription = null
                                        )
                                    }
                                )
                            }
                        }
                    } else when (category) {
                        RustSettingsCategory.OVERVIEW -> {
                            val cards = listOf(
                                RustSettingsCategory.VIDEO to (R.string.rust_settings_video to R.string.rust_settings_video_desc),
                                RustSettingsCategory.LAUNCHER to (R.string.rust_settings_launcher to R.string.rust_settings_launcher_desc),
                                RustSettingsCategory.CONTROLS to (R.string.rust_settings_controls to R.string.rust_settings_controls_desc),
                                RustSettingsCategory.EXPERIMENTAL to (R.string.rust_settings_experimental to R.string.rust_settings_experimental_desc),
                                RustSettingsCategory.DIAGNOSTICS to (R.string.rust_settings_diagnostics to R.string.rust_settings_diagnostics_desc)
                            )
                            val visibleCards = cards.filter { (_, texts) ->
                                val q = settingsQuery.trim().lowercase()
                                q.isEmpty() ||
                                    context.getString(texts.first).lowercase().contains(q) ||
                                    context.getString(texts.second).lowercase().contains(q)
                            }
                            if (visibleCards.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 24.dp),
                                    contentAlignment = androidx.compose.ui.Alignment.Center
                                ) {
                                    ScalingLabel(text = stringResource(R.string.generic_no_matching_items))
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    visibleCards.forEachIndexed { index, (cat, texts) ->
                                        SettingsCard(
                                            position = CardPosition.Single,
                                            title = stringResource(texts.first),
                                            summary = stringResource(texts.second),
                                            onClick = { category = cat },
                                            trailingIcon = {
                                                Icon(
                                                    modifier = Modifier.size(34.dp),
                                                    painter = painterResource(R.drawable.ic_arrow_right_rounded),
                                                    contentDescription = null
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        RustSettingsCategory.VIDEO -> {
                            SettingsCardColumn {
                                IntSliderSettingsCard(
                                    value = optInt("renderDistance", 12).coerceIn(2, 32),
                                    title = stringResource(R.string.rust_settings_render_distance),
                                    position = CardPosition.Top,
                                    valueRange = 2f..32f,
                                    onValueChange = { putOption("renderDistance", it.toString()) }
                                )
                                IntSliderSettingsCard(
                                    value = optInt("simulationDistance", 12).coerceIn(2, 32),
                                    title = stringResource(R.string.rust_settings_simulation_distance),
                                    position = CardPosition.Middle,
                                    valueRange = 2f..32f,
                                    onValueChange = { putOption("simulationDistance", it.toString()) }
                                )
                                IntSliderSettingsCard(
                                    value = (graphics["resolutionScale"]?.toIntOrNull() ?: 100).coerceIn(25, 200),
                                    title = stringResource(R.string.rust_settings_resolution_scale),
                                    position = CardPosition.Middle,
                                    valueRange = 25f..200f,
                                    suffix = "%",
                                    onValueChange = { putGraphics("resolutionScale", it.toString()) }
                                )
                                ListSettingsCard(
                                    items = listOf("60", "120", "260"),
                                    currentId = optInt("maxFps", 260).coerceAtMost(260).toString(),
                                    defaultId = "260",
                                    title = stringResource(R.string.rust_settings_max_fps),
                                    position = CardPosition.Middle,
                                    getItemText = { fps ->
                                        if (fps == "260") stringResource(R.string.rust_settings_unlimited)
                                        else "$fps FPS"
                                    },
                                    getItemId = { it },
                                    onValueChange = { putOption("maxFps", it) }
                                )
                                ListSettingsCard(
                                    items = listOf("fast", "fancy", "fabulous"),
                                    currentId = options["graphicsPreset"] ?: "fancy",
                                    defaultId = "fancy",
                                    title = stringResource(R.string.rust_settings_graphics),
                                    position = CardPosition.Middle,
                                    getItemText = { it.replaceFirstChar { c -> c.uppercase() } },
                                    getItemId = { it },
                                    onValueChange = { putOption("graphicsPreset", it) }
                                )
                                ListSettingsCard(
                                    items = listOf("0", "1", "2"),
                                    currentId = optInt("particles", 0).toString(),
                                    defaultId = "0",
                                    title = stringResource(R.string.rust_settings_particles),
                                    position = CardPosition.Middle,
                                    getItemText = { p ->
                                        listOf("All", "Decreased", "Minimal")[p.toIntOrNull() ?: 0]
                                    },
                                    getItemId = { it },
                                    onValueChange = { putOption("particles", it) }
                                )
                                ListSettingsCard(
                                    items = listOf("false", "fast", "true"),
                                    currentId = options["renderClouds"] ?: "true",
                                    defaultId = "true",
                                    title = stringResource(R.string.rust_settings_clouds),
                                    position = CardPosition.Middle,
                                    getItemText = { c ->
                                        when (c) {
                                            "false" -> "Off"
                                            "fast" -> "Fast"
                                            else -> "Fancy"
                                        }
                                    },
                                    getItemId = { it },
                                    onValueChange = { putOption("renderClouds", it) }
                                )
                                IntSliderSettingsCard(
                                    value = optInt("mipmapLevels", 4).coerceIn(0, 4),
                                    title = stringResource(R.string.rust_settings_mipmap),
                                    position = CardPosition.Middle,
                                    valueRange = 0f..4f,
                                    onValueChange = { putOption("mipmapLevels", it.toString()) }
                                )
                                ListSettingsCard(
                                    items = listOf("0", "1", "2", "3", "4"),
                                    currentId = optInt("guiScale", 0).toString(),
                                    defaultId = "0",
                                    title = stringResource(R.string.rust_settings_gui_scale),
                                    position = CardPosition.Middle,
                                    getItemText = { g -> if (g == "0") "Auto" else g },
                                    getItemId = { it },
                                    onValueChange = { putOption("guiScale", it) }
                                )
                                IntSliderSettingsCard(
                                    value = optInt("fov", 70).coerceIn(30, 110),
                                    title = stringResource(R.string.rust_settings_fov),
                                    position = CardPosition.Middle,
                                    valueRange = 30f..110f,
                                    onValueChange = { putOption("fov", it.toString()) }
                                )
                                IntSliderSettingsCard(
                                    value = (optDouble("gamma", 0.5) * 100).toInt().coerceIn(0, 100),
                                    title = stringResource(R.string.rust_settings_gamma),
                                    position = CardPosition.Middle,
                                    valueRange = 0f..100f,
                                    valueText = { "%.1f".format(it / 100f) },
                                    onValueChange = { putOption("gamma", "%.1f".format(it / 100f)) }
                                )
                                SwitchSettingsCard(
                                    checked = optBool("enableVsync", true),
                                    onCheckedChange = { putOption("enableVsync", it.toString()) },
                                    title = stringResource(R.string.rust_settings_vsync),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optInt("menuBackgroundBlurriness", 0) > 0,
                                    onCheckedChange = {
                                        putOption("menuBackgroundBlurriness", if (it) "4" else "0")
                                    },
                                    title = stringResource(R.string.rust_settings_menu_blur),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("ao", true),
                                    onCheckedChange = { putOption("ao", it.toString()) },
                                    title = stringResource(R.string.rust_settings_smooth_lighting),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("entityShadows", true),
                                    onCheckedChange = { putOption("entityShadows", it.toString()) },
                                    title = stringResource(R.string.rust_settings_entity_shadows),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("vignette", true),
                                    onCheckedChange = { putOption("vignette", it.toString()) },
                                    title = stringResource(R.string.rust_settings_vignette),
                                    position = CardPosition.Bottom
                                )
                            }
                        }

                        RustSettingsCategory.LAUNCHER -> {
                            SettingsCardColumn {
                                ListSettingsCard(
                                    items = listOf("vulkan-compatibility", "vulkan", "open-gl"),
                                    currentId = cfgString("renderer", "vulkan-compatibility"),
                                    defaultId = "vulkan-compatibility",
                                    title = stringResource(R.string.rust_settings_renderer),
                                    position = CardPosition.Top,
                                    getItemText = { r ->
                                        when (r) {
                                            "vulkan" -> "Vulkan / GPU batching"
                                            "open-gl" -> "OpenGL ES / experimental"
                                            else -> "Vulkan / compatibility"
                                        }
                                    },
                                    getItemId = { it },
                                    onValueChange = { v -> putConfig { put("renderer", v) } }
                                )
                                ListSettingsCard(
                                    items = listOf("starling", "zeryth"),
                                    currentId = cfgString("mod_build_server", "starling"),
                                    defaultId = "starling",
                                    title = stringResource(R.string.rust_settings_mod_compiler),
                                    position = CardPosition.Middle,
                                    getItemText = { id ->
                                        if (id == "zeryth") "Zeryth Compiler"
                                        else "Starling Compiler"
                                    },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig { put("mod_build_server", v) }
                                        applyModBuildServer(context, v)
                                    }
                                )
                                ListSettingsCard(
                                    items = listOf(
                                        "landscape", "portrait", "reverse-landscape",
                                        "reverse-portrait", "auto"
                                    ),
                                    currentId = cfgString("orientation", "landscape"),
                                    defaultId = "landscape",
                                    title = stringResource(R.string.rust_settings_orientation),
                                    position = CardPosition.Middle,
                                    getItemText = { it.replaceFirstChar { c -> c.uppercase() } },
                                    getItemId = { it },
                                    onValueChange = { v -> putConfig { put("orientation", v) } }
                                )
                                val profileItems = remember(gameHome, tick) {
                                    val dirs = File(gameHome, "profiles").listFiles()
                                        ?.count { it.isDirectory && it.name.startsWith("profile-") } ?: 0
                                    val cur = launcherConfig.optInt("profile", 0)
                                    (0..maxOf(dirs, cur + 1)).map { it.toString() }
                                }
                                ListSettingsCard(
                                    items = profileItems,
                                    currentId = launcherConfig.optInt("profile", 0).toString(),
                                    defaultId = "0",
                                    title = stringResource(R.string.rust_settings_profile),
                                    position = CardPosition.Middle,
                                    getItemText = { p ->
                                        stringResource(R.string.rust_settings_profile) + " " +
                                            ((p.toIntOrNull() ?: 0) + 1)
                                    },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig { put("profile", v.toIntOrNull() ?: 0) }
                                    }
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("open_directly", false),
                                    onCheckedChange = { v -> putConfig { put("open_directly", v) } },
                                    title = stringResource(R.string.rust_settings_open_directly),
                                    position = CardPosition.Middle
                                )
                                ListSettingsCard(
                                    items = listOf("auto", "touch", "keyboard-mouse", "controller"),
                                    currentId = cfgString("input_host", "auto"),
                                    defaultId = "auto",
                                    title = stringResource(R.string.rust_settings_input_host),
                                    position = CardPosition.Middle,
                                    getItemText = { h ->
                                        when (h) {
                                            "touch" -> "Touch & Android keyboard"
                                            "keyboard-mouse" -> "Keyboard & mouse"
                                            "controller" -> "Controller"
                                            else -> "Automatic"
                                        }
                                    },
                                    getItemId = { it },
                                    onValueChange = { v -> putConfig { put("input_host", v) } }
                                )
                                val uiScale = launcherConfig.optInt("ui_scale_percent", 0)
                                IntSliderSettingsCard(
                                    value = if (uiScale == 0) 100 else uiScale.coerceIn(50, 200),
                                    title = stringResource(R.string.rust_settings_ui_scale),
                                    position = CardPosition.Middle,
                                    valueRange = 50f..200f,
                                    suffix = "%",
                                    onValueChange = { v -> putConfig { put("ui_scale_percent", v) } }
                                )
                                val theme = launcherConfig.optJSONObject("theme") ?: JSONObject()
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    title = stringResource(R.string.rust_settings_theme_title),
                                    summary = theme.optString("preset", "obsidian-violet")
                                        .replace('-', ' ')
                                        .replaceFirstChar { it.uppercase() },
                                    onClick = { category = RustSettingsCategory.THEME },
                                    trailingIcon = {
                                        Icon(
                                            modifier = Modifier.size(34.dp),
                                            painter = painterResource(R.drawable.ic_arrow_right_rounded),
                                            contentDescription = null
                                        )
                                    }
                                )
                                ListSettingsCard(
                                    items = listOf(
                                        "obsidian-violet", "cyber-cyan", "emerald-forest",
                                        "crimson-ember", "solar-gold", "sakura-rose",
                                        "daylight-frost", "custom"
                                    ),
                                    currentId = theme.optString("preset", "obsidian-violet"),
                                    defaultId = "obsidian-violet",
                                    title = stringResource(R.string.rust_settings_theme_preset),
                                    position = CardPosition.Middle,
                                    getItemText = { it.replace('-', ' ').replaceFirstChar { c -> c.uppercase() } },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("preset", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                ListSettingsCard(
                                    items = listOf("dark", "light"),
                                    currentId = theme.optString("appearance", "dark"),
                                    defaultId = "dark",
                                    title = stringResource(R.string.rust_settings_theme_appearance),
                                    position = CardPosition.Middle,
                                    getItemText = { it.replaceFirstChar { c -> c.uppercase() } + " Mode" },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("appearance", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("keypad_controls", false),
                                    onCheckedChange = { v -> putConfig { put("keypad_controls", v) } },
                                    title = stringResource(R.string.rust_settings_keypad),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("record_performance", false),
                                    onCheckedChange = { v -> putConfig { put("record_performance", v) } },
                                    title = stringResource(R.string.rust_settings_record_performance),
                                    position = CardPosition.Middle
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    title = stringResource(R.string.rust_settings_game_folders),
                                    onClick = {
                                        eventViewModel.sendEvent(
                                            EventViewModel.Event.OpenFileManager(
                                                rootPath = gameHome.absolutePath,
                                                currentPath = gameHome.absolutePath
                                            )
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            modifier = Modifier.size(34.dp),
                                            painter = painterResource(R.drawable.ic_arrow_right_rounded),
                                            contentDescription = null
                                        )
                                    }
                                )
                                val workers = launcherConfig.optInt("worker_limit", 0)
                                IntSliderSettingsCard(
                                    value = workers.coerceIn(0, 16),
                                    title = stringResource(R.string.rust_settings_worker_limit),
                                    position = CardPosition.Bottom,
                                    valueRange = 0f..16f,
                                    valueText = { if (it.toInt() == 0) "Auto" else it.toInt().toString() },
                                    onValueChange = { v -> putConfig { put("worker_limit", v) } }
                                )
                            }
                        }

                        RustSettingsCategory.THEME -> {
                            val theme = launcherConfig.optJSONObject("theme") ?: JSONObject()
                            SettingsCardColumn {
                                ListSettingsCard(
                                    items = listOf(
                                        "obsidian-violet", "cyber-cyan", "emerald-forest",
                                        "crimson-ember", "solar-gold", "sakura-rose",
                                        "daylight-frost", "custom"
                                    ),
                                    currentId = theme.optString("preset", "obsidian-violet"),
                                    defaultId = "obsidian-violet",
                                    title = stringResource(R.string.rust_settings_theme_preset),
                                    position = CardPosition.Top,
                                    getItemText = { it.replace('-', ' ').replaceFirstChar { c -> c.uppercase() } },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("preset", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                ListSettingsCard(
                                    items = listOf("dark", "light"),
                                    currentId = theme.optString("appearance", "dark"),
                                    defaultId = "dark",
                                    title = stringResource(R.string.rust_settings_theme_appearance),
                                    position = CardPosition.Middle,
                                    getItemText = { it.replaceFirstChar { c -> c.uppercase() } + " Mode" },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("appearance", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                ListSettingsCard(
                                    items = listOf("solid", "gradient"),
                                    currentId = theme.optString("background_mode", "solid"),
                                    defaultId = "solid",
                                    title = stringResource(R.string.rust_theme_background_mode),
                                    position = CardPosition.Middle,
                                    getItemText = { m ->
                                        if (m == "gradient") "Multi-Stop Gradient" else "Solid Color"
                                    },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("background_mode", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                fun hexError(v: String) =
                                    !v.matches(Regex("#?[0-9a-fA-F]{6}"))
                                TextInputSettingsCard(
                                    value = theme.optString("custom_accent_hex", ""),
                                    title = stringResource(R.string.rust_theme_accent),
                                    position = CardPosition.Middle,
                                    isError = hexError(theme.optString("custom_accent_hex", "")),
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("custom_accent_hex", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                TextInputSettingsCard(
                                    value = theme.optString("custom_bg_hex", ""),
                                    title = stringResource(R.string.rust_theme_bg),
                                    position = CardPosition.Middle,
                                    isError = hexError(theme.optString("custom_bg_hex", "")),
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("custom_bg_hex", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                TextInputSettingsCard(
                                    value = theme.optString("custom_surface_hex", ""),
                                    title = stringResource(R.string.rust_theme_surface),
                                    position = CardPosition.Middle,
                                    isError = hexError(theme.optString("custom_surface_hex", "")),
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("custom_surface_hex", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                ListSettingsCard(
                                    items = listOf("vertical", "horizontal", "diagonal-down", "diagonal-up"),
                                    currentId = theme.optString("gradient_direction", "vertical"),
                                    defaultId = "vertical",
                                    title = stringResource(R.string.rust_theme_direction),
                                    position = CardPosition.Middle,
                                    getItemText = { it.replace('-', ' ').replaceFirstChar { c -> c.uppercase() } },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("gradient_direction", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                TextInputSettingsCard(
                                    value = theme.optString("gradient_start_hex", ""),
                                    title = stringResource(R.string.rust_theme_start),
                                    position = CardPosition.Middle,
                                    isError = hexError(theme.optString("gradient_start_hex", "")),
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("gradient_start_hex", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                TextInputSettingsCard(
                                    value = theme.optString("gradient_mid_hex", ""),
                                    title = stringResource(R.string.rust_theme_mid),
                                    position = CardPosition.Middle,
                                    isError = hexError(theme.optString("gradient_mid_hex", "")),
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("gradient_mid_hex", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                TextInputSettingsCard(
                                    value = theme.optString("gradient_end_hex", ""),
                                    title = stringResource(R.string.rust_theme_end),
                                    position = CardPosition.Middle,
                                    isError = hexError(theme.optString("gradient_end_hex", "")),
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("gradient_end_hex", v)
                                            put("theme", t)
                                        }
                                    }
                                )
                                IntSliderSettingsCard(
                                    value = (theme.optDouble("gradient_mid_pos", 0.5) * 100).toInt().coerceIn(0, 100),
                                    title = stringResource(R.string.rust_theme_mid_pos),
                                    position = CardPosition.Middle,
                                    valueRange = 0f..100f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("gradient_mid_pos", v / 100.0)
                                            put("theme", t)
                                        }
                                    }
                                )
                                SwitchSettingsCard(
                                    checked = theme.optBoolean("use_three_stops", false),
                                    onCheckedChange = { v ->
                                        putConfig {
                                            val t = optJSONObject("theme") ?: JSONObject()
                                            t.put("use_three_stops", v)
                                            put("theme", t)
                                        }
                                    },
                                    title = stringResource(R.string.rust_theme_three_stops),
                                    position = CardPosition.Bottom
                                )
                            }
                        }

                        RustSettingsCategory.CONTROLS -> {
                            SettingsCardColumn {
                                IntSliderSettingsCard(
                                    value = (optDouble("mouseSensitivity", 0.5) * 100).toInt().coerceIn(0, 100),
                                    title = stringResource(R.string.rust_settings_sensitivity),
                                    position = CardPosition.Top,
                                    valueRange = 0f..100f,
                                    suffix = "%",
                                    valueText = { "${it.toInt()}%" },
                                    onValueChange = { putOption("mouseSensitivity", "%.2f".format(it / 100f)) }
                                )
                                IntSliderSettingsCard(
                                    value = (touchDouble("sensitivity", 1.0) * 100).toInt().coerceIn(0, 200),
                                    title = stringResource(R.string.rust_settings_touch_sensitivity),
                                    position = CardPosition.Middle,
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v -> putTouch { put("sensitivity", v / 100.0) } }
                                )
                                SwitchSettingsCard(
                                    checked = touchBool("split_controls", false),
                                    onCheckedChange = { v -> putTouch { put("split_controls", v) } },
                                    title = stringResource(R.string.rust_settings_split_controls),
                                    position = CardPosition.Middle
                                )
                                IntSliderSettingsCard(
                                    value = (touchDouble("button_scale", 1.0) * 100).toInt().coerceIn(50, 200),
                                    title = stringResource(R.string.rust_settings_hud_scale),
                                    position = CardPosition.Middle,
                                    valueRange = 50f..200f,
                                    suffix = "%",
                                    onValueChange = { v -> putTouch { put("button_scale", v / 100.0) } }
                                )
                                ListSettingsCard(
                                    items = listOf("mcpe", "zalith"),
                                    currentId = if (File(gameHome, io.github.juanluci.starling.ZerythControlsOverlay.MARKER).isFile) "zalith" else "mcpe",
                                    defaultId = "mcpe",
                                    title = stringResource(R.string.rust_settings_control_style),
                                    position = CardPosition.Middle,
                                    getItemText = { s -> if (s == "zalith") "Zalith Controls (ZL2/ZL1)" else "MCPE (Default)" },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        val marker = File(gameHome, io.github.juanluci.starling.ZerythControlsOverlay.MARKER)
                                        if (v == "zalith") {
                                            marker.writeText("{\"enabled\":true}")
                                        } else {
                                            marker.delete()
                                        }
                                        // Unknown control_style values reset the
                                        // engine's touch config: keep a known
                                        // value, the marker switches controls.
                                        putTouch { put("control_style", "mcpe") }
                                    }
                                )
                                ListSettingsCard(
                                    items = listOf(
                                        "follow-finger", "mid-bottom-left",
                                        "right-side-anywhere", "absolute-fixed"
                                    ),
                                    currentId = touchConfig.optJSONObject("joystick_style")
                                        ?.optString("move_area")
                                        ?.takeIf { it.isNotBlank() }
                                        ?: "follow-finger",
                                    defaultId = "follow-finger",
                                    title = stringResource(R.string.rust_settings_joystick_zone),
                                    position = CardPosition.Middle,
                                    getItemText = { z ->
                                        when (z) {
                                            "mid-bottom-left" -> "Mid-Bottom Left"
                                            "right-side-anywhere" -> "Right Side"
                                            "absolute-fixed" -> "Fixed"
                                            else -> "Follow Finger"
                                        }
                                    },
                                    getItemId = { it },
                                    onValueChange = { v ->
                                        putTouch {
                                            val js = optJSONObject("joystick_style") ?: JSONObject()
                                            js.put("move_area", v)
                                            put("joystick_style", js)
                                        }
                                    }
                                )
                                SwitchSettingsCard(
                                    checked = touchBool("left_handed", false),
                                    onCheckedChange = { v -> putTouch { put("left_handed", v) } },
                                    title = stringResource(R.string.rust_settings_left_handed),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = touchBool("inventory_controls", false),
                                    onCheckedChange = { v -> putTouch { put("inventory_controls", v) } },
                                    title = stringResource(R.string.rust_settings_inventory_controls),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = touchBool("show_control_hub", true),
                                    onCheckedChange = { v -> putTouch { put("show_control_hub", v) } },
                                    title = stringResource(R.string.rust_settings_control_hub),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("toggleCrouch", false),
                                    onCheckedChange = { putOption("toggleCrouch", it.toString()) },
                                    title = stringResource(R.string.rust_controls_toggle_crouch),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = touchBool("toggle_sprint", false),
                                    onCheckedChange = { v -> putTouch { put("toggle_sprint", v) } },
                                    title = stringResource(R.string.rust_controls_toggle_sprint),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("toggleAttack", false),
                                    onCheckedChange = { putOption("toggleAttack", it.toString()) },
                                    title = stringResource(R.string.rust_controls_toggle_attack),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("toggleUse", false),
                                    onCheckedChange = { putOption("toggleUse", it.toString()) },
                                    title = stringResource(R.string.rust_controls_toggle_use),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("autoJump", false),
                                    onCheckedChange = { putOption("autoJump", it.toString()) },
                                    title = stringResource(R.string.rust_controls_auto_jump),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("invertYMouse", false),
                                    onCheckedChange = { putOption("invertYMouse", it.toString()) },
                                    title = stringResource(R.string.rust_controls_invert_y),
                                    position = CardPosition.Bottom
                                )
                            }
                        }

                        RustSettingsCategory.EXPERIMENTAL -> {
                            SettingsCardColumn {
                                SwitchSettingsCard(
                                    checked = cfgBool("gpu_profile", false),
                                    onCheckedChange = { v -> putConfig { put("gpu_profile", v) } },
                                    title = stringResource(R.string.rust_settings_gpu_profile),
                                    position = CardPosition.Top
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("experimental_leaf_culling", false),
                                    onCheckedChange = { v -> putConfig { put("experimental_leaf_culling", v) } },
                                    title = stringResource(R.string.rust_exp_leaf_culling),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("super_perf_mode", false),
                                    onCheckedChange = { v -> putConfig { put("super_perf_mode", v) } },
                                    title = stringResource(R.string.rust_exp_super_perf),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("battery_perf_mode", false),
                                    onCheckedChange = { v -> putConfig { put("battery_perf_mode", v) } },
                                    title = stringResource(R.string.rust_exp_battery_perf),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("max_fps_mode", false),
                                    onCheckedChange = { v -> putConfig { put("max_fps_mode", v) } },
                                    title = stringResource(R.string.rust_exp_max_fps_mode),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("fast_chunk_upload", true),
                                    onCheckedChange = { v -> putConfig { put("fast_chunk_upload", v) } },
                                    title = stringResource(R.string.rust_exp_fast_chunk_upload),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("disable_launcher_animations", false),
                                    onCheckedChange = { v -> putConfig { put("disable_launcher_animations", v) } },
                                    title = stringResource(R.string.rust_exp_disable_launcher_anim),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = cfgBool("disable_game_animations", false),
                                    onCheckedChange = { v -> putConfig { put("disable_game_animations", v) } },
                                    title = stringResource(R.string.rust_exp_disable_game_anim),
                                    position = CardPosition.Bottom
                                )
                            }
                        }

                        RustSettingsCategory.DIAGNOSTICS -> {
                            val metrics = context.resources.displayMetrics
                            SettingsCardColumn {
                                SettingsCard(
                                    position = CardPosition.Top,
                                    title = stringResource(R.string.rust_diag_device),
                                    summary = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · " +
                                        "${metrics.widthPixels}×${metrics.heightPixels}",
                                    onClick = {}
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    title = stringResource(R.string.rust_diag_vulkan),
                                    summary = stringResource(
                                        if (RustEngineLauncher.supportsVulkan(context)) {
                                            R.string.rust_diag_yes
                                        } else {
                                            R.string.rust_diag_no
                                        }
                                    ),
                                    onClick = {}
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    title = stringResource(R.string.rust_diag_open_folder),
                                    summary = gameHome.absolutePath,
                                    onClick = {
                                        eventViewModel.sendEvent(
                                            EventViewModel.Event.OpenFileManager(
                                                rootPath = gameHome.absolutePath,
                                                currentPath = gameHome.absolutePath
                                            )
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            modifier = Modifier.size(34.dp),
                                            painter = painterResource(R.drawable.ic_arrow_right_rounded),
                                            contentDescription = null
                                        )
                                    }
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    title = stringResource(R.string.rust_settings_world_files),
                                    summary = File(gameHome, "saves").absolutePath,
                                    onClick = {
                                        val saves = File(gameHome, "saves").apply { mkdirs() }
                                        eventViewModel.sendEvent(
                                            EventViewModel.Event.OpenFileManager(
                                                rootPath = gameHome.absolutePath,
                                                currentPath = saves.absolutePath
                                            )
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            modifier = Modifier.size(34.dp),
                                            painter = painterResource(R.drawable.ic_arrow_right_rounded),
                                            contentDescription = null
                                        )
                                    }
                                )
                                SettingsCard(
                                    position = CardPosition.Bottom,
                                    title = stringResource(R.string.rust_diag_open_logs),
                                    onClick = {
                                        val logs = PathManager.getLauncherLogsDir(context)
                                        eventViewModel.sendEvent(
                                            EventViewModel.Event.OpenFileManager(
                                                rootPath = logs.absolutePath,
                                                currentPath = logs.absolutePath
                                            )
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            modifier = Modifier.size(34.dp),
                                            painter = painterResource(R.drawable.ic_arrow_right_rounded),
                                            contentDescription = null
                                        )
                                    }
                                )
                            }
                        }

                    }
                }
            }
        }
    }
}
