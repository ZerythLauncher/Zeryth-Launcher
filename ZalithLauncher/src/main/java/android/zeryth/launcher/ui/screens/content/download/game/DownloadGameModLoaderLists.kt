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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import android.zeryth.launcher.R
import android.zeryth.launcher.game.addons.modloader.AddonVersion
import android.zeryth.launcher.game.addons.modloader.ModLoader
import android.zeryth.launcher.game.addons.modloader.ResponseTooShortException
import android.zeryth.launcher.game.addons.modloader.fabriclike.fabric.FabricVersion
import android.zeryth.launcher.game.addons.modloader.fabriclike.legacyfabric.LegacyFabricVersion
import android.zeryth.launcher.game.addons.modloader.fabriclike.quilt.QuiltVersion
import android.zeryth.launcher.game.addons.modloader.forgelike.forge.ForgeVersion
import android.zeryth.launcher.game.addons.modloader.forgelike.neoforge.NeoForgeVersion
import android.zeryth.launcher.game.addons.modloader.modlike.ModVersion
import android.zeryth.launcher.game.addons.modloader.optifine.OptiFineVersion
import android.zeryth.launcher.game.rustengine.RustEngineKind
import android.zeryth.launcher.game.rustengine.RustEngineSupport
import android.zeryth.launcher.game.version.installed.utils.isBiggerVer
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.network.toLocal
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import java.net.ConnectException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException

private const val TAG = "ModLoaderLists"

class AddonList {
    //版本列表
    var optifineList by mutableStateOf<List<OptiFineVersion>?>(null)
    var forgeList by mutableStateOf<List<ForgeVersion>?>(null)
    var neoforgeList by mutableStateOf<List<NeoForgeVersion>?>(null)
    var fabricList by mutableStateOf<List<FabricVersion>?>(null)
    var fabricAPIList by mutableStateOf<List<ModVersion>?>(null)
    var legacyFabricList by mutableStateOf<List<LegacyFabricVersion>?>(null)
    var legacyFabricAPIList by mutableStateOf<List<ModVersion>?>(null)
    var quiltList by mutableStateOf<List<QuiltVersion>?>(null)
    var quiltAPIList by mutableStateOf<List<ModVersion>?>(null)
}

class CurrentAddon {
    //当前选择版本
    var optifineVersion = mutableStateOf<OptiFineVersion?>(null)
    var forgeVersion = mutableStateOf<ForgeVersion?>(null)
    var neoforgeVersion = mutableStateOf<NeoForgeVersion?>(null)
    var fabricVersion = mutableStateOf<FabricVersion?>(null)
    var fabricAPIVersion = mutableStateOf<ModVersion?>(null)
    var legacyFabricVersion = mutableStateOf<LegacyFabricVersion?>(null)
    var legacyFabricAPIVersion = mutableStateOf<ModVersion?>(null)
    var quiltVersion = mutableStateOf<QuiltVersion?>(null)
    var quiltAPIVersion = mutableStateOf<ModVersion?>(null)

    /** 选择的 Rust 引擎（Starling/Horizon），null = 未选择（选择后与其它 Java 加载器互斥） */
    var rustEngineKind = mutableStateOf<RustEngineKind?>(null)

    /** 是否选择了 Rust 引擎（任一引擎），由 [rustEngineKind] 派生 */
    val rustEngineSelected: Boolean
        get() = rustEngineKind.value != null

    /** 清除所有 Java 加载器选择（Rust 引擎与它们互斥） */
    fun clearAllLoaderSelections() {
        optifineVersion.value = null
        forgeVersion.value = null
        neoforgeVersion.value = null
        fabricVersion.value = null
        fabricAPIVersion.value = null
        legacyFabricVersion.value = null
        legacyFabricAPIVersion.value = null
        quiltVersion.value = null
        quiltAPIVersion.value = null
    }

