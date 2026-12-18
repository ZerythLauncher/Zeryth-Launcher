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

package android.zeryth.launcher.game.control.legacy

import androidx.compose.ui.graphics.Color
import com.movtery.layer_controller.data.JoystickDirection
import com.movtery.layer_controller.data.JoystickTriggerMode
import com.movtery.layer_controller.data.VisibilityType
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.layout.loadLayoutFromString
import com.movtery.layer_controller.utils.ColorSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyControlConverterTest {

    private val metrics = LegacyControlConverter.ConversionMetrics(
        screenWidthPx = 1080,
        screenHeightPx = 2400,
        density = 2.75f
    )

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResource("control_layouts/$name")) {
            "missing fixture $name"
        }.readText()

    private fun convertFixture(
        name: String,
        metrics: LegacyControlConverter.ConversionMetrics = this.metrics
    ): ControlLayout? = LegacyControlConverter.convert(fixture(name), name, metrics)

    // ── Position mapping ─────────────────────────────────────────────────────

    @Test
    fun positionUsesTopLeftOfAvailableSpace() {
        val layout = requireNotNull(convertFixture("zl1_v8_buttons.json"))
        val buttons = layout.layers[0].normalButtons

        val quarter = buttons.first { it.text.default == "Quarter" }
        // left = 0.25 * 1080 = 270; width = 50dp * 2.75 = 137.5
        // x = round(270 / (1080 - 137.5) * 10000) = 2865
        assertEquals(2865, quarter.position.x)
        // top = 0.25 * 2400 = 600; height = 137.5
        // y = round(600 / (2400 - 137.5) * 10000) = 2652
        assertEquals(2652, quarter.position.y)

        val right = buttons.first { it.text.default == "Right" }
        assertEquals(10000, right.position.x)
        assertEquals(10000, right.position.y)
    }

    @Test
    fun preferredScaleUsesButtonScaleNotScaledAt() {
        val layout = requireNotNull(
            convertFixture("zl1_v8_buttons.json", metrics.copy(buttonScale = 150f))
        )
        val preferred = layout.layers[0].normalButtons.first { it.text.default == "Preferred" }

        // width = 50dp * 2.75 * 1.5 = 206.25
        // left  = px(100) / 100 * 150 = 275 / 100 * 150 = 412.5
        // x = round(412.5 / (1080 - 206.25) * 10000) = 4721
        assertEquals(4721, preferred.position.x)
        assertEquals(0, preferred.position.y)
    }

    @Test
    fun scaledAtScalesRenderedSize() {
        val json = """
            {
              "version": 8,
              "scaledAt": 50.0,
              "mControlDataList": [
                {
                  "name": "Scaled",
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
        val layout = requireNotNull(LegacyControlConverter.convert(json, "Scaled", metrics))
        val button = layout.layers[0].normalButtons.single()
        // 50dp * 100% / 50% = 100dp
        assertEquals(100f, button.buttonSize.widthDp, 0.001f)
        assertEquals(100f, button.buttonSize.heightDp, 0.001f)
    }

    // ── Keycodes ─────────────────────────────────────────────────────────────

    @Test
    fun keycodesMapToClickEvents() {
        val layout = requireNotNull(convertFixture("zl1_v8_buttons.json"))
        val right = layout.layers[0].normalButtons.first { it.text.default == "Right" }

        assertEquals(3, right.clickEvents.size)
        assertEquals(ClickEvent.Type.LauncherEvent, right.clickEvents[0].type)
        assertEquals("launcher.event.switch_ime", right.clickEvents[0].key)
        assertEquals(ClickEvent.Type.LauncherEvent, right.clickEvents[1].type)
        assertEquals("GLFW_MOUSE_BUTTON_LEFT", right.clickEvents[1].key)
        assertEquals(ClickEvent.Type.Key, right.clickEvents[2].type)
        assertEquals("GLFW_KEY_A", right.clickEvents[2].key)
    }

    @Test
    fun v1OldKeycodeFormatExpandsModifiers() {
        val layout = requireNotNull(convertFixture("zl1_v1_min.json"))
        val button = layout.layers[0].normalButtons.single()

        assertEquals(2, button.clickEvents.size)
        assertEquals("GLFW_KEY_LEFT_SHIFT", button.clickEvents[0].key)
        assertEquals("GLFW_KEY_A", button.clickEvents[1].key)
        // width/height are pixels in v1: 100px / 2.75, 50px / 2.75
        assertEquals(100f / 2.75f, button.buttonSize.widthDp, 0.001f)
        assertEquals(50f / 2.75f, button.buttonSize.heightDp, 0.001f)
        // transparency 50 -> opacity 0.5
        assertEquals(0.5f, layout.styles.single().lightStyle.alpha, 0.001f)
    }

    // ── Visibility ───────────────────────────────────────────────────────────

    @Test
    fun visibilityCombinations() {
        val layout = requireNotNull(convertFixture("zl1_v8_buttons.json"))
        val buttons = layout.layers[0].normalButtons

        assertEquals(VisibilityType.ALWAYS, buttons.first { it.text.default == "Quarter" }.visibilityType)
        assertEquals(VisibilityType.IN_GAME, buttons.first { it.text.default == "GameOnly" }.visibilityType)
        assertEquals(VisibilityType.IN_MENU, buttons.first { it.text.default == "MenuOnly" }.visibilityType)
        assertTrue(buttons.none { it.text.default == "Never" })
        assertEquals(5, buttons.size)
    }

    // ── Joystick ─────────────────────────────────────────────────────────────

    @Test
    fun joystickMapsToJoystickData() {
        val layout = requireNotNull(convertFixture("zl1_v8_joystick.json"))
        val joystick = layout.layers[0].joystickButtons.single()

        assertEquals(8, joystick.directionEvents.size)
        assertEquals(
            listOf("GLFW_KEY_W", "GLFW_KEY_D"),
            joystick.directionEvents.getValue(JoystickDirection.NorthEast).map { it.key }
        )
        assertEquals(1, joystick.lockEvents.size)
        assertEquals("GLFW_KEY_LEFT_CONTROL", joystick.lockEvents[0].key)
        assertTrue(joystick.canLock)
        assertEquals(0.35f, joystick.deadZoneRatio, 0.001f)
        assertEquals(JoystickTriggerMode.DRAG, joystick.triggerMode)

        // size = 300dp * 2.75 = 825px; 825 / 2400 * 10000 = 3437.5 -> 3438
        assertEquals(3438, joystick.sizePercentage)
        // re-rendered size = 3438 / 10000 * 2400 = 825.12px
        assertEquals(825.12f / 2.75f, joystick.sizeDp, 0.001f)
        // forward-lock distance 60dp * 2.75 = 165px; half size = 412.56px
        assertEquals(0.4f, joystick.lockThreshold, 0.001f)
        // position: left 200 / (1080 - 825.12) = 7847, top 300 / (2400 - 825.12) = 1905
        assertEquals(7847, joystick.position.x)
        assertEquals(1905, joystick.position.y)
    }

    // ── Drawers ──────────────────────────────────────────────────────────────

    @Test
    fun drawerRightAlignsChildren() {
        val layout = requireNotNull(convertFixture("zl1_v8_drawer_right.json"))
        val main = layout.layers[0]
        val drawerLayer = layout.layers[1]

        assertTrue(drawerLayer.hide)
        val trigger = main.normalButtons.single { it.text.default == "Drawer" }
        assertEquals(ClickEvent.Type.SwitchLayer, trigger.clickEvents[0].type)
        assertEquals(drawerLayer.uuid, trigger.clickEvents[0].key)

        // Drawer: left = 100px, top = 200px, size = 40dp * 2.75 = 110px, margin = 8dp * 2.75 = 22px
        // Child0: left = 100 + (110 + 22) = 232; top = 200; size = 110px
        val child0 = drawerLayer.normalButtons[0]
        assertEquals(2392, child0.position.x)
        assertEquals(873, child0.position.y)
        assertEquals(40f, child0.buttonSize.widthDp, 0.001f)

        // Child1: left = 100 + 2 * 132 = 364 -> round(364 / 970 * 10000) = 3753
        val child1 = drawerLayer.normalButtons[1]
        assertEquals(3753, child1.position.x)
    }

    @Test
    fun drawerFreeKeepsStoredPositions() {
        val layout = requireNotNull(convertFixture("zl1_v8_drawer_free.json"))
        val child = layout.layers[1].normalButtons.single()

        // 300 / (1080 - 82.5) * 10000 = 3007.5 -> 3008
        assertEquals(3008, child.position.x)
        // 400 / (2400 - 82.5) * 10000 = 1725.99 -> 1726
        assertEquals(1726, child.position.y)
    }

    // ── Old format normalization ─────────────────────────────────────────────

    @Test
    fun v2XYFallbackBecomesDynamicExpression() {
        val json = """
            {
              "version": 2,
              "scaledAt": 100.0,
              "mControlDataList": [
                {
                  "name": "V2",
                  "x": 540.0,
                  "y": 1200.0,
                  "width": 50.0,
                  "height": 50.0,
                  "keycodes": [87]
                }
              ],
              "mDrawerDataList": [],
              "mJoystickDataList": []
            }
        """.trimIndent()
        val layout = requireNotNull(LegacyControlConverter.convert(json, "V2", metrics))
        val button = layout.layers[0].normalButtons.single()
        // 540 / 942.5 * 10000 = 5729.44 -> 5729
        assertEquals(5729, button.position.x)
        // 1200 / 2262.5 * 10000 = 5303.87 -> 5304
        assertEquals(5304, button.position.y)
    }

    // ── Builtin / round trip / malformed ─────────────────────────────────────

    @Test
    fun bundledLegacyLayoutConverts() {
        val layout = requireNotNull(convertFixture("zeryth_default_legacy_layout.json"))
        assertEquals(12, layout.editorVersion)
        // GUI (-2) and Mouse (-5) live in the persistent special layer.
        assertEquals(2, layout.layers.size)
        assertEquals(SPECIAL_LAYER_NAME, layout.layers[0].name)
        assertEquals(2, layout.layers[0].normalButtons.size)
        assertEquals(24, layout.layers.sumOf { it.normalButtons.size })
        assertEquals(1, layout.styles.size)
        assertTrue(layout.layers.all { it.joystickButtons.isEmpty() })
    }

    @Test
    fun specialButtonsMapToOverlayEventsInSpecialLayer() {
        val json = """
            {
              "version": 8,
              "scaledAt": 100.0,
              "mControlDataList": [
                {
                  "name": "Gui",
                  "dynamicX": "0",
                  "dynamicY": "0",
                  "width": 50.0,
                  "height": 50.0,
                  "keycodes": [-2],
                  "displayInGame": true,
                  "displayInMenu": true
                },
                {
                  "name": "VMouse",
                  "dynamicX": "0",
                  "dynamicY": "0",
                  "width": 50.0,
                  "height": 50.0,
                  "keycodes": [-5],
                  "displayInGame": true,
                  "displayInMenu": true
                },
                {
                  "name": "Normal",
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
        val layout = requireNotNull(LegacyControlConverter.convert(json, "Special", metrics))

        val special = layout.layers.first { it.name == SPECIAL_LAYER_NAME }
        assertEquals(setOf("Gui", "VMouse"), special.normalButtons.map { it.text.default }.toSet())
        assertEquals(
            "launcher.event.toggle_gui",
            special.normalButtons.first { it.text.default == "Gui" }.clickEvents.single().key
        )
        assertEquals(
            "launcher.event.toggle_mouse_mode",
            special.normalButtons.first { it.text.default == "VMouse" }.clickEvents.single().key
        )

        val main = layout.layers.first { it.name == "main" }
        assertEquals(listOf("Normal"), main.normalButtons.map { it.text.default })
    }

    @Test
    fun convertedLayoutRoundTripsThroughLayerController() {
        val layout = requireNotNull(convertFixture("zl1_v8_buttons.json"))
        val json = Json {
            serializersModule = SerializersModule {
                contextual(Color::class, ColorSerializer)
            }
        }
        val encoded = json.encodeToString(ControlLayout.serializer(), layout)
        val reloaded = loadLayoutFromString(encoded)
        assertEquals(12, reloaded.editorVersion)
        assertEquals(layout.layers.size, reloaded.layers.size)
        assertEquals(layout.layers[0].normalButtons.size, reloaded.layers[0].normalButtons.size)
    }

    @Test
    fun malformedInputReturnsNull() {
        assertNull(convertFixture("zl1_corrupt.json"))
        assertNull(LegacyControlConverter.convert("{\"editorVersion\":12}"))
        assertNull(LegacyControlConverter.convert((null as String?), "none", metrics))
    }
}
