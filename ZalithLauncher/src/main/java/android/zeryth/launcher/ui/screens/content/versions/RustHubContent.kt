package android.zeryth.launcher.ui.screens.content.versions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import io.github.juanluci.starling.StarlingActivity
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.ScalingActionButton
import android.zeryth.launcher.ui.screens.content.settings.layouts.CardPosition
import android.zeryth.launcher.ui.screens.content.settings.layouts.IntSliderSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.ListSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCardColumn
import android.zeryth.launcher.ui.screens.content.settings.layouts.SwitchSettingsCard
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.animation.getAnimateTween
import android.zeryth.launcher.viewmodel.ErrorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Compose Control Hub (in-game overlay): the engine hub's touch/aim/buttons/
 * advanced settings, written to the same files the Rust hub writes
 * (`sunrise-touch.json`, `sunrise-graphics.txt`, `options.txt`,
 * `android-launcher.json`). Closing the overlay asks the engine to reload
 * touch settings; Customize Controls delegates to the Rust layout editor.
 */
@Composable
fun RustHubContent(
    gameHome: File,
    onClose: () -> Unit,
    onCustomize: () -> Unit,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var sidebarExpanded by remember { mutableStateOf(true) }
    var showCustomPicker by remember { mutableStateOf(false) }

    var touch by remember { mutableStateOf(RustContentStore.readTouchConfig(gameHome)) }
    var touchTick by remember { mutableIntStateOf(0) }
    var options by remember { mutableStateOf(RustContentStore.readOptions(gameHome)) }
    var graphics by remember { mutableStateOf(RustContentStore.readGraphics(gameHome)) }
    val launcherConfig = remember { RustContentStore.readLauncherConfig(gameHome) }
    var configTick by remember { mutableIntStateOf(0) }

    fun putTouch(block: JSONObject.() -> Unit) {
        val next = JSONObject(touch.toString())
        next.block()
        touch = next
        touchTick++
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { RustContentStore.writeTouchConfig(gameHome, next) }
                    .onFailure { submitError(ErrorViewModel.ThrowableMessage(
                        title = android.zeryth.launcher.ui.androidText(R.string.generic_error),
                        message = android.zeryth.launcher.ui.androidText(it.message ?: "")
                    )) }
            }
        }
    }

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

    fun putConfig(block: JSONObject.() -> Unit) {
        launcherConfig.block()
        configTick++
        val snapshot = launcherConfig.toString()
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { RustContentStore.writeLauncherConfig(gameHome, JSONObject(snapshot)) }
            }
        }
    }

    fun touchBool(key: String, default: Boolean): Boolean =
        if (touch.has(key)) touch.optBoolean(key, default) else default
    fun touchDouble(key: String, default: Double): Double =
        if (touch.has(key)) touch.optDouble(key, default) else default
    fun touchString(key: String, default: String): String =
        touch.optString(key, default).ifBlank { default }
    fun optInt(key: String, default: Int): Int = options[key]?.toIntOrNull() ?: default
    fun optBool(key: String, default: Boolean): Boolean =
        options[key]?.let { it == "true" } ?: default

    val tick = touchTick
    val cfgTick = configTick

    // Cards derive from surfaceBright, which is also the container's color
    // here (both are BackgroundCards) — pass a darkened variant so the joined
    // card groups read as darker than the container.
    val hubCardContainerColor = lerp(
        MaterialTheme.colorScheme.surfaceBright,
        Color.Black,
        0.22f
    )

    val sidebarWidth by animateDpAsState(
        targetValue = if (sidebarExpanded) 176.dp else 64.dp,
        animationSpec = getAnimateTween(),
        label = "hubSidebarWidth"
    )

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 980.dp)
                .fillMaxHeight(0.92f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            VersionChunkBackground(
                modifier = Modifier
                    .width(sidebarWidth)
                    .fillMaxHeight(),
                paddingValues = PaddingValues(4.dp)
            ) {
                HubSidebar(
                    expanded = sidebarExpanded,
                    tab = tab,
                    onSelect = { tab = it },
                    onToggle = { sidebarExpanded = !sidebarExpanded }
                )
            }
            VersionChunkBackground(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                paddingValues = PaddingValues()
            ) {
            Column(modifier = Modifier.fillMaxSize()) {
                CardTitleLayout(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .padding(top = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.rust_hub_title),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = stringResource(R.string.rust_hub_subtitle),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        IconButton(onClick = onClose) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.rust_hub_done)
                            )
                        }
                    }
                }

                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (fadeIn(getAnimateTween()) +
                            slideInHorizontally(getAnimateTween()) { dir * it / 3 }) togetherWith
                            (fadeOut(getAnimateTween()) +
                                slideOutHorizontally(getAnimateTween()) { dir * it / 3 })
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) { pageTab ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(all = 10.dp)
                ) {
                    when (pageTab) {
                        0 -> {
                            SettingsCardColumn {
                                HubSliderCard(
                                    value = (graphics["resolutionScale"]?.toIntOrNull() ?: 100)
                                        .coerceIn(25, 200),
                                    title = stringResource(R.string.rust_settings_resolution_scale),
                                    position = CardPosition.Top,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 25f..200f,
                                    suffix = "%",
                                    onValueChange = { putGraphics("resolutionScale", it.toString()) }
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    content = {
                                        FlowRow(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(all = 12.dp)
                                        ) {
                                            listOf(50, 65, 75, 85, 100).forEach { pct ->
                                                ScalingActionButton(
                                                    modifier = Modifier.padding(end = 8.dp),
                                                    onClick = {
                                                        putGraphics("resolutionScale", pct.toString())
                                                    }
                                                ) {
                                                    Text(text = "$pct%")
                                                }
                                            }
                                        }
                                    }
                                )
                                HubSliderCard(
                                    value = (touchDouble("sensitivity", 1.0) * 100).toInt()
                                        .coerceIn(0, 200),
                                    title = stringResource(R.string.rust_settings_touch_sensitivity),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v -> putTouch { put("sensitivity", v / 100.0) } }
                                )
                                HubSwitchCard(
                                    checked = touchBool("virtual_mouse_enabled", false),
                                    onCheckedChange = { v -> putTouch { put("virtual_mouse_enabled", v) } },
                                    title = stringResource(R.string.rust_hub_virtual_mouse),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSliderCard(
                                    value = (touchDouble("virtual_mouse_sensitivity", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    title = stringResource(R.string.rust_hub_vm_sensitivity),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("virtual_mouse_sensitivity", v / 100.0) }
                                    }
                                )
                                HubSwitchCard(
                                    checked = touchBool("keyboard_button", false),
                                    onCheckedChange = { v -> putTouch { put("keyboard_button", v) } },
                                    title = stringResource(R.string.rust_hub_keyboard_button),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = optBool("pauseOnLostFocus", false),
                                    onCheckedChange = { putOption("pauseOnLostFocus", it.toString()) },
                                    title = stringResource(R.string.rust_hub_pause_background),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = if (launcherConfig.has("disable_game_animations")) {
                                        launcherConfig.optBoolean("disable_game_animations", false)
                                    } else {
                                        false
                                    },
                                    onCheckedChange = { v ->
                                        putConfig { put("disable_game_animations", v) }
                                    },
                                    title = stringResource(R.string.rust_hub_game_animations),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubListCard(
                                    items = listOf("mcpe", "goy-control"),
                                    currentId = touchString("control_style", "mcpe"),
                                    defaultId = "mcpe",
                                    title = stringResource(R.string.rust_settings_control_style),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    getItemText = { s ->
                                        if (s == "goy-control") "GoyControl" else "MCPE (Default)"
                                    },
                                    getItemId = { it },
                                    onValueChange = { v -> putTouch { put("control_style", v) } }
                                )
                                SettingsCard(
                                    position = CardPosition.Bottom,
                                    containerColor = hubCardContainerColor,
                                    title = stringResource(R.string.rust_hub_customize),
                                    onClick = onCustomize
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            HubPresetsSection(
                                gameHome = gameHome,
                                touch = touch,
                                onApplied = { newTouch ->
                                    touch = newTouch
                                    touchTick++
                                },
                                submitError = submitError
                            )
                        }

                        1 -> {
                            SettingsCardColumn {
                                HubSliderCard(
                                    value = (optInt("mouseSensitivity", 50)).coerceIn(0, 100),
                                    title = stringResource(R.string.rust_settings_sensitivity),
                                    position = CardPosition.Top,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..100f,
                                    suffix = "%",
                                    onValueChange = {
                                        putOption("mouseSensitivity", (it / 100f).toString())
                                    }
                                )
                                HubSwitchCard(
                                    checked = touchBool("invert_y", false),
                                    onCheckedChange = { v -> putTouch { put("invert_y", v) } },
                                    title = stringResource(R.string.rust_controls_invert_y),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("split_controls", false),
                                    onCheckedChange = { v -> putTouch { put("split_controls", v) } },
                                    title = stringResource(R.string.rust_settings_split_controls),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubListCard(
                                    items = listOf("crosshair", "tap", "dpad"),
                                    currentId = touchString("mode", "crosshair"),
                                    defaultId = "crosshair",
                                    title = stringResource(R.string.rust_hub_movement_mode),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    getItemText = { m ->
                                        when (m) {
                                            "tap" -> "Joystick & tap to interact"
                                            "dpad" -> "D-Pad & tap to interact"
                                            else -> "Joystick & aim crosshair"
                                        }
                                    },
                                    getItemId = { it },
                                    onValueChange = { v -> putTouch { put("mode", v) } }
                                )
                                HubListCard(
                                    items = listOf(
                                        "follow-finger", "mid-bottom-left",
                                        "right-side-anywhere", "absolute-fixed"
                                    ),
                                    currentId = touch.optJSONObject("joystick_style")
                                        ?.optString("move_area")
                                        ?.takeIf { it.isNotBlank() } ?: "follow-finger",
                                    defaultId = "follow-finger",
                                    title = stringResource(R.string.rust_settings_joystick_zone),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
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
                                HubSwitchCard(
                                    checked = touchBool("left_handed", false),
                                    onCheckedChange = { v -> putTouch { put("left_handed", v) } },
                                    title = stringResource(R.string.rust_settings_left_handed),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("toggle_sprint", false),
                                    onCheckedChange = { v -> putTouch { put("toggle_sprint", v) } },
                                    title = stringResource(R.string.rust_controls_toggle_sprint),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("inventory_controls", false),
                                    onCheckedChange = { v -> putTouch { put("inventory_controls", v) } },
                                    title = stringResource(R.string.rust_settings_inventory_controls),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = optBool("autoJump", false),
                                    onCheckedChange = { putOption("autoJump", it.toString()) },
                                    title = stringResource(R.string.rust_controls_auto_jump),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("show_control_hub", true),
                                    onCheckedChange = { v -> putTouch { put("show_control_hub", v) } },
                                    title = stringResource(R.string.rust_settings_control_hub),
                                    position = CardPosition.Bottom,
                                    containerColor = hubCardContainerColor
                                )
                            }
                        }

                        2 -> {
                            SettingsCardColumn {
                                HubSliderCard(
                                    value = (touchDouble("sensitivity_horizontal", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    title = stringResource(R.string.rust_hub_sensitivity_h),
                                    position = CardPosition.Top,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("sensitivity_horizontal", v / 100.0) }
                                    }
                                )
                                HubSliderCard(
                                    value = (touchDouble("sensitivity_vertical", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    title = stringResource(R.string.rust_hub_sensitivity_v),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("sensitivity_vertical", v / 100.0) }
                                    }
                                )
                                HubSliderCard(
                                    value = (touchDouble("virtual_mouse_pointer_scale", 1.0) * 100)
                                        .toInt().coerceIn(50, 200),
                                    title = stringResource(R.string.rust_hub_pointer_size),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 50f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("virtual_mouse_pointer_scale", v / 100.0) }
                                    }
                                )
                                HubSwitchCard(
                                    checked = touchBool("gyroscope", false),
                                    onCheckedChange = { v -> putTouch { put("gyroscope", v) } },
                                    title = stringResource(R.string.rust_hub_gyroscope),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSliderCard(
                                    value = (touchDouble("gyro_sensitivity", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    title = stringResource(R.string.rust_hub_gyro_sensitivity),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("gyro_sensitivity", v / 100.0) }
                                    }
                                )
                                HubSwitchCard(
                                    checked = touchBool("attack_button_look", false),
                                    onCheckedChange = { v -> putTouch { put("attack_button_look", v) } },
                                    title = stringResource(R.string.rust_hub_attack_look),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("crosshair_gestures", false),
                                    onCheckedChange = { v -> putTouch { put("crosshair_gestures", v) } },
                                    title = stringResource(R.string.rust_hub_crosshair_gestures),
                                    position = CardPosition.Bottom,
                                    containerColor = hubCardContainerColor
                                )
                            }
                        }

                        3 -> {
                            SettingsCardColumn {
                                HubSliderCard(
                                    value = (touchDouble("button_scale", 1.0) * 100)
                                        .toInt().coerceIn(50, 200),
                                    title = stringResource(R.string.rust_settings_hud_scale),
                                    position = CardPosition.Top,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 50f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("button_scale", v / 100.0) }
                                    }
                                )
                                HubSliderCard(
                                    value = touchDouble("circle_size", 32.0).toInt().coerceIn(16, 64),
                                    title = stringResource(R.string.rust_hub_circle_size),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 16f..64f,
                                    onValueChange = { v -> putTouch { put("circle_size", v.toDouble()) } }
                                )
                                HubSwitchCard(
                                    checked = touchBool("offhand_button", false),
                                    onCheckedChange = { v -> putTouch { put("offhand_button", v) } },
                                    title = stringResource(R.string.rust_hub_offhand),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("shield_button", false),
                                    onCheckedChange = { v -> putTouch { put("shield_button", v) } },
                                    title = stringResource(R.string.rust_hub_shield),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("sprint_button", false),
                                    onCheckedChange = { v -> putTouch { put("sprint_button", v) } },
                                    title = stringResource(R.string.rust_hub_sprint_button),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("contextual_interact", false),
                                    onCheckedChange = { v -> putTouch { put("contextual_interact", v) } },
                                    title = stringResource(R.string.rust_hub_contextual),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                SettingsCard(
                                    position = CardPosition.Bottom,
                                    containerColor = hubCardContainerColor,
                                    title = stringResource(R.string.rust_hub_visibility_preset),
                                    onClick = {
                                        scope.launch {
                                            val applied = withContext(Dispatchers.IO) {
                                                RustContentStore.applyStandardVisibility(gameHome)
                                            }
                                            touch = applied
                                            touchTick++
                                        }
                                    }
                                )
                            }
                        }

                        else -> {
                            SettingsCardColumn {
                                HubSwitchCard(
                                    checked = touchBool("vibrate", true),
                                    onCheckedChange = { v -> putTouch { put("vibrate", v) } },
                                    title = stringResource(R.string.rust_hub_vibrate),
                                    position = CardPosition.Top,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("ui_vibrate", false),
                                    onCheckedChange = { v -> putTouch { put("ui_vibrate", v) } },
                                    title = stringResource(R.string.rust_hub_ui_vibrate),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("avoid_cutout", true),
                                    onCheckedChange = { v -> putTouch { put("avoid_cutout", v) } },
                                    title = stringResource(R.string.rust_hub_avoid_cutout),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("dynamic_joystick", false),
                                    onCheckedChange = { v -> putTouch { put("dynamic_joystick", v) } },
                                    title = stringResource(R.string.rust_hub_dynamic_joystick),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSwitchCard(
                                    checked = touchBool("snap_to_grid", false),
                                    onCheckedChange = { v -> putTouch { put("snap_to_grid", v) } },
                                    title = stringResource(R.string.rust_hub_snap_grid),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor
                                )
                                HubSliderCard(
                                    value = (touchDouble("horizontal_margin", 0.0) * 100)
                                        .toInt().coerceIn(0, 50),
                                    title = stringResource(R.string.rust_hub_margin_x),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..50f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("horizontal_margin", v / 100.0) }
                                    }
                                )
                                HubSliderCard(
                                    value = (touchDouble("vertical_margin", 0.0) * 100)
                                        .toInt().coerceIn(0, 50),
                                    title = stringResource(R.string.rust_hub_margin_y),
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    valueRange = 0f..50f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("vertical_margin", v / 100.0) }
                                    }
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    content = {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(all = 12.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.rust_hub_quick_keys),
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            FlowRow(
                                                modifier = Modifier.padding(top = 8.dp)
                                            ) {
                                                listOf(
                                                    "F1" to "key.keyboard.f1",
                                                    "F3" to "key.keyboard.f3",
                                                    "F5" to "key.keyboard.f5",
                                                    "Inv" to "action:key.inventory",
                                                    "Chat" to "action:key.chat"
                                                ).forEach { (label, token) ->
                                                    ScalingActionButton(
                                                        modifier = Modifier.padding(end = 8.dp),
                                                        onClick = {
                                                            StarlingActivity.sendCustomInput(token)
                                                            onClose()
                                                        }
                                                    ) {
                                                        Text(text = label)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    title = stringResource(R.string.rust_hub_send_custom),
                                    onClick = { showCustomPicker = true }
                                )
                                SettingsCard(
                                    position = CardPosition.Middle,
                                    containerColor = hubCardContainerColor,
                                    title = stringResource(R.string.rust_hub_force_kill),
                                    onClick = {
                                        android.os.Process.killProcess(
                                            android.os.Process.myPid()
                                        )
                                    }
                                )
                                SettingsCard(
                                    position = CardPosition.Bottom,
                                    containerColor = hubCardContainerColor,
                                    title = stringResource(R.string.rust_hub_open_logs),
                                    onClick = {
                                        val logs = PathManager.getLauncherLogsDir(context)
                                        android.zeryth.launcher.filemanager.FileManagerLauncher.launch(
                                            context = context,
                                            rootPath = logs.absolutePath,
                                            currentPath = logs.absolutePath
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
    }

    if (showCustomPicker) {
        AlertDialog(
            onDismissRequest = { showCustomPicker = false },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = stringResource(R.string.rust_hub_keyboard_section),
                        style = MaterialTheme.typography.titleSmall
                    )
                    FlowRow(modifier = Modifier.padding(vertical = 8.dp)) {
                        HUB_KEYBOARD_ITEMS.forEach { (label, token) ->
                            ScalingActionButton(
                                modifier = Modifier.padding(end = 6.dp, bottom = 6.dp),
                                onClick = {
                                    showCustomPicker = false
                                    StarlingActivity.sendCustomInput(token)
                                    onClose()
                                }
                            ) {
                                Text(text = label)
                            }
                        }
                    }
                    Text(
                        modifier = Modifier.padding(top = 8.dp),
                        text = stringResource(R.string.rust_hub_mouse_section),
                        style = MaterialTheme.typography.titleSmall
                    )
                    FlowRow(modifier = Modifier.padding(vertical = 8.dp)) {
                        HUB_MOUSE_ACTION_ITEMS.forEach { (label, token) ->
                            ScalingActionButton(
                                modifier = Modifier.padding(end = 6.dp, bottom = 6.dp),
                                onClick = {
                                    showCustomPicker = false
                                    StarlingActivity.sendCustomInput(token)
                                    onClose()
                                }
                            ) {
                                Text(text = label)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCustomPicker = false }) {
                    Text(text = stringResource(R.string.generic_close))
                }
            }
        )
    }
}

private val HUB_KEYBOARD_ITEMS = listOf(
    "ESC" to "key.keyboard.escape", "F1" to "key.keyboard.f1", "F2" to "key.keyboard.f2",
    "F3" to "key.keyboard.f3", "F4" to "key.keyboard.f4", "F5" to "key.keyboard.f5",
    "F6" to "key.keyboard.f6", "F7" to "key.keyboard.f7", "F8" to "key.keyboard.f8",
    "F9" to "key.keyboard.f9", "F10" to "key.keyboard.f10", "F11" to "key.keyboard.f11",
    "F12" to "key.keyboard.f12", "PRT" to "key.keyboard.print.screen",
    "SCR" to "key.keyboard.scroll.lock", "PAU" to "key.keyboard.pause",
    "`" to "key.keyboard.grave.accent", "1" to "key.keyboard.1", "2" to "key.keyboard.2",
    "3" to "key.keyboard.3", "4" to "key.keyboard.4", "5" to "key.keyboard.5",
    "6" to "key.keyboard.6", "7" to "key.keyboard.7", "8" to "key.keyboard.8",
    "9" to "key.keyboard.9", "0" to "key.keyboard.0", "-" to "key.keyboard.minus",
    "=" to "key.keyboard.equal", "BKSP" to "key.keyboard.backspace",
    "INS" to "key.keyboard.insert", "HOME" to "key.keyboard.home",
    "PGUP" to "key.keyboard.page.up", "NLK" to "key.keyboard.num.lock",
    "KP/" to "key.keyboard.keypad.divide", "KP*" to "key.keyboard.keypad.multiply",
    "KP-" to "key.keyboard.keypad.subtract",
    "TAB" to "key.keyboard.tab", "Q" to "key.keyboard.q", "W" to "key.keyboard.w",
    "E" to "key.keyboard.e", "R" to "key.keyboard.r", "T" to "key.keyboard.t",
    "Y" to "key.keyboard.y", "U" to "key.keyboard.u", "I" to "key.keyboard.i",
    "O" to "key.keyboard.o", "P" to "key.keyboard.p", "[" to "key.keyboard.left.bracket",
    "]" to "key.keyboard.right.bracket", "\\" to "key.keyboard.backslash",
    "DEL" to "key.keyboard.delete", "END" to "key.keyboard.end",
    "PGDN" to "key.keyboard.page.down", "KP7" to "key.keyboard.keypad.7",
    "KP8" to "key.keyboard.keypad.8", "KP9" to "key.keyboard.keypad.9",
    "KP+" to "key.keyboard.keypad.add",
    "CAPS" to "key.keyboard.caps.lock", "A" to "key.keyboard.a", "S" to "key.keyboard.s",
    "D" to "key.keyboard.d", "F" to "key.keyboard.f", "G" to "key.keyboard.g",
    "H" to "key.keyboard.h", "J" to "key.keyboard.j", "K" to "key.keyboard.k",
    "L" to "key.keyboard.l", ";" to "key.keyboard.semicolon", "'" to "key.keyboard.apostrophe",
    "ENTER" to "key.keyboard.enter", "KP4" to "key.keyboard.keypad.4",
    "KP5" to "key.keyboard.keypad.5", "KP6" to "key.keyboard.keypad.6",
    "KP=" to "key.keyboard.keypad.equal",
    "LSHIFT" to "key.keyboard.left.shift", "Z" to "key.keyboard.z", "X" to "key.keyboard.x",
    "C" to "key.keyboard.c", "V" to "key.keyboard.v", "B" to "key.keyboard.b",
    "N" to "key.keyboard.n", "M" to "key.keyboard.m", "," to "key.keyboard.comma",
    "." to "key.keyboard.period", "/" to "key.keyboard.slash",
    "RSHIFT" to "key.keyboard.right.shift", "UP" to "key.keyboard.up",
    "KP1" to "key.keyboard.keypad.1", "KP2" to "key.keyboard.keypad.2",
    "KP3" to "key.keyboard.keypad.3", "KPENT" to "key.keyboard.keypad.enter",
    "LCTRL" to "key.keyboard.left.control", "LWIN" to "key.keyboard.left.win",
    "LALT" to "key.keyboard.left.alt", "SPACE" to "key.keyboard.space",
    "RALT" to "key.keyboard.right.alt", "MENU" to "key.keyboard.menu",
    "RCTRL" to "key.keyboard.right.control", "LEFT" to "key.keyboard.left",
    "DOWN" to "key.keyboard.down", "RIGHT" to "key.keyboard.right",
    "KP0" to "key.keyboard.keypad.0", "KP." to "key.keyboard.keypad.period"
)

private val HUB_MOUSE_ACTION_ITEMS = listOf(
    "Left Click (LMB)" to "key.mouse.left",
    "Right Click (RMB)" to "key.mouse.right",
    "Middle Click (MMB)" to "key.mouse.middle",
    "Mouse 4 (Back)" to "key.mouse.4",
    "Mouse 5 (Forward)" to "key.mouse.5",
    "Scroll Wheel Up" to "mouse.scroll.up",
    "Scroll Wheel Down" to "mouse.scroll.down",
    "Toggle Virtual Mouse" to "mouse.virtual.toggle",
    "Mouse Look Area" to "mouse.look",
    "Action: Attack / Mine" to "action:key.attack",
    "Action: Use / Place" to "action:key.use",
    "Action: Jump" to "action:key.jump",
    "Action: Sneak" to "action:key.sneak",
    "Action: Sprint" to "action:key.sprint",
    "Action: Swap Hands (F)" to "action:key.swapOffhand",
    "Action: Drop Item (Q)" to "action:key.drop",
    "Action: Inventory (E)" to "action:key.inventory",
    "Action: Pick Block" to "action:key.pickItem",
    "Action: Open Chat (T)" to "action:key.chat",
    "Action: Command (/)" to "action:key.command",
    "Action: Player List" to "action:key.playerlist",
    "Action: Hide HUD (F1)" to "action:key.toggleGui",
    "Action: Screenshot (F2)" to "action:key.screenshot",
    "Action: Debug Info (F3)" to "action:key.debug.overlay",
    "Action: Perspective (F5)" to "action:key.togglePerspective",
    "Action: Advancements (L)" to "action:key.advancements"
)

@Composable
private fun HubPresetsSection(
    gameHome: File,
    touch: JSONObject,
    onApplied: (JSONObject) -> Unit,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val style = touch.optString("control_style", "mcpe").ifBlank { "mcpe" }
    var presetsTick by remember { mutableIntStateOf(0) }
    var showCopy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RustContentStore.HubPreset?>(null) }
    var pendingDelete by remember { mutableStateOf<RustContentStore.HubPreset?>(null) }
    var exportedPath by remember { mutableStateOf<String?>(null) }

    fun refreshTouch() {
        scope.launch {
            val fresh = withContext(Dispatchers.IO) {
                RustContentStore.readTouchConfig(gameHome)
            }
            onApplied(fresh)
            presetsTick++
        }
    }

    val presets = remember(style, presetsTick, touch) {
        RustContentStore.listHubPresets(gameHome, style)
    }
    val activeId = RustContentStore.activeHubPresetId(touch, style)
    val hubCardContainerColor = lerp(
        MaterialTheme.colorScheme.surfaceBright,
        Color.Black,
        0.22f
    )

    Text(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        text = stringResource(R.string.rust_hub_presets),
        style = MaterialTheme.typography.labelLarge
    )
    SettingsCardColumn {
        presets.forEachIndexed { index, preset ->
            val isActive = preset.id == activeId
            SettingsCard(
                position = if (index == 0) CardPosition.Top else CardPosition.Middle,
                containerColor = hubCardContainerColor,
                title = preset.name,
                summary = preset.description +
                    if (isActive) " · " + stringResource(R.string.rust_hub_preset_active) else "",
                onClick = {
                    if (!isActive) {
                        scope.launch {
                            val applied = withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.applyHubPreset(gameHome, style, preset.id)
                                }.onFailure {
                                    submitError(
                                        ErrorViewModel.ThrowableMessage(
                                            title = android.zeryth.launcher.ui.androidText(
                                                R.string.generic_error
                                            ),
                                            message = android.zeryth.launcher.ui.androidText(
                                                it.message ?: ""
                                            )
                                        )
                                    )
                                }.getOrNull()
                            }
                            applied?.let(onApplied)
                            presetsTick++
                        }
                    }
                },
                trailingIcon = {
                    if (!preset.isDefault) {
                        IconButton(onClick = { editing = preset }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit_outlined),
                                contentDescription = stringResource(R.string.rust_hub_edit_preset)
                            )
                        }
                        IconButton(onClick = { pendingDelete = preset }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete_outlined),
                                contentDescription = stringResource(R.string.generic_delete)
                            )
                        }
                    }
                }
            )
        }
        SettingsCard(
            position = if (presets.isEmpty()) CardPosition.Single else CardPosition.Bottom,
            containerColor = hubCardContainerColor,
            content = {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 12.dp)
                ) {
                    ScalingActionButton(
                        modifier = Modifier.padding(end = 12.dp),
                        onClick = {
                            showCopy = true
                        }
                    ) {
                        Text(text = stringResource(R.string.rust_hub_copy_preset))
                    }
                    ScalingActionButton(
                        onClick = {
                            scope.launch {
                                val exported = withContext(Dispatchers.IO) {
                                    runCatching {
                                        RustContentStore.exportHubPreset(
                                            context.filesDir, gameHome, style,
                                            activeId, touch
                                        )
                                    }.getOrNull()
                                }
                                exportedPath = exported?.absolutePath
                            }
                        }
                    ) {
                        Text(text = stringResource(R.string.rust_hub_export_preset))
                    }
                }
            }
        )
    }

    if (showCopy) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCopy = false },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(text = stringResource(R.string.rust_hub_preset_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text(text = stringResource(R.string.rust_hub_preset_desc)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCopy = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.copyHubPreset(gameHome, style, touch, name, desc)
                                }.onFailure {
                                    submitError(
                                        ErrorViewModel.ThrowableMessage(
                                            title = android.zeryth.launcher.ui.androidText(
                                                R.string.generic_error
                                            ),
                                            message = android.zeryth.launcher.ui.androidText(
                                                it.message ?: ""
                                            )
                                        )
                                    )
                                }
                            }
                            refreshTouch()
                        }
                    }
                ) {
                    Text(text = stringResource(R.string.rust_hub_copy_preset))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCopy = false }) {
                    Text(text = stringResource(R.string.generic_cancel))
                }
            }
        )
    }

    editing?.let { preset ->
        var name by remember(preset.id) { mutableStateOf(preset.name) }
        var desc by remember(preset.id) { mutableStateOf(preset.description) }
        AlertDialog(
            onDismissRequest = { editing = null },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(text = stringResource(R.string.rust_hub_preset_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text(text = stringResource(R.string.rust_hub_preset_desc)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editing = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.updateHubPresetMeta(
                                        gameHome, style, preset.id, name, desc
                                    )
                                }.onFailure {
                                    submitError(
                                        ErrorViewModel.ThrowableMessage(
                                            title = android.zeryth.launcher.ui.androidText(
                                                R.string.generic_error
                                            ),
                                            message = android.zeryth.launcher.ui.androidText(
                                                it.message ?: ""
                                            )
                                        )
                                    )
                                }
                            }
                            refreshTouch()
                        }
                    }
                ) {
                    Text(text = stringResource(R.string.generic_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) {
                    Text(text = stringResource(R.string.generic_cancel))
                }
            }
        )
    }

    pendingDelete?.let { preset ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            text = { Text(text = stringResource(R.string.rust_mods_delete_confirm, preset.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.deleteHubPreset(gameHome, style, preset.id)
                                }.onFailure {
                                    submitError(
                                        ErrorViewModel.ThrowableMessage(
                                            title = android.zeryth.launcher.ui.androidText(
                                                R.string.generic_error
                                            ),
                                            message = android.zeryth.launcher.ui.androidText(
                                                it.message ?: ""
                                            )
                                        )
                                    )
                                }
                            }
                            refreshTouch()
                        }
                    }
                ) {
                    Text(text = stringResource(R.string.generic_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(text = stringResource(R.string.generic_cancel))
                }
            }
        )
    }

    exportedPath?.let { path ->
        AlertDialog(
            onDismissRequest = { exportedPath = null },
            text = { Text(text = path) },
            confirmButton = {
                TextButton(onClick = { exportedPath = null }) {
                    Text(text = stringResource(R.string.generic_close))
                }
            }
        )
    }
}

