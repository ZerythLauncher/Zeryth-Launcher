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

package android.zeryth.launcher.ui.screens.content.download.addon.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import android.zeryth.launcher.game.download.addon.platform.Platform
import android.zeryth.launcher.game.download.addon.platform.PlatformClasses
import android.zeryth.launcher.game.download.addon.platform.PlatformSearchData
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonResourcePackCategory
import android.zeryth.launcher.game.download.addon.platform.curseforge.models.CurseForgeResourcePackCategory
import android.zeryth.launcher.game.download.addon.platform.modrinth.models.ModrinthFeatures
import android.zeryth.launcher.game.download.addon.platform.modrinth.models.ModrinthResourcePackCategory
import android.zeryth.launcher.setting.MiscSettings
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey

@Composable
fun SearchResourcePackScreen(
    mainScreenKey: TitledNavKey?,
    downloadScreenKey: TitledNavKey?,
    downloadResourcePackScreenKey: TitledNavKey,
    downloadResourcePackScreenCurrentKey: TitledNavKey?,
    swapToDownload: (Platform, projectId: String, iconUrl: String?) -> Unit = { _, _, _ -> },
    onQuickDownload: ((PlatformSearchData) -> Unit)? = null,
) {
    val initialPlatform = remember {
        MiscSettings.searchResourcePackPlatform.getValue()
    }
    SearchAddonScreen(
        mainScreenKey = mainScreenKey,
        parentScreenKey = downloadResourcePackScreenKey,
        parentCurrentKey = downloadScreenKey,
        screenKey = NormalNavKey.SearchResourcePack,
        currentKey = downloadResourcePackScreenCurrentKey,
        platformClasses = PlatformClasses.RESOURCE_PACK,
        initialPlatform = initialPlatform,
        onPlatformChange = {
            MiscSettings.searchResourcePackPlatform.save(it)
        },
        availablePlatforms = listOf(Platform.CURSEFORGE, Platform.MODRINTH, Platform.HORIZON),
        getCategories = { platform ->
            when (platform) {
                Platform.CURSEFORGE -> CurseForgeResourcePackCategory.entries
                Platform.MODRINTH -> ModrinthResourcePackCategory.entries
                Platform.HORIZON -> HorizonResourcePackCategory.entries
            }
        },
        mapCategories = { platform, string ->
            when (platform) {
                Platform.MODRINTH -> {
                    ModrinthResourcePackCategory.entries.find { it.facetValue() == string }
                        ?: ModrinthFeatures.entries.find { it.facetValue() == string }
                }
                Platform.CURSEFORGE -> {
                    CurseForgeResourcePackCategory.entries.find { it.describe() == string }
                }
                Platform.HORIZON -> {
                    HorizonResourcePackCategory.entries.find { it.value == string }
                }
            }
        },
        swapToDownload = swapToDownload,
        onQuickDownload = onQuickDownload,
    )
}