    //加载状态
    var optifineState by mutableStateOf<AddonState>(AddonState.None)
    var forgeState by mutableStateOf<AddonState>(AddonState.None)
    var neoforgeState by mutableStateOf<AddonState>(AddonState.None)
    var fabricState by mutableStateOf<AddonState>(AddonState.None)
    var fabricAPIState by mutableStateOf<AddonState>(AddonState.None)
    var legacyFabricState by mutableStateOf<AddonState>(AddonState.None)
    var legacyFabricAPIState by mutableStateOf<AddonState>(AddonState.None)
    var quiltState by mutableStateOf<AddonState>(AddonState.None)
    var quiltAPIState by mutableStateOf<AddonState>(AddonState.None)

    //不兼容列表 利用Set集合不可重复
    var incompatibleWithOptiFine = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithForge = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithNeoForge = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithFabric = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithFabricAPI = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithLegacyFabric = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithLegacyFabricAPI = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithQuilt = mutableStateOf<Set<ModLoader>>(emptySet())
    var incompatibleWithQuiltAPI = mutableStateOf<Set<ModLoader>>(emptySet())




    /**
     * 将 API模组与其对应的模组加载器关联起来
     */
    private val apiToPrimary = mapOf(
        ModLoader.FABRIC_API to ModLoader.FABRIC,
        ModLoader.QUILT_API to ModLoader.QUILT,
        ModLoader.LEGACY_FABRIC_API to ModLoader.LEGACY_FABRIC
    )

    private val primaryLoaders = setOf(
        ModLoader.OPTIFINE,
        ModLoader.FORGE,
        ModLoader.NEOFORGE,
        ModLoader.FABRIC,
        ModLoader.QUILT,
        ModLoader.LEGACY_FABRIC
    )

    private data class LoaderState<T : Any>(
        val loader: ModLoader,
        val versionState: MutableState<T?>,
        val incompatibleState: MutableState<Set<ModLoader>>
    )

    private val allLoaders = listOf(
        LoaderState(ModLoader.OPTIFINE, optifineVersion, incompatibleWithOptiFine),
        LoaderState(ModLoader.FORGE, forgeVersion, incompatibleWithForge),
        LoaderState(ModLoader.NEOFORGE, neoforgeVersion, incompatibleWithNeoForge),
        LoaderState(ModLoader.FABRIC, fabricVersion, incompatibleWithFabric),
        LoaderState(ModLoader.FABRIC_API, fabricAPIVersion, incompatibleWithFabricAPI),
        LoaderState(ModLoader.LEGACY_FABRIC, legacyFabricVersion, incompatibleWithLegacyFabric),
        LoaderState(ModLoader.LEGACY_FABRIC_API, legacyFabricAPIVersion, incompatibleWithLegacyFabricAPI),
        LoaderState(ModLoader.QUILT, quiltVersion, incompatibleWithQuilt),
        LoaderState(ModLoader.QUILT_API, quiltAPIVersion, incompatibleWithQuiltAPI)
    )

    private val loaderMap = allLoaders.associateBy { it.loader }

    fun updateIncompatibleState(
        thisLoader: ModLoader,
        addonList: AddonList
    ) {
        val thisVer = allLoaders.find { it.loader == thisLoader }!!.versionState.value

        val currentVersions = loaderMap.mapValues { it.value.versionState.value }

        val clearedPrimaries = buildSet {
            if (thisVer == null) {
                add(thisLoader)
                return@buildSet
            }
            allLoaders.forEach { state ->
                if (state.loader == thisLoader) return@forEach
                if (state.versionState.value != null) {
                    if (
                        areMutuallyExclusive(
                            currentVersions[thisLoader],
                            thisLoader,
                            currentVersions[state.loader],
                            state.loader,
                            addonList
                        )
                    ) {
                        state.versionState.value = null
                        add(state.loader)
                    }
                }
            }
        }

        if (clearedPrimaries.isNotEmpty()) {
            apiToPrimary.forEach { (api, primary) ->
                if (primary in clearedPrimaries) {
                    loaderMap[api]?.versionState?.value = null
                }
            }
        }

        val finalVersions = loaderMap.mapValues { it.value.versionState.value }

        loaderMap.values.forEach { targetState ->
            val incompatible = buildSet {
                finalVersions.forEach { (otherLoader, otherVersion) ->
                    if (otherLoader == targetState.loader || otherVersion == null) {
                        return@forEach
                    }
                    if (
                        areMutuallyExclusive(
                            finalVersions[targetState.loader],
                            targetState.loader,
                            otherVersion,
                            otherLoader,
                            addonList
                        )
                    ) {
                        add(otherLoader)
                    }
                }
            }

            targetState.incompatibleState.value = incompatible
        }
    }

