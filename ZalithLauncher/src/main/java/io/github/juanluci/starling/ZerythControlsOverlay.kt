package io.github.juanluci.starling

import android.zeryth.launcher.bridge.CURSOR_DISABLED
import android.zeryth.launcher.bridge.CURSOR_ENABLED
import android.zeryth.launcher.bridge.CursorShape
import android.zeryth.launcher.bridge.ZLBridgeStates
import android.zeryth.launcher.setting.GameUiSettings
import android.zeryth.launcher.setting.enums.GestureActionType
import android.zeryth.launcher.setting.enums.MouseControlMode
import android.zeryth.launcher.setting.enums.toAction
import android.zeryth.launcher.ui.components.MenuState
import android.zeryth.launcher.ui.components.RecorderCountdownOverlay
import android.zeryth.launcher.ui.control.mouse.SwitchableMouseLayout
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_SWITCH_IME
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_TOGGLE_GUI
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_TOGGLE_MOUSE_MODE
import android.zeryth.launcher.ui.screens.content.versions.RustHubContent
import android.zeryth.launcher.ui.screens.game.elements.DraggableGameBall
import android.zeryth.launcher.ui.toAndroidString
import androidx.compose.runtime.rememberUpdatedState
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.movtery.layer_controller.data.HideLayerWhen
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
import com.movtery.inputmap.keycodes.LwjglGlfwKeycode
import com.movtery.layer_controller.ControlBoxLayout
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.event.EventHandler
import com.movtery.layer_controller.observable.ObservableControlLayout
import android.zeryth.launcher.R
import android.zeryth.launcher.context.GlobalContext
import android.zeryth.launcher.context.readRawContent
import android.zeryth.launcher.game.control.ControlLayoutResolver
import android.zeryth.launcher.game.control.LayoutSource
import android.zeryth.launcher.game.control.ControlManager
import android.zeryth.launcher.game.control.BUILTIN_CONTROL_FILENAME
import android.zeryth.launcher.game.control.LayoutRequest
import android.zeryth.launcher.game.control.legacy.BUILTIN_LEGACY_FILENAME
import android.zeryth.launcher.game.control.legacy.LegacyControlConverter
import android.zeryth.launcher.game.control.legacy.LegacyControlManager
import android.zeryth.launcher.game.recorder.GameRecorder
import android.zeryth.launcher.game.recorder.RecorderAudioMode
import android.zeryth.launcher.game.recorder.RecorderSettings
import android.zeryth.launcher.game.recorder.RecorderStartPhase
import android.zeryth.launcher.game.recorder.RecordingState
import android.zeryth.launcher.game.recorder.RustRecorderHost
import android.zeryth.launcher.game.engine.EngineBridge
import android.zeryth.launcher.game.engine.EngineBridgeHost
import android.zeryth.launcher.engine.HorizonActivity
import android.app.Activity
import android.zeryth.launcher.game.rustengine.RustEngineLauncher
import android.zeryth.launcher.game.version.installed.VersionConfig
import android.zeryth.launcher.game.version.installed.getZalithVersionPath
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.setting.ControlSettings
import android.zeryth.launcher.setting.enums.isLauncherInDarkTheme
import android.zeryth.launcher.ui.theme.ZalithLauncherTheme
import java.io.File

/**
 * Zeryth controls overlay (method B): ZL2's own control layout hosted as an
 * Android view above the game surface in the :game process. Button events go
 * to the engine as held tokens through [EngineBridgeHost.active.sendCustomInputState];
 * the engine keeps look gestures and menus (its own touch controls are
 * suppressed while the `zeryth-controls.json` marker exists).
 */
class ZerythControlsOverlay(private val activity: Activity) {

    /**
     * Whether the IME is up: StarlingActivity's field/height/keyboard state,
     * HorizonActivity's imeHeight/softKeyboardWanted (the hosting activity
     * provides its equivalent; C4 widened the parameter from StarlingActivity).
     */
    private fun isImeVisible(): Boolean = when (val host = activity) {
        is StarlingActivity -> host.isImeVisible()
        is HorizonActivity -> host.isImeVisible()
        else -> false
    }

    // Zeryth H10b: the recorder is hosted by both engines' activities through
    // EngineBridgeHost.active (StarlingBridge -> StarlingActivity,
    // HorizonBridge -> HorizonActivity); RustRecorderHost is activity-generic.

    private var host: ComposeView? = null
    private var owners: OverlayOwners? = null
    /** The panel window's params, for the IME touchability toggle. */
    private var windowParams: WindowManager.LayoutParams? = null
    /** A panel add is posted but not done yet (the decor has no window token). */
    private var pendingAdd = false
    private var pendingRunnable: Runnable? = null
    /** The activity wants the overlay resumed; applied once the view is attached. */
    private var wantResumed = false
    /** The routed game home, for the hub's settings files. */
    private var gameHome: File? = null
    /** The version folder, for the per-version control layout override. */
    private var versionDir by mutableStateOf<File?>(null)
    /** Bumped when control-layout settings change, to reload the layer. */
    private var layoutRevision by mutableIntStateOf(0)
    /** ZL1 GUI toggle: when true, control layers except the special one are hidden. */
    private var guiHidden by mutableStateOf(false)
    /** Whether the in-panel hub is open (outside Compose so Back can close it). */
    private var hubOpen by mutableStateOf(false)
    /** Zeryth H10b: the ZL2 layout file the overlay last resolved (for the Kotlin ZL2 editor). */
    @Volatile
    var lastLayoutFile: File? = null
        private set
    /** The ZL2 scheme is active (`zeryth-controls.json`): its layer + mouse only then. */
    private var zerythEnabled by mutableStateOf(false)

    val isHubOpen: Boolean get() = hubOpen

    /** Whether the fullscreen panel window is currently added. */
    val panelAttached: Boolean get() = host != null

