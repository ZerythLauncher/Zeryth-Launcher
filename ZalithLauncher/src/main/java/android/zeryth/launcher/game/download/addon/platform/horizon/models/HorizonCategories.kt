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

package android.zeryth.launcher.game.download.addon.platform.horizon.models

import android.zeryth.launcher.R
import android.zeryth.launcher.game.download.addon.platform.ModLoaderDisplayLabel
import android.zeryth.launcher.game.download.addon.platform.PlatformFilterCode
import kotlinx.parcelize.Parcelize

/**
 * Horizon mod packaging/loader type. Horizon has a single engine, so these
 * describe how a package is shipped rather than separate Java mod loaders.
 */
@Parcelize
enum class HorizonModLoader : ModLoaderDisplayLabel {
    NATIVE {
        override fun getDisplayName(): String = "Native"
    },
    WASM {
        override fun getDisplayName(): String = "WASM"
    },
    CONTENT {
        override fun getDisplayName(): String = "Content"
    };

    override fun index(): Int = this.ordinal

    companion object {
        fun forVersion(kind: String, hasWasm: Boolean): HorizonModLoader = when {
            kind == "native-mod" -> NATIVE
            hasWasm -> WASM
            else -> CONTENT
        }
    }
}

val horizonModLoaderFilters: List<HorizonModLoader> = HorizonModLoader.entries

/**
 * Horizon catalog categories shown on the Mod download screen.
 * Values match the `categories` entries in the Horizon registry index.
 */
enum class HorizonModCategory(
    val value: String,
    private val textRes: Int
) : PlatformFilterCode {
    UTILITY("utility", R.string.download_addon_category_utility),
    GAME_MECHANICS("game-mechanics", R.string.download_addon_category_game_mechanics),
    TECHNOLOGY("technology", R.string.download_addon_category_technology),
    DECORATION("decoration", R.string.download_addon_category_decoration),
    EQUIPMENT("equipment", R.string.download_addon_category_equipment),
    ADVENTURE("adventure", R.string.download_addon_category_adventure),
    STORAGE("storage", R.string.download_addon_category_storage),
    WORLDGEN("worldgen", R.string.download_addon_category_worldgen),
    MOBS("mobs", R.string.download_addon_category_mobs),
    SOCIAL("social", R.string.download_addon_category_social),
    TRANSPORT("transportation", R.string.download_addon_category_transport),
    FOOD("food", R.string.download_addon_category_food),
    MAGIC("magic", R.string.download_addon_category_magic),
    MANAGEMENT("management", R.string.versions_settings_overview_management),
    LIBRARY("library", R.string.download_addon_category_library),
    OPTIMIZATION("optimization", R.string.download_addon_category_optimization),
    MINIGAME("minigame", R.string.download_addon_category_mini_game);

    override fun getDisplayName(): Int = textRes

    override fun index(): Int = this.ordinal
}

fun String.toHorizonModCategory(): HorizonModCategory? =
    HorizonModCategory.entries.firstOrNull { it.value.equals(this, ignoreCase = true) }

/**
 * Horizon shader-pack categories from the registry's `shader` projects.
 */
enum class HorizonShadersCategory(
    val value: String,
    private val textRes: Int
) : PlatformFilterCode {
    ATMOSPHERE("atmosphere", R.string.download_addon_category_atmosphere),
    SHADOWS("shadows", R.string.download_addon_category_shadows),
    SEMI_REALISTIC("semi-realistic", R.string.download_addon_category_semi_realistic),
    VANILLA("vanilla-like", R.string.download_addon_category_vanilla),
    REFLECTIONS("reflections", R.string.download_addon_category_reflections),
    COLORED_LIGHTING("colored-lighting", R.string.download_addon_category_colored_lighting),
    HIGH("high", R.string.download_addon_category_configuration_high),
    MEDIUM("medium", R.string.download_addon_category_configuration_medium),
    LOW("low", R.string.download_addon_category_configuration_low),
    PATH_TRACING("path-tracing", R.string.download_addon_category_path_tracing),
    PBR("pbr", R.string.download_addon_category_pbr),
    BLOOM("bloom", R.string.download_addon_category_bloom),
    FOLIAGE("foliage", R.string.download_addon_category_foliage),
    FANTASY("fantasy", R.string.download_addon_category_fantasy),
    REALISTIC("realistic", R.string.download_addon_category_photo_realistic),
    POTATO("potato", R.string.download_addon_category_configuration_potato);

    override fun getDisplayName(): Int = textRes

    override fun index(): Int = this.ordinal
}

fun String.toHorizonShadersCategory(): HorizonShadersCategory? =
    HorizonShadersCategory.entries.firstOrNull { it.value.equals(this, ignoreCase = true) }

/**
 * Horizon resource-pack categories from the registry's `resourcepack` projects.
 */
enum class HorizonResourcePackCategory(
    val value: String,
    private val textRes: Int
) : PlatformFilterCode {
    PIXELS_16X("16x", R.string.download_addon_category_16x),
    DECORATION("decoration", R.string.download_addon_category_decoration),
    BLOCKS("blocks", R.string.download_addon_features_blocks),
    THEMED("themed", R.string.download_addon_category_themed),
    VANILLA("vanilla-like", R.string.download_addon_category_vanilla),
    GUI("gui", R.string.download_addon_features_gui),
    SIMPLISTIC("simplistic", R.string.download_addon_category_simplistic),
    FONTS("fonts", R.string.download_addon_features_fonts),
    AUDIO("audio", R.string.download_addon_features_audio),
    ENTITIES("entities", R.string.download_addon_features_entities);

    override fun getDisplayName(): Int = textRes

    override fun index(): Int = this.ordinal
}

fun String.toHorizonResourcePackCategory(): HorizonResourcePackCategory? =
    HorizonResourcePackCategory.entries.firstOrNull { it.value.equals(this, ignoreCase = true) }

/**
 * Horizon modpack categories from the registry's `modpack` projects.
 */
enum class HorizonModpackCategory(
    val value: String,
    private val textRes: Int
) : PlatformFilterCode {
    ADVENTURE("adventure", R.string.download_addon_category_adventure),
    MULTIPLAYER("multiplayer", R.string.download_addon_category_multiplayer),
    TECHNOLOGY("technology", R.string.download_addon_category_technology),
    KITCHEN_SINK("kitchen-sink", R.string.download_addon_category_kitchen_sink),
    LIGHTWEIGHT("lightweight", R.string.download_addon_category_lightweight);

    override fun getDisplayName(): Int = textRes

    override fun index(): Int = this.ordinal
}

fun String.toHorizonModpackCategory(): HorizonModpackCategory? =
    HorizonModpackCategory.entries.firstOrNull { it.value.equals(this, ignoreCase = true) }