    /**
     * 检查候选加载器版本是否与当前已选择的其他加载器全部兼容
     * 用于预选等不经过用户点击的填入场景，避免与用户已做出的选择冲突
     */
    fun isCompatibleWithSelection(
        candidateVersion: AddonVersion?,
        loader: ModLoader,
        addonList: AddonList
    ): Boolean {
        return allLoaders.all { state ->
            if (state.loader == loader || state.versionState.value == null) return@all true

            !areMutuallyExclusive(candidateVersion, loader, state.versionState.value, state.loader, addonList)
        }
    }

    /**
     * 判断两个加载器之间是否不兼容
     */
    private fun areMutuallyExclusive(
        version: AddonVersion?,
        thisLoader: ModLoader,
        otherVersion: AddonVersion?,
        otherLoader: ModLoader,
        addonList: AddonList
    ): Boolean {
        if (thisLoader == otherLoader) return false

        //OptiFine 与 Forge 按双方已选版本成对校验，与列表条目的过滤规则保持一致
        if (thisLoader == ModLoader.OPTIFINE && otherLoader == ModLoader.FORGE) {
            val optifine = version as? OptiFineVersion ?: return false
            val forge = otherVersion as? ForgeVersion ?: return false
            return !isOptiFineCompatibleWithForge(optifine, forge)
        }

        if (thisLoader == ModLoader.FORGE && otherLoader == ModLoader.OPTIFINE) {
            val forge = version as? ForgeVersion ?: return false
            val optifine = otherVersion as? OptiFineVersion ?: return false
            return !isOptiFineCompatibleWithForge(optifine, forge)
        }

        return when {
            thisLoader in primaryLoaders && otherLoader in primaryLoaders -> true
            thisLoader in primaryLoaders && otherLoader.isApiMod ->
                apiToPrimary[otherLoader] != thisLoader

            thisLoader.isApiMod && otherLoader in primaryLoaders ->
                apiToPrimary[thisLoader] != otherLoader

            thisLoader.isApiMod && otherLoader.isApiMod ->
                apiToPrimary[thisLoader] != apiToPrimary[otherLoader]
            else -> false
        }
    }
}

/**
 * 加载器对于Minecraft版本的支持情况信息
 */
data class LoaderVerSupports(
    val isNeoForgeSupports: Boolean,
    val isFabricSupports: Boolean,
    val isQuiltSupports: Boolean,
    val isLegacyFabricSupports: Boolean,
)

@Composable
fun rememberLoaderVerSupports(mcVer: String) = remember(mcVer) {
    val fabricLike = mcVer.isBiggerVer("1.13.2")
    LoaderVerSupports(
        isNeoForgeSupports = mcVer.isBiggerVer("1.20"),
        isFabricSupports = fabricLike,
        isQuiltSupports = fabricLike,
        isLegacyFabricSupports = !fabricLike
    )
}

/**
 * 在 ViewModel 中运行任务并更新附加内容的状态
 */
suspend fun <T> ViewModel.runWithState(
    updateState: (AddonState) -> Unit,
    block: suspend () -> T?
): T? {
    updateState(AddonState.Loading)
    return runCatching {
        block().also {
            updateState(AddonState.None)
        }
    }.onFailure { e ->
        val state = when (e) {
            is CancellationException -> throw e
            is ResponseTooShortException -> {
                //忽略，判定为不可用
                AddonState.None
            }
            is HttpRequestTimeoutException -> AddonState.Error(androidText(R.string.error_timeout))
            is UnknownHostException, is UnresolvedAddressException -> {
                AddonState.Error(androidText(R.string.error_network_unreachable))
            }
            is ConnectException -> {
                AddonState.Error(androidText(R.string.error_connection_failed))
            }
            is SerializationException -> {
                AddonState.Error(androidText(R.string.error_parse_failed))
            }
            is ResponseException -> AddonState.Error(e.toLocal())
            else -> {
                Logger.error(TAG, "An unknown exception was caught!", e)
                AddonState.Error(
                    androidText(e.localizedMessage ?: e.message ?: e::class.qualifiedName ?: "Unknown error")
                )
            }
        }
        updateState(state)
    }.getOrNull()
}

