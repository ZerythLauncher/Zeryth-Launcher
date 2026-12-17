package io.github.juanluci.starling

import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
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
        if (host != null) return
        val newOwners = OverlayOwners().apply { attach() }
        val view = ComposeView(activity).apply {
            // The lifecycle is driven manually by onResume/onPause, so
            // disposal must follow view detachment, not lifecycle end.
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnDetachedFromWindow
            )
            setContent {
                ZalithLauncherTheme {
                    ZalithControls()
                }
            }
        }
        // The owners must be on the view before it is added: ComposeView reads
        // them in onAttachedToWindow, where it creates the composition.
        view.setViewTreeLifecycleOwner(newOwners)
        view.setViewTreeViewModelStoreOwner(newOwners)
        view.setViewTreeSavedStateRegistryOwner(newOwners)
        try {
            // No measure/layout here: onResume runs before the decor is added
            // to the window on first launch (ActivityThread.handleResumeActivity),
            // and ComposeView's windowRecomposer requires isAttachedToWindow.
            // addContentView requests layout; ViewRootImpl measures the
            // MATCH_PARENT child once the decor is attached.
            activity.addContentView(
                view,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        } catch (t: Throwable) {
            Log.e("ZerythControls", "addContentView failed", t)
            (view.parent as? ViewGroup)?.removeView(view)
            newOwners.detach()
            return
        }
        host = view
        owners = newOwners
        Log.i(
            "ZerythControls",
            "added: attached=${view.isAttachedToWindow} parent=${view.parent != null}"
        )
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                Log.i("ZerythControls", "attached: parent=${v.parent != null} size=${v.width}x${v.height}")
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
        if (view.isAttachedToWindow) {
            Log.i("ZerythControls", "attached added: parent=${view.parent != null} size=${view.width}x${view.height}")
        }
    }

    private fun removeHost() {
        wantResumed = false
        host?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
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
        owners?.pause()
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
private fun ZalithControls() {
    // Touches belong to the engine's own screens (pause, inventory, title)
    // whenever one is open; only active gameplay gets the overlay.
    var playing by remember { mutableStateOf(StarlingActivity.isZerythPlaying()) }
    LaunchedEffect(Unit) {
        var ticks = 0
        while (true) {
            playing = StarlingActivity.isZerythPlaying()
            if (ticks++ % 4 == 0) {
                android.util.Log.i("ZerythControls", "poll playing=$playing")
            }
            delay(250)
        }
    }
    if (!playing) return
    android.util.Log.i("ZerythControls", "composing (playing)")
    val layoutFileName = ControlSettings.controlLayout.getValue()
    val layout = remember(layoutFileName) {
        runCatching {
            val file = File(PathManager.DIR_CONTROL_LAYOUTS, layoutFileName)
            if (file.isFile) ObservableControlLayout(loadLayoutFromFile(file)) else null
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
    val occupiedPointers = remember { mutableStateSetOf<PointerId>() }
    val moveOnlyPointers = remember { mutableStateSetOf<PointerId>() }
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
        isCursorGrabbing = false,
        isDark = isLauncherInDarkTheme()
    ) { }
}

/** ZL2 control event -> engine token (held while the control is pressed). */
private fun dispatchControlEvent(event: ClickEvent, pressed: Boolean) {
    when (event.type) {
        ClickEvent.Type.Key -> glfwToken(event.key)?.let {
            StarlingActivity.sendCustomInputState(it, pressed)
        }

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
