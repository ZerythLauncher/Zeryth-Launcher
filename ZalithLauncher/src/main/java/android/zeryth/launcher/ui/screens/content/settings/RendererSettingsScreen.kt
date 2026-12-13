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

package android.zeryth.launcher.ui.screens.content.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.plugin.Plugin
import android.zeryth.launcher.game.plugin.driver.Driver
import android.zeryth.launcher.game.plugin.driver.DriverPluginManager
import android.zeryth.launcher.game.renderer.ConfigurableRenderer
import android.zeryth.launcher.game.renderer.LoadedRenderer
import android.zeryth.launcher.game.renderer.Renderers
import android.zeryth.launcher.game.renderer.config.RendererConfigChanges
import android.zeryth.launcher.game.renderer.loadRenderer
import android.zeryth.launcher.game.version.installed.GraphicsApi
import android.zeryth.launcher.path.URL_CLOUD_DRIVE_DRIVER_PLUGINS
import android.zeryth.launcher.path.URL_CLOUD_RENDERER_PLUGINS
import android.zeryth.launcher.path.URL_GITHUB_DRIVER_PLUGINS
import android.zeryth.launcher.path.URL_GITHUB_RENDERER_PLUGINS
import android.zeryth.launcher.setting.RendererSettings
import android.zeryth.launcher.setting.enums.ResolutionRule
import android.zeryth.launcher.setting.unit.floatRange
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.AnimatedColumn
import android.zeryth.launcher.ui.components.IntInputField
import android.zeryth.launcher.ui.components.SimpleAlertDialog
import android.zeryth.launcher.ui.components.TitleAndSummary
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.settings.layouts.CardPosition
import android.zeryth.launcher.ui.screens.content.settings.layouts.IntSliderSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.ListSettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCard
import android.zeryth.launcher.ui.screens.content.settings.layouts.SettingsCardColumn
import android.zeryth.launcher.ui.screens.content.settings.layouts.SwitchSettingsCard
import android.zeryth.launcher.utils.animation.getAnimateTween
import android.zeryth.launcher.utils.customResolutionRange
import android.zeryth.launcher.utils.device.checkVulkanSupport
import android.zeryth.launcher.utils.ensureCustomResolutionInitialized
import android.zeryth.launcher.utils.getRealScreenSize
import android.zeryth.launcher.utils.isAdrenoGPU
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.zeryth.launcher.viewmodel.EventViewModel
import android.zeryth.launcher.viewmodel.sendDLPlugin

