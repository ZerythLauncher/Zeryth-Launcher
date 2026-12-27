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
    fun setZerythBallVisible(visible: Boolean)
    fun isZerythHubOpen(): Boolean
    fun setZerythHubOpen(open: Boolean)

    /** Zeryth H10a: the hub overlay's "force close" closes the hosting engine. */
    fun finishCurrentGame()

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

    override fun setZerythBallVisible(visible: Boolean) =
        StarlingActivity.setZerythBallVisible(visible)

    override fun isZerythHubOpen(): Boolean = StarlingActivity.isZerythHubOpen()

    override fun setZerythHubOpen(open: Boolean) = StarlingActivity.setZerythHubOpen(open)

    override fun finishCurrentGame() = StarlingActivity.finishCurrentGame()
}

/**
 * Horizon process: forwards input/coordination calls to [HorizonActivity]'s
 * JNI natives. The hub-open flag is Kotlin-side per-activity state (no JNI),
 * and the soft keyboard uses HorizonActivity's keyboard-only IME anchor.
 */
class HorizonBridge(private val activity: HorizonActivity) : EngineBridge {
    @Volatile
    private var hubOpen = false

    override fun sendTouchEvent(action: Int, pointer: Int, x: Float, y: Float) {
        try {
            activity.nativeSendTouchEvent(action, pointer, x, y)
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "nativeSendTouchEvent missing", e)
        } catch (ignored: Throwable) {
        }
    }

    override fun sendTouchLook(dx: Float, dy: Float) {
        try {
            activity.nativeSendTouchLook(dx, dy)
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "nativeSendTouchLook missing", e)
        } catch (ignored: Throwable) {
        }
    }

    override fun sendCustomInputState(token: String, down: Boolean) {
        try {
            activity.nativeSendCustomInputState(token, down)
        } catch (ignored: Throwable) {
        }
    }

    override fun sendCustomInput(token: String) {
        try {
            activity.nativeSendCustomInput(token)
        } catch (ignored: Throwable) {
        }
    }

    override fun toggleSoftKeyboard() {
        try {
            activity.toggleSoftKeyboard()
        } catch (ignored: Throwable) {
        }
    }

    override fun requestHubEditor() {
        try {
            activity.nativeRequestHubEditor()
        } catch (ignored: Throwable) {
        }
    }

    override fun requestTouchReload() {
        try {
            activity.nativeRequestTouchReload()
        } catch (ignored: Throwable) {
        }
    }

    override fun isZerythPlaying(): Boolean = try {
        activity.nativeZerythPlaying()
    } catch (ignored: Throwable) {
        true
    }

    override fun getZerythFps(): Int? = try {
        activity.nativeGetZerythFps()
    } catch (e: UnsatisfiedLinkError) {
        Log.w(TAG, "nativeGetZerythFps missing", e)
        null
    } catch (ignored: Throwable) {
        null
    }

    override fun setZerythBallVisible(visible: Boolean) {
        try {
            activity.nativeSetZerythBallVisible(visible)
        } catch (ignored: Throwable) {
        }
    }

    override fun isZerythHubOpen(): Boolean = hubOpen

    override fun setZerythHubOpen(open: Boolean) {
        hubOpen = open
    }

    override fun finishCurrentGame() {
        try {
            activity.runOnUiThread {
                if (!activity.isFinishing) activity.finish()
            }
        } catch (ignored: Throwable) {
        }
    }

    private companion object {
        const val TAG = "ZerythControls"
    }
}
