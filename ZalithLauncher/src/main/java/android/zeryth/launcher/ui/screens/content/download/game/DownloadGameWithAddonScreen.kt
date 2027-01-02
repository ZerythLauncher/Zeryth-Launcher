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

package android.zeryth.launcher.ui.screens.content.download.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import android.zeryth.launcher.R
import android.zeryth.launcher.game.addons.modloader.ModLoader
import android.zeryth.launcher.game.addons.modloader.fabriclike.fabric.FabricAPIVersions
import android.zeryth.launcher.game.addons.modloader.fabriclike.fabric.FabricVersions
import android.zeryth.launcher.game.addons.modloader.fabriclike.legacyfabric.LegacyFabricAPIVersions
import android.zeryth.launcher.game.addons.modloader.fabriclike.legacyfabric.LegacyFabricVersions
import android.zeryth.launcher.game.addons.modloader.fabriclike.quilt.QuiltAPIVersions
import android.zeryth.launcher.game.addons.modloader.fabriclike.quilt.QuiltVersions
import android.zeryth.launcher.game.addons.modloader.forgelike.forge.ForgeVersion
import android.zeryth.launcher.game.addons.modloader.forgelike.forge.ForgeVersions
import android.zeryth.launcher.game.addons.modloader.forgelike.neoforge.NeoForgeVersions
import android.zeryth.launcher.game.addons.modloader.optifine.OptiFineVersion
import android.zeryth.launcher.game.addons.modloader.optifine.OptiFineVersions
import android.zeryth.launcher.game.download.game.GameDownloadInfo
import android.zeryth.launcher.game.rustengine.RustEngineKind
import android.zeryth.launcher.game.rustengine.RustEngineSupport
import android.zeryth.launcher.game.version.installed.VersionsManager.isVersionExists
import android.zeryth.launcher.game.versioninfo.MinecraftVersion
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.AnimatedColumn
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.elements.getGameVersionIconRes
import android.zeryth.launcher.ui.screens.content.elements.isFilenameInvalid
import android.zeryth.launcher.ui.theme.cardColor
import android.zeryth.launcher.ui.theme.onCardColor
import android.zeryth.launcher.utils.animation.getAnimateTween
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private class AddonsViewModel(
    private val gameVersion: String,
    loaderSupports: LoaderVerSupports
) : ViewModel() {
    val addonList = AddonList()
    val currentAddon = CurrentAddon()
    var refreshIcon by mutableStateOf(false)
        private set

    fun refreshIcon() {
        refreshIcon = !refreshIcon
    }

    fun reloadOptiFine() = launchAddonReload(
        { currentAddon.optifineState = it },
        { OptiFineVersions.fetchOptiFineList(gameVersion = gameVersion) },
        { addonList.optifineList = it }
    )

    fun reloadForge() = launchAddonReload(
        { currentAddon.forgeState = it },
        { ForgeVersions.fetchForgeList(gameVersion) },
        { addonList.forgeList = it }
    )

    fun reloadNeoForge() = launchAddonReload(
        { currentAddon.neoforgeState = it },
        { NeoForgeVersions.fetchNeoForgeList(gameVersion = gameVersion) },
        { addonList.neoforgeList = it }
    )

    fun reloadFabric() = launchAddonReload(
        { currentAddon.fabricState = it },
        { FabricVersions.fetchFabricLoaderList(gameVersion) },
        { addonList.fabricList = it }
    )

    fun reloadFabricAPI() = launchAddonReload(
        { currentAddon.fabricAPIState = it },
        { FabricAPIVersions.fetchVersionList(gameVersion) },
        {
            addonList.fabricAPIList = it
            //检查用户是否已经选择了 Fabric Loader
            if (currentAddon.fabricVersion.value != null) {
                //如果已经选择，这里将会自动选择 Fabric API
                currentAddon.fabricAPIVersion.value = it?.firstOrNull()
            }
        }
    )

    fun reloadLegacyFabric() = launchAddonReload(
        { currentAddon.legacyFabricState = it },
        { LegacyFabricVersions.fetchFabricLoaderList(gameVersion) },
        { addonList.legacyFabricList = it }
    )

    fun reloadLegacyFabricAPI() = launchAddonReload(
        { currentAddon.legacyFabricAPIState = it },
        { LegacyFabricAPIVersions.fetchVersionList(gameVersion) },
        {
            addonList.legacyFabricAPIList = it
            //检查用户是否已经选择了 Legacy Fabric
            if (currentAddon.legacyFabricVersion.value != null) {
                //如果已经选择，这里将会自动选择 Legacy Fabric API
                currentAddon.legacyFabricAPIVersion.value = it?.firstOrNull()
            }
        }
    )

    fun reloadQuilt() = launchAddonReload(
        { currentAddon.quiltState = it },
        { QuiltVersions.fetchQuiltLoaderList(gameVersion) },
        { addonList.quiltList = it }
    )

    fun reloadQuiltAPI() = launchAddonReload(
        { currentAddon.quiltAPIState = it },
        { QuiltAPIVersions.fetchVersionList(gameVersion) },
        {
            addonList.quiltAPIList = it
            //检查用户是否已经选择了 Quilt Loader
            if (currentAddon.quiltVersion.value != null) {
                //如果已经选择，这里将会自动选择 Quilted Fabric API
                currentAddon.quiltAPIVersion.value = it?.firstOrNull()
            }
        }
    )

    private fun <T> launchAddonReload(
        updateState: (AddonState) -> Unit,
        fetch: suspend () -> T?,
        onSuccess: (T?) -> Unit
    ) {
        viewModelScope.launch {
            runWithState(updateState, fetch).also(onSuccess)
        }
    }

    init {
        reloadOptiFine()
        reloadForge()
        if (loaderSupports.isNeoForgeSupports) {
            reloadNeoForge()
        }
        if (loaderSupports.isFabricSupports) {
            reloadFabric()
            reloadFabricAPI()
        }
        if (loaderSupports.isLegacyFabricSupports) {
            reloadLegacyFabric()
            reloadLegacyFabricAPI()
        }
        if (loaderSupports.isQuiltSupports) {
            reloadQuilt()
            reloadQuiltAPI()
        }
    }

    override fun onCleared() {
        viewModelScope.cancel()
    }
}

