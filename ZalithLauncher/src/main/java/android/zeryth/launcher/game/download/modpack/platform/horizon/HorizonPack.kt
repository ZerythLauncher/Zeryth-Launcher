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

package android.zeryth.launcher.game.download.modpack.platform.horizon

import android.content.Context
import android.zeryth.launcher.R
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.coroutine.TaskFlowExecutor
import android.zeryth.launcher.coroutine.TaskLogOutput
import android.zeryth.launcher.coroutine.TitledTask
import android.zeryth.launcher.coroutine.addTask
import android.zeryth.launcher.coroutine.buildPhase
import android.zeryth.launcher.game.download.addon.platform.horizon.HORIZON_PACK_MANIFEST
import android.zeryth.launcher.game.download.addon.platform.horizon.HorizonPackManifest
import android.zeryth.launcher.game.download.addon.platform.horizon.HorizonPackManifestParser
import android.zeryth.launcher.game.download.addon.platform.horizon.horizonPackGameVersion
import android.zeryth.launcher.game.download.addon.platform.horizon.installHorizonModpack
import android.zeryth.launcher.game.download.game.GameDownloadInfo
import android.zeryth.launcher.game.download.game.GameInstaller
import android.zeryth.launcher.game.download.modpack.platform.AbstractPack
import android.zeryth.launcher.game.download.modpack.platform.PackParser
import android.zeryth.launcher.game.download.modpack.platform.PackPlatform
import android.zeryth.launcher.game.rustengine.RustEngineKind
import android.zeryth.launcher.game.version.installed.VersionConfig
import android.zeryth.launcher.game.version.installed.getVersionIconFile
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.LocalFileRevisions
import android.zeryth.launcher.utils.file.locateRealRoot
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.apache.commons.io.FileUtils
import java.io.File

class HorizonPack(
    private val root: File,
    val manifest: HorizonPackManifest
) : AbstractPack(PackPlatform.Horizon) {
    private lateinit var targetVersionName: String

    override fun getFinalClientName(): String = targetVersionName

    override fun buildTaskPhases(
        context: Context,
        scope: CoroutineScope,
        versionFolder: File,
        waitForVersionName: suspend (name: String) -> String,
        addPhases: (List<TaskFlowExecutor.TaskPhase>) -> Unit,
        onClearTemp: suspend () -> Unit,
        logOutputHolder: MutableStateFlow<TaskLogOutput?>
    ): List<TaskFlowExecutor.TaskPhase> = listOf(
        buildPhase {
            addTask(
                id = "ImportModpack.WaitUserForVersionName",
                title = androidText(R.string.download_install_input_version_name),
                icon = R.drawable.ic_edit_outlined
            ) { task ->
                task.updateProgress(-1f)
                targetVersionName = waitForVersionName(manifest.name)
            }

            addTask(
                id = "ImportModpack.RetrieveLoader",
                title = androidText(R.string.download_modpack_get_loaders),
                icon = R.drawable.ic_build_outlined
            ) { _ ->
                val gameInfo = GameDownloadInfo(
                    gameVersion = horizonPackGameVersion(manifest),
                    customVersionName = targetVersionName,
                    rustEngineKind = RustEngineKind.HORIZON
                )
                val gameInstaller = GameInstaller(
                    context = context,
                    info = gameInfo,
                    scope = scope,
                    logOutputHolder = logOutputHolder
                )
                addPhases(
                    gameInstaller.getTaskPhase(
                        createIsolation = false,
                        onInstalled = { targetClientDir ->
                            val finalTask = TitledTask(
                                title = androidText(R.string.download_modpack_final_move),
                                runningIcon = R.drawable.ic_build_outlined,
                                task = createHorizonPackFinalTask(
                                    context = context,
                                    targetClientDir = targetClientDir,
                                    root = root,
                                    manifest = manifest,
                                    onFinally = onClearTemp
                                )
                            )
                            addPhases(listOf(buildPhase { add(finalTask) }))
                        }
                    )
                )
            }
        }
    )
}

/**
 * Final install step for a Horizon modpack: mark the new version as an
 * isolated Horizon instance, install all registry mods and copy overrides.
 */
fun createHorizonPackFinalTask(
    context: Context,
    targetClientDir: File,
    root: File,
    manifest: HorizonPackManifest,
    iconFile: File? = null,
    onFinally: suspend () -> Unit = {}
): Task = Task.runTask(
    id = "HorizonModpack.FinalInstall",
    dispatcher = Dispatchers.IO,
    task = { task ->
        task.updateProgress(-1f)
        VersionConfig.createIsolationForModPack(targetClientDir).apply {
            versionSummary = manifest.description
            setRustEngineKind(RustEngineKind.HORIZON)
        }.save()

        if (iconFile != null && iconFile.isFile) {
            val icon = getVersionIconFile(targetClientDir)
            if (icon.exists()) FileUtils.deleteQuietly(icon)
            iconFile.copyTo(icon)
            LocalFileRevisions.notifyChanged(icon)
        }

        installHorizonModpack(
            context = context,
            engineHome = targetClientDir,
            root = root,
            manifest = manifest,
            onMessage = { message ->
                task.updateMessage(androidText(message))
            },
            onBuildProgress = { progress ->
                if (progress == null) {
                    task.clearBuildProgress()
                } else {
                    task.updateBuildProgress(
                        name = progress.name,
                        state = progress.state,
                        ahead = progress.ahead,
                        seconds = progress.seconds,
                        projectId = progress.projectId
                    )
                }
            }
        )

        task.updateProgress(1f)
        task.updateMessage(androidText(R.string.download_install_clear_temp))
        onFinally()
    }
)

object HorizonPackParser : PackParser {
    override suspend fun parse(packFolder: File): AbstractPack? {
        val root = locateRealRoot(packFolder)
        if (!File(root, HORIZON_PACK_MANIFEST).isFile) return null
        return runCatching {
            withContext(Dispatchers.IO) {
                HorizonPackManifestParser.read(root)
            }
        }.onFailure {
            Logger.debug("HorizonPackParser", "Horizon modpack manifest is not valid", it)
        }.getOrNull()?.let { HorizonPack(root, it) }
    }

    override fun getIdentifier(): String = "Horizon"
}
