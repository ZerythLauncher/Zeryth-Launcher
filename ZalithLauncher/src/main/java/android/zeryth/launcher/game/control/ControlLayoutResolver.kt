/*
 * Zalith Launcher 2
 * Copyright (C) 2025 MovTery <movtery228@qq.com> and contributors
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

package android.zeryth.launcher.game.control

import android.zeryth.launcher.game.control.legacy.LegacyControlConverter
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.layout.loadLayoutFromFile
import com.movtery.layer_controller.layout.loadLayoutFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * Where a control layout came from, in resolution priority order.
 */
enum class LayoutSource {
    /** The version's own override (`versionConfig.control`). */
    VERSION_ZL2,
    /** The global ZL2 selection (`ControlSettings.controlLayout`). */
    GLOBAL_ZL2,
    /** A ZL1 legacy layout (`ControlSettings.legacyControlLayout`). */
    LEGACY_ZL1,
    /** The bundled ZL2 default (`zeryth_builtin_default_layout.json`). */
    BUILTIN_ZL2,
    /** The bundled ZL1 default, on disk or read from the raw resource. */
    BUILTIN_ZL1,
    /** No candidate exists. */
    NONE
}

/**
 * One layout to try. A candidate is either a file or inline JSON.
 */
data class ControlLayoutCandidate(
    val source: LayoutSource,
    val file: File? = null,
    val inlineJson: String? = null,
    val legacyHint: Boolean = false
)

/**
 * Everything the resolution order depends on. All values are injected so the
 * resolver stays testable without Android.
 */
data class LayoutRequest(
    val versionControlName: String? = null,
    val globalZl2Name: String = "",
    val legacyZl1Name: String = "",
    val controlType: String = "zalith2",
    val zl2Dir: File,
    val zl1Dir: File,
    val builtinZl2: File? = null,
    val builtinZl1: File? = null,
    val builtinZl1Raw: (() -> String)? = null
)

/**
 * A layout that was successfully parsed, with the source it came from.
 */
data class ResolvedLayout(
    val source: LayoutSource,
    val layout: ControlLayout,
    val file: File? = null
)

/**
 * Central control-layout resolution shared by the in-game overlay (and usable
 * by any other ZL2 surface). ZL1 layouts are converted in memory through
 * [LegacyControlConverter]; nothing is written back to disk.
 */
object ControlLayoutResolver {

    /**
     * Builds the ordered candidate list.
     *
     * When the user selected the legacy control system, ZL1 wins (matching the
     * Java game screen); otherwise ZL2 wins. Builtins are only added when they
     * actually exist (or the raw ZL1 fallback is provided).
     */
    fun candidates(request: LayoutRequest): List<ControlLayoutCandidate> {
        val result = mutableListOf<ControlLayoutCandidate>()

        fun addZl2(source: LayoutSource, name: String?) {
            if (!name.isNullOrBlank()) {
                result += ControlLayoutCandidate(source = source, file = File(request.zl2Dir, name))
            }
        }

        fun addLegacy() {
            if (request.legacyZl1Name.isNotBlank()) {
                result += ControlLayoutCandidate(
                    source = LayoutSource.LEGACY_ZL1,
                    file = File(request.zl1Dir, request.legacyZl1Name),
                    legacyHint = true
                )
            }
        }

        fun addVersion() = addZl2(LayoutSource.VERSION_ZL2, request.versionControlName)
        fun addGlobal() = addZl2(LayoutSource.GLOBAL_ZL2, request.globalZl2Name)

        if (request.controlType == "legacy") {
            addLegacy()
            addVersion()
            addGlobal()
        } else {
            addVersion()
            addGlobal()
            addLegacy()
        }

        request.builtinZl2?.takeIf { it.isFile }?.let {
            result += ControlLayoutCandidate(source = LayoutSource.BUILTIN_ZL2, file = it)
        }
        val builtinZl1File = request.builtinZl1?.takeIf { it.isFile }
        if (builtinZl1File != null) {
            result += ControlLayoutCandidate(
                source = LayoutSource.BUILTIN_ZL1,
                file = builtinZl1File,
                legacyHint = true
            )
        } else {
            request.builtinZl1Raw?.invoke()?.takeIf { it.isNotBlank() }?.let {
                result += ControlLayoutCandidate(
                    source = LayoutSource.BUILTIN_ZL1,
                    inlineJson = it,
                    legacyHint = true
                )
            }
        }

        if (result.isEmpty()) {
            result += ControlLayoutCandidate(source = LayoutSource.NONE)
        }
        return result
    }

