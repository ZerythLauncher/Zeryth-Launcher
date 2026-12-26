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

package android.zeryth.launcher.game.download.game

import android.zeryth.launcher.game.addons.modloader.fabriclike.fabric.FabricVersion
import android.zeryth.launcher.game.addons.modloader.fabriclike.legacyfabric.LegacyFabricVersion
import android.zeryth.launcher.game.addons.modloader.fabriclike.quilt.QuiltVersion
import android.zeryth.launcher.game.addons.modloader.forgelike.forge.ForgeVersion
import android.zeryth.launcher.game.addons.modloader.forgelike.neoforge.NeoForgeVersion
import android.zeryth.launcher.game.addons.modloader.modlike.ModVersion
import android.zeryth.launcher.game.addons.modloader.optifine.OptiFineVersion
import android.zeryth.launcher.game.rustengine.RustEngineKind

data class GameDownloadInfo(
    /** Minecraft 版本 */
    val gameVersion: String,
    /** 自定义版本名称 */
    val customVersionName: String,
    val optifine: OptiFineVersion? = null,
    val forge: ForgeVersion? = null,
    val neoforge: NeoForgeVersion? = null,
    val fabric: FabricVersion? = null,
    val fabricAPI: ModVersion? = null,
    val legacyFabric: LegacyFabricVersion? = null,
    val legacyFabricAPI: ModVersion? = null,
    val quilt: QuiltVersion? = null,
    val quiltAPI: ModVersion? = null,
    /** 是否下载并使用 Rust 引擎（UI 已接入，引擎下载/安装流程待实现） */
    val rustEngine: Boolean = false,
    /** 选择的 Rust 引擎种类（Starling/Horizon）；null 表示未选择（Java 引擎） */
    val rustEngineKind: RustEngineKind? = null,
)
