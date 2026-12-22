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

package android.zeryth.launcher.game.recorder

import android.view.View
import java.lang.ref.WeakReference

/**
 * Weak registry for the game's rendering view.
 *
 * The host registers the TextureView that renders the game; the recorder reads
 * its size when a session starts and captures frames from the same view.  A weak
 * reference makes sure a destroyed activity can be collected even if the host
 * forgets to unregister.
 */
object GameSurfaceRegistry {
    @Volatile
    private var viewRef: WeakReference<View>? = null

    fun register(view: View) {
        viewRef = WeakReference(view)
    }

    fun unregister() {
        viewRef?.clear()
        viewRef = null
    }

    fun getView(): View? = viewRef?.get()

    /** Drop the registry entry, e.g. when the game process is shutting down. */
    fun clear() = unregister()
}
