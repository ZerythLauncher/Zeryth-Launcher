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
import android.zeryth.launcher.game.account.AccountsManager
import android.zeryth.launcher.game.account.isLocalAccount
import android.zeryth.launcher.game.account.isMicrosoftAccount
import android.zeryth.launcher.game.rustengine.RustContentStore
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
        val tick = configTick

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
                            onClick = { category = RustSettingsCategory.OVERVIEW }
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
                        onValueChange = { query ->
                            settingsQuery = query
                            if (query.isNotBlank() && category != RustSettingsCategory.OVERVIEW) {
                                category = RustSettingsCategory.OVERVIEW
                            }
                        },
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
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    title = stringResource(R.string.rust_settings_profile),
                                    summary = launcherConfig.optInt("profile", 0).toString(),
                                    onClick = {}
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
                                SwitchSettingsCard(
                                    checked = optBool("toggleCrouch", false),
                                    onCheckedChange = { putOption("toggleCrouch", it.toString()) },
                                    title = stringResource(R.string.rust_controls_toggle_crouch),
                                    position = CardPosition.Middle
                                )
                                SwitchSettingsCard(
                                    checked = optBool("toggleSprint", false),
                                    onCheckedChange = { putOption("toggleSprint", it.toString()) },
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
                                    checked = cfgBool("experimental_leaf_culling", false),
                                    onCheckedChange = { v -> putConfig { put("experimental_leaf_culling", v) } },
                                    title = stringResource(R.string.rust_exp_leaf_culling),
                                    position = CardPosition.Top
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

                        RustSettingsCategory.ACCOUNT -> {
                            val account = currentAccount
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
                            SettingsCardColumn {
                                SettingsCard(
                                    position = CardPosition.Top,
                                    title = stringResource(R.string.rust_account_current),
                                    summary = (account?.username ?: "Steve") +
                                        if (account != null && account.isMicrosoftAccount()) " (Microsoft)"
                                        else if (account != null && !account.isLocalAccount()) " (Ely)"
                                        else " (Offline)",
                                    onClick = {}
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    title = stringResource(R.string.rust_account_engine_profile),
                                    summary = engineProfile
                                        ?: stringResource(R.string.rust_account_engine_none),
                                    onClick = {}
                                )
                                SettingsCard(
                                    position = CardPosition.Bottom,
                                    title = stringResource(R.string.rust_account_manage_note),
                                    onClick = {}
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
