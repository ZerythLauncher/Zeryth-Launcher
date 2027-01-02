/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.engine

import android.app.NativeActivity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.zeryth.launcher.game.engine.EngineBridgeHost
import android.zeryth.launcher.game.recorder.RecorderPendingStart
import android.zeryth.launcher.game.recorder.RustRecorderHost
import android.zeryth.launcher.game.engine.HorizonBridge
import android.zeryth.launcher.game.engine.StarlingBridge
import android.zeryth.launcher.game.rustengine.EnginePacks
import android.zeryth.launcher.game.rustengine.HorizonEngineLauncher
import android.zeryth.launcher.game.rustengine.RustEngineLauncher
import android.zeryth.launcher.ui.activities.MainActivity
import android.zeryth.launcher.ui.activities.RustCatalogOverlayActivity
import android.zeryth.launcher.ui.activities.startEditorActivity
import io.github.juanluci.starling.ZerythControlsOverlay
import java.io.File

/**
 * Horizon 引擎（libhorizon.so）的 NativeActivity 壳：只做沉浸式全屏（与
 * StarlingActivity 的做法保持一致）以及 Zeryth 输入桥的 JNI natives（C3）。
 * 不含游戏逻辑；libhorizon.so 由清单的 android.app.lib_name 元数据在
 * onCreate 之前 dlopen，因此外部函数在 onCreate 之后调用时已经可解析。
 */
class HorizonActivity : NativeActivity(), HorizonTextMirror.Host {

    companion object {
        /**
         * Zeryth H12: NativeActivity's glue dlopens libhorizon.so itself, which
         * never registers the handle on this class's classloader (JNI_OnLoad
         * never ran there), so ART's name lookup for the
         * `Java_android_zeryth_launcher_engine_HorizonActivity_native*`
         * symbols can throw UnsatisfiedLinkError (silently swallowed by
         * HorizonBridge before). System.loadLibrary registers the already
         * mapped library on the app classloader and runs JNI_OnLoad
         * (idempotent env set); the Rust side also calls RegisterNatives.
         */
        @JvmStatic
        fun loadEngineLibrary(context: Context) {
            try {
                EnginePacks.loadHorizon(context)
                Log.i("ZerythControls", "loadLibrary(horizon) ok (downloaded pack)")
            } catch (t: Throwable) {
                Log.e("ZerythControls", "loadLibrary(horizon) failed", t)
            }
        }
    }

    /** 覆盖层 IME 按钮请求的软键盘状态（与 StarlingActivity 的 softKeyboardWanted 等价）。 */
    @Volatile
    private var softKeyboardWanted = false

    /** IME 在窗口中的高度（API 30+ insets，0 表示隐藏）。 */
    @Volatile
    private var imeHeight = 0

    /** Zeryth: hidden 1x1 IME editor/mirror (port of Starling's TextMirror). */
    private var mirror: HorizonTextMirror? = null

    /** Zeryth: whether the engine currently owns the mirror (a game text field is open). */
    @Volatile
    private var textFieldActive = false

    /** Zeryth: the controls panel was hidden for the keyboard and must return when it closes. */
    private var imePanelDropped = false

    /** ZL2/ZL1 controls overlay host (mirrors StarlingActivity's zerythControls). */
    private var zerythControls: ZerythControlsOverlay? = null

    /** Zeryth H9: last logged overlay panel state (transition logging). */
    private var lastOverlayLog: String? = null

    /** Zeryth H10b: pending Rust-recorder start across permissions/consent (mirrors StarlingActivity). */
    private val recorderPending = RecorderPendingStart()

    /** Zeryth H10b: the account username this game was launched with ("Steve" offline). */
    @Volatile
    private var accountName: String = "Steve"

    /** Zeryth: bring the launcher back only once when Horizon finishes. */
    private var returningToLauncher = false

    // --- Zeryth C3: JNI natives for EngineBridge (instance methods) ---------

    /** 回放一个合成的触摸指针事件（x/y 为可绘制表面的 0..1 比例）。 */
    external fun nativeSendTouchEvent(action: Int, pointer: Int, x: Float, y: Float)

    /** 覆盖层的视角拖拽增量（同样为表面比例）。 */
    external fun nativeSendTouchLook(dx: Float, dy: Float)

    /** 一次性自定义输入 token（点击）。 */
    external fun nativeSendCustomInput(token: String)

