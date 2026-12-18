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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ControlLayoutResolverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val metrics = LegacyControlConverter.ConversionMetrics(
        screenWidthPx = 1080,
        screenHeightPx = 2400,
        density = 2.75f
    )

    private val zl2Layout = """
        {
          "info": {
            "name": {"default": "test", "matchQueue": []},
            "author": {"default": "", "matchQueue": []},
            "description": {"default": "", "matchQueue": []},
            "versionCode": 0,
            "versionName": ""
          },
          "editorVersion": 12
        }
    """.trimIndent()

    private val zl1Layout = """
        {
          "version": 8,
          "scaledAt": 100.0,
          "mControlInfoDataList": {"name": "legacy", "author": "", "desc": "", "version": "1.0"},
          "mControlDataList": [
            {
              "name": "A",
              "dynamicX": "0",
              "dynamicY": "0",
              "width": 50.0,
              "height": 50.0,
              "keycodes": [65],
              "displayInGame": true,
              "displayInMenu": true
            }
          ],
          "mDrawerDataList": [],
          "mJoystickDataList": []
        }
    """.trimIndent()

    private fun zl2Dir(): File = tempFolder.newFolder("zl2")

    private fun zl1Dir(): File = tempFolder.newFolder("zl1")

    private fun write(dir: File, name: String, content: String): File =
        File(dir, name).apply {
            parentFile?.mkdirs()
            writeText(content)
        }

    private fun request(
        zl2: File,
        zl1: File,
        version: String? = null,
        global: String = "",
        legacy: String = "",
        controlType: String = "zalith2",
        builtinZl2: File? = null,
        builtinZl1: File? = null,
        raw: (() -> String)? = null
    ) = LayoutRequest(
        versionControlName = version,
        globalZl2Name = global,
        legacyZl1Name = legacy,
        controlType = controlType,
        zl2Dir = zl2,
        zl1Dir = zl1,
        builtinZl2 = builtinZl2,
        builtinZl1 = builtinZl1,
        builtinZl1Raw = raw
    )

    @Test
    fun zalith2OrderIsVersionGlobalLegacy() {
        val candidates = ControlLayoutResolver.candidates(
            request(
                zl2Dir(), zl1Dir(),
                version = "v.json", global = "g.json", legacy = "l.json", controlType = "zalith2"
            )
        )
        assertEquals(
            listOf(LayoutSource.VERSION_ZL2, LayoutSource.GLOBAL_ZL2, LayoutSource.LEGACY_ZL1),
            candidates.map { it.source }
        )
    }

    @Test
    fun legacyOrderPrefersLegacy() {
        val candidates = ControlLayoutResolver.candidates(
            request(
                zl2Dir(), zl1Dir(),
                version = "v.json", global = "g.json", legacy = "l.json", controlType = "legacy"
            )
        )
        assertEquals(
            listOf(LayoutSource.LEGACY_ZL1, LayoutSource.VERSION_ZL2, LayoutSource.GLOBAL_ZL2),
            candidates.map { it.source }
        )
    }

    @Test
    fun blankNamesAreSkipped() {
        val zl2 = zl2Dir()
        val zl1 = zl1Dir()
        val candidates = ControlLayoutResolver.candidates(request(zl2, zl1))
        assertEquals(listOf(LayoutSource.NONE), candidates.map { it.source })
        assertNull(ControlLayoutResolver.resolve(request(zl2, zl1), metrics) {})
    }

    @Test
    fun perVersionWinsOverGlobal() {
        val zl2 = zl2Dir()
        write(zl2, "v.json", zl2Layout)
        write(zl2, "g.json", zl2Layout)

        val resolved = ControlLayoutResolver.resolve(
            request(zl2, zl1Dir(), version = "v.json", global = "g.json"),
            metrics
        ) {}
        val layout = requireNotNull(resolved)
        assertEquals(LayoutSource.VERSION_ZL2, layout.source)
    }

    @Test
    fun corruptCandidateFallsThrough() {
        val zl2 = zl2Dir()
        write(zl2, "v.json", "{ not json")
        write(zl2, "g.json", zl2Layout)

        val resolved = ControlLayoutResolver.resolve(
            request(zl2, zl1Dir(), version = "v.json", global = "g.json"),
            metrics
        ) {}
        val layout = requireNotNull(resolved)
        assertEquals(LayoutSource.GLOBAL_ZL2, layout.source)
    }

    @Test
    fun zl1ContentInZl2DirIsDetectedByContent() {
        val zl2 = zl2Dir()
        write(zl2, "legacy-in-zl2.json", zl1Layout)

        val resolved = ControlLayoutResolver.resolve(
            request(zl2, zl1Dir(), global = "legacy-in-zl2.json"),
            metrics
        ) {}
        val layout = requireNotNull(resolved)
        assertEquals(LayoutSource.GLOBAL_ZL2, layout.source)
        assertEquals(12, layout.layout.editorVersion)
    }

    @Test
    fun builtinRawFallbackIsUsed() {
        val zl2 = zl2Dir()
        val zl1 = zl1Dir()
        val request = request(
            zl2, zl1,
            builtinZl2 = File(zl2, "missing-zl2.json"),
            builtinZl1 = File(zl1, "missing-zl1.json"),
            raw = { zl1Layout }
        )

        val candidates = ControlLayoutResolver.candidates(request)
        assertTrue(candidates.any { it.source == LayoutSource.BUILTIN_ZL1 && it.inlineJson != null })

        val resolved = ControlLayoutResolver.resolve(request, metrics) {}
        val layout = requireNotNull(resolved)
        assertEquals(LayoutSource.BUILTIN_ZL1, layout.source)
    }

    @Test
    fun builtinZl2WinsOverZl1() {
        val zl2 = zl2Dir()
        val zl1 = zl1Dir()
        val builtinZl2 = write(zl2, "builtin-zl2.json", zl2Layout)
        val builtinZl1 = write(zl1, "builtin-zl1.json", zl1Layout)

        val resolved = ControlLayoutResolver.resolve(
            request(zl2, zl1, builtinZl2 = builtinZl2, builtinZl1 = builtinZl1, raw = { zl1Layout }),
            metrics
        ) {}
        val layout = requireNotNull(resolved)
        assertEquals(LayoutSource.BUILTIN_ZL2, layout.source)
    }

    @Test
    fun allMissingReturnsNull() {
        val request = request(zl2Dir(), zl1Dir())
        assertEquals(LayoutSource.NONE, ControlLayoutResolver.candidates(request).single().source)
        assertNull(ControlLayoutResolver.resolve(request, metrics) {})
    }

    @Test
    fun noneCandidateNeverLoads() {
        assertNull(
            ControlLayoutResolver.load(
                ControlLayoutCandidate(LayoutSource.NONE),
                metrics
            ) {}
        )
    }
}
