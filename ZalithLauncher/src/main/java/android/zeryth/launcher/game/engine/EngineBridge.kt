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

package android.zeryth.launcher.game.engine

import android.util.Log
import android.zeryth.launcher.engine.HorizonActivity
import io.github.juanluci.starling.StarlingActivity

/**
 * Zeryth input bridge: the engine surface the ZL1/ZL2 controls overlay (and the
 * shared hub/recorder code) talks to. Starling keeps the 1:1 delegation to
 * [StarlingActivity] it always had; Horizon forwards the same calls to
 * [HorizonActivity]'s JNI natives.
 */
interface EngineBridge {
    fun sendTouchEvent(action: Int, pointer: Int, x: Float, y: Float)
    fun sendTouchLook(dx: Float, dy: Float)
    fun sendCustomInputState(token: String, down: Boolean)
    fun sendCustomInput(token: String)
    fun toggleSoftKeyboard()
    fun requestHubEditor()
    fun requestTouchReload()
    fun isZerythPlaying(): Boolean

    /** Null when the engine's FPS is unavailable (as [StarlingActivity.getZerythFps]). */
    fun getZerythFps(): Int?

    /** Engine cursor shape for the ZL2 virtual mouse (CursorShape ordinal). */
    fun getZerythCursorShape(): Int
    fun setZerythBallVisible(visible: Boolean)
    fun isZerythHubOpen(): Boolean
    fun setZerythHubOpen(open: Boolean)

    /** Zeryth H10a: the hub overlay's "force close" closes the hosting engine. */
    fun finishCurrentGame()

    // Zeryth H10b: engine identity and hub-side capabilities.

    /** True in the Horizon engine process; false in Starling's. */
    val isHorizon: Boolean

    /** Open the launcher's catalog overlay (mod store, resource packs, shaders). */
    fun openCatalog()

    /** Open the engine's touch-settings page (Horizon: Options > Touch Controls). */
    fun requestTouchSettings()

    /** The name of the account this game was launched with ("Steve" offline). */
    fun currentAccountName(): String

    // Zeryth H10b: the in-game recorder host (RustRecorderHost is activity-generic;
    // Starling forwards to the running StarlingActivity, Horizon to HorizonActivity).

    /** Start recording the game window (asks permissions/consent as needed). */
    fun startRustRecorder()

    /** Confirm the running recorder countdown immediately (skip remaining steps). */
    fun confirmRustRecorderStart()

    /** Cancel a running recorder countdown (full-screen mask tap). */
    fun cancelRustRecorderStart()
    fun pauseRustRecorder()
    fun resumeRustRecorder()
    fun stopRustRecorder()

    /** True while a recorder session exists (preparing, recording, paused, finalising). */
    fun isRustRecorderActive(): Boolean

    /** Open the launcher's recordings screen from the in-game hub. */
    fun openRustRecordings()

    companion object {
        /** ZL2 controls overlay: synthetic touch actions, mirrored by the Rust queue. */
        const val TOUCH_ACTION_DOWN = 0
        const val TOUCH_ACTION_MOVE = 1
        const val TOUCH_ACTION_UP = 2
        /** Not a touch: moves the engine's mouse cursor (menu hover). */
        const val TOUCH_ACTION_CURSOR_MOVE = 3
    }
}

/** The bridge the shared overlay/hub/recorder code uses; Starling by default. */
object EngineBridgeHost {
    @Volatile
    var active: EngineBridge = StarlingBridge
}

/** Starling process: every call is the same [StarlingActivity] static the callers used before. */
object StarlingBridge : EngineBridge {
    override fun sendTouchEvent(action: Int, pointer: Int, x: Float, y: Float) =
        StarlingActivity.sendTouchEvent(action, pointer, x, y)

    override fun sendTouchLook(dx: Float, dy: Float) = StarlingActivity.sendTouchLook(dx, dy)

    override fun sendCustomInputState(token: String, down: Boolean) =
        StarlingActivity.sendCustomInputState(token, down)

    override fun sendCustomInput(token: String) = StarlingActivity.sendCustomInput(token)

    override fun toggleSoftKeyboard() = StarlingActivity.toggleSoftKeyboard()

    override fun requestHubEditor() = StarlingActivity.requestHubEditor()

