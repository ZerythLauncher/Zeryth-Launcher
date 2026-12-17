package io.github.juanluci.starling

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.movtery.layer_controller.data.HideLayerWhen
import kotlin.math.roundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.movtery.layer_controller.ControlBoxLayout
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.event.EventHandler
import com.movtery.layer_controller.layout.loadLayoutFromFile
import com.movtery.layer_controller.observable.ObservableControlLayout
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.setting.ControlSettings
import android.zeryth.launcher.setting.enums.isLauncherInDarkTheme
import android.zeryth.launcher.ui.theme.ZalithLauncherTheme
import java.io.File

/**
 * Zeryth controls overlay (method B): ZL2's own control layout hosted as an
 * Android view above the game surface in the :game process. Button events go
 * to the engine as held tokens through [StarlingActivity.sendCustomInputState];
 * the engine keeps look gestures and menus (its own touch controls are
 * suppressed while the `zeryth-controls.json` marker exists).
 */
class ZerythControlsOverlay(private val activity: StarlingActivity) {

    private var host: ComposeView? = null
    private var owners: OverlayOwners? = null
    /** A panel add is posted but not done yet (the decor has no window token). */
    private var pendingAdd = false
    private var pendingRunnable: Runnable? = null
    /** The activity wants the overlay resumed; applied once the view is attached. */
    private var wantResumed = false

    /** Marker the engine and the hub share (`zeryth-controls.json`). */
    companion object {
        const val MARKER = "zeryth-controls.json"

        fun enabled(gameHome: File?): Boolean =
            gameHome != null && File(gameHome, MARKER).isFile
    }

    /** Shows or removes the overlay to match `show`, on the UI thread. */
    fun sync(show: Boolean) {
        if (!show) {
            removeHost()
            return
        }
        Log.i("ZerythControls", "sync show=true")
        if (host != null || pendingAdd) return
        val newOwners = OverlayOwners().apply { attach() }
        val view = ComposeView(activity).apply {
            // The lifecycle is driven manually by onResume/onPause, so
            // disposal must follow view detachment, not lifecycle end.
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnDetachedFromWindow
            )
            setContent {
                ZalithLauncherTheme {
                    ZalithControls(
                        onOpenHub = {
                            try {
                                activity.openZerythHub()
                            } catch (t: Throwable) {
                                Log.w("ZerythControls", "hub launch failed: ${t.message}")
                            }
                        }
                    )
                }
            }
        }
        // The owners must be on the view before it is added: ComposeView reads
        // them in onAttachedToWindow, where it creates the composition.
        view.setViewTreeLifecycleOwner(newOwners)
        view.setViewTreeViewModelStoreOwner(newOwners)
        view.setViewTreeSavedStateRegistryOwner(newOwners)
        pendingAdd = true
        scheduleAdd(view, newOwners)
    }

    /**
     * The panel is a sub-window of the activity's window, so its token only
     * exists once the decor is attached. onResume runs before that on first
     * launch (ActivityThread.handleResumeActivity), so wait for the token.
     */
    private fun scheduleAdd(view: ComposeView, newOwners: OverlayOwners) {
        val decor = activity.window.decorView
        val attempt = object : Runnable {
            override fun run() {
                if (!pendingAdd) return
                if (decor.windowToken == null) {
                    Log.w("ZerythControls", "decor not attached yet; reposting panel add")
                    decor.postDelayed(this, 16)
                    return
                }
                pendingRunnable = null
                addPanel(view, newOwners)
            }
        }
        pendingRunnable = attempt
        decor.post(attempt)
    }

    private fun addPanel(view: ComposeView, newOwners: OverlayOwners) {
        // Always touchable while present: every touch is either a ZL2 control
        // or is replayed to the engine as a synthetic touch. The panel is
        // removed on pause, so it never sits over the hub activity.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            token = activity.window.decorView.windowToken
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
            }
        }
        try {
            activity.windowManager.addView(view, params)
        } catch (t: Throwable) {
            Log.e("ZerythControls", "panel add failed", t)
            pendingAdd = false
            newOwners.detach()
            return
        }
        pendingAdd = false
        host = view
        owners = newOwners
        Log.i(
            "ZerythControls",
            "panel added: attached=${view.isAttachedToWindow} touchable=true"
        )
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                Log.i("ZerythControls", "attached: size=${v.width}x${v.height}")
                v.removeOnAttachStateChangeListener(this)
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        })
        view.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
            ) {
                if (v.width > 0 && v.height > 0) {
                    Log.i("ZerythControls", "laid out: size=${v.width}x${v.height}")
                    v.removeOnLayoutChangeListener(this)
                }
            }
        })
        // resume() may have run while the add was still pending (the owners
        // are kept at CREATED until the view is attached).
        resume()
    }

    private fun removeHost() {
        wantResumed = false
        pendingAdd = false
        pendingRunnable?.let { activity.window.decorView.removeCallbacks(it) }
        pendingRunnable = null
        host?.let { view ->
            try {
                activity.windowManager.removeViewImmediate(view)
            } catch (t: Throwable) {
                Log.w("ZerythControls", "panel remove failed: ${t.message}")
            }
        }
        host = null
        owners?.detach()
        owners = null
    }

    /**
     * Moves the owners to RESUMED, but only once the view is attached: the
     * composition (and its window recomposer) is created in
     * onAttachedToWindow, and the recomposer's frame clock starts on ON_START.
     */
    fun resume() {
        wantResumed = true
        val view = host ?: return
        val current = owners ?: return
        fun apply() {
            if (wantResumed && owners === current
                && current.lifecycle.currentState != Lifecycle.State.DESTROYED
            ) {
                current.resume()
            }
        }
        if (view.isAttachedToWindow) {
            apply()
        } else {
            view.post { apply() }
        }
    }

    fun pause() {
        wantResumed = false
        // The hub (or any other activity) sits above the game: drop the panel
        // while paused; onResume re-adds it from the marker.
        removeHost()
    }

    fun destroy() = sync(false)
}

