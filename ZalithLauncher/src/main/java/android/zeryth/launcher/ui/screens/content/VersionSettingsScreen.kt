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

package android.zeryth.launcher.ui.screens.content

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRailItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.entryProvider
import android.zeryth.launcher.R
import android.zeryth.launcher.game.download.addon.platform.Platform
import android.zeryth.launcher.game.download.addon.platform.PlatformClasses
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionsManager
import android.zeryth.launcher.notification.NotificationManager
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.base.VersionViewModelStoreScope
import android.zeryth.launcher.ui.components.AnimatedDirection
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.fadeEdge
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavDisplay
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.elements.CategoryIcon
import android.zeryth.launcher.ui.screens.content.elements.CategoryItem
import android.zeryth.launcher.ui.screens.content.versions.ModifyVersionScreen
import android.zeryth.launcher.ui.screens.content.versions.ModsManagerScreen
import android.zeryth.launcher.ui.screens.content.versions.RustContentLibraryScreen
import android.zeryth.launcher.ui.screens.content.versions.RustSettingsScreen
import android.zeryth.launcher.ui.screens.content.versions.SunriseModsScreen
import android.zeryth.launcher.ui.screens.content.versions.ResourcePackManageScreen
import android.zeryth.launcher.ui.screens.content.versions.SavesManagerScreen
import android.zeryth.launcher.ui.screens.content.versions.ScreenshotsManagerScreen
import android.zeryth.launcher.ui.screens.content.versions.ServerListScreen
import android.zeryth.launcher.ui.screens.content.versions.ShadersManagerScreen
import android.zeryth.launcher.ui.screens.content.versions.VersionConfigScreen
import android.zeryth.launcher.ui.screens.content.versions.VersionOverViewScreen
import android.zeryth.launcher.ui.screens.navigateOnce
import android.zeryth.launcher.ui.screens.onBack
import android.zeryth.launcher.ui.screens.rememberTransitionSpec
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import android.zeryth.launcher.viewmodel.ModifyOperation
import android.zeryth.launcher.viewmodel.ModifyPayload
import android.zeryth.launcher.viewmodel.ModifyVersionViewModel
import android.zeryth.launcher.viewmodel.ScreenBackStackViewModel
import android.zeryth.launcher.viewmodel.sendToast

@Composable
fun VersionSettingsScreen(
    key: NestedNavKey.VersionSettings,
    modifyViewModel: ModifyVersionViewModel,
    backScreenViewModel: ScreenBackStackViewModel,
    backToMainScreen: () -> Unit,
    onExportModpack: () -> Unit,
    eventViewModel: EventViewModel,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    val context = LocalContext.current

    val cBackToMainScreen by rememberUpdatedState(backToMainScreen)
    DisposableEffect(key) {
        val listener = object : suspend () -> Unit {
            override suspend fun invoke() {
                cBackToMainScreen()
            }
        }
        VersionsManager.registerListener(listener)
        onDispose {
            VersionsManager.unregisterListener(listener)
        }
    }

    VersionViewModelStoreScope(version = key.version) {
        val isHorizon = remember(key.version) {
            RustContentStore.horizonEngineHomeFor(key.version) != null
        }
        BaseScreen(
            screenKey = key,
            currentKey = backScreenViewModel.mainScreen.currentKey
        ) { isVisible ->
            Row(modifier = Modifier.fillMaxSize()) {
                TabMenu(
                    isVisible = isVisible,
                    backStack = key.backStack,
                    versionsScreenKey = key.currentKey,
                    isRustEngine = key.version.isRustEngine(),
                    isHorizon = isHorizon,
                    modifier = Modifier.fillMaxHeight()
                )

                NavigationUI(
                    modifier = Modifier.fillMaxHeight(),
                    key = key,
                    isHorizon = isHorizon,
                    modifyViewModel = modifyViewModel,
                    backScreenViewModel = backScreenViewModel,
                    versionsScreenKey = key.currentKey,
                    onCurrentKeyChange = { newKey ->
                        key.currentKey = newKey
                    },
                    backToMainScreen = backToMainScreen,
                    onExport = onExportModpack,
                    version = key.version,
                    onModify = { payload ->
                        if (modifyViewModel.installOperation !is ModifyOperation.None) {
                            //不是待修改状态，拒绝此次修改
                            return@NavigationUI
                        }
                        if (!NotificationManager.checkNotificationEnabled(context)) {
                            //警告通知权限
                            modifyViewModel.installOperation = ModifyOperation.WarningForNotification(payload)
                        } else {
                            modifyViewModel.installOperation = ModifyOperation.Confirm(payload)
                        }
                    },
                    eventViewModel = eventViewModel,
                    submitError = submitError
                )
            }
        }
    }
}

