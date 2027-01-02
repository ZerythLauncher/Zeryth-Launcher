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

package android.zeryth.launcher.game.recorder

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import android.zeryth.launcher.ui.activities.EXTRA_OPEN_RECORDINGS
import android.zeryth.launcher.ui.activities.MainActivity
import android.zeryth.launcher.game.engine.EngineBridgeHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

private const val TAG = "RustRecorderHost"
private const val SERVICE_READY_TIMEOUT_MS = 5_000L
private const val COUNTDOWN_START = 3
private const val COUNTDOWN_STEP_MS = 1_000L

/**
 * UI phase of the Rust recorder start flow, observed by the in-game overlay
 * (countdown mask) and by the host activity (resume/pause handling).
 *
 * Mirrors the Java GameScreen flow: permissions -> consent -> 3-2-1 countdown
 * -> session start.  The countdown only runs after permissions and consent,
 * so cancelling it leaves no foreground service or projection behind.
 */
sealed interface RecorderStartPhase {
    /** Nothing in flight. */
    data object Idle : RecorderStartPhase

    /** Waiting for the system permission dialog (RECORD_AUDIO / notifications). */
    data object Permissions : RecorderStartPhase

    /** Waiting for the MediaProjection consent activity. */
    data object Consent : RecorderStartPhase

    /** 3-2-1 ready-up before starting the session; tap-to-cancel. */
    data class Countdown(val remaining: Int) : RecorderStartPhase

    /** Handing the session to the foreground service and [GameRecorder]. */
    data object Starting : RecorderStartPhase
}

/**
 * Pending Rust-recorder start that survives permission and MediaProjection
 * consent round-trips.  Owned by the game activity (StarlingActivity or
 * HorizonActivity, one instance per game activity); the fields are only
 * driven by [RustRecorderHost].
 */
class RecorderPendingStart {
    internal enum class Action {
        NONE,
        WAITING_PERMISSIONS,
        WAITING_CONSENT,
        STARTING,
    }

    @Volatile
    internal var action: Action = Action.NONE
    internal var settings: RecorderSettingsSnapshot? = null
    internal var requestedPermissions: Array<String> = emptyArray()
    internal var consentResultCode: Int = 0
    internal var consentData: Intent? = null
    internal var hubWasOpen: Boolean = false

    /**
     * Clear the flow.  The action is written last so another thread that sees
     * [Action.NONE] also sees the cleared fields.
     */
    internal fun reset() {
        settings = null
        requestedPermissions = emptyArray()
        consentData = null
        consentResultCode = 0
        hubWasOpen = false
        action = Action.NONE
    }
}

/**
 * Host glue between the Rust engine's activity (StarlingActivity or
 * HorizonActivity) and [GameRecorder].
 *
 * The Java activity only forwards results here, so all permission, consent and
 * foreground-service sequencing lives in one place:
 *
 *   1. Android 14+ gate (window capture; display mirroring is deferred).
 *   2. RECORD_AUDIO for microphone modes and POST_NOTIFICATIONS for the FGS.
 *   3. MediaProjection consent for game-audio modes only.
 *   4. Start [MediaProjectionForegroundService] and await its foreground entry.
 *   5. Obtain the projection token and hand it (and the service) to the recorder.
 *
 * When `RecorderSettings.countdown` is on, a 3-2-1 countdown runs here AFTER
 * permissions and consent (same order as the Java GameScreen flow) and is
 * surfaced through [phase] so the overlay can draw the full-screen mask.
 */
object RustRecorderHost {
    /** MediaProjection consent request; free in StarlingActivity (4101 is the document picker) and HorizonActivity. */
    const val REQUEST_MEDIA_PROJECTION = 4102

    /** Recorder permission request; free in StarlingActivity (3 is mod permissions) and HorizonActivity. */
    const val REQUEST_RECORDER_PERMISSIONS = 4103

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RustRecorderHost").apply { isDaemon = true }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val _phase = MutableStateFlow<RecorderStartPhase>(RecorderStartPhase.Idle)

    /** Current start-flow phase; collected by the overlay for the countdown mask. */
    val phase: StateFlow<RecorderStartPhase> = _phase.asStateFlow()

    // Countdown state: the pending start, its activity and the queued step.
    // Only touched on the UI thread (start/confirm/cancel all run there).
    private var countdownPending: RecorderPendingStart? = null
    private var countdownActivity: WeakReference<Activity>? = null
    private var countdownRunnable: Runnable? = null

