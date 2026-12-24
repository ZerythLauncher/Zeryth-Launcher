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

package android.zeryth.launcher.ui.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import android.zeryth.launcher.R
import android.zeryth.launcher.game.crashdoctor.disableAllMods
import android.zeryth.launcher.game.crashdoctor.enableAllMods
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseAppCompatActivity
import android.zeryth.launcher.ui.screens.main.CrashDoctorController
import android.zeryth.launcher.ui.screens.main.CrashDoctorMode
import android.zeryth.launcher.ui.screens.main.CrashDoctorScreen
import android.zeryth.launcher.ui.theme.ZalithLauncherTheme
import android.zeryth.launcher.utils.file.shareFile
import android.zeryth.launcher.utils.getParcelableSafely
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize
import java.io.File

private const val BUNDLE_CRASH_DOCTOR_PAYLOAD = "BUNDLE_CRASH_DOCTOR_PAYLOAD"

fun showCrashDoctor(
    context: Context,
    code: Int,
    isSignal: Boolean,
    logPath: String,
    version: Version? = null
) {
    val intent = Intent(context, CrashDoctorActivity::class.java).apply {
        putExtra(
            BUNDLE_CRASH_DOCTOR_PAYLOAD,
            CrashDoctorPayload(code, isSignal, logPath, version)
        )
    }
    context.startActivity(intent)
}

@Parcelize
private data class CrashDoctorPayload(
    val code: Int,
    val isSignal: Boolean,
    val logPath: String,
    val version: Version? = null
): Parcelable

class CrashDoctorActivity : BaseAppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val extras = intent.extras ?: return runFinish()
        extras.classLoader = javaClass.classLoader

        val payload = extras.getParcelableSafely(
            BUNDLE_CRASH_DOCTOR_PAYLOAD,
            CrashDoctorPayload::class.java
        ) ?: return runFinish()

        setContent {
            ZalithLauncherTheme {
                val controller = remember(payload) {
                    CrashDoctorController(
                        context = this@CrashDoctorActivity,
                        version = payload.version,
                        mode = CrashDoctorMode.CrashLog,
                        logPath = payload.logPath
                    )
                }
                var doctorDisabledAll by remember { mutableStateOf(false) }
                var bulkMessage by remember { mutableStateOf<String?>(null) }
                val scope = rememberCoroutineScope()
                val subtitle = if (payload.isSignal) {
                    stringResource(R.string.crash_singnal_message, payload.code)
                } else {
                    stringResource(R.string.crash_exit_message, payload.code)
                }

                LaunchedEffect(controller) {
                    controller.load()
                }

                CrashDoctorScreen(
                    state = controller.state,
                    onDisableMod = { modId ->
                        scope.launch {
                            controller.disableMod(modId)
                        }
                    },
                    onShareLogs = {
                        val file = File(payload.logPath)
                        if (file.exists()) {
                            shareFile(this@CrashDoctorActivity, file)
                        }
                    },
                    onDisableAllMods = {
                        scope.launch {
                            val version = payload.version ?: return@launch
                            val result = disableAllMods(version)
                            if (result.succeeded > 0) doctorDisabledAll = true
                            bulkMessage = this@CrashDoctorActivity.getString(
                                R.string.crash_doctor_bulk_disabled_count,
                                result.succeeded,
                                result.failed
                            )
                            controller.recompute()
                        }
                    },
                    onEnableAllMods = {
                        scope.launch {
                            val version = payload.version ?: return@launch
                            val result = enableAllMods(version)
                            if (result.succeeded > 0) doctorDisabledAll = false
                            bulkMessage = this@CrashDoctorActivity.getString(
                                R.string.crash_doctor_bulk_enabled_count,
                                result.succeeded,
                                result.failed
                            )
                            controller.recompute()
                        }
                    },
                    onBack = { finish() },
                    showLaunchAnyway = false,
                    subtitle = subtitle,
                    showDisableAllMods = true,
                    showEnableAllMods = doctorDisabledAll,
                    bulkMessage = bulkMessage
                )
            }
        }
    }
}