@Composable
fun OptiFineList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    addonList: AddonList,
    error: String? = null,
    onValueChanged: () -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.optifineVersion
    val forgeVersion by currentAddon.forgeVersion
    val incompatibleSet by currentAddon.incompatibleWithOptiFine

    val items = remember(addonList.optifineList, forgeVersion) {
        addonList.optifineList?.filter { version ->
            forgeVersion?.let { fv ->
                isOptiFineCompatibleWithForge(version, fv)
            } ?: true
        }
    }

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.optifineState,
        title = ModLoader.OPTIFINE.displayName,
        error = error,
        iconPainter = painterResource(R.drawable.img_loader_optifine),
        items = items,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.OPTIFINE, addonList)
        },
        triggerCheckIncompatible = arrayOf(currentAddon.forgeState),
        getItemText = { it.displayName },
        summary = { OptiFineVersionSummary(it) },
        onValueChange = { version0 ->
            version = version0
            onValueChanged()
        },
        onReload = onReload
    )
}

@Composable
fun ForgeList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    addonList: AddonList,
    error: String? = null,
    onValueChanged: () -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.forgeVersion
    val optifineVersion by currentAddon.optifineVersion
    val incompatibleSet by currentAddon.incompatibleWithForge

    val items = addonList.forgeList?.filter { version ->
        //选择 OptiFine 之后，根据 OptiFine 需求的 Forge 版本进行过滤
        optifineVersion?.let { ofv ->
            isOptiFineCompatibleWithForge(ofv, version)
        } ?: true
    }

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.forgeState,
        title = ModLoader.FORGE.displayName,
        iconPainter = painterResource(R.drawable.img_anvil),
        items = items,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.FORGE, addonList)
        },
        triggerCheckIncompatible = arrayOf(currentAddon.optifineState),
        error = error ?: checkForgeCompatibilityError(addonList.forgeList),
        getItemText = { it.versionName },
        summary = { ForgeVersionSummary(it) },
        onValueChange = { version0 ->
            version = version0
            onValueChanged()
        },
        onReload = onReload
    )
}

@Composable
fun NeoForgeList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    addonList: AddonList,
    error: String? = null,
    onValueChanged: () -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.neoforgeVersion
    val incompatibleSet by currentAddon.incompatibleWithNeoForge

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.neoforgeState,
        title = ModLoader.NEOFORGE.displayName,
        error = error,
        iconPainter = painterResource(R.drawable.img_loader_neoforge),
        items = addonList.neoforgeList,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.NEOFORGE, addonList)
        },
        getItemText = { it.versionName },
        summary = { NeoForgeSummary(it) },
        onValueChange = { version0 ->
            version = version0
            onValueChanged()
        },
        onReload = onReload
    )
}

@Composable
fun FabricList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    addonList: AddonList,
    error: String? = null,
    onValueChanged: (FabricVersion?) -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.fabricVersion
    val incompatibleSet by currentAddon.incompatibleWithFabric

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.fabricState,
        title = ModLoader.FABRIC.displayName,
        error = error,
        iconPainter = painterResource(R.drawable.img_loader_fabric),
        items = addonList.fabricList,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.FABRIC, addonList)
        },
        getItemText = { it.version },
        summary = { FabricLikeSummary(it) },
        onValueChange = { version0 ->
            version = version0
            onValueChanged(version0)
        },
        onReload = onReload
    )
}

