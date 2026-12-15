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

package android.zeryth.launcher.ui.screens.content.versions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.zeryth.launcher.R
import android.zeryth.launcher.context.copyLocalFile
import android.zeryth.launcher.contract.MediaPickerContract
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.coroutine.TaskSystem
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionFolders
import android.zeryth.launcher.game.version.installed.VersionsManager
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.AnimatedColumn
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.SimpleAlertDialog
import android.zeryth.launcher.ui.components.SimpleEditDialog
import android.zeryth.launcher.ui.components.SimpleTaskDialog
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberLocalImageModel
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.elements.DeleteVersionDialog
import android.zeryth.launcher.ui.screens.content.elements.ImportFileButton
import android.zeryth.launcher.ui.screens.content.elements.RenameVersionDialog
import android.zeryth.launcher.ui.screens.content.home.version.VersionCardDir
import android.zeryth.launcher.ui.screens.content.home.version.VersionCardManager
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionOverviewItem
import android.zeryth.launcher.ui.components.LocalFileRevisions
import android.zeryth.launcher.utils.file.ensureDirectory
import android.zeryth.launcher.utils.image.isImageFile
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.string.getMessageOrToString
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import org.apache.commons.io.FileUtils
import java.io.File

private const val TAG = "VersionOverView"

