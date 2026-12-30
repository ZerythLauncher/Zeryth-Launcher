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

import android.app.ActivityManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import android.zeryth.launcher.R
import android.zeryth.launcher.ui.activities.MainActivity
import kotlinx.coroutines.CompletableDeferred

/**
 * Foreground service that holds a MediaProjection token (and/or runs
 * microphone capture while the game is in the background).
 *
 * The service lives in the `:game` process next to [GameRecorder].  Call
 * [start] only **after** the MediaProjection consent dialog was accepted (from
 * Android 14 on, `startForeground` with the mediaProjection type fails before
 * consent), then await [readyDeferred] before calling
 * `MediaProjectionManager.getMediaProjection`.
 *
 * `onTimeout` is intentionally not overridden: the app targets SDK 34, where
 * the callback does not exist.
 */
open class MediaProjectionForegroundService : Service() {
    companion object {
        const val ACTION_START = "android.zeryth.launcher.recorder.action.START"
        const val ACTION_STOP = "android.zeryth.launcher.recorder.action.STOP"
        const val EXTRA_MODE_MASK = "android.zeryth.launcher.recorder.extra.MODE_MASK"
        const val EXTRA_STARTED_AT = "android.zeryth.launcher.recorder.extra.STARTED_AT"

        /** Unique recorder service channel; unrelated to the task/JVM channels. */
        private const val CHANNEL_ID = "recording.service"

        /** New ID: 1004 is already used by TASK_SERVICE. */
        private const val NOTIFICATION_ID = 1105

        private const val REQUEST_STOP = 2001
        private const val REQUEST_OPEN = 2002

        @Volatile
        private var ready = CompletableDeferred<Unit>()

        /**
         * Completed once [startForeground] succeeded for the latest [start].
         * Reset on every [start]; completes exceptionally when the service
         * cannot enter the foreground.
         */
        val readyDeferred: CompletableDeferred<Unit>
            get() = ready

        /**
         * Start the service and return the deferred that completes when the
         * foreground notification is up.
         *
         * @param modeMask combination of
         *   [ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION] and
         *   [ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE]; include the
         *   microphone type only when RECORD_AUDIO is granted.
         */
        fun start(context: Context, modeMask: Int): CompletableDeferred<Unit> {
            val deferred = CompletableDeferred<Unit>()
            val previous = ready
            ready = deferred
            if (!previous.isCompleted) {
                previous.completeExceptionally(
                    IllegalStateException("Superseded by a newer service start")
                )
            }
            val intent = Intent(context, serviceClass(context))
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE_MASK, modeMask)
                .putExtra(EXTRA_STARTED_AT, System.currentTimeMillis())
            runCatching { context.startForegroundService(intent) }
                .onFailure { deferred.completeExceptionally(it) }
            return deferred
        }

        /** Stop the service (call after the recording was finalised). */
        fun stop(context: Context) {
            context.stopService(Intent(context, serviceClass(context)))
        }

        /**
         * The recorder service must run in the same process as GameRecorder
         * and RustRecorderHost: readyDeferred and the recorder state are
         * process-local statics. Starling lives in :game (the base service),
         * HorizonActivity lives in :horizon (the subclass service).
         */
        private fun serviceClass(context: Context): Class<out MediaProjectionForegroundService> =
            if (isHorizonProcess(context)) {
                HorizonMediaProjectionForegroundService::class.java
            } else {
                MediaProjectionForegroundService::class.java
            }

        private fun isHorizonProcess(context: Context): Boolean {
            val name = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Application.getProcessName()
                } else {
                    null
                }
            } catch (ignored: Throwable) {
                null
            } ?: try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
            } catch (ignored: Throwable) {
                null
            } ?: context.applicationInfo?.processName ?: return false
            return name.endsWith(":horizon")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Deferred belonging to the start request this intent was created for.
        val deferred = ready
        if (intent?.action == ACTION_STOP) {
            GameRecorder.stopAndSave()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null) {
            deferred.completeExceptionally(
                IllegalStateException("Service restarted without a start intent")
            )
            stopSelf()
            return START_NOT_STICKY
        }

        val modeMask = intent.getIntExtra(EXTRA_MODE_MASK, 0)
        val startedAt = intent.getLongExtra(EXTRA_STARTED_AT, System.currentTimeMillis())
        return try {
            val notification = buildNotification(startedAt)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val allowed = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                // 0 means "no specific type"; the manifest types are not
                // implied when the caller did not ask for them.
                startForeground(NOTIFICATION_ID, notification, modeMask and allowed)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            deferred.complete(Unit)
            START_NOT_STICKY
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            stopSelf()
            START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        runCatching { stopForeground(Service.STOP_FOREGROUND_REMOVE) }
        if (!ready.isCompleted) {
            ready.completeExceptionally(IllegalStateException("Service stopped before entering foreground"))
        }
        super.onDestroy()
    }

    private fun buildNotification(startedAt: Long): Notification {
        ensureChannel()

        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, javaClass).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.recorder_notification_title))
            .setContentText(getString(R.string.recorder_notification_text))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setUsesChronometer(true)
            .setWhen(startedAt)
            .setShowWhen(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.recorder_notification_stop), stopIntent)
            .build()
    }

    private fun ensureChannel() {
        val manager = NotificationManagerCompat.from(this)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.recorder_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.recorder_notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }
}

/**
 * Recorder foreground service in Horizon's engine process (:horizon). Same
 * implementation as [MediaProjectionForegroundService], declared separately
 * so Android starts it in the same process as HorizonActivity's GameRecorder
 * and RustRecorderHost (the Java instance uses the :game base service).
 */
class HorizonMediaProjectionForegroundService : MediaProjectionForegroundService()