@Composable
fun RendererSettingsScreen(
    key: NestedNavKey.Settings,
    settingsScreenKey: TitledNavKey?,
    mainScreenKey: TitledNavKey?,
    eventViewModel: EventViewModel,
) {
    BaseScreen(
        Triple(key, mainScreenKey, false),
        Triple(NormalNavKey.Settings.Renderer, settingsScreenKey, false)
    ) { isVisible ->
        AnimatedColumn(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScrollWithBar(state = rememberScrollState())
                .padding(all = 12.dp),
            isVisible = isVisible
        ) {
            AnimatedItem { ctx ->
                SettingsCardColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animated(ctx)
                ) {
                    val currentRendererId = RendererSettings.renderer.state
                    val currentRenderer = remember(currentRendererId) {
                        Renderers.getRenderers()
                            .find { it.getUniqueIdentifier() == currentRendererId }
                    }
                    val configurableRenderer = remember(currentRenderer) {
                        (currentRenderer as? ConfigurableRenderer)
                            ?.takeIf { it.configSpec.entries.isNotEmpty() }
                    }
                    var showConfigDialog by remember { mutableStateOf(false) }

                    val configRevision = RendererConfigChanges.revision
                    val loadedRenderers by produceState(
                        initialValue = emptyMap(),
                        key1 = configRevision
                    ) {
                        value = withContext(Dispatchers.IO) {
                            Renderers.getRenderers().associateBy({ it.getUniqueIdentifier() }) { renderer ->
                                loadRenderer(renderer, version = null)
                            }
                        }
                    }

                    ListSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Top,
                        unit = RendererSettings.renderer,
                        items = Renderers.getRenderers(),
                        title = stringResource(R.string.settings_renderer_global_renderer_title),
                        summary = stringResource(R.string.settings_renderer_global_renderer_summary),
                        getItemText = { it.getRendererName() },
                        getItemId = { it.getUniqueIdentifier() },
                        getItemSummary = { renderer ->
                            loadedRenderers[renderer.getUniqueIdentifier()]?.let {
                                RendererSummaryLayout(it)
                            }
                        },
                        trailingIcon = {
                            if (configurableRenderer != null) {
                                IconButton(
                                    onClick = { showConfigDialog = true }
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_settings_filled),
                                        contentDescription = stringResource(R.string.settings_renderer_config_title)
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    eventViewModel.sendDLPlugin(
                                        githubLink = URL_GITHUB_RENDERER_PLUGINS,
                                        cloudDrives = listOf(
                                            EventViewModel.Event.DownloadPlugins.CloudDrive(
                                                language = "zh",
                                                link = URL_CLOUD_RENDERER_PLUGINS
                                            )
                                        )
                                    )
                                }
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_download_2_filled),
                                    contentDescription = stringResource(R.string.generic_download)
                                )
                            }
                        }
                    )

                    if (showConfigDialog && configurableRenderer != null) {
                        RendererConfigDialog(
                            renderer = configurableRenderer,
                            onDismissRequest = { showConfigDialog = false }
                        )
                    }

                    SwitchSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Middle,
                        unit = RendererSettings.sfpewPluginLayer,
                        enabled = currentRenderer is Plugin,
                        title = stringResource(R.string.settings_renderer_sfpew_plugin_layer_title),
                        summary = stringResource(R.string.settings_renderer_sfpew_plugin_layer_summary)
                    )

                    SwitchSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Middle,
                        unit = RendererSettings.sfpewRelaxedContext,
                        enabled = currentRenderer?.let { renderer ->
                            renderer.supportsSfpewByDefault() ||
                            // 如果是插件，需要看是否给插件启用了这个玩意
                            (renderer is Plugin && RendererSettings.sfpewPluginLayer.state)
                        } == true,
                        title = stringResource(R.string.renderer_config_sfpew_relaxed_context_title),
                        summary = stringResource(R.string.renderer_config_sfpew_relaxed_context_desc)
                    )

                    val hasVulkanSupport = checkVulkanSupport(LocalContext.current.packageManager)
                    if (hasVulkanSupport) {
                        var adrenoGPUAlert by remember { mutableStateOf(false) }

                        SwitchSettingsCard(
                            modifier = Modifier.fillMaxWidth(),
                            position = CardPosition.Middle,
                            unit = RendererSettings.zinkPreferSystemDriver,
                            title = stringResource(R.string.settings_renderer_vulkan_driver_system_title),
                            summary = stringResource(R.string.settings_renderer_vulkan_driver_system_summary),
                            onCheckedChange = { checked ->
                                if (checked && isAdrenoGPU()) adrenoGPUAlert = true
                            }
                        )

                        if (adrenoGPUAlert) {
                            SimpleAlertDialog(
                                title = stringResource(R.string.generic_warning),
                                text = stringResource(R.string.settings_renderer_zink_driver_adreno),
                                onConfirm = {
                                    RendererSettings.zinkPreferSystemDriver.save(true)
                                    adrenoGPUAlert = false
                                },
                                onDismiss = {
                                    RendererSettings.zinkPreferSystemDriver.save(false)
                                    adrenoGPUAlert = false
                                }
                            )
                        }
                    }

                    ListSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Middle,
                        unit = RendererSettings.vulkanDriver,
                        items = DriverPluginManager.getDriverList(),
                        title = stringResource(R.string.settings_renderer_global_vulkan_driver_title),
                        getItemText = { it.name },
                        getItemId = { it.id },
                        getItemSummary = {
                            DriverSummaryLayout(it)
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    eventViewModel.sendDLPlugin(
                                        githubLink = URL_GITHUB_DRIVER_PLUGINS,
                                        cloudDrives = listOf(
                                            EventViewModel.Event.DownloadPlugins.CloudDrive(
                                                language = "zh",
                                                link = URL_CLOUD_DRIVE_DRIVER_PLUGINS
                                            )
                                        )
                                    )
                                }
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_download_2_filled),
                                    contentDescription = stringResource(R.string.generic_download)
                                )
                            }
                        },
                        enabled = !hasVulkanSupport || !RendererSettings.zinkPreferSystemDriver.state
                    )

                    ListSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Bottom,
                        unit = RendererSettings.graphicsApi,
                        items = GraphicsApi.entries,
                        title = stringResource(R.string.settings_game_graphics_api_title),
                        summary = stringResource(R.string.settings_game_graphics_api_summary),
                        getItemText = {
                            when (it) {
                                GraphicsApi.DEFAULT -> stringResource(R.string.settings_game_graphics_api_default)
                                GraphicsApi.DEFAULT_OPENGL -> stringResource(R.string.settings_game_graphics_api_default_opengl)
                                else -> it.displayName
                            }
                        }
                    )
                }
            }

            AnimatedItem { ctx ->
                SettingsCardColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animated(ctx)
                ) {
                    val context = LocalContext.current

                    Column(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // 分辨率规则
                        val resolutionRule = RendererSettings.resolutionRule.state
                        ListSettingsCard(
                            modifier = Modifier.fillMaxWidth(),
                            position = CardPosition.Top,
                            unit = RendererSettings.resolutionRule,
                            items = ResolutionRule.entries,
                            title = stringResource(R.string.settings_renderer_resolution_rule_title),
                            summary = stringResource(R.string.settings_renderer_resolution_rule_summary),
                            getItemText = { stringResource(it.nameRes) },
                            onValueChange = { rule ->
                                // 自定义分辨率尚未初始化时，以屏幕真实宽高填充
                                if (rule == ResolutionRule.CUSTOM) {
                                    ensureCustomResolutionInitialized(context)
                                }
                            }
                        )

                        // 百分比分辨率
                        AnimatedVisibility(
                            visible = resolutionRule == ResolutionRule.PERCENTAGE,
                            enter = fadeIn(animationSpec = getAnimateTween()) +
                                    expandVertically(animationSpec = getAnimateTween()),
                            exit = fadeOut(animationSpec = getAnimateTween()) +
                                    shrinkVertically(animationSpec = getAnimateTween())
                        ) {
                            IntSliderSettingsCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                position = CardPosition.Middle,
                                unit = RendererSettings.resolutionRatio,
                                title = stringResource(R.string.settings_renderer_resolution_scale_title),
                                summary = stringResource(R.string.settings_renderer_resolution_scale_summary),
                                valueRange = RendererSettings.resolutionRatio.floatRange,
                                suffix = "%",
                                fineTuningControl = true
                            )
                        }

                        // 自定义分辨率
                        AnimatedVisibility(
                            visible = resolutionRule == ResolutionRule.CUSTOM,
                            enter = fadeIn(animationSpec = getAnimateTween()) +
                                    expandVertically(animationSpec = getAnimateTween()),
                            exit = fadeOut(animationSpec = getAnimateTween()) +
                                    shrinkVertically(animationSpec = getAnimateTween())
                        ) {
                            CustomResolutionSettingsCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                position = CardPosition.Middle
                            )
                        }
                    }

                    SwitchSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Bottom,
                        unit = RendererSettings.gameFullScreen,
                        title = stringResource(R.string.settings_renderer_full_screen_title),
                        summary = stringResource(R.string.settings_renderer_full_screen_summary)
                    )
                }
            }

            AnimatedItem { ctx ->
                SettingsCardColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animated(ctx)
                ) {
                    SwitchSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Top,
                        unit = RendererSettings.sustainedPerformance,
                        title = stringResource(R.string.settings_renderer_sustained_performance_title),
                        summary = stringResource(R.string.settings_renderer_sustained_performance_summary)
                    )

                    SwitchSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Middle,
                        unit = RendererSettings.requestMaxRefreshRate,
                        title = stringResource(R.string.settings_renderer_max_refresh_rate_title),
                        summary = stringResource(R.string.settings_renderer_max_refresh_rate_summary)
                    )

                    SwitchSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Middle,
                        unit = RendererSettings.vsyncInZink,
                        title = stringResource(R.string.settings_renderer_vsync_in_zink_title),
                        summary = stringResource(R.string.settings_renderer_vsync_in_zink_summary)
                    )

                    SwitchSettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Bottom,
                        unit = RendererSettings.dumpShaders,
                        title = stringResource(R.string.settings_renderer_shader_dump_title),
                        summary = stringResource(R.string.settings_renderer_shader_dump_summary)
                    )
                }
            }
        }
    }
}