    /** Whether the added panel window accepts touches (no FLAG_NOT_TOUCHABLE). */
    val panelTouchable: Boolean
        get() = host != null &&
            (windowParams?.flags?.and(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0)

    fun closeHub() {
        hubOpen = false
        layoutRevision++
    }

    private fun reloadLayout() {
        layoutRevision++
    }

    /** Marker the engine and the hub share (`zeryth-controls.json`). */
    companion object {
        const val MARKER = "zeryth-controls.json"

        fun enabled(gameHome: File?): Boolean =
            gameHome != null && File(gameHome, MARKER).isFile
    }

    /** Shows or removes the overlay to match `show`, on the UI thread. */
    fun sync(show: Boolean, routedGameHome: File? = null) {
        gameHome = routedGameHome
        // ZL1 re-shows the controls whenever the layout view refreshes; a new
        // panel starts with the GUI visible.
        guiHidden = false
        versionDir = activity.intent
            ?.getStringExtra(RustEngineLauncher.EXTRA_VERSION_DIR)
            ?.takeIf { it.isNotEmpty() }
            ?.let { File(it) }
        updateZerythEnabled(enabled(routedGameHome))
        if (!show) {
            removeHost()
            return
        }
        // The overlay resolves layouts from the :game process: make sure the
        // bundled defaults exist there before the resolver looks for them.
        seedBuiltIns()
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
                        gameHome = gameHome,
                        versionDir = versionDir,
                        layoutRevision = layoutRevision,
                        guiHidden = guiHidden,
                        hubOpen = hubOpen,
                        zerythEnabled = zerythEnabled,
                        onSchemePolled = { handleSchemePolled(it) },
                        onLayoutFile = { lastLayoutFile = it },
                        onLayoutChanged = { reloadLayout() },
                        onToggleGui = { guiHidden = !guiHidden },
                        onToggleHub = { hubOpen = !hubOpen },
                        onCloseHub = {
                            hubOpen = false
                            reloadLayout()
                        },
                        onCustomize = {
                            try {
                                EngineBridgeHost.active.requestHubEditor()
                            } catch (t: Throwable) {
                                Log.w("ZerythControls", "hub editor failed: ${t.message}")
                            }
                            hubOpen = false
                        },
                        // Qualified: apply's ComposeView receiver is in scope.
                        onSchemeChanged = { scheme ->
                            this@ZerythControlsOverlay.handleSchemeChanged(scheme)
                        },
                        onForceClose = { this@ZerythControlsOverlay.handleForceClose() },
                        onRecorderStart = {
                            EngineBridgeHost.active.startRustRecorder()
                        },
                        onRecorderPause = {
                            EngineBridgeHost.active.pauseRustRecorder()
                        },
                        onRecorderResume = {
                            EngineBridgeHost.active.resumeRustRecorder()
                        },
                        onRecorderStop = {
                            EngineBridgeHost.active.stopRustRecorder()
                        },
                        onRecorderOpenRecordings = {
                            EngineBridgeHost.active.openRustRecordings()
                        },
                        onRecorderCountdownCancel = {
                            EngineBridgeHost.active.cancelRustRecorderStart()
                        },
                        onSubmitError = { message ->
                            val text = message.message.toAndroidString(activity)
                            android.widget.Toast
                                .makeText(activity, text, android.widget.Toast.LENGTH_LONG)
                                .show()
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

    /** Seeds the bundled ZL2/ZL1 defaults; failures leave the resolver's other fallbacks. */
    private fun seedBuiltIns() {
        runCatching { ControlManager.seedBuiltInControlLayout(activity.applicationContext) }
            .onFailure { Log.w("ZerythControls", "seed ZL2 builtin failed: ${it.message}") }
        runCatching { LegacyControlManager.seedBuiltInLayout() }
            .onFailure { Log.w("ZerythControls", "seed ZL1 builtin failed: ${it.message}") }
    }

    /**
     * The panel is a sub-window of the activity's window, so its token only
     * exists once the decor is attached. onResume runs before that on first
     * launch (ActivityThread.handleResumeActivity), so wait for the token.
     */
    private fun scheduleAdd(view: ComposeView, newOwners: OverlayOwners) {
        val decor = activity.window.decorView
        var imeWaited = false
        val attempt = object : Runnable {
            override fun run() {
                // Cancelled by removeHost/pause: stop retrying.
                if (!pendingAdd) return
                if (decor.windowToken == null) {
                    Log.w("ZerythControls", "decor not attached yet; reposting panel add")
                    decor.postDelayed(this, 16)
                    return
                }
                // The IME hides over ~200-300 ms; keep waiting instead of
                // refusing the add permanently (the panel used to stay gone).
                if (isImeVisible()) {
                    if (!imeWaited) {
                        Log.i("ZerythControls", "panel add waiting for IME to hide")
                        imeWaited = true
                    }
                    decor.postDelayed(this, 100)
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
        // The posted attempt loop guarantees the IME is gone before this runs.
        // Always touchable while present: every touch is either a ZL2 control
        // or is replayed to the engine as a synthetic touch. The panel is
        // removed on pause, so it never sits over the hub activity.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                // A panel added while a field/IME is already up must not
                // take touches from the keyboard either.
                or (if (isImeVisible()) {
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    0
                }),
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
        windowParams = params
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

    /**
     * Switching to MCPE inside the panel hub: the engine re-enables its own
     * controls from the marker every frame, so drop the panel instead of
     * drawing both control sets, and reload the touch settings.
     */
    private fun handleSchemeChanged(scheme: String) {
        updateZerythEnabled(scheme != "mcpe")
        reloadLayout()
        // The engine re-reads the marker every frame; reload the touch
        // settings so MCPE controls reflect sunrise-touch.json right away.
        EngineBridgeHost.active.requestTouchReload()
    }

    /** The marker changed outside the hub (launcher settings, hub activity). */
    private fun handleSchemePolled(enabledNow: Boolean) {
        if (zerythEnabled != enabledNow) {
            Log.i("ZerythControls", "scheme changed externally: zeryth=$enabledNow")
            updateZerythEnabled(enabledNow)
            EngineBridgeHost.active.requestTouchReload()
        }
    }

    /**
     * ZL2 -> MCPE just hides the layer; MCPE -> ZL2 rebuilds the panel so
     * every remember and coroutine starts from the first-launch state
     * (stale pointer/touch state after a round trip is otherwise invisible).
     * The in-panel hub closes on that switch; the ball position persists.
     */
    private fun updateZerythEnabled(enabled: Boolean) {
        val was = zerythEnabled
        if (was == enabled) return
        zerythEnabled = enabled
        Log.i("ZerythControls", "scheme zeryth=$enabled (was $was)")
        if (!was && enabled && host != null) {
            activity.window.decorView.post {
                if (!zerythEnabled || host == null) return@post
                Log.i("ZerythControls", "scheme ZL2: recreating panel")
                hubOpen = false
                removeHost()
                sync(true, gameHome)
            }
        }
    }

    /**
     * While the Android keyboard is visible the fullscreen panel must be
     * NOT_TOUCHABLE, or it shadows the keyboard's touch region and keys look
     * dead. Called from the activity's IME insets callback.
     */
    fun setImeVisible(visible: Boolean) {
        val view = host ?: return
        val params = windowParams ?: return
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            view.post { setImeVisible(visible) }
            return
        }
        val flags = params.flags
        val next = if (visible) {
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (next == flags) return
        params.flags = next
        try {
            activity.windowManager.updateViewLayout(view, params)
        } catch (t: Throwable) {
            Log.w("ZerythControls", "IME touchability update failed: ${t.message}")
            return
        }
        Log.i("ZerythControls", "ime visible=$visible panel touchable=${!visible}")
    }

    /** Force Close from the panel: finish the game activity (it returns to the launcher). */
    private fun handleForceClose() {
        activity.finish()
    }

    /**
     * An engine text field owns the screen while it is open: the panel window
     * is removed entirely (stock Starling has no panel), and re-added when the
     * field closes. Ball position and hub state are kept in settings/fields.
     */
    fun setImeFieldOpen(open: Boolean) {
        if (open) {
            removeHost()
        } else if (gameHome != null && !activity.isFinishing) {
            sync(true, gameHome)
        }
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
        windowParams = null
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
        // Settings may have changed while the game was in the background:
        // refresh the in-process caches, then reload the layout.
        ControlSettings.reloadAll()
        reloadLayout()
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
private fun ZalithControls(
    gameHome: File?,
    versionDir: File?,
    layoutRevision: Int,
    guiHidden: Boolean,
    hubOpen: Boolean,
    zerythEnabled: Boolean,
    onSchemePolled: (Boolean) -> Unit,
    onLayoutFile: (File?) -> Unit,
    onLayoutChanged: () -> Unit,
    onToggleGui: () -> Unit,
    onToggleHub: () -> Unit,
    onCloseHub: () -> Unit,
    onCustomize: () -> Unit,
    onSchemeChanged: (String) -> Unit,
    onForceClose: () -> Unit,
    onRecorderStart: () -> Unit,
    onRecorderPause: () -> Unit,
    onRecorderResume: () -> Unit,
    onRecorderStop: () -> Unit,
    onRecorderOpenRecordings: () -> Unit,
    onRecorderCountdownCancel: () -> Unit,
    onSubmitError: (android.zeryth.launcher.viewmodel.ErrorViewModel.ThrowableMessage) -> Unit
) {
    // Pure gameplay: the same predicate as the engine's custom-token ticking
    // (title closed, Playing, not paused, not in a pad menu). It drives the
    // controls layer's IN_GAME/IN_MENU visibility only - the panel itself
    // stays touchable and every non-control touch is replayed to the engine.
    var playing by remember { mutableStateOf(EngineBridgeHost.active.isZerythPlaying()) }
    val currentVersionDir by rememberUpdatedState(versionDir)
    val currentOnLayoutChanged by rememberUpdatedState(onLayoutChanged)
    LaunchedEffect(Unit) {
        var ticks = 0
        var lastLayoutStamp: String? = null
        while (true) {
            playing = EngineBridgeHost.active.isZerythPlaying()
            if (ticks % 4 == 0) {
                Log.i("ZerythControls", "poll playing=$playing")
                // The marker can change outside this hub (launcher settings,
                // the hub activity): follow it while the panel is alive.
                val markerOn = gameHome?.let {
                    File(it, ZerythControlsOverlay.MARKER).isFile
                } == true
                onSchemePolled(markerOn)
                // Layout settings can also change in the launcher process while
                // this panel lives: compare a cheap stamp and reload on change.
                val stamp = withContext(Dispatchers.IO) { layoutStamp(currentVersionDir) }
                if (stamp != null) {
                    if (lastLayoutStamp == null) {
                        lastLayoutStamp = stamp
                    } else if (stamp != lastLayoutStamp) {
                        lastLayoutStamp = stamp
                        Log.i("ZerythControls", "layout settings changed; reloading")
                        currentOnLayoutChanged()
                    }
                }
            }
            ticks++
            delay(250)
        }
    }
    // Live cursor shape from the Rust engine: the same cursor icons the Java
    // instance selects through its GLFW cursor callback (hand over buttons,
    // I-beam over text fields, resize arrows over sliders, etc.).
    LaunchedEffect(Unit) {
        var lastShape = -1
        while (true) {
            val shape = EngineBridgeHost.active.getZerythCursorShape()
            if (shape != lastShape) {
                lastShape = shape
                ZLBridgeStates.changeCursorShape(
                    CursorShape.entries.getOrElse(shape) { CursorShape.Arrow }
                )
            }
            delay(16)
        }
    }
    // The engine's own H button is hidden while the ZL2 ball is shown.
    // The @Composable state getter must be read in the composition body, not
    // inside the effect's suspend lambda.
    val showBall = GameUiSettings.showMenuBall.state
    LaunchedEffect(showBall) {
        EngineBridgeHost.active.setZerythBallVisible(showBall)
    }
    val currentHubOpen by rememberUpdatedState(hubOpen)
    val currentPlaying by rememberUpdatedState(playing)
    val currentZerythEnabled by rememberUpdatedState(zerythEnabled)
    val clickMode = ControlSettings.mouseControlMode.state == MouseControlMode.CLICK
    val currentClickMode by rememberUpdatedState(clickMode)
    val hideMouse = ControlSettings.hideMouse.state
    val currentHideMouse by rememberUpdatedState(hideMouse)
    val showFps = GameUiSettings.showFPS.state
    // Recorder UI state: the ball's control strip follows the session state
    // and the full-screen countdown follows the host start phase (same UX as
    // the Java GameScreen flow).
    val recorderState by GameRecorder.state.collectAsState()
    val recorderPhase by RustRecorderHost.phase.collectAsState()
    var fps by remember { mutableStateOf<Int?>(null) }
    var fpsHistory by remember { mutableStateOf<List<Int>>(emptyList()) }
    // Vanilla only captures FPS while the display is on (GameScreen's
    // DisposableEffect(showFps)); toggling it back on restarts live.
    LaunchedEffect(showFps) {
        if (!showFps) {
            fps = null
            return@LaunchedEffect
        }
        fpsHistory = emptyList()
        while (true) {
            EngineBridgeHost.active.getZerythFps()?.let { value ->
                fps = value
                fpsHistory = (fpsHistory + value).takeLast(15)
            }
            delay(1000)
        }
    }
    val occupiedPointers = remember { mutableStateSetOf<PointerId>() }
    val moveOnlyPointers = remember { mutableStateSetOf<PointerId>() }
    // The pointer the visible mouse layer owns (shared with the Initial-pass
    // second-finger guard below).
    val cursorPointer = remember { mutableStateOf<PointerId?>(null) }
    // The mouse layer leaves composition when MCPE is selected; drop any
    // pointer bookkeeping it left so the next ZL2 session starts clean.
    LaunchedEffect(zerythEnabled) {
        if (!zerythEnabled) {
            occupiedPointers.clear()
            moveOnlyPointers.clear()
        }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                fun forwardAt(id: PointerId, action: Int, position: Offset) {
                    val width = size.width
                    val height = size.height
                    if (width > 0 && height > 0) {
                        EngineBridgeHost.active.sendTouchEvent(
                            action,
                            id.value.toInt(),
                            position.x / width,
                            position.y / height
                        )
                    }
                }
                awaitPointerEventScope {
                    // Pointers whose down was not taken by a ZL2 control are
                    // replayed in full; controls that consume the event opt
                    // out, the rest keeps flowing to the engine. The last
                    // position is kept so a scheme switch can release them.
                    val tracked = mutableMapOf<PointerId, Offset>()
                    // Pointers the mouse layer owns: a quick release still
                    // replays one started touch (hotbar select), exactly once.
                    val tapCandidates = mutableMapOf<PointerId, Triple<Offset, Long, Boolean>>()
                    var wasZerythEnabled = currentZerythEnabled
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        if (wasZerythEnabled && !currentZerythEnabled) {
                            // ZL2 -> MCPE: release the replayed pointers once,
                            // then keep forwarding MCPE touches normally.
                            tracked.forEach { (id, position) ->
                                forwardAt(id, EngineBridge.TOUCH_ACTION_UP, position)
                            }
                            tracked.clear()
                        }
                        wasZerythEnabled = currentZerythEnabled
                        event.changes.forEach { change ->
                            if (currentHubOpen) {
                                // The hub owns input: finish any replayed
                                // pointer and forward nothing under it.
                                tapCandidates.clear()
                                if (tracked.remove(change.id) != null) {
                                    forwardAt(
                                        change.id,
                                        EngineBridge.TOUCH_ACTION_UP,
                                        change.position
                                    )
                                }
                                return@forEach
                            }
                            if (change.changedToDown()) {
                                // While the ZL2 mouse layer is hosted (any
                                // cursor mode, hub closed) pointers it owns -
                                // occupied or marked move-only - are handled by
                                // its own callbacks, never replayed here.
                                val mouseOwned = currentZerythEnabled && !currentHubOpen &&
                                    (occupiedPointers.contains(change.id)
                                        // Tap mode is MCPE-like: move-only fingers
                                        // are replayed (the mouse layer only
                                        // follows them with the cursor).
                                        || (moveOnlyPointers.contains(change.id)
                                            && !currentClickMode))
                                if (!change.isConsumed && !mouseOwned) {
                                    tracked[change.id] = change.position
                                    forwardAt(
                                        change.id,
                                        EngineBridge.TOUCH_ACTION_DOWN,
                                        change.position
                                    )
                                } else if (currentPlaying && currentZerythEnabled
                                    && !currentHubOpen && !change.isConsumed
                                ) {
                                    // The mouse layer owns it; a quick release
                                    // still replays one started touch (hotbar
                                    // select), exactly once.
                                    tapCandidates[change.id] = Triple(
                                        change.position,
                                        change.uptimeMillis,
                                        false
                                    )
                                }
                                return@forEach
                            }
                            val candidate = tapCandidates[change.id]
                            if (candidate != null) {
                                if (!change.pressed) {
                                    tapCandidates.remove(change.id)
                                    // Exactly one activation: when gestures are on
                                    // and the captured tap is a right button,
                                    // onCapturedTap delivers it; the observer must
                                    // not also replay a left tap.
                                    val capturedRight =
                                        ControlSettings.gestureControl.flow.value &&
                                            ControlSettings.gestureTapMouseAction.flow.value ==
                                            GestureActionType.MOUSE_RIGHT
                                    if (!capturedRight && !candidate.third
                                        && change.uptimeMillis - candidate.second <= 250L
                                    ) {
                                        sendSyntheticTap(
                                            candidate.first,
                                            IntSize(size.width, size.height)
                                        )
                                    }
                                } else if ((change.position - candidate.first)
                                        .getDistance() > viewConfiguration.touchSlop
                                ) {
                                    tapCandidates[change.id] =
                                        Triple(candidate.first, candidate.second, true)
                                }
                                return@forEach
                            }
                            if (!tracked.containsKey(change.id)) return@forEach
                            if (!change.pressed) {
                                forwardAt(
                                    change.id,
                                    EngineBridge.TOUCH_ACTION_UP,
                                    change.position
                                )
                                tracked.remove(change.id)
                                return@forEach
                            }
                            tracked[change.id] = change.position
                            if (change.positionChanged()) {
                                forwardAt(
                                    change.id,
                                    EngineBridge.TOUCH_ACTION_MOVE,
                                    change.position
                                )
                            }
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    // While the visible mouse layer holds a cursor finger, a
                    // second finger is reserved for the two-finger scroll
                    // gesture: mark it occupied at the Initial pass (before
                    // ControlBoxLayout hit-tests) without consuming it, so the
                    // mouse layer still sees it.
                    val secondFingers = mutableSetOf<PointerId>()
                    val clickFingers = mutableSetOf<PointerId>()
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (currentPlaying || currentHubOpen) {
                            secondFingers.forEach { occupiedPointers.remove(it) }
                            secondFingers.clear()
                            clickFingers.forEach { moveOnlyPointers.remove(it) }
                            clickFingers.clear()
                            continue
                        }
                        event.changes.forEach { change ->
                            if (currentClickMode && !currentHideMouse) {
                                // Tap mode is MCPE-like: keep the finger a
                                // plain touch (the observer replays it) while
                                // the mouse layer follows it with the cursor.
                                // With the virtual mouse hidden there is no
                                // mouse layer to follow it, so leave the touch
                                // alone (it is replayed directly).
                                if (change.changedToDown()) {
                                    clickFingers.add(change.id)
                                    moveOnlyPointers.add(change.id)
                                } else if (!change.pressed && clickFingers.remove(change.id)) {
                                    moveOnlyPointers.remove(change.id)
                                }
                            } else if (cursorPointer.value != null) {
                                if (change.changedToDown()) {
                                    val primary = cursorPointer.value
                                    if (primary != null && change.id != primary) {
                                        secondFingers.add(change.id)
                                        occupiedPointers.add(change.id)
                                    }
                                } else if (!change.pressed && secondFingers.remove(change.id)) {
                                    occupiedPointers.remove(change.id)
                                }
                            }
                        }
                    }
                }
            }
    ) {
        val density = LocalDensity.current
        val screenSize = IntSize(
            with(density) { maxWidth.toPx() }.toInt(),
            with(density) { maxHeight.toPx() }.toInt()
        )
        if (zerythEnabled) {
            ZalithControlsLayer(
                occupiedPointers = occupiedPointers,
                moveOnlyPointers = moveOnlyPointers,
                cursorPointer = cursorPointer,
                versionDir = versionDir,
                layoutRevision = layoutRevision,
                guiHidden = guiHidden,
                onToggleGui = onToggleGui,
                isCursorGrabbing = playing && !hubOpen,
                dispatchEvents = !hubOpen,
                hubOpen = hubOpen,
                screenSize = screenSize,
                onLayoutFile = onLayoutFile
            )
        }
        if (gameHome != null) {
            // Always composed while the panel lives (like the vanilla hub in
            // GameScreen) so DualMenuSubscreen can animate SHOW/HIDE and the
            // tab state survives closing.
            RustHubContent(
                gameHome = gameHome,
                onClose = onCloseHub,
                onCustomize = onCustomize,
                submitError = onSubmitError,
                menuState = if (hubOpen) MenuState.SHOW else MenuState.HIDE,
                onSchemeChanged = onSchemeChanged,
                onForceClose = onForceClose,
                recorderAvailable = true,
                onRecorderStart = onRecorderStart,
                onRecorderPause = onRecorderPause,
                onRecorderResume = onRecorderResume,
                onRecorderStop = onRecorderStop,
                onRecorderOpenRecordings = onRecorderOpenRecordings
            )
        }
        if (GameUiSettings.showMenuBall.state) {
            DraggableGameBall(
                position = GameUiSettings.menuBallPos.state,
                onPositionChanged = { GameUiSettings.menuBallPos.updateState(it) },
                onSavePos = { GameUiSettings.menuBallPos.save() },
                gameFps = { if (showFps) fps else null },
                fpsDisplayMode = GameUiSettings.fpsDisplayMode.state,
                fpsHistory = { fpsHistory },
                fpsMax = { fpsHistory.maxOrNull() ?: 0 },
                fpsMin = { fpsHistory.minOrNull() ?: 0 },
                showMemory = GameUiSettings.showMemory.state,
                opened = hubOpen,
                alpha = GameUiSettings.menuBallOpacity.state / 100f,
                consumeBehind = true,
                onClick = onToggleHub,
                recordingState = recorderState,
                // Read fresh on recomposition driven by recorderState, like
                // GameScreen's DraggableGameBall call.
                micAvailable = RecorderSettings.audioMode != RecorderAudioMode.NONE,
                onPauseRecording = onRecorderPause,
                onResumeRecording = onRecorderResume,
                onStopRecording = onRecorderStop,
                onToggleMic = {
                    val current = GameRecorder.state.value
                    if (current is RecordingState.Recording ||
                        current is RecordingState.Paused
                    ) {
                        val micEnabled = when (current) {
                            is RecordingState.Recording -> current.micEnabled
                            is RecordingState.Paused -> current.micEnabled
                            else -> false
                        }
                        GameRecorder.setMicEnabled(!micEnabled)
                    }
                }
            )
        }
        // Recorder countdown mask: drawn above the ball/hub, consumes input
        // while visible; tap cancels (no resources exist yet, same as Java).
        val countdown = recorderPhase as? RecorderStartPhase.Countdown
        if (countdown != null) {
            RecorderCountdownOverlay(
                remaining = countdown.remaining,
                onCancel = onRecorderCountdownCancel
            )
        }
    }
}

@Composable
private fun ZalithControlsLayer(
    occupiedPointers: MutableSet<PointerId>,
    moveOnlyPointers: MutableSet<PointerId>,
    cursorPointer: MutableState<PointerId?>,
    versionDir: File?,
    layoutRevision: Int,
    guiHidden: Boolean,
    onToggleGui: () -> Unit,
    isCursorGrabbing: Boolean,
    dispatchEvents: Boolean,
    hubOpen: Boolean,
    screenSize: IntSize,
    onLayoutFile: (File?) -> Unit
) {
    Log.i("ZerythControls", "composing (playing=$isCursorGrabbing)")
    val density = LocalDensity.current
    val buttonScale = ControlSettings.buttonScale.getValue().toFloat()
    val metrics = remember(screenSize, density.density, buttonScale) {
        LegacyControlConverter.ConversionMetrics(
            screenWidthPx = screenSize.width,
            screenHeightPx = screenSize.height,
            density = density.density,
            buttonScale = buttonScale
        )
    }
    val layout = remember(layoutRevision, metrics, versionDir) {
        runCatching {
            val request = buildLayoutRequest(versionDir)
            val resolved = ControlLayoutResolver.resolve(request, metrics) { message ->
                Log.w("ZerythControls", message)
            } ?: return@runCatching null
            // Zeryth H10b: only ZL2-format files open in the Kotlin ZL2 editor
            // (legacy ZL1 layouts are converted in memory and have no editable file).
            onLayoutFile(
                when (resolved.source) {
                    LayoutSource.LEGACY_ZL1, LayoutSource.BUILTIN_ZL1 -> null
                    else -> resolved.file
                }
            )
            Log.i(
                "ZerythControls",
                "layout source=${resolved.source} file=${resolved.file?.absolutePath ?: "inline"}"
            )
            val observable = ObservableControlLayout(resolved.layout)
            val layers = observable.layers.value
            val widgetCount = layers.sumOf { layer ->
                layer.normalButtons.value.size +
                    layer.textBoxes.value.size +
                    layer.joystickButtons.value.size
            }
            Log.i(
                "ZerythControls",
                "layout loaded: layers=${layers.size} widgets=$widgetCount"
            )
            observable
        }.onFailure {
            Log.w("ZerythControls", "layout load failed: ${it.message}")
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
    // ZL1 GUI toggle: hide every layer except the ones holding the persistent
    // buttons (GUI / virtual mouse), and restore the exact previous state.
    // This mirrors ControlLayout.setControlVisible (Java ZL1), which keeps
    // non-hideable buttons visible and hides the rest.
    val savedLayerHides = remember(layout) { mutableMapOf<String, Boolean>() }
    LaunchedEffect(guiHidden, layout) {
        val layers = layout.layers.value
        if (guiHidden) {
            if (savedLayerHides.isEmpty()) {
                layers.forEach { savedLayerHides[it.uuid] = it.hide }
            }
            val persistentLayers = layers.filter { layer ->
                layer.normalButtons.value.any { widget ->
                    widget.clickEvents.any { it.isOverlayToggleEvent() }
                }
            }.map { it.uuid }.toSet()
            layers.forEach { layer ->
                if (layer.uuid !in persistentLayers) layer.hide = true
            }
        } else {
            layers.forEach { layer ->
                savedLayerHides[layer.uuid]?.let { layer.hide = it }
            }
            savedLayerHides.clear()
        }
    }
    ControlBoxLayout(
        modifier = Modifier.fillMaxSize(),
        observedLayout = layout,
        eventHandler = EventHandler { event, pressed ->
            if (dispatchEvents) dispatchControlEvent(event, pressed, onToggleGui)
        },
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
    ) {
        val slideMode = ControlSettings.mouseControlMode.state == MouseControlMode.SLIDE
        // Zeryth H19: in a menu Tap Control (CLICK) hands the finger to the
        // engine's menu touch pointer (tap clicks on lift, drag scrolls lists,
        // sideways drag drags), so the mouse layer is composed only in
        // gameplay or for Swipe Control (SLIDE unchanged, cursor visible).
        if (isCursorGrabbing || slideMode) {
        // The same mouse/pointer layer GameScreen adds as ControlBoxLayout's
        // trailing content, in menus too (cursor visible) and in gameplay
        // (cursor hidden, captured look/tap). It owns empty-area pointers, so
        // a swipe cannot press the buttons it crosses.
        MouseControlLayout(
            screenSize = screenSize,
            isCursorGrabbing = isCursorGrabbing,
            hubOpen = hubOpen,
            cursorPointer = cursorPointer,
            isMoveOnlyPointer = { moveOnlyPointers.contains(it) },
            onOccupiedPointer = { occupiedPointers.add(it) },
            onReleasePointer = {
                occupiedPointers.remove(it)
                moveOnlyPointers.remove(it)
            }
        )
        }
    }
}

/**
 * The generic mouse layer: SwitchableMouseLayout without the Java-game
 * wrapper. Captured tap/long-press follow the vanilla gesture settings.
 */
@Composable
private fun MouseControlLayout(
    screenSize: IntSize,
    isCursorGrabbing: Boolean,
    hubOpen: Boolean,
    cursorPointer: MutableState<PointerId?>,
    isMoveOnlyPointer: (PointerId) -> Boolean,
    onOccupiedPointer: (PointerId) -> Unit,
    onReleasePointer: (PointerId) -> Unit
) {
    // Vanilla reads these in composition (GameScreen.kt:1116-1118) and gates
    // the gestures on gestureControl at callback time (:1129-1147).
    val capturedSpeedFactor = ControlSettings.mouseCaptureSensitivity.state / 100f
    val tapAction = ControlSettings.gestureTapMouseAction.state.toAction()
    val longPressAction = ControlSettings.gestureLongPressMouseAction.state.toAction()
    val slideMode = ControlSettings.mouseControlMode.state == MouseControlMode.SLIDE
    // Held captured-gesture button (gestureControl only) and held touchpad
    // left button (Swipe Control + Touchpad Mode, independent of gestures).
    val heldToken = remember { mutableStateOf<String?>(null) }
    val visibleLeftHeld = remember { mutableStateOf(false) }

    // A pure cursor move (no button): replays as CursorMoved in the engine so
    // menu buttons highlight on hover as with a desktop mouse.
    fun sendCursorMove(position: Offset) {
        val width = screenSize.width
        val height = screenSize.height
        if (width <= 0 || height <= 0) return
        EngineBridgeHost.active.sendTouchEvent(
            EngineBridge.TOUCH_ACTION_CURSOR_MOVE,
            0,
            position.x / width,
            position.y / height
        )
    }

    fun mouseTokenForAction(action: Int): String? = when (action) {
        LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT.toInt() -> "key.mouse.left"
        LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT.toInt() -> "key.mouse.right"
        LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_MIDDLE.toInt() -> "key.mouse.middle"
        else -> null
    }

    fun holdToken(action: Int) {
        if (!ControlSettings.gestureControl.flow.value) return
        val token = mouseTokenForAction(action) ?: return
        releaseToken()
        heldToken.value = token
        EngineBridgeHost.active.sendCustomInputState(token, true)
    }

    fun releaseToken() {
        heldToken.value?.let {
            EngineBridgeHost.active.sendCustomInputState(it, false)
            heldToken.value = null
        }
    }

    // Java GameScreen's visible onLongPress always holds the left button,
    // regardless of gestureControl (Touchpad Mode).
    fun holdVisibleLeft() {
        if (visibleLeftHeld.value) return
        visibleLeftHeld.value = true
        EngineBridgeHost.active.sendCustomInputState("key.mouse.left", true)
    }

    fun releaseVisibleLeft() {
        if (!visibleLeftHeld.value) return
        visibleLeftHeld.value = false
        EngineBridgeHost.active.sendCustomInputState("key.mouse.left", false)
    }

    fun releaseAllHeld() {
        releaseVisibleLeft()
        releaseToken()
    }

    // A held button must not stay stuck when the hub opens or the panel goes.
    LaunchedEffect(hubOpen) {
        if (hubOpen) releaseAllHeld()
    }
    DisposableEffect(Unit) {
        onDispose { releaseAllHeld() }
    }

    SwitchableMouseLayout(
        modifier = Modifier.fillMaxSize(),
        screenSize = screenSize,
        // Captured look in pure gameplay, a visible cursor everywhere else
        // (menus, hub, pause), as GameScreen's cursorMode does.
        cursorMode = if (isCursorGrabbing) CURSOR_DISABLED else CURSOR_ENABLED,
        // The panel is not focusable and the game window owns pointer
        // capture; do not fight it from this sub-window.
        requestPointerCapture = false,
        onCapturedMove = { delta ->
            val width = screenSize.width.toFloat()
            val height = screenSize.height.toFloat()
            if (width > 0f && height > 0f) {
                EngineBridgeHost.active.sendTouchLook(
                    delta.x * capturedSpeedFactor / width,
                    delta.y * capturedSpeedFactor / height
                )
            }
        },
        onCapturedTap = { _ ->
            // The observer replays the primary tap as a started touch (once,
            // via tapCandidates); only a configured non-left action is added.
            if (ControlSettings.gestureControl.flow.value &&
                tapAction == LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT.toInt()
            ) {
                EngineBridgeHost.active.sendCustomInputState("key.mouse.right", true)
                EngineBridgeHost.active.sendCustomInputState("key.mouse.right", false)
            }
        },
        onCapturedLongPress = { holdToken(longPressAction) },
        onCapturedLongPressEnd = { releaseToken() },
        // Visible cursor (menus): the finger drives a cursor; a tap clicks at
        // the reported position. Taps under the hub are ignored so the hub
        // cannot click the engine menu behind it.
        onPointerMove = { position ->
            // Hover: menus highlight under the cursor like a desktop mouse.
            sendCursorMove(position)
        },
        onTap = { position ->
            if (!hubOpen) {
                if (slideMode) {
                    // Swipe Control + Touchpad Mode: a tap is a left mouse
                    // click at the cursor, as the Java instance does.
                    sendMouseButton(MotionEvent.BUTTON_PRIMARY, true)
                    sendMouseButton(MotionEvent.BUTTON_PRIMARY, false)
                } else {
                    // Tap Control keeps the finger/touch replay unchanged.
                    sendSyntheticTap(position, screenSize)
                }
            }
        },
        onLongPress = {
            if (slideMode) holdVisibleLeft() else holdToken(longPressAction)
        },
        onLongPressEnd = {
            if (slideMode) releaseVisibleLeft() else releaseToken()
        },
        onMouseScroll = { scroll -> sendScroll(scroll) },
        onMouseButton = { button, pressed -> sendMouseButton(button, pressed) },
        isMoveOnlyPointer = isMoveOnlyPointer,
        onOccupiedPointer = { id ->
            if (!isCursorGrabbing) cursorPointer.value = id
            onOccupiedPointer(id)
        },
        onReleasePointer = { id ->
            if (cursorPointer.value == id) {
                releaseVisibleLeft()
                cursorPointer.value = null
            }
            if (isCursorGrabbing) releaseToken()
            onReleasePointer(id)
        },
        enableScrollGesture = ControlSettings.gestureControl.state,
        onScrollGesture = { scroll -> sendScroll(scroll) }
    )
}

/** Synthetic tap pointer id and its delayed release. */
private const val TAP_TOUCH_ID = 1001
private val tapReleaseHandler = android.os.Handler(android.os.Looper.getMainLooper())

/**
 * Replays a tap at [position] (px in the panel) through the engine touch
 * entry. DOWN and UP are split across frames (like a real finger): the
 * engine can coalesce a same-frame pair before its Started handling
 * registers the pointer, which lost hotbar slot selection.
 */
private fun sendSyntheticTap(position: Offset, screenSize: IntSize) {
    val width = screenSize.width
    val height = screenSize.height
    if (width <= 0 || height <= 0) return
    val x = position.x / width
    val y = position.y / height
    EngineBridgeHost.active.sendTouchEvent(EngineBridge.TOUCH_ACTION_DOWN, TAP_TOUCH_ID, x, y)
    tapReleaseHandler.removeCallbacksAndMessages(null)
    tapReleaseHandler.postDelayed({
        EngineBridgeHost.active.sendTouchEvent(EngineBridge.TOUCH_ACTION_UP, TAP_TOUCH_ID, x, y)
    }, 50L)
}

private fun sendMouseButton(button: Int, pressed: Boolean) {
    val token = when (button) {
        MotionEvent.BUTTON_PRIMARY -> "key.mouse.left"
        MotionEvent.BUTTON_SECONDARY, MotionEvent.BUTTON_STYLUS_SECONDARY -> "key.mouse.right"
        MotionEvent.BUTTON_TERTIARY -> "key.mouse.middle"
        MotionEvent.BUTTON_BACK -> "key.mouse.4"
        MotionEvent.BUTTON_FORWARD -> "key.mouse.5"
        else -> return
    }
    EngineBridgeHost.active.sendCustomInputState(token, pressed)
}

private fun sendScroll(scroll: Offset) {
    val x = scroll.x
    val y = scroll.y
    if (!x.isFinite() || !y.isFinite()) return
    if (x == 0f && y == 0f) return
    // Forward both axes and fractional amounts like Java's
    // CallbackBridge.sendScroll(x, y), instead of quantizing y to tokens.
    EngineBridgeHost.active.sendCustomInput("mouse.scroll.delta:$x:$y")
}

/** ZL2 control event -> engine token (held while the control is pressed). */
private fun dispatchControlEvent(event: ClickEvent, pressed: Boolean, onToggleGui: () -> Unit) {
    // Layouts put engine keys in either slot: the default PRI/SEC are
    // launcher_event entries whose key is GLFW_MOUSE_BUTTON_*. Map any GLFW
    // name first, whatever the event type says, so mouse buttons reach the
    // engine's android_custom_mouse path.
    glfwToken(event.key)?.let { token ->
        EngineBridgeHost.active.sendCustomInputState(token, pressed)
        return
    }
    when (event.type) {
        ClickEvent.Type.LauncherEvent -> when (event.key) {
            "launcher.event.switch_menu" ->
                EngineBridgeHost.active.sendCustomInputState("key.keyboard.escape", pressed)

            "launcher.event.scroll_up", "launcher.event.scroll_up.single" ->
                if (pressed) EngineBridgeHost.active.sendCustomInput("mouse.scroll.up")

            "launcher.event.scroll_down", "launcher.event.scroll_down.single" ->
                if (pressed) EngineBridgeHost.active.sendCustomInput("mouse.scroll.down")

            LAUNCHER_EVENT_SWITCH_IME -> if (pressed) EngineBridgeHost.active.toggleSoftKeyboard()

            LAUNCHER_EVENT_TOGGLE_GUI -> if (pressed) onToggleGui()

            LAUNCHER_EVENT_TOGGLE_MOUSE_MODE -> if (pressed) toggleMouseControlMode()

            else -> {}
        }

        else -> {}
    }
}

/** ZL1 virtual-mouse button: Tap (CLICK) <-> Swipe (SLIDE), saved like the hub's Mouse tab. */
private fun toggleMouseControlMode() {
    val next = if (ControlSettings.mouseControlMode.getValue() == MouseControlMode.CLICK) {
        MouseControlMode.SLIDE
    } else {
        MouseControlMode.CLICK
    }
    ControlSettings.mouseControlMode.save(next)
    Log.i("ZerythControls", "mouse control mode -> $next")
}

/** Event carried by a ZL1 button that must stay visible while the GUI is hidden. */
private fun ClickEvent.isOverlayToggleEvent(): Boolean =
    type == ClickEvent.Type.LauncherEvent &&
            (key == LAUNCHER_EVENT_TOGGLE_GUI || key == LAUNCHER_EVENT_TOGGLE_MOUSE_MODE)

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

/**
 * Builds the resolver request from the current settings. Reads go through
 * getValue() (a fresh MMKV read) instead of the Compose .state cache: the
 * launcher process writes these settings while this :game process is alive.
 */
private fun buildLayoutRequest(versionDir: File?): LayoutRequest {
    val versionControl = versionDir?.let { dir ->
        runCatching {
            val configFile = File(getZalithVersionPath(dir), "version.config")
            if (configFile.isFile) VersionConfig.parseConfig(dir).control else null
        }.getOrNull()
    }
    return LayoutRequest(
        versionControlName = versionControl,
        globalZl2Name = ControlSettings.controlLayout.getValue(),
        legacyZl1Name = ControlSettings.legacyControlLayout.getValue(),
        controlType = ControlSettings.controlType.getValue(),
        zl2Dir = PathManager.DIR_CONTROL_LAYOUTS,
        zl1Dir = PathManager.DIR_LEGACY_CONTROL_LAYOUTS,
        builtinZl2 = File(PathManager.DIR_CONTROL_LAYOUTS, BUILTIN_CONTROL_FILENAME),
        builtinZl1 = File(PathManager.DIR_LEGACY_CONTROL_LAYOUTS, BUILTIN_LEGACY_FILENAME),
        builtinZl1Raw = { GlobalContext.readRawContent(R.raw.zeryth_default_legacy_layout) }
    )
}

/** Cheap fingerprint of the layout-affecting settings and candidate file stats. */
private fun layoutStamp(versionDir: File?): String? = runCatching {
    val versionConfigFile = versionDir?.let { File(getZalithVersionPath(it), "version.config") }
    ControlLayoutResolver.layoutStamp(buildLayoutRequest(versionDir)) +
            "|buttonScale=" + ControlSettings.buttonScale.getValue() +
            "|versionConfig=" + (versionConfigFile?.lastModified() ?: 0L)
}.getOrNull()