private val settingItems = listOf(
    CategoryItem(NormalNavKey.Versions.OverView, { CategoryIcon(R.drawable.ic_dashboard_outlined, R.string.versions_settings_overview) }, R.string.versions_settings_overview),
    CategoryItem(NormalNavKey.Versions.Config, { CategoryIcon(R.drawable.ic_build_outlined, R.string.versions_settings_config) }, R.string.versions_settings_config),
    CategoryItem(NormalNavKey.Versions.ModifyVersion, { CategoryIcon(R.drawable.ic_edit_outlined, R.string.versions_modify_version) }, R.string.versions_modify_version),
    CategoryItem(NormalNavKey.Versions.ModsManager, { CategoryIcon(R.drawable.ic_extension_outlined, R.string.mods_manage) }, R.string.mods_manage, division = true),
    CategoryItem(NormalNavKey.Versions.ContentLibrary, { CategoryIcon(R.drawable.ic_folder_outlined, R.string.versions_settings_content_library) }, R.string.versions_settings_content_library),
    CategoryItem(NormalNavKey.Versions.SavesManager, { CategoryIcon(R.drawable.ic_public, R.string.saves_manage) }, R.string.saves_manage),
    CategoryItem(NormalNavKey.Versions.ResourcePackManager, { CategoryIcon(R.drawable.ic_format_paint_outlined, R.string.resource_pack_manage) }, R.string.resource_pack_manage),
    CategoryItem(NormalNavKey.Versions.ShadersManager, { CategoryIcon(R.drawable.ic_lightbulb, R.string.shader_pack_manage) }, R.string.shader_pack_manage),
    CategoryItem(NormalNavKey.Versions.ScreenshotsManager, { CategoryIcon(R.drawable.ic_photo_library_outlined, R.string.screenshots_manage) }, R.string.screenshots_manage),
    CategoryItem(NormalNavKey.Versions.RustSettings, { CategoryIcon(R.drawable.ic_settings_filled, R.string.versions_settings_rust_settings) }, R.string.versions_settings_rust_settings),
    CategoryItem(NormalNavKey.Versions.ServerList, { CategoryIcon(R.drawable.ic_dns_outlined, R.string.servers_list) }, R.string.servers_list, division = true),
)