@Composable
fun VersionOverViewScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    backToMainScreen: () -> Unit,
    onExport: () -> Unit,
    eventViewModel: EventViewModel,
    version: Version,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.OverView, versionsScreenKey, false)
    ) { isVisible ->
        var versionSummary by remember { mutableStateOf(version.getVersionSummary()) }

        var versionsOperation by remember { mutableStateOf<VersionsOperation>(VersionsOperation.None) }
        VersionsOperation(
            versionsOperation = versionsOperation,
            updateOperation = { versionsOperation = it },
            submitError = submitError,
            resetIcon = {
                val iconFile = version.getVersionIconFile()
                FileUtils.deleteQuietly(iconFile)
                LocalFileRevisions.notifyChanged(iconFile)
            },
            setVersionSummary = { value ->
                version.getVersionConfig().apply {
                    this.versionSummary = value
                    save()
                }
                versionSummary = version.getVersionSummary()
            }
        )

        AnimatedColumn(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScrollWithBar(state = rememberScrollState())
                .padding(all = 12.dp),
            isVisible = isVisible
        ) {
            AnimatedItem { ctx ->
                VersionInfoLayout(
                    modifier = Modifier.animated(ctx),
                    version = version,
                    versionSummary = versionSummary,
                    submitError = submitError,
                    onIconPicked = {
                        versionsOperation = VersionsOperation.None
                    },
                    resetIcon = { versionsOperation = VersionsOperation.ResetIconAlert }
                )
            }

            AnimatedItem { ctx ->
                VersionManagementLayout(
                    modifier = Modifier.animated(ctx),
                    version = version,
                    onShareLog = { logFile ->
                        eventViewModel.sendEvent(
                            EventViewModel.Event.LogShare.ShareGameLog(logFile)
                        )
                    },
                    onEditSummary = { versionsOperation = VersionsOperation.EditSummary(version) },
                    onRename = { versionsOperation = VersionsOperation.Rename(version) },
                    onExport = onExport,
                    onDelete = { versionsOperation = VersionsOperation.Delete(version) }
                )
            }

            AnimatedItem { ctx ->
                VersionQuickActions(
                    modifier = Modifier.animated(ctx),
                    isRustEngine = version.isRustEngine(),
                    accessFolder = { path ->
                        val folder = if (path.isEmpty()) {
                            version.getGameDir()
                        } else {
                            File(version.getGameDir(), path)
                        }
                        runCatching {
                            folder.ensureDirectory()
                        }.onFailure { e ->
                            submitError(
                                ErrorViewModel.ThrowableMessage(
                                    title = androidText(R.string.error_create_dir, folder.absolutePath),
                                    message = androidText(e.getMessageOrToString())
                                )
                            )
                            return@VersionQuickActions
                        }
                        eventViewModel.sendEvent(
                            EventViewModel.Event.OpenFileManager(
                                rootPath = version.getGameHome(),
                                currentPath = folder.absolutePath,
                            )
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun VersionInfoLayout(
    modifier: Modifier = Modifier,
    version: Version,
    versionSummary: String,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    onIconPicked: () -> Unit = {},
    resetIcon: () -> Unit = {}
) {
    val context = LocalContext.current
    val errorImportImageText = stringResource(R.string.error_import_image)
    val iconFile = remember(version) {
        version.getVersionIconFile()
    }
    val iconModel = rememberLocalImageModel(iconFile)

    VersionChunkBackground(
        modifier = modifier,
        paddingValues = PaddingValues(all = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(all = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VersionOverviewItem(
                modifier = Modifier
                    .padding(start = 4.dp)
                    .weight(1f),
                version = version,
                versionSummary = versionSummary
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                //添加卡片到主界面
                val cardExists by remember(version) {
                    VersionCardManager.cards.map { states ->
                        states.any {
                            it.record.versionName == version.getVersionName() &&
                                    it.record.dir == VersionCardDir.fromGameHome(version.getGameHome())
                        }
                    }
                }.collectAsStateWithLifecycle(
                    VersionCardManager.hasCard(version.getVersionName(), version.getGameHome())
                )
                IconTextButton(
                    onClick = { VersionCardManager.addCard(version) },
                    painter = painterResource(R.drawable.ic_add_box_outlined),
                    contentDescription = stringResource(R.string.home_add_version_card),
                    text = stringResource(R.string.home_add_version_card),
                    enabled = !cardExists
                )

                ImportFileButton(
                    contract = MediaPickerContract(
                        allowImages = true,
                        allowVideos = false,
                        allowMultiple = false
                    ),
                    onLaunch = { launcher ->
                        launcher.launch(Unit)
                    },
                    progressOutput = { uri ->
                        uri?.get(0)?.let { result ->
                            TaskSystem.submitTask(
                                Task.runTask(
                                    dispatcher = Dispatchers.IO,
                                    task = {
                                        context.copyLocalFile(result, iconFile)
                                        if (!iconFile.isImageFile()) error("The selected file is not an image!")
                                    },
                                    onError = { e ->
                                        Logger.error(TAG, "Failed to import icon!", e)
                                        FileUtils.deleteQuietly(iconFile)
                                        LocalFileRevisions.notifyChanged(iconFile)
                                        submitError(
                                            ErrorViewModel.ThrowableMessage(
                                                title = androidText(errorImportImageText),
                                                message = androidText(e.getMessageOrToString())
                                            )
                                        )
                                    },
                                    onFinally = onIconPicked
                                )
                            )
                        }
                    },
                    painter = painterResource(R.drawable.ic_image_outlined),
                    text = stringResource(R.string.versions_overview_custom_version_icon)
                )
                if (iconModel != null) {
                    IconTextButton(
                        onClick = resetIcon,
                        painter = painterResource(R.drawable.ic_restart_alt),
                        contentDescription = stringResource(R.string.versions_overview_reset_version_icon),
                        text = stringResource(R.string.versions_overview_reset_version_icon)
                    )
                }
            }
        }
    }
}

@Composable
private fun VersionManagementLayout(
    modifier: Modifier = Modifier,
    version: Version,
    onShareLog: (File) -> Unit,
    onEditSummary: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val logFile = remember(version) {
        version.getLatestLog()
    }
    val logExists = remember(logFile) {
        logFile.exists()
    }

    VersionChunkBackground(
        modifier = modifier,
        paddingValues = PaddingValues(all = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Text(
                modifier = Modifier
                    .padding(horizontal = 8.dp)
                    .padding(top = 4.dp, bottom = 8.dp),
                text = stringResource(R.string.versions_settings_overview_management),
                style = MaterialTheme.typography.labelLarge
            )

            FlowRow {
                OutlinedButton(
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = onEditSummary
                ) {
                    Text(
                        text = stringResource(R.string.versions_overview_edit_version_summary)
                    )
                }
                OutlinedButton(
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = onRename
                ) {
                    Text(
                        text = stringResource(R.string.versions_manage_rename_version)
                    )
                }
                // Rust-engine instances: no modpack export (no Java mods to pack) and
                // no running log (the Java launcher never runs this version).
                if (!version.isRustEngine()) {
                    OutlinedButton(
                        modifier = Modifier.padding(end = 12.dp),
                        onClick = onExport
                    ) {
                        Text(
                            text = stringResource(R.string.versions_export)
                        )
                    }
                    OutlinedButton(
                        modifier = Modifier.padding(end = 12.dp),
                        enabled = logExists,
                        onClick = {
                            onShareLog(logFile)
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.versions_overview_log)
                        )
                    }
                }
                OutlinedButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.versions_manage_delete_version)
                    )
                }
            }
        }
    }
}

@Composable
private fun VersionQuickActions(
    modifier: Modifier = Modifier,
    isRustEngine: Boolean = false,
    accessFolder: (folderName: String) -> Unit = {}
) {
    VersionChunkBackground(
        modifier = modifier,
        paddingValues = PaddingValues(all = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Text(
                modifier = Modifier
                    .padding(horizontal = 8.dp)
                    .padding(top = 4.dp, bottom = 8.dp),
                text = stringResource(R.string.versions_settings_overview_quick_actions),
                style = MaterialTheme.typography.labelLarge
            )

            FlowRow {
                OutlinedButton(
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = { accessFolder("") }
                ) {
                    Text(
                        text = stringResource(R.string.versions_overview_version_folder)
                    )
                }
                OutlinedButton(
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = { accessFolder(VersionFolders.SAVES.folderName) }
                ) {
                    Text(
                        text = stringResource(R.string.versions_overview_saves_folder)
                    )
                }
                // Rust-engine instances manage packs/mods inside the engine, so the
                // Java-side folders are not offered as quick actions.
                if (!isRustEngine) {
                    OutlinedButton(
                        modifier = Modifier.padding(end = 12.dp),
                        onClick = { accessFolder(VersionFolders.RESOURCE_PACK.folderName) }
                    ) {
                        Text(
                            text = stringResource(R.string.versions_overview_resource_pack_folder)
                        )
                    }
                    OutlinedButton(
                        modifier = Modifier.padding(end = 12.dp),
                        onClick = { accessFolder(VersionFolders.SHADERS.folderName) }
                    ) {
                        Text(
                            text = stringResource(R.string.versions_overview_shaders_pack_folder)
                        )
                    }
                    OutlinedButton(
                        modifier = Modifier.padding(end = 12.dp),
                        onClick = { accessFolder(VersionFolders.MOD.folderName) }
                    ) {
                        Text(
                            text = stringResource(R.string.versions_overview_mod_folder)
                        )
                    }
                }
                OutlinedButton(
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = { accessFolder("screenshots") }
                ) {
                    Text(
                        text = stringResource(R.string.versions_overview_screenshot_folder)
                    )
                }
                OutlinedButton(
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = { accessFolder("logs") }
                ) {
                    Text(
                        text = stringResource(R.string.versions_overview_logs_folder)
                    )
                }
                OutlinedButton(
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = { accessFolder("crash-reports") }
                ) {
                    Text(
                        text = stringResource(R.string.versions_overview_crash_report_folder)
                    )
                }
            }
        }
    }
}

/**
 * 版本概览操作
 */
sealed interface VersionsOperation {
    data object None: VersionsOperation
    data object ResetIconAlert: VersionsOperation
    data class EditSummary(val version: Version): VersionsOperation
    data class Rename(val version: Version): VersionsOperation
    data class Delete(val version: Version): VersionsOperation
    data class RunTask(val title: Int, val task: suspend () -> Unit): VersionsOperation
}

@Composable
private fun VersionsOperation(
    versionsOperation: VersionsOperation,
    updateOperation: (VersionsOperation) -> Unit,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    resetIcon: () -> Unit = {},
    setVersionSummary: (String) -> Unit = {}
) {
    when(versionsOperation) {
        is VersionsOperation.None -> {}
        is VersionsOperation.ResetIconAlert -> {
            SimpleAlertDialog(
                title = stringResource(R.string.generic_reset),
                text = stringResource(R.string.versions_overview_reset_version_icon_message),
                onDismiss = { updateOperation(VersionsOperation.None) },
                onConfirm = {
                    resetIcon()
                    updateOperation(VersionsOperation.None)
                }
            )
        }
        is VersionsOperation.Rename -> {
            RenameVersionDialog(
                version = versionsOperation.version,
                onDismissRequest = { updateOperation(VersionsOperation.None) },
                onConfirm = {
                    updateOperation(
                        VersionsOperation.RunTask(
                            title = R.string.versions_manage_rename_version,
                            task = {
                                VersionsManager.renameVersion(versionsOperation.version, it)
                                VersionCardManager.onVersionRenamed(
                                    gameHome = versionsOperation.version.getGameHome(),
                                    oldName = versionsOperation.version.getVersionName(),
                                    newName = it
                                )
                            }
                        )
                    )
                }
            )
        }
        is VersionsOperation.Delete -> {
            val version = versionsOperation.version

            DeleteVersionDialog(
                version = version,
                onDismissRequest = { updateOperation(VersionsOperation.None) },
                onConfirm = { title, task ->
                    updateOperation(
                        VersionsOperation.RunTask(
                            title = title,
                            task = task
                        )
                    )
                }
            )
        }
        is VersionsOperation.EditSummary -> {
            val version = versionsOperation.version
            var value by remember { mutableStateOf(version.getVersionConfig().versionSummary) }

            SimpleEditDialog(
                title = stringResource(R.string.versions_overview_edit_version_summary),
                value = value,
                onValueChange = { value = it },
                label = {
                    Text(text = stringResource(R.string.versions_overview_edit_version_summary_label))
                },
                singleLine = true,
                onDismissRequest = { updateOperation(VersionsOperation.None) },
                onConfirm = {
                    setVersionSummary(value)
                    updateOperation(VersionsOperation.None)
                }
            )
        }
        is VersionsOperation.RunTask -> {
            val errorMessage = stringResource(R.string.versions_manage_task_error)
            SimpleTaskDialog(
                title = stringResource(versionsOperation.title),
                task = versionsOperation.task,
                context = Dispatchers.IO,
                onDismiss = { updateOperation(VersionsOperation.None) },
                onError = { e ->
                    Logger.error(TAG, "Failed to run task.", e)
                    submitError(
                        ErrorViewModel.ThrowableMessage(
                            title = androidText(errorMessage),
                            message = androidText(e.getMessageOrToString())
                        )
                    )
                }
            )
        }
    }
}

