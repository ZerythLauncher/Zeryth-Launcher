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

package android.zeryth.launcher.ui.screens.content.download.addon.elements

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.zeryth.launcher.coroutine.TaskSystem
import android.zeryth.launcher.game.download.addon.platform.horizon.HorizonVersion
import android.zeryth.launcher.game.rustengine.RustContentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/** Card state derived from the Horizon Mod Lab build index and active build tasks. */
internal data class HorizonNativeCardState(
    val isNativeMod: Boolean = false,
    val ready: Boolean = false,
    val building: Boolean = false
) {
    /** Native Horizon mods need a Mod Lab build before they can be installed. */
    val needsBuild: Boolean get() = isNativeMod && !ready
}

/**
 * Observes the persisted Horizon Mod Lab index and active build tasks so download cards can
 * switch between download/wrench icons and gray out while a build is requested.
 */
@Composable
internal fun rememberHorizonNativeCardLookup(
    enabled: Boolean
): (projectId: String, kind: String, versions: List<HorizonVersion>) -> HorizonNativeCardState {
    if (!enabled) {
        return remember {
            { _: String, _: String, _: List<HorizonVersion> -> HorizonNativeCardState() }
        }
    }

    val context = LocalContext.current
    val tasks by TaskSystem.tasksFlow.collectAsStateWithLifecycle()
    val buildingProjectIds by produceState<Set<String>>(
        initialValue = emptySet(),
        key1 = tasks
    ) {
        val flows = tasks.map { it.buildProgress }
        if (flows.isEmpty()) {
            value = emptySet()
            return@produceState
        }
        combine(flows) { progress ->
            progress.mapNotNull { it?.projectId }.toSet()
        }.collect { value = it }
    }

    var index by remember { mutableStateOf<RustContentStore.ModLabIndex?>(null) }
    var refreshToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshToken) {
        val backend = RustContentStore.horizonModLabBackend()
        val build = RustContentStore.HORIZON_ENGINE_BUILD_ID
        val abi = RustContentStore.horizonModLabAbi()
        val cached = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.readCachedModLabIndex(context.filesDir, backend, build, abi)
            }.getOrNull()
        }
        if (cached != null) index = cached
        val fresh = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.fetchModLabIndex(
                    context.filesDir,
                    backend,
                    build,
                    abi,
                    indexUrl = RustContentStore.horizonModLabIndexUrl(build)
                )
            }.getOrNull()
        }
        if (fresh != null) index = fresh
    }

    var previousBuilding by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(buildingProjectIds) {
        val finished = previousBuilding.any { it !in buildingProjectIds }
        previousBuilding = buildingProjectIds
        if (finished) {
            refreshToken++
        }
    }

    return remember(buildingProjectIds, index) {
        { projectId: String, kind: String, versions: List<HorizonVersion> ->
            if (kind != "native-mod") {
                HorizonNativeCardState()
            } else if (projectId in buildingProjectIds) {
                HorizonNativeCardState(isNativeMod = true, ready = false, building = true)
            } else {
                val newest = versions.maxByOrNull { it.published } ?: versions.firstOrNull()
                val sha = newest?.file?.sha256?.lowercase()
                val abi = RustContentStore.horizonModLabAbi()
                val ready = sha != null && index?.readyFor(sha, abi) != null
                HorizonNativeCardState(isNativeMod = true, ready = ready, building = false)
            }
        }
    }
}