    // ── public API used by the game activity (Starling or Horizon) ──────────

    /**
     * Start the Rust recorder; safe from any thread (hops to the UI thread).
     * The game activity must be resumed when the request lands: B2b's hub runs
     * its countdown and closes itself first.
     */
    @JvmStatic
    fun start(activity: Activity, pending: RecorderPendingStart) {
        activity.runOnUiThread { beginStart(activity, pending) }
    }

    /**
     * Skip the rest of the countdown and launch the session now (the pending
     * start already holds permissions, consent data and settings).
     */
    @JvmStatic
    fun confirmCountdownStart(pending: RecorderPendingStart) {
        if (_phase.value !is RecorderStartPhase.Countdown) return
        val activity = countdownActivity?.get()
        removeCountdownCallbacks()
        if (activity == null || pending.settings == null) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            return
        }
        launchSession(activity, pending, pending.consentResultCode, pending.consentData)
    }

    /**
     * Cancel a running countdown (mask tap).  Never used for
     * WAITING_PERMISSIONS / WAITING_CONSENT: those are driven by system
     * dialogs that pause the host while up, so they must be allowed to return.
     */
    @JvmStatic
    fun cancelStart(pending: RecorderPendingStart) {
        if (_phase.value !is RecorderStartPhase.Countdown) return
        cancelCountdown(pending)
    }

    @JvmStatic
    fun pause() {
        GameRecorder.pause()
    }

    @JvmStatic
    fun resume() {
        GameRecorder.resume()
    }

    @JvmStatic
    fun stop() {
        GameRecorder.stopAndSave()
    }

    /**
     * Open the launcher's recordings screen from the in-game hub.
     *
     * No CLEAR_TOP: MainActivity is singleTop and handles the extra in
     * onNewIntent; the game activity stays in its task, so Back returns to
     * the game.
     */
    @JvmStatic
    fun openRecordings(activity: Activity) {
        try {
            val intent = Intent(activity, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_RECORDINGS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            activity.startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not open recordings", t)
        }
    }

    /** True while a recorder session exists (preparing, recording, paused or finalising). */
    @JvmStatic
    fun isActive(): Boolean = when (GameRecorder.state.value) {
        is RecordingState.Preparing,
        is RecordingState.Recording,
        is RecordingState.Paused,
        is RecordingState.Finalising -> true
        else -> false
    }

    /** Whether a permission/consent/countdown/start hand-off is in flight. */
    @JvmStatic
    fun isStartInFlight(): Boolean = _phase.value != RecorderStartPhase.Idle

    /**
     * Host onResume: re-assert pause suppression while a start is in flight.
     * The engine clears its hub-open flag atomically on Focused(true)
     * (patch_starling_display_name.py / patch_horizon_android.py), so the host
     * only ever asserts true during the start flow and never clears it here.
     */
    @JvmStatic
    fun onHostResume(activity: Activity) {
        if (_phase.value != RecorderStartPhase.Idle) {
            EngineBridgeHost.active.setZerythHubOpen(true)
            hideSoftKeyboard(activity)
        }
    }

    /** Recorder countdown/start must never sit under the soft keyboard. */
    @JvmStatic
    fun hideSoftKeyboard(activity: Activity) {
        activity.runOnUiThread {
            try {
                val decor = activity.window?.decorView ?: return@runOnUiThread
                val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE)
                    as? InputMethodManager
                imm?.hideSoftInputFromWindow(decor.windowToken, 0)
                val focused = activity.currentFocus
                if (focused is android.widget.EditText) {
                    focused.clearFocus()
                }
            } catch (ignored: Throwable) {
            }
        }
    }

    /**
     * Host onPause: cancel a running countdown (same as GameScreen's
     * ON_PAUSE handler) and pause a running recording for a manual resume.
     *
     * WAITING_PERMISSIONS and WAITING_CONSENT are NOT cancelled here: the
     * system dialog itself pauses the host and must be allowed to return.
     */
    @JvmStatic
    fun onHostPause() {
        if (_phase.value is RecorderStartPhase.Countdown) {
            cancelCountdown(countdownPending)
        }
        if (GameRecorder.state.value is RecordingState.Recording) {
            GameRecorder.pause()
        }
    }

    /** Host onDestroy, before the process-kill logic. */
    @JvmStatic
    fun onHostDestroy(pending: RecorderPendingStart) {
        if (pending.action == RecorderPendingStart.Action.WAITING_CONSENT) {
            // The consent activity may never return to a destroyed host.
            EngineBridgeHost.active.setZerythHubOpen(pending.hubWasOpen)
        }
        removeCountdownCallbacks()
        pending.reset()
        _phase.value = RecorderStartPhase.Idle
        // Finalisation continues on its own thread if the process survives.  If
        // the native destroy kills the process right after, the pending-session
        // marker sweep recovers the file on the next start (same limitation as
        // the Java recorder host).
        GameRecorder.shutdownForHostDestroy()
    }

    /** @return true when this answer belongs to the recorder flow. */
    @JvmStatic
    fun onPermissionsResult(
        activity: Activity,
        pending: RecorderPendingStart,
        requestCode: Int,
        grantResults: IntArray,
    ): Boolean {
        if (requestCode != REQUEST_RECORDER_PERMISSIONS) return false
        if (pending.action != RecorderPendingStart.Action.WAITING_PERMISSIONS) return true

        val requested = pending.requestedPermissions
        val denied = HashSet<String>()
        for (i in requested.indices) {
            if (i >= grantResults.size ||
                grantResults[i] != PackageManager.PERMISSION_GRANTED
            ) {
                denied.add(requested[i])
            }
        }

        val settings = pending.settings
        if (settings == null) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            return true
        }
        val micRequired = settings.audioMode == RecorderAudioMode.MIC ||
            settings.audioMode == RecorderAudioMode.GAME_MIC
        if (micRequired && Manifest.permission.RECORD_AUDIO in denied) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            toast(activity, "Microphone permission is required to record microphone audio")
            return true
        }
        if (Manifest.permission.POST_NOTIFICATIONS in denied) {
            // Not fatal: the foreground service still runs, its notification
            // may just be hidden.
            toast(activity, "Notifications are off; the recording notification may be hidden")
        }
        continueAfterPermissions(activity, pending)
        return true
    }

    /** @return true when this answer belongs to the recorder flow. */
    @JvmStatic
    fun onActivityResult(
        activity: Activity,
        pending: RecorderPendingStart,
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ): Boolean {
        if (requestCode != REQUEST_MEDIA_PROJECTION) return false
        if (pending.action != RecorderPendingStart.Action.WAITING_CONSENT) {
            Log.w(TAG, "Unexpected projection result in state ${pending.action}")
            return true
        }
        // Do NOT restore (clear) the hub-open flag here: the engine clears it
        // atomically on Focused(true) when the consent activity closes
        // (patch_starling_display_name.py, game_client.rs).  Writing false
        // from Java here raced that clear and let pause_if_inactive fire
        // between consent and recording start.
        if (resultCode != Activity.RESULT_OK || data == null) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            toast(activity, "Screen capture permission is required to record game audio")
            return true
        }
        pending.consentResultCode = resultCode
        pending.consentData = data
        beginCountdownOrLaunch(activity, pending, resultCode, data)
        return true
    }

    // ── flow ───────────────────────────────────────────────────────────────

    private fun beginStart(activity: Activity, pending: RecorderPendingStart) {
        if (pending.action != RecorderPendingStart.Action.NONE ||
            _phase.value !is RecorderStartPhase.Idle
        ) {
            Log.i(TAG, "Recorder start already pending (${pending.action}, ${_phase.value})")
            return
        }
        hideSoftKeyboard(activity)
        if (Build.VERSION.SDK_INT < 34) {
            // Display-mirror capture through MediaProjection is explicitly
            // deferred; below Android 14 the Rust path does not start.
            toast(activity, "Rust recording requires Android 14+ (window capture)")
            return
        }
        val state = GameRecorder.state.value
        if (state !is RecordingState.Idle && state !is RecordingState.Error) {
            toast(activity, "The recorder is already running")
            return
        }
        val settings = RecorderSettings.snapshot()
        if ((settings.audioMode == RecorderAudioMode.GAME ||
                settings.audioMode == RecorderAudioMode.GAME_MIC) &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        ) {
            toast(
                activity,
                "Game audio capture requires Android 10 (API 29) or newer. " +
                    "Choose microphone audio or no audio."
            )
            return
        }
        pending.settings = settings
        requestPermissionsOrContinue(activity, pending)
    }

    private fun requestPermissionsOrContinue(
        activity: Activity,
        pending: RecorderPendingStart,
    ) {
        val settings = pending.settings ?: run {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            return
        }
        val needed = ArrayList<String>()
        val micRequired = settings.audioMode == RecorderAudioMode.MIC ||
            settings.audioMode == RecorderAudioMode.GAME_MIC
        if (micRequired && !granted(activity, Manifest.permission.RECORD_AUDIO)) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (settings.audioMode != RecorderAudioMode.NONE &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !granted(activity, Manifest.permission.POST_NOTIFICATIONS)
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) {
            continueAfterPermissions(activity, pending)
            return
        }
        pending.requestedPermissions = needed.toTypedArray()
        pending.action = RecorderPendingStart.Action.WAITING_PERMISSIONS
        _phase.value = RecorderStartPhase.Permissions
        // The permission dialog pauses the host; suppress the engine's
        // focus-loss pause for the round-trip.  The engine clears the flag
        // atomically on Focused(true), so Java only ever asserts true here
        // and does not clear it in onPermissionsResult.
        EngineBridgeHost.active.setZerythHubOpen(true)
        activity.requestPermissions(pending.requestedPermissions, REQUEST_RECORDER_PERMISSIONS)
    }

    private fun continueAfterPermissions(
        activity: Activity,
        pending: RecorderPendingStart,
    ) {
        val settings = pending.settings ?: run {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            return
        }
        val needsProjection = settings.audioMode == RecorderAudioMode.GAME ||
            settings.audioMode == RecorderAudioMode.GAME_MIC
        if (!needsProjection) {
            beginCountdownOrLaunch(activity, pending, Activity.RESULT_CANCELED, null)
            return
        }
        val manager = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
            as? MediaProjectionManager
        if (manager == null) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            toast(activity, "Screen capture is unavailable on this device")
            return
        }
        pending.action = RecorderPendingStart.Action.WAITING_CONSENT
        pending.hubWasOpen = EngineBridgeHost.active.isZerythHubOpen()
        // The consent activity pauses the game; keep the engine from treating
        // that as a real focus loss while the dialog is up.
        EngineBridgeHost.active.setZerythHubOpen(true)
        _phase.value = RecorderStartPhase.Consent
        try {
            activity.startActivityForResult(
                manager.createScreenCaptureIntent(),
                REQUEST_MEDIA_PROJECTION
            )
        } catch (t: Throwable) {
            EngineBridgeHost.active.setZerythHubOpen(pending.hubWasOpen)
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            Log.e(TAG, "Could not ask for screen capture consent", t)
            toast(
                activity,
                "Could not ask for screen capture permission: " +
                    (t.message ?: t.javaClass.simpleName)
            )
        }
    }

    /**
     * After permissions and consent: run the 3-2-1 countdown when enabled
     * (Java GameScreen's beginRecorderStart order), otherwise launch directly.
     * Consent data/settings stay in [RecorderPendingStart] until launch/cancel.
     */
    private fun beginCountdownOrLaunch(
        activity: Activity,
        pending: RecorderPendingStart,
        consentResultCode: Int,
        consentData: Intent?,
    ) {
        val settings = pending.settings
        if (settings == null) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            return
        }
        if (settings.countdown) {
            pending.consentResultCode = consentResultCode
            pending.consentData = consentData
            startCountdown(activity, pending)
        } else {
            launchSession(activity, pending, consentResultCode, consentData)
        }
    }

    private fun startCountdown(activity: Activity, pending: RecorderPendingStart) {
        removeCountdownCallbacks()
        hideSoftKeyboard(activity)
        countdownPending = pending
        countdownActivity = WeakReference(activity)
        _phase.value = RecorderStartPhase.Countdown(COUNTDOWN_START)
        scheduleCountdownStep()
    }

    private fun scheduleCountdownStep() {
        val step = object : Runnable {
            override fun run() {
                if (countdownRunnable !== this) return
                val current = _phase.value
                if (current !is RecorderStartPhase.Countdown) return
                if (current.remaining > 1) {
                    _phase.value = RecorderStartPhase.Countdown(current.remaining - 1)
                    mainHandler.postDelayed(this, COUNTDOWN_STEP_MS)
                    return
                }
                countdownRunnable = null
                val activity = countdownActivity?.get()
                val pending = countdownPending
                countdownActivity = null
                countdownPending = null
                if (activity == null || pending == null) {
                    pending?.reset()
                    _phase.value = RecorderStartPhase.Idle
                    return
                }
                launchSession(
                    activity,
                    pending,
                    pending.consentResultCode,
                    pending.consentData
                )
            }
        }
        countdownRunnable = step
        mainHandler.postDelayed(step, COUNTDOWN_STEP_MS)
    }

    private fun cancelCountdown(pending: RecorderPendingStart?) {
        removeCountdownCallbacks()
        pending?.reset()
        _phase.value = RecorderStartPhase.Idle
    }

    private fun removeCountdownCallbacks() {
        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownRunnable = null
        countdownPending = null
        countdownActivity = null
    }

    private fun launchSession(
        activity: Activity,
        pending: RecorderPendingStart,
        consentResultCode: Int,
        consentData: Intent?,
    ) {
        val settings = pending.settings ?: run {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            return
        }
        val decor = activity.window?.decorView
        val sourceWidth = decor?.width ?: 0
        val sourceHeight = decor?.height ?: 0
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            toast(activity, "The game window is not ready for recording")
            return
        }
        val mode = settings.audioMode
        val needsProjection = mode == RecorderAudioMode.GAME ||
            mode == RecorderAudioMode.GAME_MIC
        if (needsProjection && consentData == null) {
            pending.reset()
            _phase.value = RecorderStartPhase.Idle
            toast(activity, "Screen capture permission is required to record game audio")
            return
        }

        pending.action = RecorderPendingStart.Action.STARTING
        _phase.value = RecorderStartPhase.Starting
        // Typed as Activity: WindowCaptureSource keeps only a weak reference,
        // and WeakReference is invariant in its type argument.
        val activityRef: WeakReference<Activity> = WeakReference(activity)
        val modeMask = serviceModeMask(settings)
        executor.execute {
            var projection: MediaProjection? = null
            var serviceStarted = false
            try {
                if (mode != RecorderAudioMode.NONE) {
                    val ready = MediaProjectionForegroundService.start(activity, modeMask)
                    serviceStarted = true
                    val started = runBlocking {
                        withTimeoutOrNull(SERVICE_READY_TIMEOUT_MS) { ready.await() }
                    }
                    if (started == null) {
                        throw IllegalStateException("The recording service did not start in time")
                    }
                }
                if (needsProjection) {
                    val manager = activity.getSystemService(
                        Context.MEDIA_PROJECTION_SERVICE
                    ) as? MediaProjectionManager
                        ?: throw IllegalStateException("Screen capture is unavailable")
                    projection = manager.getMediaProjection(consentResultCode, consentData!!)
                        ?: throw IllegalStateException("Could not obtain the screen capture token")
                }

                val spec = CaptureSourceSpec(sourceWidth, sourceHeight) { targetWidth, targetHeight, frameRate ->
                    WindowCaptureSource(activityRef, targetWidth, targetHeight, frameRate)
                }
                GameRecorder.setCaptureSource(spec)
                pending.reset()
                _phase.value = RecorderStartPhase.Idle
                GameRecorder.start(activity, projection)
                // The recorder owns the projection (and stops its foreground
                // service at the end of the session) from here on.
                projection = null
                serviceStarted = false
            } catch (t: Throwable) {
                Log.e(TAG, "Could not start the Rust recorder", t)
                runCatching { projection?.stop() }
                if (serviceStarted) {
                    MediaProjectionForegroundService.stop(activity)
                }
                pending.reset()
                _phase.value = RecorderStartPhase.Idle
                toast(
                    activity,
                    "Could not start the recorder: " + (t.message ?: t.javaClass.simpleName)
                )
            }
        }
    }

    /**
     * FGS types for the session.  Mirrors B1b: MICROPHONE for microphone
     * modes (GAME_MIC captures both sources), MEDIA_PROJECTION for game audio.
     */
    private fun serviceModeMask(settings: RecorderSettingsSnapshot): Int =
        when (settings.audioMode) {
            RecorderAudioMode.NONE -> 0
            RecorderAudioMode.MIC -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            RecorderAudioMode.GAME -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            RecorderAudioMode.GAME_MIC ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }

    private fun granted(activity: Activity, permission: String): Boolean =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun toast(activity: Activity, message: String) {
        activity.runOnUiThread {
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        }
    }
}