/**
 * 下载游戏页面（选择附加内容）
 * @param refreshErrorCheck 刷新版本名称错误检查
 */
/**
 * Dims and touch-blocks an incompatible card while a Rust Engine option is selected:
 * Java loaders are incompatible with either Rust engine, and Horizon/Starling are
 * mutually exclusive, so a disabled card must be neither selectable nor expandable.
 */
@Composable
private fun DisabledWhenRustSelected(
    disabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(modifier.alpha(if (disabled) 0.38f else 1f)) {
        content()
        if (disabled) {
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(enabled = true) {}
            )
        }
    }
}

@Composable
fun DownloadGameWithAddonScreen(
    mainScreenKey: TitledNavKey?,
    downloadScreenKey: TitledNavKey?,
    downloadGameScreenKey: TitledNavKey?,
    key: NormalNavKey.DownloadGame.Addons,
    refreshErrorCheck: Any? = null,
    onInstall: (GameDownloadInfo) -> Unit = {}
) {
    val loaderSupports = rememberLoaderVerSupports(key.gameVersion)

    val viewModel = viewModel(
        key = key.toString() + "_" + loaderSupports
    ) {
        AddonsViewModel(key.gameVersion, loaderSupports)
    }

    BaseScreen(
        listOf(
            Pair(NestedNavKey.Download::class.java, mainScreenKey),
            Pair(NestedNavKey.DownloadGame::class.java, downloadScreenKey),
            Pair(NormalNavKey.DownloadGame.Addons::class.java, downloadGameScreenKey)
        )
    ) { isVisible ->
        val animatedCtx = rememberAnimatedContext(isVisible = isVisible)

        // Rust Engine is mutually exclusive with Java loaders: selecting any loader cancels it
        val currentAddon = viewModel.currentAddon
        LaunchedEffect(
            currentAddon.rustEngineSelected,
            currentAddon.optifineVersion.value,
            currentAddon.forgeVersion.value,
            currentAddon.neoforgeVersion.value,
            currentAddon.fabricVersion.value,
            currentAddon.fabricAPIVersion.value,
            currentAddon.legacyFabricVersion.value,
            currentAddon.legacyFabricAPIVersion.value,
            currentAddon.quiltVersion.value,
            currentAddon.quiltAPIVersion.value
        ) {
            if (currentAddon.rustEngineSelected && (
                        currentAddon.optifineVersion.value != null ||
                                currentAddon.forgeVersion.value != null ||
                                currentAddon.neoforgeVersion.value != null ||
                                currentAddon.fabricVersion.value != null ||
                                currentAddon.fabricAPIVersion.value != null ||
                                currentAddon.legacyFabricVersion.value != null ||
                                currentAddon.legacyFabricAPIVersion.value != null ||
                                currentAddon.quiltVersion.value != null ||
                                currentAddon.quiltAPIVersion.value != null
                        )
            ) {
                currentAddon.rustEngineKind.value = null
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .animated(animatedCtx)
        ) {
            ScreenHeader(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                itemContainerColor = cardColor(),
                itemContentColor = onCardColor(),
                gameVersion = key.gameVersion,
                gameType = key.type,
                currentAddon = viewModel.currentAddon,
                refreshIcon = viewModel.refreshIcon,
                refreshErrorCheck = refreshErrorCheck,
                onInstall = { customVersionName ->
                    val rustEngineKind = viewModel.currentAddon.rustEngineKind.value
                        ?.takeIf { RustEngineSupport.supports(it, key.gameVersion) }
                    onInstall(
                        GameDownloadInfo(
                            gameVersion = key.gameVersion,
                            customVersionName = customVersionName,
                            optifine = viewModel.currentAddon.optifineVersion.value,
                            forge = viewModel.currentAddon.forgeVersion.value,
                            neoforge = viewModel.currentAddon.neoforgeVersion.value
                                .takeIf { loaderSupports.isNeoForgeSupports },
                            fabric = viewModel.currentAddon.fabricVersion.value
                                .takeIf { loaderSupports.isFabricSupports },
                            fabricAPI = viewModel.currentAddon.fabricAPIVersion.value
                                .takeIf { loaderSupports.isFabricSupports },
                            legacyFabric = viewModel.currentAddon.legacyFabricVersion.value
                                .takeIf { loaderSupports.isLegacyFabricSupports },
                            legacyFabricAPI = viewModel.currentAddon.legacyFabricAPIVersion.value
                                .takeIf { loaderSupports.isLegacyFabricSupports },
                            quilt = viewModel.currentAddon.quiltVersion.value
                                .takeIf { loaderSupports.isQuiltSupports },
                            quiltAPI = viewModel.currentAddon.quiltAPIVersion.value
                                .takeIf { loaderSupports.isQuiltSupports },
                            rustEngine = rustEngineKind != null,
                            rustEngineKind = rustEngineKind
                        )
                    )
                }
            )

            AnimatedColumn(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .verticalScrollWithBar(state = rememberScrollState()),
                isVisible = isVisible
            ) {
                Spacer(Modifier)

                AnimatedItem { ctx ->
                    DisabledWhenRustSelected(
                        disabled = viewModel.currentAddon.rustEngineSelected,
                        modifier = Modifier.animated(ctx)
                    ) {
                        OptiFineList(
                            modifier = Modifier.fillMaxWidth(),
                            currentAddon = viewModel.currentAddon,
                            onValueChanged = { viewModel.refreshIcon() },
                            addonList = viewModel.addonList
                        ) { viewModel.reloadOptiFine() }
                    }
                }

                AnimatedItem { ctx ->
                    DisabledWhenRustSelected(
                        disabled = viewModel.currentAddon.rustEngineSelected,
                        modifier = Modifier.animated(ctx)
                    ) {
                        ForgeList(
                            modifier = Modifier.fillMaxWidth(),
                            currentAddon = viewModel.currentAddon,
                            onValueChanged = { viewModel.refreshIcon() },
                            addonList = viewModel.addonList
                        ) { viewModel.reloadForge() }
                    }
                }

                if (loaderSupports.isNeoForgeSupports) {
                    AnimatedItem { ctx ->
                        DisabledWhenRustSelected(
                            disabled = viewModel.currentAddon.rustEngineSelected,
                            modifier = Modifier.animated(ctx)
                        ) {
                            NeoForgeList(
                                modifier = Modifier.fillMaxWidth(),
                                currentAddon = viewModel.currentAddon,
                                onValueChanged = { viewModel.refreshIcon() },
                                addonList = viewModel.addonList
                            ) { viewModel.reloadNeoForge() }
                        }
                    }
                }

                if (loaderSupports.isFabricSupports) {
                    AnimatedItem { ctx ->
                        DisabledWhenRustSelected(
                            disabled = viewModel.currentAddon.rustEngineSelected,
                            modifier = Modifier.animated(ctx)
                        ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(),
                        ) {
                            val isFabricAPIWarning =
                                viewModel.currentAddon.fabricVersion.value != null &&
                                        viewModel.currentAddon.fabricAPIState == AddonState.None &&
                                        !viewModel.addonList.fabricAPIList.isNullOrEmpty() &&
                                        viewModel.currentAddon.fabricAPIVersion.value == null

                            AnimatedVisibility(
                                visible = isFabricAPIWarning
                            ) {
                                AddonWarningItem(
                                    modifier = Modifier.padding(bottom = 12.dp),
                                    text = stringResource(
                                        R.string.download_game_addon_warning_api,
                                        ModLoader.FABRIC_API.displayName
                                    )
                                )
                            }

                            FabricList(
                                modifier = Modifier.fillMaxWidth(),
                                currentAddon = viewModel.currentAddon,
                                onValueChanged = { version ->
                                    viewModel.refreshIcon()
                                    //如果用户手动选择了 Fabric
                                    if (version != null) {
                                        //这里将会自动选择最新的 Fabric API
                                        val lastAPIVersion =
                                            viewModel.addonList.fabricAPIList?.firstOrNull()
                                        viewModel.currentAddon.fabricAPIVersion.value = lastAPIVersion
                                    }
                                },
                                addonList = viewModel.addonList
                            ) { viewModel.reloadFabric() }
                        }
                        }
                    }

                    AnimatedItem { ctx ->
                        DisabledWhenRustSelected(
                            disabled = viewModel.currentAddon.rustEngineSelected,
                            modifier = Modifier.animated(ctx)
                        ) {
                            FabricAPIList(
                                modifier = Modifier.fillMaxWidth(),
                                currentAddon = viewModel.currentAddon,
                                onValueChanged = { viewModel.refreshIcon() },
                                addonList = viewModel.addonList
                            ) { viewModel.reloadFabricAPI() }
                        }
                    }
                }

                if (loaderSupports.isLegacyFabricSupports) {
                    AnimatedItem { ctx ->
                        DisabledWhenRustSelected(
                            disabled = viewModel.currentAddon.rustEngineSelected,
                            modifier = Modifier.animated(ctx)
                        ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(),
                        ) {
                            val isFabricAPIWarning =
                                viewModel.currentAddon.legacyFabricVersion.value != null &&
                                        viewModel.currentAddon.legacyFabricAPIState == AddonState.None &&
                                        !viewModel.addonList.legacyFabricAPIList.isNullOrEmpty() &&
                                        viewModel.currentAddon.legacyFabricAPIVersion.value == null

                            AnimatedVisibility(
                                visible = isFabricAPIWarning
                            ) {
                                AddonWarningItem(
                                    modifier = Modifier.padding(bottom = 12.dp),
                                    text = stringResource(
                                        R.string.download_game_addon_warning_api,
                                        ModLoader.LEGACY_FABRIC_API.displayName
                                    )
                                )
                            }

                            LegacyFabricList(
                                modifier = Modifier.fillMaxWidth(),
                                currentAddon = viewModel.currentAddon,
                                onValueChanged = { version ->
                                    viewModel.refreshIcon()
                                    //如果用户手动选择了 Legacy Fabric
                                    if (version != null) {
                                        //这里将会自动选择最新的 Legacy Fabric API
                                        val lastAPIVersion =
                                            viewModel.addonList.legacyFabricAPIList?.firstOrNull()
                                        viewModel.currentAddon.legacyFabricAPIVersion.value = lastAPIVersion
                                    }
                                },
                                addonList = viewModel.addonList
                            ) { viewModel.reloadLegacyFabric() }
                        }
                        }
                    }

                    AnimatedItem { ctx ->
                        DisabledWhenRustSelected(
                            disabled = viewModel.currentAddon.rustEngineSelected,
                            modifier = Modifier.animated(ctx)
                        ) {
                            LegacyFabricAPIList(
                                modifier = Modifier.fillMaxWidth(),
                                currentAddon = viewModel.currentAddon,
                                onValueChanged = { viewModel.refreshIcon() },
                                addonList = viewModel.addonList
                            ) { viewModel.reloadLegacyFabricAPI() }
                        }
                    }
                }

                if (loaderSupports.isQuiltSupports) {
                    AnimatedItem { ctx ->
                        DisabledWhenRustSelected(
                            disabled = viewModel.currentAddon.rustEngineSelected,
                            modifier = Modifier.animated(ctx)
                        ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(),
                        ) {
                            val isQuiltAPIWarning =
                                viewModel.currentAddon.quiltVersion.value != null &&
                                        viewModel.currentAddon.quiltAPIState == AddonState.None &&
                                        !viewModel.addonList.quiltAPIList.isNullOrEmpty() &&
                                        viewModel.currentAddon.quiltAPIVersion.value == null

                            AnimatedVisibility(
                                visible = isQuiltAPIWarning
                            ) {
                                AddonWarningItem(
                                    modifier = Modifier.padding(bottom = 12.dp),
                                    text = stringResource(
                                        R.string.download_game_addon_warning_api,
                                        ModLoader.QUILT_API.displayName
                                    )
                                )
                            }

                            QuiltList(
                                modifier = Modifier.fillMaxWidth(),
                                currentAddon = viewModel.currentAddon,
                                onValueChanged = { version ->
                                    viewModel.refreshIcon()
                                    //如果用户手动选择了 Quilt
                                    if (version != null) {
                                        //这里将会自动选择最新的 Quilted Fabric API
                                        val lastAPIVersion =
                                            viewModel.addonList.quiltAPIList?.firstOrNull()
                                        viewModel.currentAddon.quiltAPIVersion.value = lastAPIVersion
                                    }
                                },
                                addonList = viewModel.addonList
                            ) { viewModel.reloadQuilt() }
                        }
                        }
                    }

                    AnimatedItem { ctx ->
                        DisabledWhenRustSelected(
                            disabled = viewModel.currentAddon.rustEngineSelected,
                            modifier = Modifier.animated(ctx)
                        ) {
                            QuiltAPIList(
                                modifier = Modifier.fillMaxWidth(),
                                currentAddon = viewModel.currentAddon,
                                onValueChanged = { viewModel.refreshIcon() },
                                addonList = viewModel.addonList
                            ) { viewModel.reloadQuiltAPI() }
                        }
                    }
                }

                AnimatedItem { ctx ->
                    DisabledWhenRustSelected(
                        disabled = viewModel.currentAddon.rustEngineSelected &&
                                viewModel.currentAddon.rustEngineKind.value != RustEngineKind.HORIZON,
                        modifier = Modifier.animated(ctx)
                    ) {
                        HorizonList(
                            modifier = Modifier.fillMaxWidth(),
                            gameVersion = key.gameVersion,
                            currentAddon = viewModel.currentAddon,
                            onValueChanged = { viewModel.refreshIcon() }
                        )
                    }
                }

                AnimatedItem { ctx ->
                    DisabledWhenRustSelected(
                        disabled = viewModel.currentAddon.rustEngineSelected &&
                                viewModel.currentAddon.rustEngineKind.value != RustEngineKind.STARLING,
                        modifier = Modifier.animated(ctx)
                    ) {
                        StarlingList(
                            modifier = Modifier.fillMaxWidth(),
                            gameVersion = key.gameVersion,
                            currentAddon = viewModel.currentAddon,
                            onValueChanged = { viewModel.refreshIcon() }
                        )
                    }
                }

                Spacer(Modifier)
            }
        }
    }
}