@Composable
fun FabricAPIList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    requestString: String = stringResource(R.string.download_game_addon_request_addon, ModLoader.FABRIC.displayName),
    addonList: AddonList,
    error: String? = null,
    onValueChanged: () -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.fabricAPIVersion
    val fabricVersion by currentAddon.fabricVersion
    val incompatibleSet by currentAddon.incompatibleWithFabricAPI

    val unSelectedFabric = remember(fabricVersion) {
        when {
            fabricVersion == null -> {
                version = null
                requestString
            }
            else -> null
        }
    }

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.fabricAPIState,
        title = ModLoader.FABRIC_API.displayName,
        iconPainter = painterResource(R.drawable.img_loader_fabric),
        items = addonList.fabricAPIList,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.FABRIC_API, addonList)
        },
        error = error ?: unSelectedFabric,
        getItemText = { it.displayName },
        summary = { ModSummary(it) },
        onValueChange = { version0 ->
            version = version0
            onValueChanged()
        },
        onReload = onReload
    )
}

@Composable
fun LegacyFabricList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    addonList: AddonList,
    error: String? = null,
    onValueChanged: (LegacyFabricVersion?) -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.legacyFabricVersion
    val incompatibleSet by currentAddon.incompatibleWithLegacyFabric

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.legacyFabricState,
        title = ModLoader.LEGACY_FABRIC.displayName,
        error = error,
        iconPainter = painterResource(R.drawable.img_loader_legacy_fabric),
        items = addonList.legacyFabricList,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.LEGACY_FABRIC, addonList)
        },
        getItemText = { it.version },
        summary = { FabricLikeSummary(it) },
        onValueChange = { version0 ->
            version = version0
            onValueChanged(version0)
        },
        onReload = onReload
    )
}

@Composable
fun LegacyFabricAPIList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    requestString: String = stringResource(R.string.download_game_addon_request_addon, ModLoader.LEGACY_FABRIC.displayName),
    addonList: AddonList,
    error: String? = null,
    onValueChanged: () -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.legacyFabricAPIVersion
    val legacyFabricVersion by currentAddon.legacyFabricVersion
    val incompatibleSet by currentAddon.incompatibleWithLegacyFabricAPI

    val unSelectedFabric = remember(legacyFabricVersion) {
        when {
            legacyFabricVersion == null -> {
                version = null
                requestString
            }
            else -> null
        }
    }

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.legacyFabricAPIState,
        title = ModLoader.LEGACY_FABRIC_API.displayName,
        iconPainter = painterResource(R.drawable.img_loader_legacy_fabric),
        items = addonList.legacyFabricAPIList,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.LEGACY_FABRIC_API, addonList)
        },
        error = error ?: unSelectedFabric,
        getItemText = { it.displayName },
        summary = { ModSummary(it) },
        onValueChange = { version0 ->
            version = version0
            onValueChanged()
        },
        onReload = onReload
    )
}

@Composable
fun QuiltList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    addonList: AddonList,
    error: String? = null,
    onValueChanged: (QuiltVersion?) -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.quiltVersion
    val incompatibleSet by currentAddon.incompatibleWithQuilt

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.quiltState,
        title = ModLoader.QUILT.displayName,
        error = error,
        iconPainter = painterResource(R.drawable.img_loader_quilt),
        items = addonList.quiltList,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.QUILT, addonList)
        },
        getItemText = { it.version },
        summary = { FabricLikeSummary(it) },
        onValueChange =  { version0 ->
            version = version0
            onValueChanged(version0)
        },
        onReload = onReload
    )
}

@Composable
fun QuiltAPIList(
    modifier: Modifier = Modifier,
    currentAddon: CurrentAddon,
    requestString: String = stringResource(R.string.download_game_addon_request_addon, ModLoader.QUILT.displayName),
    addonList: AddonList,
    error: String? = null,
    onValueChanged: () -> Unit = {},
    onReload: () -> Unit = {}
) {
    var version by currentAddon.quiltAPIVersion
    val quiltVersion by currentAddon.quiltVersion
    val incompatibleSet by currentAddon.incompatibleWithQuiltAPI

    val unSelectedQuilt = remember(quiltVersion) {
        when {
            quiltVersion == null -> {
                version = null
                requestString
            }
            else -> null
        }
    }

    AddonListLayout(
        modifier = modifier,
        state = currentAddon.quiltAPIState,
        title = ModLoader.QUILT_API.displayName,
        iconPainter = painterResource(R.drawable.img_loader_quilt),
        items = addonList.quiltAPIList,
        current = version,
        incompatibleSet = incompatibleSet,
        checkIncompatible = {
            currentAddon.updateIncompatibleState(ModLoader.QUILT_API, addonList)
        },
        error = error ?: unSelectedQuilt,
        getItemText = { it.displayName },
        summary = { ModSummary(it) },
        onValueChange =  { version0 ->
            version = version0
            onValueChanged()
        },
        onReload = onReload
    )
}

