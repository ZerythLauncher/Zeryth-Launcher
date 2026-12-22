package android.zeryth.launcher.ui.screens.content.versions

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import android.zeryth.launcher.setting.ControlSettings
import android.zeryth.launcher.setting.GameUiSettings
import android.zeryth.launcher.setting.enums.FpsDisplayMode
import android.zeryth.launcher.setting.enums.GestureActionType
import android.zeryth.launcher.setting.enums.MouseControlMode
import android.zeryth.launcher.setting.enums.MouseTouchBlockMode
import android.zeryth.launcher.setting.unit.floatRange
import android.zeryth.launcher.ui.theme.cardTitleColor
import android.zeryth.launcher.ui.components.DualMenuSubscreen
import android.zeryth.launcher.ui.components.MenuListLayout
import android.zeryth.launcher.ui.components.MenuSliderLayout
import android.zeryth.launcher.ui.components.MenuState
import android.zeryth.launcher.ui.components.MenuSwitchButton
import android.zeryth.launcher.ui.components.MenuTextButton
import android.zeryth.launcher.ui.screens.game.elements.ForceCloseOperation
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.os.Build
import android.zeryth.launcher.R
import io.github.juanluci.starling.StarlingActivity
import android.zeryth.launcher.game.recorder.GameRecorder
import android.zeryth.launcher.game.recorder.RecorderAudioMode
import android.zeryth.launcher.game.recorder.RecorderFrameRate
import android.zeryth.launcher.game.recorder.RecorderQuality
import android.zeryth.launcher.game.recorder.RecorderResolution
import android.zeryth.launcher.game.recorder.RecorderSettings
import android.zeryth.launcher.game.recorder.RecordingState
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.ui.components.AnimatedDirection
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.CheckChip
import android.zeryth.launcher.ui.components.ScalingActionButton
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.content.elements.DisabledAlpha
import android.zeryth.launcher.ui.screens.content.settings.layouts.CardPosition
import android.zeryth.launcher.ui.screens.content.settings.layouts.IntSliderSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.ListSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCardColumn
import android.zeryth.launcher.ui.screens.content.settings.layouts.SwitchSettingsCard
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.ui.screens.game.elements.formatRecorderElapsed
import android.zeryth.launcher.utils.animation.getAnimateTween
import android.zeryth.launcher.viewmodel.ErrorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    menuState: MenuState = MenuState.SHOW,
    onSchemeChanged: (String) -> Unit = {},
    onForceClose: () -> Unit = {},
    recorderAvailable: Boolean = false,
    onRecorderStart: () -> Unit = {},
    onRecorderPause: () -> Unit = {},
    onRecorderResume: () -> Unit = {},
    onRecorderStop: () -> Unit = {},
    onRecorderOpenRecordings: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var showCustomPicker by remember { mutableStateOf(false) }
    var forceCloseState by remember { mutableStateOf<ForceCloseOperation>(ForceCloseOperation.None) }

    var touch by remember { mutableStateOf(RustContentStore.readTouchConfig(gameHome)) }
    var touchTick by remember { mutableIntStateOf(0) }
    var options by remember { mutableStateOf(RustContentStore.readOptions(gameHome)) }
    var graphics by remember { mutableStateOf(RustContentStore.readGraphics(gameHome)) }
    val launcherConfig = remember { RustContentStore.readLauncherConfig(gameHome) }
    var configTick by remember { mutableIntStateOf(0) }

    // The marker file is the source of truth for the control scheme; keep a
    // local copy so the hub reacts immediately to the dropdown in this session.
    var controlScheme by remember {
        mutableStateOf(
            if (File(gameHome, io.github.juanluci.starling.ZerythControlsOverlay.MARKER).isFile) {
                "zalith"
            } else {
                "mcpe"
            }
        )
    }
    // Under the ZL2 scheme the engine's own touch controls are suppressed;
    // settings that only shape/draw/hit-test them have no effect.
    val engineControlsEnabled = controlScheme != "zalith"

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
            // The engine reloads sunrise-touch.json from this flag: apply the
            // change live (mode, sensitivities, layout) instead of waiting
            // for a restart or the engine's own settings screen.
            StarlingActivity.requestTouchReload()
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

    // Vanilla hub shell (DualMenuSubscreen + tab row + pager); the Rust
    // options are hosted in the same Menu* primitives the Java game uses.
    DualMenuSubscreen(
        state = menuState,
        closeScreen = onClose,
        leftMenuContent = {
            val pagerState = rememberPagerState(pageCount = { HUB_TABS.size })
            LaunchedEffect(tab) {
                pagerState.animateScrollToPage(tab)
            }
            Column {
                SecondaryScrollableTabRow(
                    selectedTabIndex = tab,
                    edgePadding = 0.dp,
                    minTabWidth = 58.dp,
                    containerColor = cardTitleColor()
                ) {
                    HUB_TABS.forEachIndexed { index, iconTab ->
                        Tab(
                            selected = index == tab,
                            onClick = { tab = index },
                            icon = {
                                Icon(
                                    modifier = Modifier.size(18.dp),
                                    painter = painterResource(iconTab),
                                    contentDescription = null
                                )
                            }
                        )
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) { page ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(all = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when (page) {
                            // Overview: scheme, layout tools, presets, quick keys.
                            0 -> {
                                MenuListLayout(
                                    title = stringResource(R.string.rust_settings_control_style),
                                    items = listOf("mcpe", "zalith"),
                                    currentItem = controlScheme,
                                    onItemChange = { v ->
                                        val marker = File(
                                            gameHome,
                                            io.github.juanluci.starling.ZerythControlsOverlay.MARKER
                                        )
                                        if (v == "zalith") {
                                            marker.writeText("{\"enabled\":true}")
                                        } else {
                                            marker.delete()
                                        }
                                        controlScheme = v
                                        putTouch { put("control_style", "mcpe") }
                                        onSchemeChanged(v)
                                    },
                                    getItemText = { s ->
                                        if (s == "zalith") "Zalith Controls (ZL2/ZL1)"
                                        else "MCPE (Default)"
                                    }
                                )
                                MenuTextButton(
                                    text = stringResource(R.string.rust_hub_customize),
                                    enabled = engineControlsEnabled,
                                    onClick = onCustomize
                                )
                                MenuTextButton(
                                    text = stringResource(R.string.rust_hub_send_custom),
                                    onClick = { showCustomPicker = true }
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_keyboard_button),
                                    switch = touchBool("keyboard_button", false),
                                    onSwitch = { v -> putTouch { put("keyboard_button", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuTextButton(
                                    text = "F1",
                                    onClick = { StarlingActivity.sendCustomInput("key.keyboard.f1") }
                                )
                                MenuTextButton(
                                    text = "F3",
                                    onClick = { StarlingActivity.sendCustomInput("key.keyboard.f3") }
                                )
                                MenuTextButton(
                                    text = "F5",
                                    onClick = { StarlingActivity.sendCustomInput("key.keyboard.f5") }
                                )
                                MenuTextButton(
                                    text = stringResource(R.string.rust_hub_quick_keys) + " · Inv",
                                    onClick = { StarlingActivity.sendCustomInput("action:key.inventory") }
                                )
                                MenuTextButton(
                                    text = stringResource(R.string.rust_hub_quick_keys) + " · Chat",
                                    onClick = { StarlingActivity.sendCustomInput("action:key.chat") }
                                )
                                HubPresetsSection(
                                    gameHome = gameHome,
                                    touch = touch,
                                    onApplied = { newTouch ->
                                        touch = newTouch
                                        touchTick++
                                    },
                                    submitError = submitError,
                                    enabled = engineControlsEnabled
                                )
                                HubRecorderSection(
                                    recorderAvailable = recorderAvailable,
                                    onRecorderStart = onRecorderStart,
                                    onRecorderPause = onRecorderPause,
                                    onRecorderResume = onRecorderResume,
                                    onRecorderStop = onRecorderStop,
                                    onRecorderOpenRecordings = onRecorderOpenRecordings
                                )
                            }
                            // Mouse + look sensitivities.
                            1 -> {
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_settings_sensitivity),
                                    value = optInt("mouseSensitivity", 50).coerceIn(0, 100),
                                    valueRange = 0f..100f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putOption("mouseSensitivity", (v / 100f).toString())
                                    },
                                    onValueChangeFinished = { v ->
                                        putOption("mouseSensitivity", (v / 100f).toString())
                                    }
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_controls_invert_y),
                                    switch = touchBool("invert_y", false),
                                    onSwitch = { v -> putTouch { put("invert_y", v) } }
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_virtual_mouse),
                                    switch = touchBool("virtual_mouse_enabled", false),
                                    onSwitch = { v -> putTouch { put("virtual_mouse_enabled", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_settings_touch_sensitivity),
                                    value = (touchDouble("sensitivity", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v -> putTouch { put("sensitivity", v / 100.0) } },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("sensitivity", v / 100.0) }
                                    }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_sensitivity_h),
                                    value = (touchDouble("sensitivity_horizontal", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("sensitivity_horizontal", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("sensitivity_horizontal", v / 100.0) }
                                    }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_sensitivity_v),
                                    value = (touchDouble("sensitivity_vertical", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("sensitivity_vertical", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("sensitivity_vertical", v / 100.0) }
                                    }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_vm_sensitivity),
                                    value = (touchDouble("virtual_mouse_sensitivity", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    enabled = engineControlsEnabled,
                                    onValueChange = { v ->
                                        putTouch { put("virtual_mouse_sensitivity", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("virtual_mouse_sensitivity", v / 100.0) }
                                    }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_pointer_size),
                                    value = (touchDouble("virtual_mouse_pointer_scale", 1.0) * 100)
                                        .toInt().coerceIn(50, 200),
                                    valueRange = 50f..200f,
                                    suffix = "%",
                                    enabled = engineControlsEnabled,
                                    onValueChange = { v ->
                                        putTouch { put("virtual_mouse_pointer_scale", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("virtual_mouse_pointer_scale", v / 100.0) }
                                    }
                                )
                                // Vanilla Java mouse layer settings (the same
                                // ControlSettings the Java game's hub edits).
                                // They only drive our panel mouse under ZL2.
                                val javaMouseEnabled = !engineControlsEnabled
                                MenuSwitchButton(
                                    text = stringResource(R.string.settings_control_mouse_hide_title),
                                    switch = ControlSettings.hideMouse.state,
                                    onSwitch = { ControlSettings.hideMouse.save(it) },
                                    enabled = javaMouseEnabled &&
                                        ControlSettings.mouseControlMode.state ==
                                        MouseControlMode.CLICK
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.settings_control_mouse_enable_click_title),
                                    switch = ControlSettings.enableMouseClick.state,
                                    onSwitch = { ControlSettings.enableMouseClick.save(it) },
                                    enabled = javaMouseEnabled &&
                                        ControlSettings.mouseControlMode.state ==
                                        MouseControlMode.SLIDE
                                )
                                MenuListLayout(
                                    title = stringResource(R.string.settings_control_mouse_control_mode_title),
                                    items = MouseControlMode.entries,
                                    currentItem = ControlSettings.mouseControlMode.state,
                                    onItemChange = { ControlSettings.mouseControlMode.save(it) },
                                    getItemText = { stringResource(it.nameRes) },
                                    enabled = javaMouseEnabled
                                )
                                MenuListLayout(
                                    title = stringResource(R.string.settings_control_mouse_block_touch_title),
                                    items = MouseTouchBlockMode.entries,
                                    currentItem = ControlSettings.mouseTouchBlockMode.state,
                                    onItemChange = { ControlSettings.mouseTouchBlockMode.save(it) },
                                    getItemText = { stringResource(it.nameRes) },
                                    enabled = javaMouseEnabled
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.settings_control_mouse_size_title),
                                    value = ControlSettings.mouseSize.state,
                                    valueRange = ControlSettings.mouseSize.floatRange,
                                    suffix = "Dp",
                                    enabled = javaMouseEnabled,
                                    onValueChange = { ControlSettings.mouseSize.updateState(it) },
                                    onValueChangeFinished = { ControlSettings.mouseSize.save(it) }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.settings_control_mouse_sensitivity_title),
                                    value = ControlSettings.cursorSensitivity.state,
                                    valueRange = ControlSettings.cursorSensitivity.floatRange,
                                    suffix = "%",
                                    enabled = javaMouseEnabled,
                                    onValueChange = { ControlSettings.cursorSensitivity.updateState(it) },
                                    onValueChangeFinished = { ControlSettings.cursorSensitivity.save(it) }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.settings_control_mouse_capture_sensitivity_title),
                                    value = ControlSettings.mouseCaptureSensitivity.state,
                                    valueRange = ControlSettings.mouseCaptureSensitivity.floatRange,
                                    suffix = "%",
                                    enabled = javaMouseEnabled,
                                    onValueChange = { ControlSettings.mouseCaptureSensitivity.updateState(it) },
                                    onValueChangeFinished = { ControlSettings.mouseCaptureSensitivity.save(it) }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.settings_control_mouse_long_press_delay_title),
                                    value = ControlSettings.mouseLongPressDelay.state,
                                    valueRange = ControlSettings.mouseLongPressDelay.floatRange,
                                    suffix = "ms",
                                    enabled = javaMouseEnabled,
                                    onValueChange = { ControlSettings.mouseLongPressDelay.updateState(it) },
                                    onValueChangeFinished = { ControlSettings.mouseLongPressDelay.save(it) }
                                )
                                // Gesture actions of the panel mouse layer;
                                // they only exist under ZL2.
                                MenuSwitchButton(
                                    text = stringResource(R.string.settings_control_gesture_control_title),
                                    switch = ControlSettings.gestureControl.state,
                                    onSwitch = { ControlSettings.gestureControl.save(it) },
                                    enabled = !engineControlsEnabled
                                )
                                MenuListLayout(
                                    title = stringResource(R.string.settings_control_gesture_tap_action_title),
                                    items = GestureActionType.entries,
                                    currentItem = ControlSettings.gestureTapMouseAction.state,
                                    onItemChange = { ControlSettings.gestureTapMouseAction.save(it) },
                                    getItemText = { stringResource(it.nameRes) },
                                    enabled = !engineControlsEnabled &&
                                        ControlSettings.gestureControl.state
                                )
                                MenuListLayout(
                                    title = stringResource(R.string.settings_control_gesture_long_press_action_title),
                                    items = GestureActionType.entries,
                                    currentItem = ControlSettings.gestureLongPressMouseAction.state,
                                    onItemChange = { ControlSettings.gestureLongPressMouseAction.save(it) },
                                    getItemText = { stringResource(it.nameRes) },
                                    enabled = !engineControlsEnabled &&
                                        ControlSettings.gestureControl.state
                                )
                            }
                            // Touch controls: layout, HUD and button set.
                            2 -> {
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_settings_split_controls),
                                    switch = touchBool("split_controls", false),
                                    onSwitch = { v -> putTouch { put("split_controls", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuListLayout(
                                    title = stringResource(R.string.rust_hub_movement_mode),
                                    items = listOf("crosshair", "tap", "dpad"),
                                    currentItem = touchString("mode", "crosshair"),
                                    onItemChange = { v -> putTouch { put("mode", v) } },
                                    getItemText = { m ->
                                        when (m) {
                                            "tap" -> "Joystick & tap to interact"
                                            "dpad" -> "D-Pad & tap to interact"
                                            else -> "Joystick & aim crosshair"
                                        }
                                    },
                                    enabled = engineControlsEnabled
                                )
                                MenuListLayout(
                                    title = stringResource(R.string.rust_settings_joystick_zone),
                                    items = listOf(
                                        "follow-finger", "mid-bottom-left",
                                        "right-side-anywhere", "absolute-fixed"
                                    ),
                                    currentItem = touch.optJSONObject("joystick_style")
                                        ?.optString("move_area")
                                        ?.takeIf { it.isNotBlank() } ?: "follow-finger",
                                    onItemChange = { v ->
                                        putTouch {
                                            val js = optJSONObject("joystick_style") ?: JSONObject()
                                            js.put("move_area", v)
                                            put("joystick_style", js)
                                        }
                                    },
                                    getItemText = { z ->
                                        when (z) {
                                            "mid-bottom-left" -> "Mid-Bottom Left"
                                            "right-side-anywhere" -> "Right Side"
                                            "absolute-fixed" -> "Fixed"
                                            else -> "Follow Finger"
                                        }
                                    },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_settings_left_handed),
                                    switch = touchBool("left_handed", false),
                                    onSwitch = { v -> putTouch { put("left_handed", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_controls_toggle_sprint),
                                    switch = touchBool("toggle_sprint", false),
                                    onSwitch = { v -> putTouch { put("toggle_sprint", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_settings_inventory_controls),
                                    switch = touchBool("inventory_controls", false),
                                    onSwitch = { v -> putTouch { put("inventory_controls", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_controls_auto_jump),
                                    switch = optBool("autoJump", false),
                                    onSwitch = { putOption("autoJump", it.toString()) }
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_settings_control_hub),
                                    switch = touchBool("show_control_hub", true),
                                    onSwitch = { v -> putTouch { put("show_control_hub", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_attack_look),
                                    switch = touchBool("attack_button_look", false),
                                    onSwitch = { v -> putTouch { put("attack_button_look", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_crosshair_gestures),
                                    switch = touchBool("crosshair_gestures", false),
                                    onSwitch = { v -> putTouch { put("crosshair_gestures", v) } }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_settings_hud_scale),
                                    value = (touchDouble("button_scale", 1.0) * 100)
                                        .toInt().coerceIn(50, 200),
                                    valueRange = 50f..200f,
                                    suffix = "%",
                                    enabled = engineControlsEnabled,
                                    onValueChange = { v ->
                                        putTouch { put("button_scale", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("button_scale", v / 100.0) }
                                    }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_circle_size),
                                    value = touchDouble("circle_size", 32.0).toInt().coerceIn(16, 64),
                                    valueRange = 16f..64f,
                                    enabled = engineControlsEnabled,
                                    onValueChange = { v ->
                                        putTouch { put("circle_size", v.toDouble()) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("circle_size", v.toDouble()) }
                                    }
                                )
                                listOf(
                                    Triple("offhand_button", R.string.rust_hub_offhand, touchBool("offhand_button", false)),
                                    Triple("shield_button", R.string.rust_hub_shield, touchBool("shield_button", false)),
                                    Triple("sprint_button", R.string.rust_hub_sprint_button, touchBool("sprint_button", false)),
                                    Triple("contextual_interact", R.string.rust_hub_contextual, touchBool("contextual_interact", false))
                                ).forEach { (key, label, checked) ->
                                    MenuSwitchButton(
                                        text = stringResource(label),
                                        switch = checked,
                                        onSwitch = { v -> putTouch { put(key, v) } },
                                        enabled = engineControlsEnabled
                                    )
                                }
                                MenuTextButton(
                                    text = stringResource(R.string.rust_hub_visibility_preset),
                                    enabled = engineControlsEnabled,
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
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_avoid_cutout),
                                    switch = touchBool("avoid_cutout", true),
                                    onSwitch = { v -> putTouch { put("avoid_cutout", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_dynamic_joystick),
                                    switch = touchBool("dynamic_joystick", false),
                                    onSwitch = { v -> putTouch { put("dynamic_joystick", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_snap_grid),
                                    switch = touchBool("snap_to_grid", false),
                                    onSwitch = { v -> putTouch { put("snap_to_grid", v) } },
                                    enabled = engineControlsEnabled
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_margin_x),
                                    value = (touchDouble("horizontal_margin", 0.0) * 100)
                                        .toInt().coerceIn(0, 50),
                                    valueRange = 0f..50f,
                                    suffix = "%",
                                    enabled = engineControlsEnabled,
                                    onValueChange = { v ->
                                        putTouch { put("horizontal_margin", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("horizontal_margin", v / 100.0) }
                                    }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_margin_y),
                                    value = (touchDouble("vertical_margin", 0.0) * 100)
                                        .toInt().coerceIn(0, 50),
                                    valueRange = 0f..50f,
                                    suffix = "%",
                                    enabled = engineControlsEnabled,
                                    onValueChange = { v ->
                                        putTouch { put("vertical_margin", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("vertical_margin", v / 100.0) }
                                    }
                                )
                            }
                            // Gyroscope.
                            else -> {
                                MenuSwitchButton(
                                    text = stringResource(R.string.rust_hub_gyroscope),
                                    switch = touchBool("gyroscope", false),
                                    onSwitch = { v -> putTouch { put("gyroscope", v) } }
                                )
                                MenuSliderLayout(
                                    title = stringResource(R.string.rust_hub_gyro_sensitivity),
                                    value = (touchDouble("gyro_sensitivity", 1.0) * 100)
                                        .toInt().coerceIn(0, 200),
                                    valueRange = 0f..200f,
                                    suffix = "%",
                                    onValueChange = { v ->
                                        putTouch { put("gyro_sensitivity", v / 100.0) }
                                    },
                                    onValueChangeFinished = { v ->
                                        putTouch { put("gyro_sensitivity", v / 100.0) }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        },
        rightMenuTitle = {
            Text(
                modifier = Modifier.padding(all = 8.dp),
                text = stringResource(R.string.game_menu_title),
                style = MaterialTheme.typography.titleMedium
            )
        },
        rightMenuContent = {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(all = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MenuSliderLayout(
                    title = stringResource(R.string.rust_settings_resolution_scale),
                    value = (graphics["resolutionScale"]?.toIntOrNull() ?: 100)
                        .coerceIn(25, 200),
                    valueRange = 25f..200f,
                    suffix = "%",
                    onValueChange = { v -> putGraphics("resolutionScale", v.toString()) },
                    onValueChangeFinished = { v ->
                        putGraphics("resolutionScale", v.toString())
                    }
                )
                MenuTextButton(
                    text = stringResource(R.string.rust_hub_force_kill),
                    onClick = { forceCloseState = ForceCloseOperation.Show }
                )
                MenuTextButton(
                    text = stringResource(R.string.rust_hub_open_logs),
                    onClick = {
                        val logs = PathManager.getLauncherLogsDir(context)
                        android.zeryth.launcher.filemanager.FileManagerLauncher.launch(
                            context = context,
                            rootPath = logs.absolutePath,
                            currentPath = logs.absolutePath
                        )
                    }
                )
                MenuSwitchButton(
                    text = stringResource(R.string.rust_hub_pause_background),
                    switch = optBool("pauseOnLostFocus", false),
                    onSwitch = { putOption("pauseOnLostFocus", it.toString()) }
                )
                MenuSwitchButton(
                    text = stringResource(R.string.rust_hub_game_animations),
                    switch = if (launcherConfig.has("disable_game_animations")) {
                        launcherConfig.optBoolean("disable_game_animations", false)
                    } else {
                        false
                    },
                    onSwitch = { v -> putConfig { put("disable_game_animations", v) } }
                )
                MenuSwitchButton(
                    text = stringResource(R.string.rust_hub_vibrate),
                    switch = touchBool("vibrate", true),
                    onSwitch = { v -> putTouch { put("vibrate", v) } },
                    enabled = engineControlsEnabled
                )
                MenuSwitchButton(
                    text = stringResource(R.string.rust_hub_ui_vibrate),
                    switch = touchBool("ui_vibrate", false),
                    onSwitch = { v -> putTouch { put("ui_vibrate", v) } }
                )
                MenuSwitchButton(
                    text = stringResource(R.string.game_menu_option_show_menu),
                    switch = GameUiSettings.showMenuBall.state,
                    onSwitch = { GameUiSettings.showMenuBall.save(it) }
                )
                MenuSliderLayout(
                    title = stringResource(R.string.game_menu_option_menu_ball_opacity),
                    value = GameUiSettings.menuBallOpacity.state,
                    valueRange = GameUiSettings.menuBallOpacity.floatRange,
                    suffix = "%",
                    enabled = GameUiSettings.showMenuBall.state,
                    onValueChange = { GameUiSettings.menuBallOpacity.updateState(it) },
                    onValueChangeFinished = { GameUiSettings.menuBallOpacity.save(it) }
                )
                MenuSwitchButton(
                    text = stringResource(R.string.game_menu_option_switch_fps),
                    switch = GameUiSettings.showFPS.state,
                    onSwitch = { GameUiSettings.showFPS.save(it) },
                    enabled = GameUiSettings.showMenuBall.state
                )
                MenuListLayout(
                    title = stringResource(R.string.game_menu_option_fps_display_mode),
                    items = FpsDisplayMode.entries,
                    currentItem = GameUiSettings.fpsDisplayMode.state,
                    onItemChange = { GameUiSettings.fpsDisplayMode.save(it) },
                    getItemText = { stringResource(it.nameRes) },
                    enabled = GameUiSettings.showMenuBall.state && GameUiSettings.showFPS.state
                )
                MenuSwitchButton(
                    text = stringResource(R.string.game_menu_option_switch_memory),
                    switch = GameUiSettings.showMemory.state,
                    onSwitch = { GameUiSettings.showMemory.save(it) },
                    enabled = GameUiSettings.showMenuBall.state
                )
            }
        }
    )

    // The vanilla Force Close confirmation (same dialog GameScreen uses).
    ForceCloseOperation(
        operation = forceCloseState,
        onChange = { forceCloseState = it },
        onForceClose = onForceClose,
        text = stringResource(R.string.game_menu_option_force_close_text)
    )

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
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    enabled: Boolean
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
    val hubCardContainerColor = hubCardColor()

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
                enabled = enabled,
                trailingIcon = {
                    if (!preset.isDefault) {
                        IconButton(onClick = { editing = preset }, enabled = enabled) {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit_outlined),
                                contentDescription = stringResource(R.string.rust_hub_edit_preset)
                            )
                        }
                        IconButton(onClick = { pendingDelete = preset }, enabled = enabled) {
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
                        },
                        enabled = enabled
                    ) {
                        Text(text = stringResource(R.string.rust_hub_copy_preset))
                    }
                    ScalingActionButton(
                        enabled = enabled,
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

private val RecorderResolution.hubLabelRes: Int
    get() = when (this) {
        RecorderResolution.NATIVE -> R.string.recorder_resolution_native
        RecorderResolution.P720 -> R.string.recorder_resolution_720p
        RecorderResolution.P1080 -> R.string.recorder_resolution_1080p
        RecorderResolution.P1440 -> R.string.recorder_resolution_1440p
    }

private val RecorderFrameRate.hubLabelRes: Int
    get() = when (this) {
        RecorderFrameRate.FPS_24 -> R.string.recorder_fps_24
        RecorderFrameRate.FPS_30 -> R.string.recorder_fps_30
        RecorderFrameRate.FPS_60 -> R.string.recorder_fps_60
    }

private val RecorderQuality.hubLabelRes: Int
    get() = when (this) {
        RecorderQuality.LOW -> R.string.recorder_quality_low
        RecorderQuality.MEDIUM -> R.string.recorder_quality_medium
        RecorderQuality.HIGH -> R.string.recorder_quality_high
        RecorderQuality.CUSTOM -> R.string.recorder_quality_custom
    }

private val RecorderAudioMode.hubLabelRes: Int
    get() = when (this) {
        RecorderAudioMode.NONE -> R.string.recorder_audio_none
        RecorderAudioMode.GAME -> R.string.recorder_audio_game
        RecorderAudioMode.GAME_MIC -> R.string.recorder_audio_game_mic
        RecorderAudioMode.MIC -> R.string.recorder_audio_mic
    }

/**
 * Screen-recorder card for the in-game hub.
 *
 * Only the Zeryth overlay (which lives inside [StarlingActivity]) passes
 * `recorderAvailable = true`; the standalone Rust hub activity keeps the
 * defaults and shows a disabled note instead of dead buttons.
 *
 * The internal order mirrors the Java recorder sheet (RecorderMenu.kt):
 * status header first, then the session actions, then the settings groups in
 * sheet order (resolution, frame rate, quality, audio, mic gain, mic default,
 * max duration, countdown, output summary).
 */
@Composable
private fun HubRecorderSection(
    recorderAvailable: Boolean,
    onRecorderStart: () -> Unit,
    onRecorderPause: () -> Unit,
    onRecorderResume: () -> Unit,
    onRecorderStop: () -> Unit,
    onRecorderOpenRecordings: () -> Unit,
) {
    val containerColor = hubCardColor()
    val state by GameRecorder.state.collectAsState()
    val sdkSupported = Build.VERSION.SDK_INT >= 34
    val sdkSupportsGameAudio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val busy = state !is RecordingState.Idle && state !is RecordingState.Error
    val settingsEnabled = !busy
    val active = state is RecordingState.Recording || state is RecordingState.Paused
    val micEnabled = when (val current = state) {
        is RecordingState.Recording -> current.micEnabled
        is RecordingState.Paused -> current.micEnabled
        else -> false
    }
    val statusActive = state is RecordingState.Preparing ||
        state is RecordingState.Recording ||
        state is RecordingState.Paused

    // Settings are persisted immediately; these locals only drive the controls
    // while the hub is composed (same pattern as RecorderMenu.kt).
    var resolution by remember { mutableStateOf(RecorderSettings.resolution) }
    var frameRate by remember { mutableStateOf(RecorderSettings.frameRate) }
    var quality by remember { mutableStateOf(RecorderSettings.quality) }
    var audioMode by remember { mutableStateOf(RecorderSettings.audioMode) }
    var micGain by remember { mutableIntStateOf(RecorderSettings.micGainPercent) }
    var micDefault by remember { mutableStateOf(RecorderSettings.micDefault) }
    var maxDuration by remember { mutableIntStateOf(RecorderSettings.maxDurationMinutes) }
    var countdownSetting by remember { mutableStateOf(RecorderSettings.countdown) }

    // The hub panel is FLAG_NOT_FOCUSABLE (see ZerythControlsOverlay), so the
    // Java sheet's filename/folder text fields cannot take keyboard input here.
    // Show the persisted values read-only; the Java sheet remains the editor.
    val outputPrefix = remember { RecorderSettings.filenamePrefix }
    val outputFolder = remember { RecorderSettings.outputFolder }

    // 3-2-1 ready-up before asking the host to start.  B1b (GameScreen)
    // counts one second per step; match it.  The hub may close mid-countdown
    // (composition disposed), which cancels the effect and starts nothing.
    var countdown by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(countdown) {
        val value = countdown ?: return@LaunchedEffect
        delay(1000L)
        if (value > 1) {
            countdown = value - 1
        } else {
            countdown = null
            // Limitation: permissions and MediaProjection consent happen in
            // RustRecorderHost after this countdown, so in game-audio modes
            // recording only starts after the consent dialog is accepted.
            // The countdown is a ready-up before consent, not a countdown to
            // the first captured frame.
            onRecorderStart()
        }
    }

    Text(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        text = stringResource(R.string.recorder_menu_title),
        style = MaterialTheme.typography.labelLarge
    )
    if (!recorderAvailable) {
        SettingsCardColumn {
            SettingsCard(
                position = CardPosition.Single,
                containerColor = containerColor
            ) {
                Text(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 12.dp)
                        .alpha(DisabledAlpha),
                    text = stringResource(R.string.recorder_hub_unavailable),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    } else {
        SettingsCardColumn {
            // ── status header + session controls ───────────────────────────
            SettingsCard(
                position = CardPosition.Top,
                containerColor = containerColor
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val statusText = when (val current = state) {
                        RecordingState.Idle -> stringResource(R.string.recorder_state_idle)
                        RecordingState.Preparing -> stringResource(R.string.recorder_state_preparing)
                        is RecordingState.Recording -> formatRecorderElapsed(current.elapsedMs)
                        is RecordingState.Paused -> formatRecorderElapsed(current.elapsedMs)
                        RecordingState.Finalising -> stringResource(R.string.recorder_state_finalising)
                        is RecordingState.Error -> stringResource(R.string.recorder_state_error)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (statusActive) {
                            Icon(
                                modifier = Modifier.size(12.dp),
                                painter = painterResource(R.drawable.ic_fiber_manual_record),
                                contentDescription = null,
                                tint = if (state is RecordingState.Paused) {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                                } else {
                                    Color.Red
                                }
                            )
                        }
                        Text(
                            modifier = Modifier.weight(1f),
                            text = statusText,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }

                    val recording = state as? RecordingState.Recording
                    if (recording != null && recording.droppedFrames > 0) {
                        Text(
                            text = stringResource(
                                R.string.recorder_dropped_frames,
                                recording.droppedFrames
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    val warning = (state as? RecordingState.Recording)?.warning
                    if (warning != null) {
                        Text(
                            text = warning,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    val error = state as? RecordingState.Error
                    if (error != null) {
                        Text(
                            text = error.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        ScalingActionButton(
                            onClick = { GameRecorder.dismissError() }
                        ) {
                            Text(text = stringResource(R.string.recorder_dismiss_error))
                        }
                    }
                    if (!sdkSupported) {
                        Text(
                            text = stringResource(R.string.recorder_hub_requires_android14),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    // Primary session actions, grouped as in the Java sheet:
                    // start/pause/resume, stop, microphone, open recordings.
                    val activeCountdown = countdown
                    if (activeCountdown != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = activeCountdown.toString(),
                                style = MaterialTheme.typography.displayMedium
                            )
                            ScalingActionButton(
                                onClick = { countdown = null }
                            ) {
                                Text(text = stringResource(R.string.generic_cancel))
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (activeCountdown == null) {
                            when (state) {
                                RecordingState.Idle, is RecordingState.Error -> {
                                    ScalingActionButton(
                                        enabled = sdkSupported,
                                        onClick = {
                                            if (countdownSetting) {
                                                countdown = 3
                                            } else {
                                                onRecorderStart()
                                            }
                                        }
                                    ) {
                                        Text(text = stringResource(R.string.recorder_start))
                                    }
                                }
                                RecordingState.Preparing, RecordingState.Finalising -> {
                                    ScalingActionButton(
                                        enabled = false,
                                        onClick = {}
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (state == RecordingState.Preparing) {
                                                    R.string.recorder_state_preparing
                                                } else {
                                                    R.string.recorder_state_finalising
                                                }
                                            )
                                        )
                                    }
                                }
                                is RecordingState.Recording -> {
                                    ScalingActionButton(onClick = onRecorderPause) {
                                        Text(text = stringResource(R.string.recorder_pause))
                                    }
                                }
                                is RecordingState.Paused -> {
                                    ScalingActionButton(onClick = onRecorderResume) {
                                        Text(text = stringResource(R.string.recorder_resume))
                                    }
                                }
                            }

                            if (active) {
                                ScalingActionButton(onClick = onRecorderStop) {
                                    Text(text = stringResource(R.string.recorder_stop_and_save))
                                }
                                if (audioMode != RecorderAudioMode.NONE) {
                                    ScalingActionButton(
                                        onClick = { GameRecorder.setMicEnabled(!micEnabled) }
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (micEnabled) R.string.recorder_mic_on
                                                else R.string.recorder_mic_off
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        ScalingActionButton(onClick = onRecorderOpenRecordings) {
                            Text(text = stringResource(R.string.recorder_open_recordings))
                        }
                    }
                }
            }

            // ── video settings ─────────────────────────────────────────────
            HubRecorderChoiceCard(
                title = stringResource(R.string.recorder_settings_resolution),
                options = RecorderResolution.entries,
                selected = resolution,
                position = CardPosition.Middle,
                containerColor = containerColor,
                enabled = settingsEnabled,
                label = { stringResource(it.hubLabelRes) },
                onSelect = {
                    resolution = it
                    RecorderSettings.resolution = it
                }
            )
            HubRecorderChoiceCard(
                title = stringResource(R.string.recorder_settings_fps),
                options = RecorderFrameRate.entries,
                selected = frameRate,
                position = CardPosition.Middle,
                containerColor = containerColor,
                enabled = settingsEnabled,
                label = { stringResource(it.hubLabelRes) },
                onSelect = {
                    frameRate = it
                    RecorderSettings.frameRate = it
                }
            )
            HubRecorderChoiceCard(
                title = stringResource(R.string.recorder_settings_quality),
                options = listOf(RecorderQuality.LOW, RecorderQuality.MEDIUM, RecorderQuality.HIGH),
                selected = quality,
                position = CardPosition.Middle,
                containerColor = containerColor,
                enabled = settingsEnabled,
                label = { stringResource(it.hubLabelRes) },
                onSelect = {
                    quality = it
                    RecorderSettings.quality = it
                }
            )

            // ── audio settings ─────────────────────────────────────────────
            HubRecorderChoiceCard(
                title = stringResource(R.string.recorder_settings_audio),
                options = RecorderAudioMode.entries,
                selected = audioMode,
                position = CardPosition.Middle,
                containerColor = containerColor,
                enabled = settingsEnabled,
                isOptionEnabled = { option ->
                    sdkSupportsGameAudio ||
                        (option != RecorderAudioMode.GAME && option != RecorderAudioMode.GAME_MIC)
                },
                note = if (!sdkSupportsGameAudio) {
                    stringResource(R.string.recorder_game_audio_unsupported)
                } else {
                    null
                },
                label = { stringResource(it.hubLabelRes) },
                onSelect = {
                    audioMode = it
                    RecorderSettings.audioMode = it
                }
            )
            if (audioMode != RecorderAudioMode.NONE) {
                HubSliderCard(
                    value = micGain,
                    title = stringResource(R.string.recorder_settings_mic_gain),
                    position = CardPosition.Middle,
                    containerColor = containerColor,
                    valueRange = 0f..200f,
                    suffix = "%",
                    onValueChange = { micGain = it },
                    onValueChangeFinished = { RecorderSettings.micGainPercent = micGain },
                    enabled = settingsEnabled
                )
            }
            if (audioMode == RecorderAudioMode.GAME) {
                HubSwitchCard(
                    checked = micDefault,
                    onCheckedChange = {
                        micDefault = it
                        RecorderSettings.micDefault = it
                    },
                    title = stringResource(R.string.recorder_settings_mic_default),
                    position = CardPosition.Middle,
                    containerColor = containerColor,
                    enabled = settingsEnabled
                )
            }

            // ── output settings ────────────────────────────────────────────
            HubListCard(
                items = listOf(0, 5, 10, 30),
                currentId = maxDuration.toString(),
                defaultId = "30",
                title = stringResource(R.string.recorder_settings_max_duration),
                position = CardPosition.Middle,
                containerColor = containerColor,
                getItemText = {
                    if (it == 0) {
                        stringResource(R.string.recorder_max_duration_off)
                    } else {
                        stringResource(R.string.recorder_max_duration_minutes, it)
                    }
                },
                getItemId = { it.toString() },
                onValueChange = {
                    maxDuration = it
                    RecorderSettings.maxDurationMinutes = it
                },
                enabled = settingsEnabled
            )
            HubSwitchCard(
                checked = countdownSetting,
                onCheckedChange = {
                    countdownSetting = it
                    RecorderSettings.countdown = it
                },
                title = stringResource(R.string.recorder_settings_countdown),
                position = CardPosition.Middle,
                containerColor = containerColor,
                enabled = settingsEnabled
            )

            // Read-only filename/folder summary (the sheet's text fields cannot
            // be used in the non-focusable hub panel; see the note above).
            SettingsCard(
                position = CardPosition.Bottom,
                containerColor = containerColor
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HubRecorderSummaryRow(
                        title = stringResource(R.string.recorder_settings_filename_prefix),
                        value = outputPrefix
                    )
                    HubRecorderSummaryRow(
                        title = stringResource(R.string.recorder_settings_output_folder),
                        value = outputFolder
                    )
                }
            }
        }
    }
}

@Composable
private fun HubRecorderSummaryRow(
    title: String,
    value: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall
        )
    }
}

@Composable
private fun <T> HubRecorderChoiceCard(
    title: String,
    options: List<T>,
    selected: T,
    position: CardPosition,
    containerColor: Color,
    enabled: Boolean,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    isOptionEnabled: (T) -> Boolean = { true },
    note: String? = null
) {
    SettingsCard(
        position = position,
        containerColor = containerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(all = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                modifier = Modifier.alpha(if (enabled) 1f else DisabledAlpha),
                text = title,
                style = MaterialTheme.typography.titleSmall
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEach { option ->
                    CheckChip(
                        selected = option == selected,
                        onClick = { onSelect(option) },
                        enabled = enabled && isOptionEnabled(option),
                        label = {
                            Text(
                                text = label(option),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    )
                }
            }
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private val HUB_TABS = listOf(
    R.drawable.ic_dashboard_filled,
    R.drawable.ic_mouse_filled,
    R.drawable.ic_touch_app_filled,
    R.drawable.ic_mobile_rotate_filled
)

private val HUB_CARD_PADDING = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/**
 * Card color lighter than the container's surfaceBright (darker in light
 * themes) so joined groups stay distinct from the container without
 * matching it.
 */
@Composable
private fun hubCardColor(): Color {
    val base = MaterialTheme.colorScheme.surfaceBright
    return if (base.luminance() > 0.5f) {
        lerp(base, Color.Black, 0.08f)
    } else {
        lerp(base, Color.White, 0.16f)
    }
}

@Composable
private fun HubSwitchCard(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    position: CardPosition,
    containerColor: Color,
    enabled: Boolean = true
) {
    SwitchSettingsCard(
        checked = checked,
        onCheckedChange = onCheckedChange,
        title = title,
        position = position,
        innerPadding = HUB_CARD_PADDING,
        containerColor = containerColor,
        enabled = enabled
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
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit = {},
    enabled: Boolean = true
) {
    IntSliderSettingsCard(
        value = value,
        title = title,
        position = position,
        valueRange = valueRange,
        suffix = suffix,
        valueText = valueText,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        innerPadding = HUB_CARD_PADDING,
        containerColor = containerColor,
        enabled = enabled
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
    onValueChange: (E) -> Unit,
    enabled: Boolean = true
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
        innerPadding = HUB_CARD_PADDING,
        enabled = enabled
    )
}