@Composable
private fun ScreenHeader(
    modifier: Modifier = Modifier,
    itemContainerColor: Color,
    itemContentColor: Color,
    gameVersion: String,
    gameType: MinecraftVersion.Type,
    currentAddon: CurrentAddon,
    refreshIcon: Any? = null,
    refreshErrorCheck: Any? = null,
    onInstall: (String) -> Unit = {}
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(modifier = Modifier.width(8.dp))

            VersionIconPreview(
                modifier = Modifier.size(28.dp),
                currentAddon = currentAddon,
                gameType = gameType,
                refreshIcon = refreshIcon
            )

            var nameValue by remember { mutableStateOf(gameVersion) }
            //用户是否对版本名称进行过编辑
            var editedByUser by remember { mutableStateOf(false) }

            AutoChangeVersionName(
                gameVersion = gameVersion,
                currentAddon = currentAddon,
                editedByUser = editedByUser,
                changeValue = {
                    nameValue = it
                }
            )

            val emptyError = stringResource(R.string.generic_cannot_empty)
            val existsError = stringResource(R.string.versions_manage_install_exists)

            val filenameInvalidMessage = key(nameValue) {
                isFilenameInvalid(nameValue)
            }
            //目标版本已存在时，阻止安装
            val isVersionExists = remember(nameValue, refreshErrorCheck) {
                isVersionExists(nameValue, true)
            }

            val isError = remember(nameValue, refreshErrorCheck) {
                nameValue.isEmpty() || filenameInvalidMessage != null || isVersionExists
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp)
                    .animateContentSize(animationSpec = getAnimateTween())
            ) {
                SimpleTextInputField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 4.dp),
                    value = nameValue,
                    onValueChange = {
                        nameValue = it
                        if (!editedByUser) {
                            //用户已经对版本名称进行了编辑
                            editedByUser = true
                        }
                    },
                    color = itemContainerColor,
                    contentColor = itemContentColor,
                    singleLine = true,
                    hint = {
                        Text(
                            text = stringResource(R.string.download_game_version_name),
                            style = TextStyle(color = itemContentColor).copy(fontSize = 12.sp)
                        )
                    }
                )

                if (isError) {
                    val message = filenameInvalidMessage
                        ?: (if (isVersionExists) existsError else emptyError)

                    Text(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            IconButton(
                onClick = {
                    if (!isError) {
                        onInstall(nameValue)
                    }
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_download_2_filled),
                    contentDescription = stringResource(R.string.download_install)
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
        )
    }
}