    override fun requestTouchReload() = StarlingActivity.requestTouchReload()

    override fun isZerythPlaying(): Boolean = StarlingActivity.isZerythPlaying()

    override fun getZerythFps(): Int? = StarlingActivity.getZerythFps()

    override fun getZerythCursorShape(): Int = StarlingActivity.getZerythCursorShape()

    override fun setZerythBallVisible(visible: Boolean) =
        StarlingActivity.setZerythBallVisible(visible)

    override fun isZerythHubOpen(): Boolean = StarlingActivity.isZerythHubOpen()

    override fun setZerythHubOpen(open: Boolean) = StarlingActivity.setZerythHubOpen(open)

    override fun finishCurrentGame() = StarlingActivity.finishCurrentGame()

    override fun startRustRecorder() {
        StarlingActivity.current()?.startRustRecorder()
    }

    override fun confirmRustRecorderStart() {
        StarlingActivity.current()?.confirmRustRecorderStart()
    }

    override fun cancelRustRecorderStart() {
        StarlingActivity.current()?.cancelRustRecorderStart()
    }

    override fun pauseRustRecorder() {
        StarlingActivity.current()?.pauseRustRecorder()
    }

    override fun resumeRustRecorder() {
        StarlingActivity.current()?.resumeRustRecorder()
    }

    override fun stopRustRecorder() {
        StarlingActivity.current()?.stopRustRecorder()
    }

    override fun isRustRecorderActive(): Boolean =
        StarlingActivity.current()?.isRustRecorderActive() ?: false

    override fun openRustRecordings() {
        StarlingActivity.current()?.openRecordingsFromHub()
    }

    override val isHorizon: Boolean = false

    override fun openCatalog() {
        StarlingActivity.current()?.openZerythCatalog()
    }

    override fun requestTouchSettings() {
        // Starling's hub edits the engine's touch settings directly; the engine
        // has no separate Options > Touch page hand-off (Horizon's does).
    }

    override fun currentAccountName(): String =
        StarlingActivity.current()?.currentAccountName() ?: "Steve"
}

/**
 * Horizon process: forwards input/coordination calls to [HorizonActivity]'s
 * JNI natives. The hub-open flag is Kotlin-side per-activity state (no JNI),
 * and the soft keyboard uses HorizonActivity's keyboard-only IME anchor.
 */
class HorizonBridge(private val activity: HorizonActivity) : EngineBridge {
    @Volatile
    private var hubOpen = false

    // Zeryth H11: one-shot Logcat lines so a device log discriminates the
    // ball FPS / playing-status paths (bootlog covers the engine side).
    @Volatile
    private var loggedFps = false
    @Volatile
    private var loggedPlaying = false

    /** Zeryth H12: methods whose first bridge/JNI failure was already reported. */
    private val reportedFailures = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Zeryth H12: report the first failure of each bridge/JNI method to Logcat
     * and to horizon-boot.log ("kotlin jni failure <method>: <error>"), so a
     * device log names the exact native method and error that used to be
     * swallowed silently. Later calls only pay a set lookup and keep the
     * existing fallback values.
     */
    private fun failed(method: String, error: Throwable) {
        if (!reportedFailures.add(method)) return
        try {
            Log.e(TAG, "$method failed", error)
        } catch (ignored: Throwable) {
        }
        try {
            activity.appendBootlog(
                "kotlin jni failure $method: ${error.javaClass.name}: ${error.message}"
            )
        } catch (ignored: Throwable) {
        }
    }

    override fun sendTouchEvent(action: Int, pointer: Int, x: Float, y: Float) {
        try {
            activity.nativeSendTouchEvent(action, pointer, x, y)
        } catch (t: Throwable) {
            failed("sendTouchEvent", t)
        }
    }

    override fun sendTouchLook(dx: Float, dy: Float) {
        try {
            activity.nativeSendTouchLook(dx, dy)
        } catch (t: Throwable) {
            failed("sendTouchLook", t)
        }
    }

    override fun sendCustomInputState(token: String, down: Boolean) {
        try {
            activity.nativeSendCustomInputState(token, down)
        } catch (t: Throwable) {
            failed("sendCustomInputState", t)
        }
    }

    override fun sendCustomInput(token: String) {
        try {
            activity.nativeSendCustomInput(token)
        } catch (t: Throwable) {
            failed("sendCustomInput", t)
        }
    }