private val HUB_TABS = listOf(
    Triple(0, R.string.rust_hub_tab_recommended, R.drawable.ic_dashboard_outlined),
    Triple(1, R.string.rust_hub_tab_controls, R.drawable.ic_menu_custom_controls),
    Triple(2, R.string.rust_hub_tab_aiming, R.drawable.img_mouse_pointer_crosshair),
    Triple(3, R.string.rust_hub_tab_buttons, R.drawable.ic_extension_outlined),
    Triple(4, R.string.rust_hub_tab_advanced, R.drawable.ic_build_outlined)
)

/**
 * Left tab sidebar in its own container: expanded shows icon+label rows;
 * collapsed shrinks (animated at the call site) to a single rounded bump
 * holding the expand icon plus the active tab's icon. Content cross-fades
 * between the two states and the selection highlight animates its color.
 */
@Composable
private fun HubSidebar(
    expanded: Boolean,
    tab: Int,
    onSelect: (Int) -> Unit,
    onToggle: () -> Unit
) {
    AnimatedContent(
        targetState = expanded,
        transitionSpec = {
            (fadeIn(getAnimateTween()) +
                slideInHorizontally(getAnimateTween()) { offset ->
                    if (targetState) -offset / 4 else offset / 4
                }) togetherWith
                (fadeOut(getAnimateTween()) +
                    slideOutHorizontally(getAnimateTween()) { offset ->
                        if (targetState) -offset / 4 else offset / 4
                    }) using SizeTransform(clip = false)
        },
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(6.dp),
        label = "hubSidebarContent"
    ) { isExpanded ->
        if (isExpanded) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    IconButton(onClick = onToggle) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_left_rounded),
                            contentDescription = stringResource(R.string.generic_collapse)
                        )
                    }
                }
                HUB_TABS.forEach { (index, labelRes, iconRes) ->
                    val selected = tab == index
                    val rowColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            androidx.compose.ui.graphics.Color.Transparent
                        },
                        animationSpec = getAnimateTween(),
                        label = "hubTabSelection"
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .background(color = rowColor, shape = RoundedCornerShape(12.dp))
                            .clickable { onSelect(index) }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(labelRes),
                                modifier = Modifier.padding(start = 10.dp),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(50)
                        )
                        .clickable { onToggle() }
                        .padding(10.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_right_rounded),
                        contentDescription = stringResource(R.string.generic_expand),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                HUB_TABS.forEach { (index, _, iconRes) ->
                    val selected = tab == index
                    val iconColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = getAnimateTween(),
                        label = "hubTabIcon"
                    )
                    Box(
                        modifier = Modifier
                            .padding(vertical = 4.dp)
                            .background(
                                color = if (selected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    androidx.compose.ui.graphics.Color.Transparent
                                },
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelect(index) }
                            .padding(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = iconColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

private val HUB_CARD_PADDING = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

@Composable
private fun HubSwitchCard(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    position: CardPosition,
    containerColor: Color
) {
    SwitchSettingsCard(
        checked = checked,
        onCheckedChange = onCheckedChange,
        title = title,
        position = position,
        innerPadding = HUB_CARD_PADDING,
        containerColor = containerColor
    )
}

@Composable
private fun HubSliderCard(
    value: Int,
    title: String,
    position: CardPosition,
    containerColor: Color,
    valueRange: ClosedFloatingPointRange<Float>,
    suffix: String? = null,
    valueText: ((Float) -> String)? = null,
    onValueChange: (Int) -> Unit
) {
    IntSliderSettingsCard(
        value = value,
        title = title,
        position = position,
        valueRange = valueRange,
        suffix = suffix,
        valueText = valueText,
        onValueChange = onValueChange,
        innerPadding = HUB_CARD_PADDING,
        containerColor = containerColor
    )
}

@Composable
private fun <E> HubListCard(
    items: List<E>,
    currentId: String,
    defaultId: String,
    title: String,
    position: CardPosition,
    containerColor: Color,
    getItemText: @Composable (E) -> String,
    getItemId: (E) -> String,
    onValueChange: (E) -> Unit
) {
    ListSettingsCard(
        items = items,
        currentId = currentId,
        defaultId = defaultId,
        title = title,
        position = position,
        containerColor = containerColor,
        getItemText = getItemText,
        getItemId = getItemId,
        onValueChange = onValueChange,
        innerPadding = HUB_CARD_PADDING
    )
}