/**
 * The lifecycle, view-model store and saved-state owners ComposeView needs,
 * driven by the hosting activity's own callbacks (NativeActivity has none).
 */
private class OverlayOwners :
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val registry = SavedStateRegistryController.create(this)
    private val lifecycleRegistry = LifecycleRegistry(this)

    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = registry.savedStateRegistry

    fun attach() {
        registry.performAttach()
        registry.performRestore(null)
        // RESUMED comes from ZerythControlsOverlay.resume() once the view is
        // attached; the composition itself is only created on attach.
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun resume() {
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun pause() {
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun detach() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/** The active ZL2 control layout, drawn over the game. */
@Composable
private fun ZalithControls(onOpenHub: () -> Unit) {
    // Pure gameplay: the same predicate as the engine's custom-token ticking
    // (title closed, Playing, not paused, not in a pad menu). It drives the
    // controls layer's IN_GAME/IN_MENU visibility only - the panel itself
    // stays touchable and every non-control touch is replayed to the engine.
    var playing by remember { mutableStateOf(StarlingActivity.isZerythPlaying()) }
    LaunchedEffect(Unit) {
        var ticks = 0
        while (true) {
            playing = StarlingActivity.isZerythPlaying()
            if (ticks++ % 4 == 0) {
                Log.i("ZerythControls", "poll playing=$playing")
            }
            delay(250)
        }
    }
    val occupiedPointers = remember { mutableStateSetOf<PointerId>() }
    val moveOnlyPointers = remember { mutableStateSetOf<PointerId>() }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                fun forward(change: PointerInputChange, action: Int) {
                    val width = size.width
                    val height = size.height
                    if (width > 0 && height > 0) {
                        StarlingActivity.sendTouchEvent(
                            action,
                            change.id.value.toInt(),
                            change.position.x / width,
                            change.position.y / height
                        )
                    }
                }
                awaitPointerEventScope {
                    // Pointers whose down was not taken by a ZL2 control are
                    // replayed in full; controls that consume the event opt
                    // out, the rest keeps flowing to the engine.
                    val tracked = mutableSetOf<PointerId>()
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        event.changes.forEach { change ->
                            if (change.changedToDown()) {
                                val occupied = occupiedPointers.contains(change.id)
                                    && !moveOnlyPointers.contains(change.id)
                                if (!change.isConsumed && !occupied) {
                                    tracked.add(change.id)
                                    forward(change, StarlingActivity.TOUCH_ACTION_DOWN)
                                }
                                return@forEach
                            }
                            if (change.id !in tracked) return@forEach
                            if (!change.pressed) {
                                forward(change, StarlingActivity.TOUCH_ACTION_UP)
                                tracked.remove(change.id)
                                return@forEach
                            }
                            if (change.positionChanged()) {
                                forward(change, StarlingActivity.TOUCH_ACTION_MOVE)
                            }
                        }
                    }
                }
            }
    ) {
        val density = LocalDensity.current
        val screenWidth = with(density) { maxWidth.toPx() }
        val screenHeight = with(density) { maxHeight.toPx() }
        ZalithControlsLayer(
            occupiedPointers = occupiedPointers,
            moveOnlyPointers = moveOnlyPointers,
            isCursorGrabbing = playing
        )
        HubButton(
            onOpenHub = onOpenHub,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
    }
}

/**
 * Draggable hub entry, visible in every state: the engine's own hub button is
 * suppressed while the controls marker is on. A tap opens the hub, a drag
 * moves the button and saves where it was left.
 */
@Composable
private fun HubButton(
    onOpenHub: () -> Unit,
    screenWidth: Float,
    screenHeight: Float
) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences("zeryth_controls", Context.MODE_PRIVATE)
    }
    var offset by remember {
        mutableStateOf(
            Offset(
                prefs.getFloat("hub_x", Float.NaN),
                prefs.getFloat("hub_y", Float.NaN)
            )
        )
    }
    var buttonSize by remember { mutableStateOf(IntSize.Zero) }

    fun clamped(raw: Offset): Offset {
        val maxX = (screenWidth - buttonSize.width).coerceAtLeast(0f)
        val maxY = (screenHeight - buttonSize.height).coerceAtLeast(0f)
        val x = if (raw.x.isNaN()) maxX else raw.x
        val y = if (raw.y.isNaN()) 0f else raw.y
        return Offset(x.coerceIn(0f, maxX), y.coerceIn(0f, maxY))
    }

    val position = clamped(offset)
    Box(
        modifier = Modifier
            .offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
            .onSizeChanged { buttonSize = it }
            .pointerInput(screenWidth, screenHeight) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var moved = 0f
                    val completed = drag(down.id) { change ->
                        val delta = change.positionChange()
                        moved += delta.getDistance()
                        if (moved > viewConfiguration.touchSlop) {
                            val current = clamped(offset)
                            offset = clamped(
                                Offset(current.x + delta.x, current.y + delta.y)
                            )
                            change.consume()
                        }
                    }
                    if (completed && moved <= viewConfiguration.touchSlop) {
                        onOpenHub()
                    } else if (moved > viewConfiguration.touchSlop) {
                        val saved = clamped(offset)
                        prefs.edit()
                            .putFloat("hub_x", saved.x)
                            .putFloat("hub_y", saved.y)
                            .apply()
                    }
                }
            }
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text = "Hub", color = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun ZalithControlsLayer(
    occupiedPointers: MutableSet<PointerId>,
    moveOnlyPointers: MutableSet<PointerId>,
    isCursorGrabbing: Boolean
) {
    Log.i("ZerythControls", "composing (playing=$isCursorGrabbing)")
    val layoutFileName = ControlSettings.controlLayout.getValue()
    val layout = remember(layoutFileName) {
        runCatching {
            val file = File(PathManager.DIR_CONTROL_LAYOUTS, layoutFileName)
            if (!file.isFile) {
                android.util.Log.w("ZerythControls", "layout file missing: $layoutFileName")
                return@runCatching null
            }
            val observable = ObservableControlLayout(loadLayoutFromFile(file))
            val layers = observable.layers.value
            val widgetCount = layers.sumOf { layer ->
                layer.normalButtons.value.size +
                    layer.textBoxes.value.size +
                    layer.joystickButtons.value.size
            }
            android.util.Log.i(
                "ZerythControls",
                "layout loaded: ${file.name} layers=${layers.size} widgets=$widgetCount"
            )
            observable
        }.onFailure {
            android.util.Log.w("ZerythControls", "layout load failed: ${it.message}")
        }.getOrNull()
    }
    if (layout == null) {
        // Sanity marker: proves the overlay composes (layout missing/empty).
        Box(
            modifier = Modifier
                .padding(12.dp)
                .size(48.dp)
                .background(androidx.compose.ui.graphics.Color.Magenta)
        ) {
            Text(text = "ZL")
        }
        return
    }
    ControlBoxLayout(
        modifier = Modifier.fillMaxSize(),
        observedLayout = layout,
        eventHandler = EventHandler { event, pressed -> dispatchControlEvent(event, pressed) },
        checkOccupiedPointers = { occupiedPointers.contains(it) },
        markPointerAsMoveOnly = { moveOnlyPointers.add(it) },
        onOccupiedPointer = { occupiedPointers.add(it) },
        onReleasePointer = {
            occupiedPointers.remove(it)
            moveOnlyPointers.remove(it)
        },
        // GameScreen semantics (`isGrabbing = cursorMode == CURSOR_DISABLED`):
        // IN_GAME widgets show only in pure gameplay, IN_MENU ones in every
        // engine menu. The panel's touches are all touch input, so no layer is
        // hidden for mouse/gamepad use (GameScreen's onTouch sets None too).
        isCursorGrabbing = isCursorGrabbing,
        hideLayerWhen = HideLayerWhen.None,
        isDark = isLauncherInDarkTheme()
    ) { }
}