    override fun toggleSoftKeyboard() {
        try {
            activity.toggleSoftKeyboard()
        } catch (t: Throwable) {
            failed("toggleSoftKeyboard", t)
        }
    }

    override val isHorizon: Boolean = true

    override fun requestHubEditor() {
        // Zeryth H10b: dispatch by the control-style marker in the routed game
        // home: MCPE -> the engine's in-engine layout editor (C5 JNI flag);
        // ZL2 (marker present) -> the launcher's Kotlin ZL2 layout editor
        // (ControlEditorActivity), the editor for the controls that play.
        try {
            activity.requestHubEditorFromBridge()
        } catch (t: Throwable) {
            failed("requestHubEditor", t)
        }
    }

    override fun openCatalog() {
        try {
            activity.openCatalogFromBridge()
        } catch (t: Throwable) {
            failed("openCatalog", t)
        }
    }

    override fun requestTouchSettings() {
        try {
            activity.requestTouchSettingsFromBridge()
        } catch (t: Throwable) {
            failed("requestTouchSettings", t)
        }
    }

    override fun currentAccountName(): String = try {
        activity.currentAccountName()
    } catch (t: Throwable) {
        failed("currentAccountName", t)
        "Steve"
    }

    override fun requestTouchReload() {
        try {
            activity.nativeRequestTouchReload()
        } catch (t: Throwable) {
            failed("requestTouchReload", t)
        }
    }

    override fun isZerythPlaying(): Boolean = try {
        val playing = activity.nativeZerythPlaying()
        if (playing && !loggedPlaying) {
            loggedPlaying = true
            Log.i(TAG, "ball playing first=true")
        }
        playing
    } catch (t: Throwable) {
        failed("isZerythPlaying", t)
        true
    }

    override fun getZerythFps(): Int? = try {
        val value = activity.nativeGetZerythFps()
        if (value > 0 && !loggedFps) {
            loggedFps = true
            Log.i(TAG, "ball fps first nonzero=$value")
        }
        value
    } catch (t: Throwable) {
        failed("getZerythFps", t)
        null
    }

    override fun getZerythCursorShape(): Int = try {
        activity.nativeZerythCursorShape()
    } catch (t: Throwable) {
        failed("getZerythCursorShape", t)
        0
    }

    override fun setZerythBallVisible(visible: Boolean) {
        try {
            activity.nativeSetZerythBallVisible(visible)
        } catch (t: Throwable) {
            failed("setZerythBallVisible", t)
        }
    }

    override fun isZerythHubOpen(): Boolean = hubOpen

    override fun setZerythHubOpen(open: Boolean) {
        hubOpen = open
        try {
            activity.nativeSetZerythHubOpen(open)
        } catch (t: Throwable) {
            failed("setZerythHubOpen", t)
        }
    }

    override fun finishCurrentGame() {
        try {
            activity.runOnUiThread {
                if (!activity.isFinishing) activity.finish()
            }
        } catch (t: Throwable) {
            failed("finishCurrentGame", t)
        }
    }

    override fun startRustRecorder() {
        try {
            activity.startRustRecorder()
        } catch (t: Throwable) {
            failed("startRustRecorder", t)
        }
    }

    override fun confirmRustRecorderStart() {
        try {
            activity.confirmRustRecorderStart()
        } catch (t: Throwable) {
            failed("confirmRustRecorderStart", t)
        }
    }

    override fun cancelRustRecorderStart() {
        try {
            activity.cancelRustRecorderStart()
        } catch (t: Throwable) {
            failed("cancelRustRecorderStart", t)
        }
    }

    override fun pauseRustRecorder() = activity.pauseRustRecorder()

    override fun resumeRustRecorder() = activity.resumeRustRecorder()

    override fun stopRustRecorder() = activity.stopRustRecorder()

    override fun isRustRecorderActive(): Boolean = try {
        activity.isRustRecorderActive()
    } catch (t: Throwable) {
        failed("isRustRecorderActive", t)
        false
    }

    override fun openRustRecordings() {
        try {
            activity.openRecordingsFromHub()
        } catch (t: Throwable) {
            failed("openRustRecordings", t)
        }
    }

    private companion object {
        const val TAG = "ZerythControls"
    }
}
