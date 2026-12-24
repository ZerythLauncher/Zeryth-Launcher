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
import android.zeryth.launcher.game.crashdoctor.CrashDoctorState
import android.zeryth.launcher.game.crashdoctor.DisableModOutcome
import android.zeryth.launcher.game.crashdoctor.JavaLogAnalyser
import android.zeryth.launcher.game.crashdoctor.LogTailReader
import android.zeryth.launcher.game.crashdoctor.disableAllMods
import android.zeryth.launcher.game.crashdoctor.disableModByFinding
import android.zeryth.launcher.game.crashdoctor.enableAllMods
import android.zeryth.launcher.game.crashdoctor.crashDoctorInstanceConfig
import android.zeryth.launcher.game.crashdoctor.crashDoctorLoaderLabel
import android.zeryth.launcher.game.crashdoctor.crashDoctorMinecraftVersion
import android.zeryth.launcher.game.crashdoctor.readExtraCrashLogLines
import android.zeryth.launcher.game.crashdoctor.toModSummariesWithMetadata
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionFolders
import android.zeryth.launcher.game.version.mod.AllModReader
import android.zeryth.launcher.ui.base.BaseAppCompatActivity
import android.zeryth.launcher.ui.screens.main.CrashDoctorScreen
import android.zeryth.launcher.ui.theme.ZalithLauncherTheme
import android.zeryth.launcher.utils.file.shareFile
import android.zeryth.launcher.utils.getParcelableSafely
import kotlinx.coroutines.CancellationException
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
                var state by remember { mutableStateOf<CrashDoctorState>(CrashDoctorState.Loading) }
                var loadedLines by remember { mutableStateOf<List<String>>(emptyList()) }
                var doctorDisabledAll by remember { mutableStateOf(false) }
                var bulkMessage by remember { mutableStateOf<String?>(null) }
                val scope = rememberCoroutineScope()
                val subtitle = if (payload.isSignal) {
                    stringResource(R.string.crash_singnal_message, payload.code)
                } else {
                    stringResource(R.string.crash_exit_message, payload.code)
                }

                LaunchedEffect(payload) {
                    try {
                        val lines = LogTailReader.readTail(File(payload.logPath)) +
                                (payload.version?.readExtraCrashLogLines() ?: emptyList())
                        loadedLines = lines
                        val mods = payload.version?.let { version ->
                            AllModReader(VersionFolders.MOD.getDir(version.getGameDir()))
                                .readAllLocals()
                                .toModSummariesWithMetadata()
                        } ?: emptyList()
                        val findings = JavaLogAnalyser.analyse(
                            lines,
                            mods,
                            payload.version?.crashDoctorMinecraftVersion(),
                            payload.version?.crashDoctorLoaderLabel(),
                            instanceConfig = payload.version?.let {
                                it.crashDoctorInstanceConfig(
                                    this@CrashDoctorActivity,
                                    includeRendererRange = true,
                                    includeVulkan = true
                                )
                            }
                        )
                        state = if (findings.isEmpty()) {
                            CrashDoctorState.Clean
                        } else {
                            CrashDoctorState.Findings(
                                findings = findings,
                                inventoryAvailable = payload.version != null
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        state = CrashDoctorState.Error(e.message ?: e::class.java.simpleName)
                    }
                }

                suspend fun recomputeState(version: Version) {
                    val cur = state as? CrashDoctorState.Findings
                    val newMods = AllModReader(
                        VersionFolders.MOD.getDir(version.getGameDir())
                    ).readAllLocals().toModSummariesWithMetadata()
                    val newFindings = JavaLogAnalyser.analyse(
                        loadedLines,
                        newMods,
                        version.crashDoctorMinecraftVersion(),
                        version.crashDoctorLoaderLabel(),
                        instanceConfig = version.crashDoctorInstanceConfig(
                            this@CrashDoctorActivity,
                            includeRendererRange = true,
                            includeVulkan = true
                        )
                    )
                    state = if (newFindings.isEmpty()) {
                        CrashDoctorState.Clean
                    } else {
                        CrashDoctorState.Findings(
                            findings = newFindings,
                            inventoryAvailable = true,
                            fixResults = cur?.fixResults ?: emptyMap()
                        )
                    }
                }

                CrashDoctorScreen(
                    state = state,
                    onDisableMod = { modId ->
                        scope.launch {
                            val version = payload.version
                            val cur = state as? CrashDoctorState.Findings
                            if (version == null) {
                                if (cur != null) {
                                    val newResults = cur.fixResults +
                                            (modId to DisableModOutcome.Failed("version unavailable"))
                                    state = cur.copy(fixResults = newResults)
                                }
                            } else {
                                val outcome = disableModByFinding(version, modId)
                                if (cur != null) {
                                    val newResults = cur.fixResults + (modId to outcome)
                                    if (outcome is DisableModOutcome.Disabled) {
                                        val newMods = AllModReader(
                                            VersionFolders.MOD.getDir(version.getGameDir())
                                        ).readAllLocals().toModSummariesWithMetadata()
                                        val newFindings = JavaLogAnalyser.analyse(
                                            loadedLines,
                                            newMods,
                                            version.crashDoctorMinecraftVersion(),
                                            version.crashDoctorLoaderLabel(),
                                            instanceConfig = version.crashDoctorInstanceConfig(
                                                this@CrashDoctorActivity,
                                                includeRendererRange = true,
                                                includeVulkan = true
                                            )
                                        )
                                        state = if (newFindings.isEmpty()) {
                                            CrashDoctorState.Clean
                                        } else {
                                            CrashDoctorState.Findings(
                                                findings = newFindings,
                                                inventoryAvailable = true,
                                                fixResults = newResults
                                            )
                                        }
                                    } else {
                                        state = cur.copy(fixResults = newResults)
                                    }
                                }
                            }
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
                            recomputeState(version)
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
                            recomputeState(version)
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
