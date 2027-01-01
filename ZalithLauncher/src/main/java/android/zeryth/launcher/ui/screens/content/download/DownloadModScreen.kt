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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import android.zeryth.launcher.game.download.addon.downloadDependenciesForVersions
import android.zeryth.launcher.game.download.addon.downloadSingleForVersions
import android.zeryth.launcher.game.download.addon.platform.Platform
import android.zeryth.launcher.game.download.addon.platform.PlatformClasses
import android.zeryth.launcher.game.download.addon.quick.toQuickDownloadRequest
import android.zeryth.launcher.game.version.installed.VersionsManager
import android.zeryth.launcher.setting.MiscSettings
import android.zeryth.launcher.ui.screens.NestedNavDisplay
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.download.addon.download.DownloadAddonScreen
import android.zeryth.launcher.ui.screens.content.download.addon.elements.DownloadSingleOperation
import android.zeryth.launcher.ui.screens.content.download.addon.elements.QuickDownloadOperation
import android.zeryth.launcher.ui.screens.content.download.addon.search.SearchModScreen
import android.zeryth.launcher.ui.screens.navigateTo
import android.zeryth.launcher.ui.screens.onBack
import android.zeryth.launcher.ui.screens.rememberTransitionSpec
import android.zeryth.launcher.utils.network.isUsingMobileData
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel

@Composable
fun DownloadModScreen(
    key: NestedNavKey.DownloadMod,
    mainScreenKey: TitledNavKey?,
    downloadScreenKey: TitledNavKey?,
    downloadModScreenKey: TitledNavKey?,
    onCurrentKeyChange: (TitledNavKey?) -> Unit,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    eventViewModel: EventViewModel,
    lockedPlatform: Platform? = null
) {
    val backStack = key.backStack
    val stackTopKey = backStack.lastOrNull()
    val installedViewModel: DownloadModViewModel =
        viewModel(key = "download_mod_installed")

    LaunchedEffect(lockedPlatform) {
        installedViewModel.onPlatformChanged(
            lockedPlatform ?: MiscSettings.searchModPlatform.getValue()
        )
    }

    LaunchedEffect(stackTopKey) {
        onCurrentKeyChange(stackTopKey)
        // 进入模组搜索页或项目详情页时，重新扫描当前版本已安装的模组
        // 同版本重复扫描会直接复用内存与持久缓存，且不会清除已有的标注数据
        if (stackTopKey is NormalNavKey.SearchMod || stackTopKey is NormalNavKey.DownloadAddon) {
            installedViewModel.scan(VersionsManager.currentVersion.value)
        }
    }

    val context = LocalContext.current

    //当前版本本地已安装的模组项目，用于依赖项的已安装标注与默认勾选
    val installedByProject = installedViewModel.installedByProject
    val installedProjects = remember(installedByProject, installedViewModel.currentPlatform) {
        mapOf(installedViewModel.currentPlatform to installedByProject.keys.toSet())
    }

    //下载资源操作
    var operation by remember { mutableStateOf<DownloadSingleOperation>(DownloadSingleOperation.None) }
    DownloadSingleOperation(
        operation = operation,
        changeOperation = { operation = it },
        doInstall = { classes, version, gameVersions, dependencies ->
            downloadSingleForVersions(
                version = version,
                versions = gameVersions,
                folder = classes.versionFolder.folderName,
                submitError = submitError,
                context = context
            )
            downloadDependenciesForVersions(
                requests = dependencies,
                versions = gameVersions,
                submitError = submitError,
                context = context
            )
        },
        installedProjects = installedProjects,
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
                entry<NormalNavKey.SearchMod> {
                    SearchModScreen(
                        mainScreenKey = mainScreenKey,
                        downloadScreenKey = downloadScreenKey,
                        downloadModScreenKey = key,
                        downloadModScreenCurrentKey = downloadModScreenKey,
                        onPlatformChange = {
                            installedViewModel.onPlatformChanged(it)
                        },
                        lockedPlatform = lockedPlatform,
                        installedInfo = installedViewModel::checkProject,
                        swapToDownload = { platform, projectId, _ ->
                            backStack.navigateTo(
                                NormalNavKey.DownloadAddon(platform, projectId, PlatformClasses.MOD)
                            )
                        },
                        onQuickDownload = { data ->
                            data.toQuickDownloadRequest(PlatformClasses.MOD)?.let { request ->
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
                        currentKey = downloadModScreenKey,
                        key = addonKey,
                        eventViewModel = eventViewModel,
                        installedChecker = installedViewModel::checkVersion,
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