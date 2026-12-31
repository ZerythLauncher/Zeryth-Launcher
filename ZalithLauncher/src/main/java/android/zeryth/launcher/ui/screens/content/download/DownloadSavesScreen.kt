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

package android.zeryth.launcher.ui.screens.content.download

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import android.zeryth.launcher.game.download.addon.downloadDependenciesForVersions
import android.zeryth.launcher.game.download.addon.downloadSingleForVersions
import android.zeryth.launcher.game.download.addon.platform.PlatformClasses
import android.zeryth.launcher.game.download.addon.quick.toQuickDownloadRequest
import android.zeryth.launcher.game.version.saves.unpackSaveZip
import android.zeryth.launcher.ui.screens.NestedNavDisplay
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.download.addon.download.DownloadAddonScreen
import android.zeryth.launcher.ui.screens.content.download.addon.elements.DownloadSingleOperation
import android.zeryth.launcher.ui.screens.content.download.addon.elements.QuickDownloadOperation
import android.zeryth.launcher.ui.screens.content.download.addon.search.SearchSavesScreen
import android.zeryth.launcher.ui.screens.navigateTo
import android.zeryth.launcher.ui.screens.onBack
import android.zeryth.launcher.ui.screens.rememberTransitionSpec
import android.zeryth.launcher.utils.network.isUsingMobileData
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.apache.commons.io.FileUtils
import java.io.File

@Composable
fun DownloadSavesScreen(
    key: NestedNavKey.DownloadSaves,
    mainScreenKey: TitledNavKey?,
    downloadScreenKey: TitledNavKey?,
    downloadSavesScreenKey: TitledNavKey?,
    onCurrentKeyChange: (TitledNavKey?) -> Unit,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    eventViewModel: EventViewModel
) {
    val backStack = key.backStack
    val stackTopKey = backStack.lastOrNull()
    LaunchedEffect(stackTopKey) {
        onCurrentKeyChange(stackTopKey)
    }

    val context = LocalContext.current

    //下载资源操作
    var operation by remember { mutableStateOf<DownloadSingleOperation>(DownloadSingleOperation.None) }
    DownloadSingleOperation(
        operation = operation,
        changeOperation = { operation = it },
        doInstall = { classes, version, versions, dependencies ->
            downloadSingleForVersions(
                version = version,
                versions = versions,
                folder = classes.versionFolder.folderName,
                onFileCopied = { file, folder ->
                    unpackSaveZip(
                        zipFile = file,
                        targetPath = folder
                    )
                },
                onFileCancelled = { file, folder ->
                    CoroutineScope(Dispatchers.IO).launch {
                        FileUtils.deleteQuietly(
                            File(folder, file.nameWithoutExtension)
                        )
                    }
                },
                submitError = submitError,
                context = context
            )
            downloadDependenciesForVersions(
                requests = dependencies,
                versions = versions,
                submitError = submitError,
                context = context
            )
        },
        onDependencyClicked = { platform, projectId, classes ->
            backStack.navigateTo(
                NormalNavKey.DownloadAddon(platform, projectId, classes)
            )
        }
    )

    var quickOperation by remember {
        mutableStateOf<QuickDownloadOperation>(QuickDownloadOperation.None)
    }
    QuickDownloadOperation(
        operation = quickOperation,
        changeOperation = { quickOperation = it },
        submitError = submitError
    )

    if (backStack.isNotEmpty()) {
        NestedNavDisplay(
            ownerKey = key,
            backStack = backStack,
            modifier = Modifier.fillMaxSize(),
            onBack = {
                onBack(backStack)
            },
            extraDecorators = listOf(
                rememberViewModelStoreNavEntryDecorator()
            ),
            transitionSpec = rememberTransitionSpec(),
            popTransitionSpec = rememberTransitionSpec(),
            entryProvider = entryProvider {
                entry<NormalNavKey.SearchSaves> {
                    SearchSavesScreen(
                        mainScreenKey = mainScreenKey,
                        downloadScreenKey = downloadScreenKey,
                        downloadSavesScreenKey = key,
                        downloadSavesScreenCurrentKey = downloadSavesScreenKey,
                        swapToDownload = { platform, projectId, _ ->
                            backStack.navigateTo(
                                NormalNavKey.DownloadAddon(platform, projectId, PlatformClasses.SAVES)
                            )
                        },
                        onQuickDownload = { data ->
                            data.toQuickDownloadRequest(PlatformClasses.SAVES)?.let { request ->
                                quickOperation = QuickDownloadOperation.SelectVersion(request)
                            }
                        },
                    )
                }
                entry<NormalNavKey.DownloadAddon> { addonKey ->
                    DownloadAddonScreen(
                        mainScreenKey = mainScreenKey,
                        parentScreenKey = key,
                        parentCurrentKey = downloadScreenKey,
                        currentKey = downloadSavesScreenKey,
                        key = addonKey,
                        eventViewModel = eventViewModel,
                        onItemClicked = { classes, version, _, deps ->
                            operation = if (isUsingMobileData(context)) {
                                DownloadSingleOperation.WarningForMobileData(classes, version, deps)
                            } else {
                                DownloadSingleOperation.SelectVersion(classes, version, deps)
                            }
                        }
                    )
                }
            }
        )
    } else {
        Box(Modifier.fillMaxSize())
    }
}