@Composable
private fun TabMenu(
    isVisible: Boolean,
    backStack: NavBackStack<TitledNavKey>,
    versionsScreenKey: TitledNavKey?,
    isRustEngine: Boolean = false,
    isHorizon: Boolean = false,
    modifier: Modifier = Modifier
) {
    // Rust-engine instances mirror the Sunrise launcher's sidebar inside the
    // version manager: Mods (Sunrise registry/.smod), Native Mods, Installed
    // content library, resource packs/shaders (shared folders, Java screens),
    // engine settings and skins. Java-only Config/Modify are hidden; Java
    // instances vice versa hide the Rust-only entries. Horizon has no Engine
    // Settings screen, so that entry is Starling-only.
    val items = if (isRustEngine) {
        settingItems.filterNot { item ->
            item.key is NormalNavKey.Versions.Config ||
                item.key is NormalNavKey.Versions.ModifyVersion ||
                (isHorizon && item.key is NormalNavKey.Versions.RustSettings) ||
                (isHorizon && item.key is NormalNavKey.Versions.ContentLibrary)
        }
    } else {
        settingItems.filterNot {
            it.key is NormalNavKey.Versions.ContentLibrary ||
                it.key is NormalNavKey.Versions.RustSettings
        }
    }
    val ctx = rememberAnimatedContext(isVisible = isVisible)

    val scrollState = rememberScrollState()
    Column(
        modifier = modifier
            .fadeEdge(scrollState)
            .width(IntrinsicSize.Min)
            .padding(start = 8.dp)
            .animated(ctx, from = AnimatedDirection.Left)
            .verticalScroll(scrollState),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        items.forEach { item ->
            if (item.division) {
                HorizontalDivider(
                    modifier = Modifier
                        .padding(vertical = 12.dp)
                        .fillMaxWidth(0.4f)
                        .alpha(0.4f),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            NavigationRailItem(
                selected = versionsScreenKey === item.key,
                onClick = {
                    backStack.navigateOnce(item.key)
                },
                icon = {
                    item.icon()
                },
                label = {
                    MarqueeText(
                        text = stringResource(item.textRes),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun NavigationUI(
    modifier: Modifier = Modifier,
    key: NestedNavKey.VersionSettings,
    isHorizon: Boolean = false,
    modifyViewModel: ModifyVersionViewModel,
    backScreenViewModel: ScreenBackStackViewModel,
    versionsScreenKey: TitledNavKey?,
    onCurrentKeyChange: (TitledNavKey?) -> Unit,
    backToMainScreen: () -> Unit,
    onExport: () -> Unit,
    version: Version,
    onModify: (ModifyPayload) -> Unit,
    eventViewModel: EventViewModel,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    val mainScreenKey = backScreenViewModel.mainScreen.currentKey

    val backStack = key.backStack
    val stackTopKey = backStack.lastOrNull()
    LaunchedEffect(stackTopKey) {
        onCurrentKeyChange(stackTopKey)
    }

    if (backStack.isNotEmpty()) {
        NestedNavDisplay(
            ownerKey = key,
            backStack = backStack,
            modifier = modifier,
            onBack = {
                onBack(backStack)
            },
            transitionSpec = rememberTransitionSpec(),
            popTransitionSpec = rememberTransitionSpec(),
            entryProvider = entryProvider {
                entry<NormalNavKey.Versions.OverView> {
                    VersionOverViewScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        backToMainScreen = backToMainScreen,
                        onExport = onExport,
                        version = version,
                        eventViewModel = eventViewModel,
                        submitError = submitError
                    )
                }
                entry<NormalNavKey.Versions.Config> {
                    VersionConfigScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        backToMainScreen = backToMainScreen,
                        onCheckVulkan = { request ->
                            eventViewModel.sendEvent(
                                EventViewModel.Event.VulkanCheck(request)
                            )
                        },
                        showToast = { text ->
                            eventViewModel.sendToast(text)
                        },
                        submitError = submitError
                    )
                }
                entry<NormalNavKey.Versions.ModifyVersion> {
                    ModifyVersionScreen(
                        viewModel = modifyViewModel,
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        eventViewModel = eventViewModel,
                        onModify = onModify
                    )
                }
                entry(NormalNavKey.Versions.ModsManager) {
                    if (version.isRustEngine()) {
                        if (isHorizon) {
                            RustContentLibraryScreen(
                                mainScreenKey = mainScreenKey,
                                versionsScreenKey = versionsScreenKey,
                                backToMainScreen = backToMainScreen,
                                version = version,
                                eventViewModel = eventViewModel,
                                submitError = submitError,
                                swapToDownload = {
                                    backScreenViewModel.navigateToDownload(
                                        targetScreen = backScreenViewModel.downloadModScreen,
                                        lockModPlatform = Platform.HORIZON
                                    )
                                },
                                screenKey = NormalNavKey.Versions.ModsManager
                            )
                        } else {
                            SunriseModsScreen(
                                mainScreenKey = mainScreenKey,
                                versionsScreenKey = versionsScreenKey,
                                backToMainScreen = backToMainScreen,
                                version = version,
                                eventViewModel = eventViewModel,
                                submitError = submitError
                            )
                        }
                    } else {
                    ModsManagerScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        backToMainScreen = backToMainScreen,
                        swapToDownload = {
                            backScreenViewModel.navigateToDownload(
                                targetScreen = backScreenViewModel.downloadModScreen
                            )
                        },
                        onSwapMoreInfo = { projectId, platform ->
                            backScreenViewModel.mainScreen.removeAndNavigateTo(
                                NestedNavKey.AddonInfo::class,
                                NestedNavKey.AddonInfo(platform, projectId, PlatformClasses.MOD)
                            )
                        },
                        onSwapModifyVersion = {
                            backStack.navigateOnce(NormalNavKey.Versions.ModifyVersion)
                        },
                        eventViewModel = eventViewModel,
                        submitError = submitError
                    )
                    }
                }
                entry<NormalNavKey.Versions.ContentLibrary> {
                    RustContentLibraryScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        backToMainScreen = backToMainScreen,
                        version = version,
                        eventViewModel = eventViewModel,
                        submitError = submitError,
                        swapToDownload = {
                            backScreenViewModel.navigateToDownload(
                                targetScreen = backScreenViewModel.downloadModScreen,
                                lockModPlatform = if (
                                    RustContentStore.horizonEngineHomeFor(version) != null
                                ) {
                                    Platform.HORIZON
                                } else {
                                    null
                                }
                            )
                        }
                    )
                }
                entry<NormalNavKey.Versions.RustSettings> {
                    RustSettingsScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        backToMainScreen = backToMainScreen,
                        version = version,
                        eventViewModel = eventViewModel
                    )
                }
                entry<NormalNavKey.Versions.SavesManager> {
                    SavesManagerScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        backToMainScreen = backToMainScreen,
                        swapToDownload = {
                            backScreenViewModel.navigateToDownload(
                                targetScreen = backScreenViewModel.downloadSavesScreen
                            )
                        },
                        onQuickPlay = { version, saveName ->
                            eventViewModel.sendEvent(
                                EventViewModel.Event.Launch.PlaySave(
                                    version = version,
                                    saveName = saveName
                                )
                            )
                        },
                        submitError = submitError
                    )
                }
                entry<NormalNavKey.Versions.ResourcePackManager> {
                    ResourcePackManageScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        backToMainScreen = backToMainScreen,
                        swapToDownload =  {
                            backScreenViewModel.navigateToDownload(
                                targetScreen = backScreenViewModel.downloadResourcePackScreen
                            )
                        },
                        submitError = submitError
                    )
                }
                entry<NormalNavKey.Versions.ShadersManager> {
                    ShadersManagerScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        backToMainScreen = backToMainScreen,
                        swapToDownload = {
                            backScreenViewModel.navigateToDownload(
                                targetScreen = backScreenViewModel.downloadShadersScreen
                            )
                        },
                        submitError = submitError
                    )
                }
                entry<NormalNavKey.Versions.ScreenshotsManager> {
                    ScreenshotsManagerScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        backToMainScreen = backToMainScreen,
                        eventViewModel = eventViewModel,
                        submitError = submitError
                    )
                }
                entry<NormalNavKey.Versions.ServerList> {
                    ServerListScreen(
                        mainScreenKey = mainScreenKey,
                        versionsScreenKey = versionsScreenKey,
                        version = version,
                        onQuickPlay = { version, address ->
                            eventViewModel.sendEvent(
                                EventViewModel.Event.Launch.PlayServer(
                                    version = version,
                                    address = address
                                )
                            )
                        },
                        backToMainScreen = backToMainScreen,
                    )
                }
            }
        )
    } else {
        Box(modifier)
    }
}
