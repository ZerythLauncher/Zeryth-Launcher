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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.engine

import io.github.juanluci.starling.RustHubOverlayActivity

/**
 * Zeryth H10a: the in-game Zeryth Hub overlay in Horizon's engine process.
 *
 * The shared Compose hub overlay ([RustHubOverlayActivity]) is hosted by the
 * running game's process so [android.zeryth.launcher.game.engine.EngineBridgeHost]
 * reaches the engine (touch reload / editor request JNI, force close). In the
 * Starling build that process is `:game`; Horizon's engine is `:horizon`, so
 * this subclass is declared in the manifest with `android:process=":horizon"`
 * and the same theme/launchMode/configChanges. Nothing else differs.
 */
class HorizonHubOverlayActivity : RustHubOverlayActivity()