/**
 * Horizon download card, matching the OptiFine drop-down card. Only the current
 * pinned Horizon release is listed; bump [RustEngineSupport.HORIZON_RELEASE_VERSION]
 * when updating the engine pin.
 */
@Composable
fun HorizonList(
    modifier: Modifier = Modifier,
    gameVersion: String,
    currentAddon: CurrentAddon,
    onValueChanged: () -> Unit = {}
) {
    RustEngineList(
        modifier = modifier,
        kind = RustEngineKind.HORIZON,
        gameVersion = gameVersion,
        currentAddon = currentAddon,
        title = stringResource(R.string.download_game_rust_engine_horizon),
        iconRes = R.drawable.img_loader_horizon,
        onValueChanged = onValueChanged
    )
}

/**
 * Starling download card, matching the OptiFine drop-down card. Only the current
 * pinned Starling release is listed; bump [RustEngineSupport.STARLING_RELEASE_VERSION]
 * when updating the engine pin.
 */
@Composable
fun StarlingList(
    modifier: Modifier = Modifier,
    gameVersion: String,
    currentAddon: CurrentAddon,
    onValueChanged: () -> Unit = {}
) {
    RustEngineList(
        modifier = modifier,
        kind = RustEngineKind.STARLING,
        gameVersion = gameVersion,
        currentAddon = currentAddon,
        title = stringResource(R.string.download_game_rust_engine_starling),
        iconRes = R.drawable.img_loader_starling,
        onValueChanged = onValueChanged
    )
}

@Composable
private fun RustEngineList(
    modifier: Modifier = Modifier,
    kind: RustEngineKind,
    gameVersion: String,
    currentAddon: CurrentAddon,
    title: String,
    iconRes: Int,
    onValueChanged: () -> Unit = {}
) {
    val selectedKind by currentAddon.rustEngineKind
    val supported = remember(kind, gameVersion) {
        RustEngineSupport.supports(kind, gameVersion)
    }
    val release = remember(kind) {
        RustEngineRelease(kind = kind, version = RustEngineSupport.releaseVersion(kind))
    }
    val items = remember(supported, release) {
        if (supported) listOf(release) else emptyList()
    }
    val current = release.takeIf { supported && selectedKind == kind }

    AddonListLayout(
        modifier = modifier,
        state = AddonState.None,
        title = title,
        error = if (!supported) {
            stringResource(R.string.download_game_rust_engine_unavailable)
        } else {
            null
        },
        iconPainter = painterResource(iconRes),
        items = items,
        current = current,
        incompatibleSet = emptySet(),
        getItemText = { it.version },
        summary = { RustEngineVersionSummary(it) },
        onValueChange = { release0 ->
            if (release0 != null) {
                currentAddon.rustEngineKind.value = kind
                currentAddon.clearAllLoaderSelections()
            } else if (currentAddon.rustEngineKind.value == kind) {
                currentAddon.rustEngineKind.value = null
            }
            onValueChanged()
        }
    )
}

/**
 * 判断指定 OptiFine 是否与指定 Forge 兼容
 */
fun isOptiFineCompatibleWithForge(
    optifine: OptiFineVersion,
    forge: ForgeVersion
): Boolean = optifine.forgeVersion?.let {
    //空字符串表示兼容所有
    it.isEmpty() || forge.forgeBuildVersion.compareOptiFineRequired(it)
} ?: false //没有声明需要的 Forge 版本，视为不兼容

@Composable
private fun checkForgeCompatibilityError(
    forgeList: List<ForgeVersion>?
): String? {
    return when {
        forgeList == null -> null //保持默认的“不可用”
        forgeList.any { forgeVersion -> forgeVersion.category == "universal" || forgeVersion.category == "client" } -> {
            //跳过无法自动安装的版本
            stringResource(R.string.download_game_addon_not_installable)
        }
        else -> null
    }
}