/** ZL2 control event -> engine token (held while the control is pressed). */
private fun dispatchControlEvent(event: ClickEvent, pressed: Boolean) {
    // Layouts put engine keys in either slot: the default PRI/SEC are
    // launcher_event entries whose key is GLFW_MOUSE_BUTTON_*. Map any GLFW
    // name first, whatever the event type says, so mouse buttons reach the
    // engine's android_custom_mouse path.
    glfwToken(event.key)?.let { token ->
        StarlingActivity.sendCustomInputState(token, pressed)
        return
    }
    when (event.type) {
        ClickEvent.Type.LauncherEvent -> when (event.key) {
            "launcher.event.switch_menu" ->
                StarlingActivity.sendCustomInputState("key.keyboard.escape", pressed)

            "launcher.event.scroll_up", "launcher.event.scroll_up.single" ->
                if (pressed) StarlingActivity.sendCustomInput("mouse.scroll.up")

            "launcher.event.scroll_down", "launcher.event.scroll_down.single" ->
                if (pressed) StarlingActivity.sendCustomInput("mouse.scroll.down")

            else -> {}
        }

        else -> {}
    }
}

/** GLFW event name (ZL2 layout key) -> the engine's vanilla-style token. */
private fun glfwToken(name: String): String? {
    when (name) {
        "GLFW_MOUSE_BUTTON_LEFT" -> return "key.mouse.left"
        "GLFW_MOUSE_BUTTON_RIGHT" -> return "key.mouse.right"
        "GLFW_MOUSE_BUTTON_MIDDLE" -> return "key.mouse.middle"
        "GLFW_MOUSE_BUTTON_4" -> return "key.mouse.4"
        "GLFW_MOUSE_BUTTON_5" -> return "key.mouse.5"
        "GLFW_MOUSE_BUTTON_6" -> return "key.mouse.6"
        "GLFW_MOUSE_BUTTON_7" -> return "key.mouse.7"
        "GLFW_MOUSE_BUTTON_8" -> return "key.mouse.8"
    }
    if (!name.startsWith("GLFW_KEY_")) return null
    val key = name.removePrefix("GLFW_KEY_")
    if (key.length == 1 && key[0].isLetterOrDigit()) {
        return "key.keyboard." + key.lowercase()
    }
    val special = when (key) {
        "SPACE" -> "space"; "APOSTROPHE" -> "apostrophe"; "COMMA" -> "comma"
        "MINUS" -> "minus"; "PERIOD" -> "period"; "SLASH" -> "slash"
        "SEMICOLON" -> "semicolon"; "EQUAL" -> "equal"
        "LEFT_BRACKET" -> "left.bracket"; "RIGHT_BRACKET" -> "right.bracket"
        "BACKSLASH" -> "backslash"; "GRAVE_ACCENT" -> "grave.accent"
        "ESCAPE" -> "escape"; "ENTER" -> "enter"; "TAB" -> "tab"
        "BACKSPACE" -> "backspace"; "INSERT" -> "insert"; "DELETE" -> "delete"
        "RIGHT" -> "right"; "LEFT" -> "left"; "DOWN" -> "down"; "UP" -> "up"
        "PAGE_UP" -> "page.up"; "PAGE_DOWN" -> "page.down"
        "HOME" -> "home"; "END" -> "end"; "CAPS_LOCK" -> "caps.lock"
        "SCROLL_LOCK" -> "scroll.lock"; "NUM_LOCK" -> "num.lock"
        "PRINT_SCREEN" -> "print.screen"; "PAUSE" -> "pause"
        "LEFT_SHIFT" -> "left.shift"; "LEFT_CONTROL" -> "left.control"
        "LEFT_ALT" -> "left.alt"; "LEFT_SUPER" -> "left.win"
        "RIGHT_SHIFT" -> "right.shift"; "RIGHT_CONTROL" -> "right.control"
        "RIGHT_ALT" -> "right.alt"; "RIGHT_SUPER" -> "right.win"
        "MENU" -> "menu"
        "KP_0" -> "keypad.0"; "KP_1" -> "keypad.1"; "KP_2" -> "keypad.2"
        "KP_3" -> "keypad.3"; "KP_4" -> "keypad.4"; "KP_5" -> "keypad.5"
        "KP_6" -> "keypad.6"; "KP_7" -> "keypad.7"; "KP_8" -> "keypad.8"
        "KP_9" -> "keypad.9"; "KP_DECIMAL" -> "keypad.period"
        "KP_DIVIDE" -> "keypad.divide"; "KP_MULTIPLY" -> "keypad.multiply"
        "KP_SUBTRACT" -> "keypad.subtract"; "KP_ADD" -> "keypad.add"
        "KP_ENTER" -> "keypad.enter"; "KP_EQUAL" -> "keypad.equal"
        else -> if (key.startsWith("F") && key.drop(1).toIntOrNull() in 1..25) {
            "f" + key.drop(1)
        } else {
            null
        }
    }
    return special?.let { "key.keyboard.$it" }
}