    /** 按住/松开一个 token（ZL2 控件）。 */
    external fun nativeSendCustomInputState(token: String, down: Boolean)

    /** 引擎是否处于纯游戏状态（无菜单覆盖）。 */
    external fun nativeZerythPlaying(): Boolean

    /** 引擎滚动窗口 FPS。 */
    external fun nativeGetZerythFps(): Int

    /** 引擎当前请求的鼠标指针形状（CursorShape 序号：0 箭头 … 7 禁止）。 */
    external fun nativeZerythCursorShape(): Int

    /** ZL2 悬浮球显示时隐藏引擎自己的 H 按钮（C4 使用）。 */
    external fun nativeSetZerythBallVisible(visible: Boolean)

    /** 引擎暂停抑制：Hub/录制授权/倒计时期间不因失焦或 Android suspend 暂停游戏。 */
    external fun nativeSetZerythHubOpen(open: Boolean)

    /** 请求引擎重新读取 horizon-touch.json。 */
    external fun nativeRequestTouchReload()

    /** 请求引擎打开触控布局编辑器（Horizon 暂无编辑器，C5；保留桥接语义）。 */
    external fun nativeRequestHubEditor()

    /** Zeryth H10b: 请求引擎打开引擎自带选项的触控页（Options > Touch Controls）。 */
    external fun nativeRequestTouchSettings()

    /** Zeryth: the hidden IME editor's whole-text edit (text, cursor, anchor, generation). */
    external fun nativeMirrorEdit(text: String, cursor: Int, anchor: Int, generation: Int)

    /** Zeryth: the hidden IME editor's action key (Send/Done...). */
    external fun nativeMirrorAction()

    /** Zeryth: a key the hidden IME editor passed on (KeyEvent.KEYCODE_*). */
    external fun nativeMirrorKey(keyCode: Int)