    /**
     * Tries one candidate as a ZL2 layout first, then as a ZL1 layout.
     * Returns null when both fail; never throws.
     */
    fun load(
        candidate: ControlLayoutCandidate,
        metrics: LegacyControlConverter.ConversionMetrics = LegacyControlConverter.ConversionMetrics.DEFAULT,
        log: (String) -> Unit = {}
    ): ControlLayout? {
        if (candidate.source == LayoutSource.NONE) return null

        val zl2 = runCatching {
            candidate.file?.let { loadLayoutFromFile(it) }
                ?: candidate.inlineJson?.let { loadLayoutFromString(it) }
        }.onFailure {
            log("ZL2 load failed (${candidate.source}): ${it.message}")
        }.getOrNull()
        if (zl2 != null) return zl2

        val zl1 = runCatching {
            candidate.file?.let { LegacyControlConverter.convert(it, metrics) }
                ?: candidate.inlineJson?.let { inline ->
                    val root = Json.parseToJsonElement(inline) as? JsonObject
                    root?.let { LegacyControlConverter.convert(it, metrics) }
                }
        }.onFailure {
            log("ZL1 load failed (${candidate.source}): ${it.message}")
        }.getOrNull()
        if (zl1 == null) {
            log("ZL1 load failed (${candidate.source}): unreadable or unsupported layout")
        }
        return zl1
    }

    /**
     * Resolves the first loadable candidate, in [candidates] order.
     */
    fun resolve(
        request: LayoutRequest,
        metrics: LegacyControlConverter.ConversionMetrics = LegacyControlConverter.ConversionMetrics.DEFAULT,
        log: (String) -> Unit = {}
    ): ResolvedLayout? {
        for (candidate in candidates(request)) {
            if (candidate.source == LayoutSource.NONE) continue
            val layout = load(candidate, metrics, log) ?: continue
            log("layout source=${candidate.source} file=${candidate.file?.absolutePath ?: "inline"}")
            return ResolvedLayout(source = candidate.source, layout = layout, file = candidate.file)
        }
        log("no control layout found")
        return null
    }

    /**
     * Cheap fingerprint of everything the resolution order depends on:
     * names, control type and candidate file stats (no file contents are read,
     * and the inline raw fallback is not invoked).
     */
    fun layoutStamp(request: LayoutRequest): String {
        val parts = mutableListOf<String>()
        parts += request.controlType
        parts += request.versionControlName.orEmpty()
        parts += request.globalZl2Name
        parts += request.legacyZl1Name

        request.versionControlName?.takeIf { it.isNotBlank() }?.let {
            parts += stat(File(request.zl2Dir, it))
        }
        if (request.globalZl2Name.isNotBlank()) {
            parts += stat(File(request.zl2Dir, request.globalZl2Name))
        }
        if (request.legacyZl1Name.isNotBlank()) {
            parts += stat(File(request.zl1Dir, request.legacyZl1Name))
        }
        request.builtinZl2?.let { parts += stat(it) }
        request.builtinZl1?.let { parts += stat(it) }
        return parts.joinToString("|")
    }

    private fun stat(file: File): String =
        "${file.absolutePath}:${file.lastModified()}:${file.length()}"
}