@Composable
private fun VersionIconPreview(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    gameType: MinecraftVersion.Type,
    refreshIcon: Any? = null
) {
    val rustEngineKind = currentAddon.rustEngineKind.value
    val iconRes = remember(refreshIcon, gameType, rustEngineKind) {
        when {
            rustEngineKind == RustEngineKind.STARLING -> R.drawable.img_loader_starling
            rustEngineKind == RustEngineKind.HORIZON -> R.drawable.img_loader_horizon
            currentAddon.optifineVersion.value != null && currentAddon.forgeVersion.value != null -> R.drawable.img_anvil //OptiFine & Forge 同时选择
            currentAddon.optifineVersion.value != null -> R.drawable.img_loader_optifine
            currentAddon.forgeVersion.value != null -> R.drawable.img_anvil
            currentAddon.neoforgeVersion.value != null -> R.drawable.img_loader_neoforge
            currentAddon.fabricVersion.value != null -> R.drawable.img_loader_fabric
            currentAddon.legacyFabricVersion.value != null -> R.drawable.img_loader_legacy_fabric
            currentAddon.quiltVersion.value != null -> R.drawable.img_loader_quilt
            else -> getGameVersionIconRes(gameType)
        }
    }

    Image(
        modifier = modifier,
        painter = painterResource(id = iconRes),
        contentDescription = null
    )
}