    /** Zeryth: the on-screen keyboard's height in window pixels (0 when hidden). */
    external fun nativeImeHeight(pixels: Int)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Zeryth H12: make sure libhorizon.so is registered on this classloader
        // before any JNI call (idempotent; class init normally already did).
        loadEngineLibrary(applicationContext)
        super.onCreate(savedInstanceState)
        accountName = intent?.getStringExtra(HorizonEngineLauncher.EXTRA_HORIZON_ACCOUNT)
            ?.takeIf { it.isNotEmpty() } ?: "Steve"
        // Zeryth C3: the shared overlay/hub/recorder code talks to the engine
        // through this bridge; this process is Horizon.
        EngineBridgeHost.active = HorizonBridge(this)
        // As games do: keep the screen on while Horizon is in front.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Mirror StarlingActivity: draw into the display cutout (sensor
            // area lies on a short edge in landscape; without this the window
            // leaves a black strip on that edge).
            val attributes = window.attributes
            attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attributes
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            // If the bars come back (gesture swipe, a transient system dialog),
            // hide them again as soon as the insets say they are visible. Also
            // mirror StarlingActivity's IME height tracking for toggleSoftKeyboard.
            window.decorView.setOnApplyWindowInsetsListener { view, insets ->
                imeHeight = insets.getInsets(WindowInsets.Type.ime()).bottom
                softKeyboardWanted = imeHeight > 0
                try {
                    nativeImeHeight(imeHeight)
                } catch (ignored: Throwable) {
                }
                // Mirror StarlingActivity: the controls panel is a fullscreen
                // touchable sub-window; while the keyboard is up it must not
                // take any touch (keys would be dead).
                zerythControls?.setImeVisible(imeHeight > 0)
                if (imeHeight == 0 && !textFieldActive && imePanelDropped) {
                    // A keyboard-only toggle was dismissed: bring the panel back.
                    imePanelDropped = false
                    zerythControls?.setImeFieldOpen(false)
                }
                if (insets.isVisible(WindowInsets.Type.navigationBars()) ||
                    insets.isVisible(WindowInsets.Type.statusBars())
                ) {
                    view.post { hideSystemBars() }
                }
                view.onApplyWindowInsets(insets)
            }
        }
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
            logOverlayState()
        }
    }

    /**
     * Zeryth H9: log the overlay panel's touchable/attached/marker/playing
     * state when it changes ("overlay panel touchable=<bool> ..."), so a
     * device log shows whether the panel is up and forwarding in MCPE mode.
     */
    private fun logOverlayState() {
        val controls = zerythControls ?: return
        val marker = overlayGameHome()?.let {
            File(it, ZerythControlsOverlay.MARKER).isFile
        } == true
        val playing = EngineBridgeHost.active.isZerythPlaying()
        val state =
            "touchable=${controls.panelTouchable} attached=${controls.panelAttached} marker=$marker playing=$playing"
        if (state != lastOverlayLog) {
            lastOverlayLog = state
            Log.i("ZerythControls", "overlay panel $state")
        }
    }

    override fun onResume() {
        super.onResume()
        // Zeryth H10b: re-assert the engine pause suppression while a recorder start is in flight.
        try {
            RustRecorderHost.onHostResume(this)
            if (RustRecorderHost.isStartInFlight()) {
                dismissSoftKeyboardForRecorder()
            }
        } catch (ignored: Throwable) {
        }
        // ZL2 controls overlay, hosted exactly as StarlingActivity does: created
        // on first resume, synced to the routed game home (the --game-dir the
        // engine uses; the marker lives in the same folder) and resumed once
        // its panel window is attached.
        try {
            if (zerythControls == null) {
                zerythControls = ZerythControlsOverlay(this)
            }
            val homeFile = overlayGameHome()
            zerythControls?.sync(homeFile != null, homeFile)
            zerythControls?.resume()
            logOverlayState()
            // The panel add is posted until the decor has a window token.
            window.decorView.postDelayed({ logOverlayState() }, 250)
        } catch (t: Throwable) {
            // The controls are optional: a hosting failure must never take the
            // game down with it. Remove anything half-added.
            Log.e("ZerythControls", "overlay sync failed", t)
            try {
                zerythControls?.destroy()
            } catch (ignored: Throwable) {
            }
        }
    }

    override fun onPause() {
        // Zeryth H10b: cancel a running countdown / pause a running recording.
        try {
            RustRecorderHost.onHostPause()
        } catch (ignored: Throwable) {
        }
        zerythControls?.pause()
        logOverlayState()
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val controls = zerythControls
        if (controls != null && controls.isHubOpen) {
            controls.closeHub()
            return
        }
        super.onBackPressed()
    }

    /** Bring Zeryth Launcher forward once when Horizon is closing. */
    private fun returnToLauncher() {
        if (returningToLauncher) return
        returningToLauncher = true
        try {
            val back = Intent(this, MainActivity::class.java)
            back.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(back)
        } catch (t: Throwable) {
            Log.w("ZerythControls", "finish: could not return to launcher", t)
        }
    }

    /**
     * Zeryth: Quit Game (the title screen and native finish) finishes this
     * activity. GameLaunchFlow finishes MainActivity right after launching,
     * so bring the Zeryth Launcher back first (same as Starling's
     * GameActivity.finish), then close Horizon.
     */
    override fun finish() {
        returnToLauncher()
        super.finish()
    }

    /**
     * Zeryth: the hub's Force Kill. Closing the NativeActivity alone leaves
     * the Horizon engine/audio thread running in :horizon, so return to the
     * launcher first and then kill this engine process (MainActivity lives in
     * the app's main process, not :horizon).
     */
    fun forceKillToLauncher() {
        runOnUiThread {
            returnToLauncher()
            if (!isFinishing) finish()
            try {
                android.os.Process.killProcess(android.os.Process.myPid())
            } catch (t: Throwable) {
                Log.w("ZerythControls", "forceKillToLauncher: killProcess failed", t)
            }
        }
    }

    override fun onDestroy() {
        // Zeryth H10b: before the process can go away, let the recorder finalise.
        try {
            RustRecorderHost.onHostDestroy(recorderPending)
        } catch (ignored: Throwable) {
        }
        zerythControls?.destroy()
        zerythControls = null
        // Do not leave a destroyed activity behind in the shared bridge.
        if (EngineBridgeHost.active is HorizonBridge) {
            EngineBridgeHost.active = StarlingBridge
        }
        // Mirror StarlingActivity/GameActivity: the Rust engine event loop cannot
        // start twice in one process. Without killing :horizon here, Quit Game or
        // closing the task leaves the cached process with libhorizon/static engine
        // state alive, and the next launch aborts before it can write a game log.
        android.os.Process.killProcess(android.os.Process.myPid())
        super.onDestroy()
    }

    /**
     * The routed game home for the overlay/hub: the same directory the Kotlin
     * control-style marker writer uses (`Version.getGameDir()`, which equals
     * `resolveEngineHome(gameHome, versionDir)` = the engine's --game-dir).
     */
    /** Zeryth H10b: the routed game home (public wrapper for the bridge). */
    fun routedGameHome(): File? = overlayGameHome()

    private fun overlayGameHome(): File? {
        val extra = intent?.getStringExtra(HorizonEngineLauncher.EXTRA_HORIZON_GAME_DIR)
        if (!extra.isNullOrEmpty()) return File(extra)
        // Fallback: the private horizon-args.txt copy, which always holds
        // `--game-dir` as its first pair of lines.
        return runCatching {
            val argsFile = intent?.getStringExtra(HorizonEngineLauncher.EXTRA_HORIZON_ARGS_FILE)
                ?.takeIf { it.isNotEmpty() }?.let(::File)
                ?: File(filesDir, "horizon-args.txt")
            val tokens = argsFile.readLines()
            val index = tokens.indexOf("--game-dir")
            if (index >= 0 && index + 1 < tokens.size) File(tokens[index + 1]) else null
        }.getOrNull()
    }

    /** Whether the IME is up (mirrors StarlingActivity.isImeVisible). */
    fun isImeVisible(): Boolean = textFieldActive || imeHeight > 0 || softKeyboardWanted

    /**
     * Zeryth H10a: the engine's hub request (JNI `open_hub_from_native`, from
     * the pause menu's Zeryth Hub row) opens the launcher's Compose hub overlay
     * in this process, mirroring StarlingActivity.openZerythHub: hand the
     * routed game home to the hub (it edits the same horizon-touch.json and
     * the ZL2 marker) and flag the hub open before starting it.
     */
    fun openHubFromNative() {
        runOnUiThread {
            try {
                val overlay = Intent(this, HorizonHubOverlayActivity::class.java)
                val routedHome = intent?.getStringExtra(HorizonEngineLauncher.EXTRA_HORIZON_GAME_DIR)
                    ?.takeIf { it.isNotEmpty() }
                    ?: intent?.getStringExtra("zeryth_rust_home")?.takeIf { it.isNotEmpty() }
                    ?: overlayGameHome()?.absolutePath
                if (!routedHome.isNullOrEmpty()) {
                    overlay.putExtra("zeryth_rust_home", routedHome)
                }
                EngineBridgeHost.active.setZerythHubOpen(true)
                startActivity(overlay)
                Log.i("ZerythControls", "openHubFromNative: started HorizonHubOverlayActivity home=$routedHome")
            } catch (t: Throwable) {
                Log.w("ZerythControls", "openHubFromNative failed", t)
            }
        }
    }

    /**
     * The controls overlay's IME button (port of StarlingActivity.toggleSoftKeyboard):
     * hides the keyboard when it is wanted/visible, otherwise shows a keyboard-only
     * mirror whose edits never reach the engine.
     */
    fun toggleSoftKeyboard() {
        runOnUiThread { toggleSoftKeyboardOnUi() }
    }

    private fun toggleSoftKeyboardOnUi() {
        if (softKeyboardWanted || imeHeight > 0) {
            Log.i("ZerythControls", "toggleSoftKeyboard: hide")
            hideKeyboard()
            softKeyboardWanted = false
            mirror?.setKeyboardOnly(false)
            zerythControls?.setImeVisible(false)
            // With a real field still open the panel stays removed.
            zerythControls?.setImeFieldOpen(textFieldActive)
            if (!textFieldActive) {
                imePanelDropped = false
            }
            return
        }
        Log.i("ZerythControls", "toggleSoftKeyboard: show keyboard-only=${!textFieldActive}")
        val m = ensureMirror()
        // Only a real game field may send edits to the engine.
        m.setKeyboardOnly(!textFieldActive)
        m.focusAndShowKeyboard()
        softKeyboardWanted = true
        zerythControls?.setImeVisible(true)
        zerythControls?.setImeFieldOpen(true)
        imePanelDropped = !textFieldActive
    }

    /** Zeryth: the hidden IME editor, created once with the JNI edit callbacks. */
    private fun ensureMirror(): HorizonTextMirror {
        val existing = mirror
        if (existing != null) return existing
        val view = HorizonTextMirror(this, this)
        addContentView(view, ViewGroup.LayoutParams(1, 1))
        mirror = view
        return view
    }

    // HorizonTextMirror.Host: the editor's edits and keys go to the engine.

    override fun mirrorEdit(text: String, cursor: Int, anchor: Int, generation: Int) {
        try {
            nativeMirrorEdit(text, cursor, anchor, generation)
        } catch (t: Throwable) {
            Log.w("ZerythControls", "nativeMirrorEdit failed", t)
        }
    }

    override fun mirrorAction() {
        try {
            nativeMirrorAction()
        } catch (t: Throwable) {
            Log.w("ZerythControls", "nativeMirrorAction failed", t)
        }
    }

    override fun mirrorKey(keyCode: Int) {
        try {
            nativeMirrorKey(keyCode)
        } catch (t: Throwable) {
            Log.w("ZerythControls", "nativeMirrorKey failed", t)
        }
    }

    /** Put the on-screen keyboard away, however it was shown (StarlingActivity.hideKeyboard). */
    fun hideKeyboard() {
        runOnUiThread {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        }
    }

    /** Hide any soft keyboard/mirror before the recorder countdown. */
    private fun dismissSoftKeyboardForRecorder() {
        hideKeyboard()
        softKeyboardWanted = false
        textFieldActive = false
        mirror?.setKeyboardOnly(false)
        mirror?.hide()
        zerythControls?.setImeVisible(false)
        if (imePanelDropped) {
            imePanelDropped = false
            zerythControls?.setImeFieldOpen(false)
        }
    }

    // --- Zeryth: the engine's text mirror (game/interface/text_mirror.rs) ------

    /** The engine's focused field in the keyboard's editor: shown, focused and the keyboard up. */
    fun showTextMirror(text: String, cursor: Int, anchor: Int, maxLength: Int, flags: Int, generation: Int) {
        runOnUiThread {
            if (RustRecorderHost.isStartInFlight()) {
                Log.i("ZerythControls", "showTextMirror suppressed during recorder start")
                softKeyboardWanted = false
                hideKeyboard()
            } else {
                val m = ensureMirror()
                textFieldActive = true
                softKeyboardWanted = true
                Log.i("ZerythControls", "showTextMirror: field open")
                m.show(text, cursor, anchor, maxLength, flags, generation)
                // Insets are not a reliable IME signal in this window setup:
                // the panel must not take touches as soon as a field is open.
                zerythControls?.setImeVisible(true)
                zerythControls?.setImeFieldOpen(true)
                imePanelDropped = true
                appendBootlog("launcher ime field open")
            }
        }
    }

    /** The engine changed its field itself (Tab, the history, a line sent): the editor follows. */
    fun updateTextMirror(text: String, cursor: Int, anchor: Int, maxLength: Int, flags: Int, generation: Int) {
        runOnUiThread {
            mirror?.update(text, cursor, anchor, maxLength, flags, generation)
        }
    }

    /** The keyboard and its editor put away. */
    fun hideTextMirror() {
        runOnUiThread {
            textFieldActive = false
            softKeyboardWanted = false
            Log.i("ZerythControls", "hideTextMirror: field closed")
            zerythControls?.setImeVisible(false)
            zerythControls?.setImeFieldOpen(false)
            imePanelDropped = false
            mirror?.let { m ->
                // No field anymore: never leave keyboard-only suppression.
                m.setKeyboardOnly(false)
                m.hide()
            }
            val decor = window.decorView
            decor.isFocusableInTouchMode = true
            decor.requestFocus()
            appendBootlog("launcher ime field close")
        }
    }

    // --- Zeryth H10b: hub/catalog/touch-settings/account bridge -----------------

    /** Zeryth H10b: the account username this game was launched with. */
    fun currentAccountName(): String = accountName

    /**
     * Zeryth H12: append a line to the same horizon-boot.log files the Rust
     * bootlog writes (routed game dir, external files dir, internal files
     * dir), so a Kotlin-side failure (HorizonBridge) lands in the device log.
     */
    fun appendBootlog(msg: String) {
        val line = "${System.currentTimeMillis() % 1_000_000} $msg\n"
        val targets = ArrayList<File>(3)
        overlayGameHome()?.let { targets.add(File(it, "horizon-boot.log")) }
        try {
            getExternalFilesDir(null)?.let { targets.add(File(it, "horizon-boot.log")) }
        } catch (ignored: Throwable) {
        }
        try {
            targets.add(File(filesDir, "horizon-boot.log"))
        } catch (ignored: Throwable) {
        }
        for (file in targets) {
            try {
                file.parentFile?.mkdirs()
                file.appendText(line)
            } catch (ignored: Throwable) {
            }
        }
    }

    /** Zeryth H10b: open the launcher's catalog overlay (routed home + engine kind horizon). */
    fun openCatalogFromBridge() {
        runOnUiThread {
            try {
                val overlay = Intent(this, RustCatalogOverlayActivity::class.java)
                routedGameHome()?.absolutePath?.let { overlay.putExtra("zeryth_rust_home", it) }
                overlay.putExtra(
                    RustCatalogOverlayActivity.EXTRA_ENGINE_KIND,
                    RustCatalogOverlayActivity.ENGINE_KIND_HORIZON
                )
                intent?.getStringExtra(RustEngineLauncher.EXTRA_VERSION_DIR)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { overlay.putExtra(RustEngineLauncher.EXTRA_VERSION_DIR, it) }
                EngineBridgeHost.active.setZerythHubOpen(true)
                startActivity(overlay)
                Log.i("ZerythControls", "openCatalogFromBridge: started RustCatalogOverlayActivity (horizon)")
            } catch (t: Throwable) {
                Log.w("ZerythControls", "openCatalogFromBridge failed", t)
            }
        }
    }

    /** Zeryth H10b: ask the engine to open Options > Touch Controls (hub touch settings entry). */
    fun requestTouchSettingsFromBridge() {
        try {
            nativeRequestTouchSettings()
            Log.i("ZerythControls", "hub touch settings requested")
        } catch (e: UnsatisfiedLinkError) {
            Log.w("ZerythControls", "nativeRequestTouchSettings missing", e)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * Zeryth H10b: Customize Controls, dispatched by the control-style marker
     * in the routed game home: MCPE -> the engine's in-engine layout editor
     * (C5 JNI flag); ZL2 (marker present) -> the launcher's Kotlin ZL2 layout
     * editor on the layout the overlay resolved.
     */
    fun requestHubEditorFromBridge() {
        val home = overlayGameHome()
        val marker = home != null && File(home, ZerythControlsOverlay.MARKER).isFile
        if (marker) {
            val file = zerythControls?.lastLayoutFile
            if (file != null && file.isFile) {
                try {
                    startEditorActivity(this, file)
                    Log.i("ZerythControls", "customize: zl2 editor file=${file.absolutePath}")
                    return
                } catch (t: Throwable) {
                    Log.w("ZerythControls", "customize: zl2 editor failed", t)
                }
            }
            Log.w("ZerythControls", "customize: zl2 editor unavailable file=${file?.absolutePath}")
            return
        }
        try {
            nativeRequestHubEditor()
            Log.i("ZerythControls", "customize: mcpe editor (jni)")
        } catch (e: UnsatisfiedLinkError) {
            Log.w("ZerythControls", "nativeRequestHubEditor missing", e)
        } catch (ignored: Throwable) {
        }
    }

    // --- Zeryth H10b: Rust recorder host (mirrors StarlingActivity) ---------

    /** Start recording the Horizon window (asks permissions/consent as needed). */
    fun startRustRecorder() {
        // Never let a lingering hub/IME anchor keyboard cover the countdown.
        dismissSoftKeyboardForRecorder()
        RustRecorderHost.start(this, recorderPending)
    }

    fun confirmRustRecorderStart() {
        RustRecorderHost.confirmCountdownStart(recorderPending)
    }

    fun cancelRustRecorderStart() {
        RustRecorderHost.cancelStart(recorderPending)
    }

    fun pauseRustRecorder() {
        RustRecorderHost.pause()
    }

    fun resumeRustRecorder() {
        RustRecorderHost.resume()
    }

    fun stopRustRecorder() {
        RustRecorderHost.stop()
    }

    fun isRustRecorderActive(): Boolean = RustRecorderHost.isActive()

    fun openRecordingsFromHub() {
        RustRecorderHost.openRecordings(this)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (RustRecorderHost.onActivityResult(this, recorderPending, requestCode, resultCode, data)) {
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        if (RustRecorderHost.onPermissionsResult(this, recorderPending, requestCode, grantResults)) {
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || window.insetsController == null) {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }
}