@Composable
fun RendererSummaryLayout(renderer: LoadedRenderer) {
    FlowRow(
        modifier = Modifier.alpha(0.7f),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        with(renderer.renderer) {
            getRendererSummary()?.let { summary ->
                Text(text = summary, style = MaterialTheme.typography.labelSmall)
            }
        }

        val minVer = renderer.getDisplayMinMCVersion()
        val maxVer = renderer.getDisplayMaxMCVersion()

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (minVer != null || maxVer != null) {
                Text(text = stringResource(R.string.renderer_version_support), style = MaterialTheme.typography.labelSmall)

                minVer?.let {
                    Text(text = ">= $it", style = MaterialTheme.typography.labelSmall)
                }

                maxVer?.let {
                    Text(text = "<= $it", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
fun DriverSummaryLayout(driver: Driver) {
    with(driver) {
        summary?.let { text ->
            Text(
                modifier = Modifier.alpha(0.7f),
                text = text, style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun CustomResolutionSettingsCard(
    modifier: Modifier = Modifier,
    position: CardPosition = CardPosition.Middle
) {
    val context = LocalContext.current
    val screenSize = remember(context) { getRealScreenSize(context) }

    SettingsCard(
        modifier = modifier,
        position = position
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(all = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TitleAndSummary(
                title = stringResource(R.string.settings_renderer_resolution_scale_title),
                summary = stringResource(R.string.settings_renderer_resolution_custom_summary)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IntInputField(
                    modifier = Modifier.weight(1f),
                    value = RendererSettings.customResolutionWidth.state,
                    permitted = customResolutionRange(screenSize.width),
                    label = stringResource(R.string.settings_renderer_resolution_custom_width),
                    onValueChange = { RendererSettings.customResolutionWidth.save(it) }
                )
                IntInputField(
                    modifier = Modifier.weight(1f),
                    value = RendererSettings.customResolutionHeight.state,
                    permitted = customResolutionRange(screenSize.height),
                    label = stringResource(R.string.settings_renderer_resolution_custom_height),
                    onValueChange = { RendererSettings.customResolutionHeight.save(it) }
                )
            }
        }
    }
}