/**
 * 根据当前已选择的Addon，自动修改版本名称
 * @param editedByUser 版本名称是否已被用户修改，如果用户已经修改过版本名称，则阻止自动修改
 */
@Composable
private fun AutoChangeVersionName(
    gameVersion: String,
    currentAddon: CurrentAddon,
    editedByUser: Boolean,
    changeValue: (String) -> Unit = {}
) {
    val rustEngineKind = currentAddon.rustEngineKind.value
    val rustEngineName = when (rustEngineKind) {
        RustEngineKind.STARLING -> stringResource(R.string.download_game_rust_engine_starling)
        RustEngineKind.HORIZON -> stringResource(R.string.download_game_rust_engine_horizon)
        null -> stringResource(R.string.download_game_type_rust_engine)
    }
    LaunchedEffect(
        currentAddon.optifineVersion.value,
        currentAddon.forgeVersion.value,
        currentAddon.neoforgeVersion.value,
        currentAddon.fabricVersion.value,
        currentAddon.legacyFabricVersion.value,
        currentAddon.quiltVersion.value,
        currentAddon.rustEngineKind.value,
    ) {
        if (editedByUser) return@LaunchedEffect

        fun formatModloader(name: String, version: String) = "$name $version"
        fun formatOptiFine(optifine: OptiFineVersion) = formatModloader(ModLoader.OPTIFINE.displayName, optifine.realVersion)
        fun formatForge(forge: ForgeVersion) = formatModloader(ModLoader.FORGE.displayName, forge.versionName)

        val modloaderValue = buildString {
            with(currentAddon) {
                when {
                    rustEngineKind != null -> append(rustEngineName)
                    optifineVersion.value != null && forgeVersion.value != null -> {
                        append(formatForge(forgeVersion.value!!))
                        append('-')
                        append(formatOptiFine(optifineVersion.value!!))
                    }
                    optifineVersion.value != null -> append(formatOptiFine(optifineVersion.value!!))
                    forgeVersion.value != null -> append(formatForge(forgeVersion.value!!))
                    neoforgeVersion.value != null -> append(formatModloader(ModLoader.NEOFORGE.displayName, neoforgeVersion.value!!.versionName))
                    fabricVersion.value != null -> append(formatModloader(ModLoader.FABRIC.displayName, fabricVersion.value!!.version))
                    legacyFabricVersion.value != null -> append(formatModloader(ModLoader.LEGACY_FABRIC.displayName, legacyFabricVersion.value!!.version))
                    quiltVersion.value != null -> append(formatModloader(ModLoader.QUILT.displayName, quiltVersion.value!!.version))
                    else -> {
                        changeValue(gameVersion)
                        return@LaunchedEffect
                    }
                }
            }
        }

        changeValue("$gameVersion $modloaderValue")
    }
}