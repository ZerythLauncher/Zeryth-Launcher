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
import com.movtery.layer_controller.data.ButtonPosition
import com.movtery.layer_controller.data.ButtonShape
import com.movtery.layer_controller.data.ButtonSize
import com.movtery.layer_controller.data.ButtonStyle
import com.movtery.layer_controller.data.JoystickData
import com.movtery.layer_controller.data.JoystickDirection
import com.movtery.layer_controller.data.JoystickStyle
import com.movtery.layer_controller.data.JoystickTriggerMode
import com.movtery.layer_controller.data.NormalData
import com.movtery.layer_controller.data.TextAlignment
import com.movtery.layer_controller.data.VisibilityType
import com.movtery.layer_controller.data.lang.TranslatableString
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.layout.ControlLayer
import com.movtery.layer_controller.layout.ControlLayout
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_SCROLL_DOWN
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_SCROLL_UP
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_SWITCH_IME
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_SWITCH_MENU
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_TOGGLE_GUI
import android.zeryth.launcher.ui.control.event.LAUNCHER_EVENT_TOGGLE_MOUSE_MODE
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Converts Zalith Launcher 1 (Pojav-style) control layouts into the LayerController
 * [ControlLayout] format used by Zalith Launcher 2.
 *
 * ZL1 coordinate system:
 *   - dynamicX/Y expressions evaluate to pixel positions (LEFT/TOP edge of the button).
 *   - Variables: screen_width/screen_height = physical screen pixels; width/height = button
 *     size in PIXELS; margin = 8dp in pixels; preferred_scale = ControlSettings.buttonScale.
 *   - dp = display density (px per dp); px(v) converts dp->px; dp(v) converts px->dp.
 *   - right = screen_width - button_width_px; bottom = screen_height - button_height_px.
 *   - The rendered button size is dp * density * buttonScale / (scaledAt / 100).
 *
 * LayerController positions are top-left fractions of the space left after the widget:
 *   x = leftPx / (screenWidth - widgetWidth), y = topPx / (screenHeight - widgetHeight)
 * (see `Buttons.kt: widgetPosition`), so the conversion divides by the available space
 * rather than adding half the widget size.
 *
 * ZL1 keycodes: the 'keycodes' JSON array stores GLFW integer values directly
 * (e.g. GLFW_KEY_A=65, GLFW_KEY_ESCAPE=256) - NOT LWJGL2 scan-codes.
 */
object LegacyControlConverter {

    /**
     * Screen metrics used to evaluate ZL1 position expressions.
     *
     * @param screenWidthPx physical screen width in pixels
     * @param screenHeightPx physical screen height in pixels
     * @param density display density (px per dp)
     * @param buttonScale ZL1 global button scale, in percent (${preferred_scale})
     * @param scaledAt fallback layout scale when the layout file has no scaledAt
     */
    data class ConversionMetrics(
        val screenWidthPx: Int,
        val screenHeightPx: Int,
        val density: Float,
        val buttonScale: Float = 100f,
        val scaledAt: Float = 100f
    ) {
        companion object {
            /** Fallback for callers without display metrics (previews, tests). */
            val DEFAULT = ConversionMetrics(
                screenWidthPx = 1280,
                screenHeightPx = 720,
                density = 2f
            )
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Entry points
    // ─────────────────────────────────────────────────────────────────────────

    /** Converts a ZL1 layout file. Returns null for unreadable, malformed or non-legacy JSON. */
    fun convert(
        file: File,
        metrics: ConversionMetrics = ConversionMetrics.DEFAULT
    ): ControlLayout? = convert(
        jsonString = runCatching { file.readText() }.getOrNull(),
        layoutName = file.nameWithoutExtension,
        metrics = metrics
    )

    /** Converts raw ZL1 layout JSON text. Returns null on any parse or conversion failure. */
    fun convert(
        jsonString: String?,
        layoutName: String = "Legacy Layout",
        metrics: ConversionMetrics = ConversionMetrics.DEFAULT
    ): ControlLayout? {
        if (jsonString.isNullOrBlank()) return null
        return try {
            val root = Json.parseToJsonElement(jsonString) as? JsonObject ?: return null
            convert(root, metrics, layoutName)
        } catch (_: Exception) {
            null
        }
    }

    /** Converts an already parsed ZL1 layout. Returns null for a non-legacy document. */
    fun convert(
        json: JsonObject,
        metrics: ConversionMetrics = ConversionMetrics.DEFAULT,
        layoutName: String = "Legacy Layout"
    ): ControlLayout? = try {
        if (!isLegacyLayout(json)) {
            null
        } else {
            val parsed = parseLayout(json, layoutName, metrics)
            buildControlLayout(parsed, metrics)
        }
    } catch (_: Exception) {
        null
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ZL1 model
    // ─────────────────────────────────────────────────────────────────────────

    private data class LegacyInfo(
        val name: String,
        val author: String,
        val description: String,
        val version: String
    )

    private data class LegacyButton(
        val name: String,
        val dynamicX: String,
        val dynamicY: String,
        val widthDp: Float,
        val heightDp: Float,
        val keycodes: List<Int>,
        val isToggle: Boolean,
        val isSwipeable: Boolean,
        val passThrough: Boolean,
        val opacity: Float,
        val bgColor: Int,
        val strokeColor: Int,
        val strokeWidthDp: Float,
        val cornerRadiusPercent: Float,
        val displayInGame: Boolean,
        val displayInMenu: Boolean
    )

    private data class LegacyDrawer(
        val properties: LegacyButton,
        val orientation: String,
        val children: List<LegacyButton>
    )

    private data class LegacyJoystick(
        val button: LegacyButton,
        val forwardLock: Boolean,
        val absolute: Boolean
    )

    private data class LegacyLayout(
        val version: Int,
        val scaledAt: Float,
        val info: LegacyInfo,
        val buttons: List<LegacyButton>,
        val drawers: List<LegacyDrawer>,
        val joysticks: List<LegacyJoystick>
    )

    private data class WidgetGeometry(
        val leftPx: Float,
        val topPx: Float,
        val widthPx: Float,
        val heightPx: Float
    )

    private const val SPECIALBTN_KEYBOARD = -1
    private const val SPECIALBTN_TOGGLECTRL = -2
    private const val SPECIALBTN_MOUSEPRI = -3
    private const val SPECIALBTN_MOUSESEC = -4
    private const val SPECIALBTN_VIRTUALMOUSE = -5
    private const val SPECIALBTN_MOUSEMID = -6
    private const val SPECIALBTN_SCROLLUP = -7
    private const val SPECIALBTN_SCROLLDOWN = -8
    private const val SPECIALBTN_MENU = -9

    private const val MARGIN_DP = 8f
    private const val JOYSTICK_MIN_SIZE_DP = 20f
    private const val JOYSTICK_MIN_SIZE_PERCENTAGE = 2000
    private const val JOYSTICK_FORWARD_LOCK_DP = 60f
    private const val JOYSTICK_DEAD_ZONE = 0.35f

    // ─────────────────────────────────────────────────────────────────────────
    // Parsing (with ZL1 format normalization v1..v8)
    // ─────────────────────────────────────────────────────────────────────────

    private fun isLegacyLayout(json: JsonObject): Boolean =
        json.containsKey("mControlDataList") ||
                json.containsKey("mControlInfoDataList") ||
                (json.containsKey("scaledAt") &&
                        (json.containsKey("mControlDataList") || json.containsKey("mJoystickDataList")))

    private fun parseLayout(root: JsonObject, fallbackName: String, metrics: ConversionMetrics): LegacyLayout {
        // No "version" key means the v1 format (see LayoutConverter.loadAndConvertIfNecessary).
        val version = if (root.containsKey("version")) root.int("version", 1) else 1
        val scaledAt = root.float("scaledAt", metrics.scaledAt).let { if (it > 0f) it else 100f }

        val infoJson = root.objectOrNull("mControlInfoDataList")
        val info = LegacyInfo(
            name = infoJson?.string("name").orEmpty().sanitize().ifEmpty { fallbackName },
            author = infoJson?.string("author").orEmpty().sanitize(),
            description = infoJson?.string("desc").orEmpty().sanitize(),
            version = infoJson?.string("version").orEmpty().sanitize()
        )

        val buttons = root.arrayOrNull("mControlDataList")
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { parseButton(it, version, metrics) }
            .orEmpty()

        val drawers = root.arrayOrNull("mDrawerDataList")
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { drawerJson ->
                val properties = drawerJson.objectOrNull("properties")
                    ?.let { parseButton(it, version, metrics) }
                    ?: return@mapNotNull null
                val children = drawerJson.arrayOrNull("buttonProperties")
                    ?.mapNotNull { it as? JsonObject }
                    ?.mapNotNull { parseButton(it, version, metrics) }
                    .orEmpty()
                LegacyDrawer(
                    properties = properties,
                    orientation = drawerJson.string("orientation", "LEFT"),
                    children = children
                )
            }
            .orEmpty()

        var joysticks = root.arrayOrNull("mJoystickDataList")
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { joystickJson ->
                val button = parseButton(joystickJson, version, metrics) ?: return@mapNotNull null
                LegacyJoystick(
                    button = button,
                    forwardLock = joystickJson.boolean("forwardLock", false),
                    absolute = joystickJson.boolean("absolute", false)
                )
            }
            .orEmpty()

        if (version == 6 || version == 7) {
            // LayoutConverter.convertV6_7Layout: make the joystick square and keep the
            // vertical extent in the dynamic expressions.
            joysticks = joysticks.map { joystick ->
                val button = joystick.button
                if (button.heightDp > button.widthDp) {
                    val ratio = button.heightDp / button.widthDp
                    val dynamicX = button.dynamicX.replace("\${height}", "($ratio * \${height})")
                    val dynamicY = button.dynamicY.replace("\${height}", "($ratio * \${height})") +
                            " + (${ratio - 1} * \${height})"
                    joystick.copy(
                        button = button.copy(
                            dynamicX = dynamicX,
                            dynamicY = dynamicY,
                            heightDp = button.widthDp
                        )
                    )
                } else {
                    joystick
                }
            }
        }

        return LegacyLayout(version, scaledAt, info, buttons, drawers, joysticks)
    }

    private fun parseButton(json: JsonObject, version: Int, metrics: ConversionMetrics): LegacyButton? {
        val density = metrics.density.takeIf { it > 0f } ?: 1f

        var dynamicX = json.string("dynamicX")
        var dynamicY = json.string("dynamicY")
        var widthDp = json.float("width", 50f)
        var heightDp = json.float("height", 50f)
        var opacity = json.float("opacity", 1f)
        var bgColor = json.int("bgColor", 0x4D000000)
        var strokeColor = json.int("strokeColor", -1)
        var strokeWidthDp = json.float("strokeWidth", 0f)
        var cornerRadius = json.float("cornerRadius", 0f)

        when (version) {
            1 -> {
                // LayoutConverter.convertV1Layout: v1 stores width/height in pixels,
                // transparency (0..100), isRound, and modifier flags.
                widthDp /= density
                heightDp /= density
                opacity = (100 - json.int("transparency", 0)) / 100f
                bgColor = 0x4D000000
                strokeWidthDp = 0f
                if (json.boolean("isRound", false)) cornerRadius = 35f
                if (dynamicX.isBlank() && json.containsKey("x")) {
                    dynamicX = "${json.float("x", 0f) / metrics.screenWidthPx} * \${screen_width}"
                }
                if (dynamicY.isBlank() && json.containsKey("y")) {
                    dynamicY = "${json.float("y", 0f) / metrics.screenHeightPx} * \${screen_height}"
                }
            }

            2 -> {
                // LayoutConverter.convertV2Layout: x/y fallback for buttons and drawers.
                if (dynamicX.isBlank() && json.containsKey("x")) {
                    dynamicX = "${json.float("x", 0f) / metrics.screenWidthPx} * \${screen_width}"
                }
                if (dynamicY.isBlank() && json.containsKey("y")) {
                    dynamicY = "${json.float("y", 0f) / metrics.screenHeightPx} * \${screen_height}"
                }
            }
        }

        // LayoutConverter routes v1/v2 through v3 and then converts the stroke width:
        // it was a percentage of half the button's max dimension, now it is dp.
        if (version in 1..5) {
            val widthPx = widthDp * density
            val heightPx = heightDp * density
            strokeWidthDp = computeStrokeWidth(strokeWidthDp, widthPx, heightPx) / density
        }

        if (widthDp <= 0f || heightDp <= 0f) return null

        val name = json.string("name", "Button").let { if (it == "null" || it.isBlank()) "Button" else it }

        return LegacyButton(
            name = name,
            dynamicX = dynamicX,
            dynamicY = dynamicY,
            widthDp = widthDp,
            heightDp = heightDp,
            keycodes = json.readKeycodes(),
            isToggle = json.boolean("isToggle", false),
            isSwipeable = json.boolean("isSwipeable", false),
            passThrough = json.boolean("passThruEnabled", false),
            opacity = opacity.coerceIn(0f, 1f),
            bgColor = bgColor,
            strokeColor = strokeColor,
            strokeWidthDp = strokeWidthDp.coerceAtLeast(0f),
            cornerRadiusPercent = cornerRadius.coerceIn(0f, 100f),
            displayInGame = json.boolean("displayInGame", true),
            displayInMenu = json.boolean("displayInMenu", true)
        )
    }

    /**
     * Mirrors LayoutConverter's keycode handling: the new format is a "keycodes" array,
     * the old one is a single "keycode" plus holdShift/holdCtrl/holdAlt booleans.
     */
    private fun JsonObject.readKeycodes(): List<Int> {
        val array = arrayOrNull("keycodes")
        if (array != null) {
            return array
                .mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.toInt() }
                .filter { it != 0 }
        }
        val result = mutableListOf<Int>()
        if (boolean("holdShift", false)) result += 340 // GLFW_KEY_LEFT_SHIFT
        if (boolean("holdCtrl", false)) result += 341  // GLFW_KEY_LEFT_CONTROL
        if (boolean("holdAlt", false)) result += 342   // GLFW_KEY_LEFT_ALT
        val keycode = int("keycode", 0)
        if (keycode != 0) result += keycode
        return result
    }

    private fun computeStrokeWidth(widthInPercent: Float, width: Float, height: Float): Float =
        max(width, height) / 2f * (widthInPercent / 100f)

    // ─────────────────────────────────────────────────────────────────────────
    // Geometry
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Rendered geometry in pixels, matching ControlInterface.preProcessProperties:
     * size = dp * density * buttonScale / (scaledAt / 100).
     */
    private fun geometry(
        button: LegacyButton,
        scaledAt: Float,
        metrics: ConversionMetrics
    ): WidgetGeometry {
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val layoutScale = scaledAt.takeIf { it > 0f }?.div(100f) ?: 1f
        val scale = (metrics.buttonScale / 100f) / layoutScale

        val widthPx = button.widthDp * density * scale
        val heightPx = button.heightDp * density * scale
        val leftPx = evaluateExpression(button.dynamicX, widthPx, heightPx, metrics)
        val topPx = evaluateExpression(button.dynamicY, widthPx, heightPx, metrics)
        return WidgetGeometry(leftPx, topPx, widthPx, heightPx)
    }

    /**
     * Evaluates a ZL1 dynamic position expression to a pixel value.
     * Substitution mirrors ControlData.fillConversionMap.
     */
    private fun evaluateExpression(
        expression: String,
        widthPx: Float,
        heightPx: Float,
        metrics: ConversionMetrics
    ): Float {
        if (expression.isBlank()) return 0f
        return try {
            val density = metrics.density.takeIf { it > 0f } ?: 1f
            val screenWidth = metrics.screenWidthPx.toFloat()
            val screenHeight = metrics.screenHeightPx.toFloat()
            val marginPx = MARGIN_DP * density

            var value = expression.trim()
                .replace("\${screen_width}", screenWidth.toString())
                .replace("\${screen_height}", screenHeight.toString())
                .replace("\${right}", "($screenWidth-$widthPx)")
                .replace("\${bottom}", "($screenHeight-$heightPx)")
                .replace("\${width}", widthPx.toString())
                .replace("\${height}", heightPx.toString())
                .replace("\${dp}", density.toString())
                .replace("\${preferred_scale}", metrics.buttonScale.toString())
                .replace("\${ratio}", "1.0")
                .replace("\${margin}", marginPx.toString())
                .replace("\${top}", "0.0")
                .replace("\${left}", "0.0")

            // px(v) = v * density, dp(v) = v / density (see ControlData.buildExpressionBuilder).
            value = replaceFunctionCalls(value, "px", density)
            value = replaceFunctionCalls(value, "dp", if (density != 0f) 1f / density else 0f)
            value = stripUnresolvedTokens(value)

            ExprParser(value).parse()
        } catch (_: Exception) {
            0f
        }
    }

    private fun replaceFunctionCalls(expression: String, name: String, factor: Float): String {
        val builder = StringBuilder()
        var index = 0
        while (index < expression.length) {
            if (expression.startsWith("$name(", index)) {
                val start = index + name.length + 1
                val end = expression.indexOf(')', start)
                if (end > start) {
                    val argument = expression.substring(start, end).toFloatOrNull()
                    if (argument != null) {
                        builder.append(argument * factor)
                        index = end + 1
                        continue
                    }
                }
            }
            builder.append(expression[index])
            index++
        }
        return builder.toString()
    }

    private fun stripUnresolvedTokens(expression: String): String {
        val builder = StringBuilder()
        var index = 0
        while (index < expression.length) {
            if (expression.startsWith("\${", index)) {
                val end = expression.indexOf('}', index + 2)
                if (end >= 0) {
                    builder.append("0.0")
                    index = end + 1
                    continue
                }
            }
            builder.append(expression[index])
            index++
        }
        return builder.toString()
    }

    private fun toPosition(geometry: WidgetGeometry, metrics: ConversionMetrics): ButtonPosition {
        val availableWidth = (metrics.screenWidthPx - geometry.widthPx).coerceAtLeast(1f)
        val availableHeight = (metrics.screenHeightPx - geometry.heightPx).coerceAtLeast(1f)
        return ButtonPosition(
            x = (geometry.leftPx / availableWidth * 10000f).roundToInt().coerceIn(0, 10000),
            y = (geometry.topPx / availableHeight * 10000f).roundToInt().coerceIn(0, 10000)
        )
    }

    private fun toButtonSize(geometry: WidgetGeometry, metrics: ConversionMetrics): ButtonSize {
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        return ButtonSize(
            type = ButtonSize.Type.Dp,
            widthDp = (geometry.widthPx / density).coerceAtLeast(5f),
            heightDp = (geometry.heightPx / density).coerceAtLeast(5f),
            widthPercentage = (geometry.widthPx / metrics.screenWidthPx * 10000f)
                .roundToInt().coerceIn(100, 10000),
            heightPercentage = (geometry.heightPx / metrics.screenHeightPx * 10000f)
                .roundToInt().coerceIn(100, 10000),
            widthReference = ButtonSize.Reference.ScreenWidth,
            heightReference = ButtonSize.Reference.ScreenHeight
        )
    }

    private fun drawerChildGeometry(
        drawer: LegacyDrawer,
        drawerGeometry: WidgetGeometry,
        index: Int,
        scaledAt: Float,
        metrics: ConversionMetrics
    ): WidgetGeometry {
        return when (drawer.orientation.uppercase()) {
            "FREE" -> geometry(drawer.children[index], scaledAt, metrics)
            else -> {
                val density = metrics.density.takeIf { it > 0f } ?: 1f
                val marginPx = MARGIN_DP * density
                val stepX = drawerGeometry.widthPx + marginPx
                val stepY = drawerGeometry.heightPx + marginPx
                val offset = (index + 1).toFloat()
                val left = when (drawer.orientation.uppercase()) {
                    "RIGHT" -> drawerGeometry.leftPx + stepX * offset
                    "LEFT" -> drawerGeometry.leftPx - stepX * offset
                    else -> drawerGeometry.leftPx
                }
                val top = when (drawer.orientation.uppercase()) {
                    "DOWN" -> drawerGeometry.topPx + stepY * offset
                    "UP" -> drawerGeometry.topPx - stepY * offset
                    else -> drawerGeometry.topPx
                }
                // ControlDrawer.resizeButtons: children take the drawer's size.
                WidgetGeometry(left, top, drawerGeometry.widthPx, drawerGeometry.heightPx)
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ZL2 model construction
    // ─────────────────────────────────────────────────────────────────────────

    private fun buildControlLayout(legacy: LegacyLayout, metrics: ConversionMetrics): ControlLayout {
        val buttonStyles = ButtonStyleFactory(metrics)
        val joystickStyles = JoystickStyleFactory()

        val mainButtons = mutableListOf<NormalData>()
        val specialButtons = mutableListOf<NormalData>()
        legacy.buttons.forEach { button ->
            val widgetGeometry = geometry(button, legacy.scaledAt, metrics)
            val converted = convertNormalButton(
                button = button,
                geometry = widgetGeometry,
                styleId = buttonStyles.styleId(button, widgetGeometry),
                metrics = metrics
            ) ?: return@forEach
            if (button.isPersistent()) {
                specialButtons += converted
            } else {
                mainButtons += converted
            }
        }

        val drawerLayers = mutableListOf<ControlLayer>()
        legacy.drawers.forEachIndexed { index, drawer ->
            val drawerGeometry = geometry(drawer.properties, legacy.scaledAt, metrics)
            val layerUuid = newControlUuid()
            val children = drawer.children.mapIndexedNotNull { childIndex, child ->
                val childGeometry = drawerChildGeometry(
                    drawer = drawer,
                    drawerGeometry = drawerGeometry,
                    index = childIndex,
                    scaledAt = legacy.scaledAt,
                    metrics = metrics
                )
                convertNormalButton(
                    button = child,
                    geometry = childGeometry,
                    styleId = buttonStyles.styleId(child, childGeometry),
                    metrics = metrics
                )
            }
            drawerLayers += ControlLayer(
                name = "Drawer ${index + 1}",
                uuid = layerUuid,
                hide = true,
                hideWhenMouse = false,
                hideWhenGamepad = false,
                visibilityType = VisibilityType.ALWAYS,
                normalButtons = children
            )

            val trigger = convertNormalButton(
                button = drawer.properties,
                geometry = drawerGeometry,
                styleId = buttonStyles.styleId(drawer.properties, drawerGeometry),
                metrics = metrics
            )
            if (trigger != null) {
                val withSwitch = trigger.prependEvent(ClickEvent(ClickEvent.Type.SwitchLayer, layerUuid))
                if (drawer.properties.isPersistent()) {
                    specialButtons += withSwitch
                } else {
                    mainButtons += withSwitch
                }
            } else {
                // Same fallback as the old converter: keep the drawer's buttons reachable.
                mainButtons += children
            }
        }

        val joysticks = legacy.joysticks.mapNotNull { joystick ->
            convertJoystick(joystick, legacy.scaledAt, metrics, joystickStyles.styleId(joystick))
        }

        val mainLayer = ControlLayer(
            name = "main",
            uuid = newControlUuid(),
            hide = false,
            hideWhenMouse = false,
            hideWhenGamepad = false,
            visibilityType = VisibilityType.ALWAYS,
            normalButtons = mainButtons,
            joystickButtons = joysticks
        )

        // ZL1 keeps buttons with TOGGLECTRL/VIRTUALMOUSE visible while the GUI is
        // hidden; they live in their own layer so the overlay can hide the rest.
        val specialLayer = specialButtons.takeIf { it.isNotEmpty() }?.let { buttons ->
            ControlLayer(
                name = SPECIAL_LAYER_NAME,
                uuid = newControlUuid(),
                hide = false,
                hideWhenMouse = false,
                hideWhenGamepad = false,
                visibilityType = VisibilityType.ALWAYS,
                normalButtons = buttons
            )
        }

        return ControlLayout(
            info = ControlLayout.Info(
                name = TranslatableString(legacy.info.name, emptyList()),
                author = TranslatableString(legacy.info.author, emptyList()),
                description = TranslatableString(legacy.info.description, emptyList()),
                versionCode = 0,
                versionName = legacy.info.version
            ),
            layers = listOfNotNull(specialLayer, mainLayer) + drawerLayers,
            styles = buttonStyles.styles(),
            joystickStyles = joystickStyles.styles(),
            editorVersion = 12
        )
    }

    private fun convertNormalButton(
        button: LegacyButton,
        geometry: WidgetGeometry,
        styleId: String,
        metrics: ConversionMetrics
    ): NormalData? {
        val visibility = visibilityOf(button.displayInGame, button.displayInMenu) ?: return null
        // Positional on purpose: the event list parameter backs a private property.
        return NormalData(
            TranslatableString(button.name, emptyList()),
            newControlUuid(),
            toPosition(geometry, metrics),
            toButtonSize(geometry, metrics),
            styleId,
            TextAlignment.Center,
            false,
            false,
            false,
            visibility,
            button.keycodes.mapNotNull(::keycodeToEvent),
            button.isSwipeable,
            button.passThrough,
            button.isToggle
        )
    }

    /** Returns a copy with [event] before the existing click events. */
    private fun NormalData.prependEvent(event: ClickEvent): NormalData = NormalData(
        text,
        uuid,
        position,
        buttonSize,
        buttonStyle,
        textAlignment,
        textBold,
        textItalic,
        textUnderline,
        visibilityType,
        listOf(event) + clickEvents,
        isSwipple,
        isPenetrable,
        isToggleable,
        icon
    )

    private fun convertJoystick(
        joystick: LegacyJoystick,
        scaledAt: Float,
        metrics: ConversionMetrics,
        styleId: String
    ): JoystickData? {
        val button = joystick.button
        val visibility = visibilityOf(button.displayInGame, button.displayInMenu) ?: return null
        val geometry = geometry(button, scaledAt, metrics)

        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val sizePx = min(geometry.widthPx, geometry.heightPx).coerceAtLeast(1f)
        val sizePercentage = (sizePx / metrics.screenHeightPx * 10000f)
            .roundToInt().coerceIn(JOYSTICK_MIN_SIZE_PERCENTAGE, 10000)
        // The LayerController joystick is square and driven by sizePercentage, so the
        // position must use the size that will actually be rendered, not the raw ZL1 one.
        val renderedSizePx = sizePercentage / 10000f * metrics.screenHeightPx
        val sizeDp = (renderedSizePx / density).coerceAtLeast(JOYSTICK_MIN_SIZE_DP)
        val halfSize = renderedSizePx / 2f
        val lockThreshold = ((JOYSTICK_FORWARD_LOCK_DP * density) / halfSize).coerceIn(0f, 1f)
        val squareGeometry = WidgetGeometry(geometry.leftPx, geometry.topPx, renderedSizePx, renderedSizePx)

        return JoystickData(
            uuid = newControlUuid(),
            position = toPosition(squareGeometry, metrics),
            sizeType = ButtonSize.Type.Percentage,
            sizeDp = sizeDp,
            sizePercentage = sizePercentage,
            visibilityType = visibility,
            joystickStyleId = styleId,
            deadZoneRatio = JOYSTICK_DEAD_ZONE,
            lockThreshold = lockThreshold,
            canLock = joystick.forwardLock,
            // ZL1 "absolute" fixes the joystick center; ZL2's center is always fixed, so
            // absolute layouts map to drag-from-knob and floating ones to touch-to-start.
            triggerMode = if (joystick.absolute) JoystickTriggerMode.DRAG else JoystickTriggerMode.TOUCH,
            directionEvents = zl1DirectionEvents(),
            lockEvents = listOf(ClickEvent(ClickEvent.Type.Key, "GLFW_KEY_LEFT_CONTROL"))
        )
    }

    private fun zl1DirectionEvents(): Map<JoystickDirection, List<ClickEvent>> = mapOf(
        JoystickDirection.North to listOf(keyEvent("GLFW_KEY_W")),
        JoystickDirection.NorthEast to listOf(keyEvent("GLFW_KEY_W"), keyEvent("GLFW_KEY_D")),
        JoystickDirection.East to listOf(keyEvent("GLFW_KEY_D")),
        JoystickDirection.SouthEast to listOf(keyEvent("GLFW_KEY_S"), keyEvent("GLFW_KEY_D")),
        JoystickDirection.South to listOf(keyEvent("GLFW_KEY_S")),
        JoystickDirection.SouthWest to listOf(keyEvent("GLFW_KEY_S"), keyEvent("GLFW_KEY_A")),
        JoystickDirection.West to listOf(keyEvent("GLFW_KEY_A")),
        JoystickDirection.NorthWest to listOf(keyEvent("GLFW_KEY_W"), keyEvent("GLFW_KEY_A"))
    )

    private fun keyEvent(name: String) = ClickEvent(ClickEvent.Type.Key, name)

    private fun visibilityOf(inGame: Boolean, inMenu: Boolean): VisibilityType? = when {
        inGame && inMenu -> VisibilityType.ALWAYS
        inGame -> VisibilityType.IN_GAME
        inMenu -> VisibilityType.IN_MENU
        // ZL1 hides the button in both cases; LayerController has no "never".
        else -> null
    }

    private fun keycodeToEvent(keycode: Int): ClickEvent? = when (keycode) {
        SPECIALBTN_KEYBOARD -> ClickEvent(ClickEvent.Type.LauncherEvent, LAUNCHER_EVENT_SWITCH_IME)
        SPECIALBTN_TOGGLECTRL -> ClickEvent(ClickEvent.Type.LauncherEvent, LAUNCHER_EVENT_TOGGLE_GUI)
        SPECIALBTN_VIRTUALMOUSE -> ClickEvent(ClickEvent.Type.LauncherEvent, LAUNCHER_EVENT_TOGGLE_MOUSE_MODE)
        SPECIALBTN_MOUSEPRI -> mouseEvent("GLFW_MOUSE_BUTTON_LEFT")
        SPECIALBTN_MOUSESEC -> mouseEvent("GLFW_MOUSE_BUTTON_RIGHT")
        SPECIALBTN_MOUSEMID -> mouseEvent("GLFW_MOUSE_BUTTON_MIDDLE")
        SPECIALBTN_SCROLLUP -> ClickEvent(ClickEvent.Type.LauncherEvent, LAUNCHER_EVENT_SCROLL_UP)
        SPECIALBTN_SCROLLDOWN -> ClickEvent(ClickEvent.Type.LauncherEvent, LAUNCHER_EVENT_SCROLL_DOWN)
        SPECIALBTN_MENU -> ClickEvent(ClickEvent.Type.LauncherEvent, LAUNCHER_EVENT_SWITCH_MENU)
        0 -> null
        else -> glfwIntToName[keycode]?.let { keyEvent(it) }
    }

    /**
     * ZL1 keeps buttons containing TOGGLECTRL or VIRTUALMOUSE visible when the
     * GUI is hidden (ControlInterface.isHideable), so they get their own layer.
     */
    private fun LegacyButton.isPersistent(): Boolean =
        keycodes.any { it == SPECIALBTN_TOGGLECTRL || it == SPECIALBTN_VIRTUALMOUSE }

    private fun mouseEvent(name: String) = ClickEvent(ClickEvent.Type.LauncherEvent, name)

    // ─────────────────────────────────────────────────────────────────────────
    // Style synthesis
    // ─────────────────────────────────────────────────────────────────────────

    private class ButtonStyleFactory(private val metrics: ConversionMetrics) {
        private val styles = mutableListOf<ButtonStyle>()
        private val styleIds = mutableMapOf<String, String>()
        private val density = metrics.density.takeIf { it > 0f } ?: 1f

        fun styleId(button: LegacyButton, geometry: WidgetGeometry): String {
            val radiusDp = (min(geometry.widthPx, geometry.heightPx) / 2f *
                    (button.cornerRadiusPercent / 100f) / density).coerceIn(0f, 100f)
            val borderWidth = button.strokeWidthDp.roundToInt().coerceIn(0, 50)
            val key = "${button.bgColor}|${button.strokeColor}|$borderWidth|" +
                    "${button.opacity}|$radiusDp"
            return styleIds.getOrPut(key) {
                val uuid = newControlUuid()
                val alpha = button.opacity.coerceIn(0f, 1f)
                val config = ButtonStyle.StyleConfig(
                    alpha = alpha,
                    pressedAlpha = alpha,
                    backgroundColor = Color(button.bgColor),
                    pressedBackgroundColor = Color(button.bgColor),
                    contentColor = Color.White,
                    pressedContentColor = Color.White,
                    fontSize = null,
                    pressedFontSize = null,
                    borderWidth = borderWidth,
                    pressedBorderWidth = borderWidth,
                    borderColor = Color(button.strokeColor),
                    pressedBorderColor = Color(button.strokeColor),
                    borderRadius = ButtonShape(radiusDp),
                    pressedBorderRadius = ButtonShape(radiusDp)
                )
                styles += ButtonStyle(
                    name = "ZL1 ${styles.size + 1}",
                    uuid = uuid,
                    animateSwap = false,
                    commonStyle = true,
                    lightStyle = config,
                    darkStyle = config
                )
                uuid
            }
        }

        fun styles(): List<ButtonStyle> = styles
    }

    private class JoystickStyleFactory {
        private val styles = mutableListOf<JoystickStyle>()
        private val styleIds = mutableMapOf<String, String>()

        fun styleId(joystick: LegacyJoystick): String {
            val button = joystick.button
            val borderWidth = button.strokeWidthDp.roundToInt().coerceIn(0, 50)
            val shape = (button.cornerRadiusPercent / 2f).roundToInt().coerceIn(0, 50)
            val key = "${button.bgColor}|${button.strokeColor}|$borderWidth|" +
                    "${button.opacity}|$shape"
            return styleIds.getOrPut(key) {
                val uuid = newControlUuid()
                val config = JoystickStyle.StyleConfig(
                    alpha = button.opacity.coerceIn(0f, 1f),
                    backgroundColor = Color(button.bgColor),
                    joystickColor = Color.White.copy(alpha = 0.5f),
                    joystickCanLockColor = Color.Yellow.copy(alpha = 0.5f),
                    joystickLockedColor = Color.Green.copy(alpha = 0.5f),
                    lockMarkColor = Color.White,
                    borderWidthRatio = borderWidth,
                    borderColor = Color(button.strokeColor),
                    backgroundShape = shape,
                    joystickShape = 50,
                    joystickSize = 0.5f
                )
                styles += JoystickStyle(
                    name = "ZL1 Joystick ${styles.size + 1}",
                    uuid = uuid,
                    commonStyle = true,
                    lightStyle = config,
                    darkStyle = config
                )
                uuid
            }
        }

        fun styles(): List<JoystickStyle> = styles
    }

    // ─────────────────────────────────────────────────────────────────────────
    // JSON helpers
    // ─────────────────────────────────────────────────────────────────────────

    private fun JsonObject.string(key: String, default: String = ""): String =
        (this[key] as? JsonPrimitive)?.contentOrNull ?: default

    private fun JsonObject.float(key: String, default: Float): Float =
        (this[key] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: default

    private fun JsonObject.int(key: String, default: Int): Int =
        (this[key] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: default

    private fun JsonObject.boolean(key: String, default: Boolean): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

    private fun JsonObject.objectOrNull(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arrayOrNull(key: String): JsonArray? = this[key] as? JsonArray

    private fun String.sanitize(): String = if (this == "null" || isBlank()) "" else this

    // ─────────────────────────────────────────────────────────────────────────
    // Minimal recursive-descent arithmetic parser
    // Supports: +, -, *, /, (, ), unary minus, float literals.
    // ─────────────────────────────────────────────────────────────────────────

    private class ExprParser(private val source: String) {
        private var index = 0

        fun parse(): Float = expr()

        private fun expr(): Float {
            var result = term()
            spaces()
            while (index < source.length) {
                val op = source[index]
                if (op == '+' || op == '-') {
                    index++
                    spaces()
                    result = if (op == '+') result + term() else result - term()
                    spaces()
                } else {
                    break
                }
            }
            return result
        }

        private fun term(): Float {
            var result = unary()
            spaces()
            while (index < source.length) {
                val op = source[index]
                if (op == '*' || op == '/') {
                    index++
                    spaces()
                    val divisor = unary()
                    result = if (op == '*') result * divisor else if (divisor != 0f) result / divisor else 0f
                    spaces()
                } else {
                    break
                }
            }
            return result
        }

        private fun unary(): Float {
            spaces()
            return when {
                index < source.length && source[index] == '-' -> {
                    index++
                    -unary()
                }
                index < source.length && source[index] == '+' -> {
                    index++
                    unary()
                }
                else -> primary()
            }
        }

        private fun primary(): Float {
            spaces()
            if (index < source.length && source[index] == '(') {
                index++
                val value = expr()
                spaces()
                if (index < source.length && source[index] == ')') index++
                return value
            }
            val start = index
            if (index < source.length && (source[index] == '-' || source[index] == '+')) index++
            while (index < source.length && (
                        source[index].isDigit() ||
                                source[index] == '.' ||
                                source[index] == 'E' || source[index] == 'e' ||
                                ((source[index] == '+' || source[index] == '-') &&
                                        index > 0 && (source[index - 1] == 'E' || source[index - 1] == 'e'))
                        )
            ) {
                index++
            }
            return source.substring(start, index).toFloatOrNull() ?: 0f
        }

        private fun spaces() {
            while (index < source.length && source[index].isWhitespace()) index++
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ZL1 GLFW integer -> GLFW key name
    // ─────────────────────────────────────────────────────────────────────────

    private val glfwIntToName: Map<Int, String> = mapOf(
        // Printable keys
        32 to "GLFW_KEY_SPACE",
        39 to "GLFW_KEY_APOSTROPHE",
        44 to "GLFW_KEY_COMMA",
        45 to "GLFW_KEY_MINUS",
        46 to "GLFW_KEY_PERIOD",
        47 to "GLFW_KEY_SLASH",
        48 to "GLFW_KEY_0",
        49 to "GLFW_KEY_1",
        50 to "GLFW_KEY_2",
        51 to "GLFW_KEY_3",
        52 to "GLFW_KEY_4",
        53 to "GLFW_KEY_5",
        54 to "GLFW_KEY_6",
        55 to "GLFW_KEY_7",
        56 to "GLFW_KEY_8",
        57 to "GLFW_KEY_9",
        59 to "GLFW_KEY_SEMICOLON",
        61 to "GLFW_KEY_EQUAL",
        65 to "GLFW_KEY_A",
        66 to "GLFW_KEY_B",
        67 to "GLFW_KEY_C",
        68 to "GLFW_KEY_D",
        69 to "GLFW_KEY_E",
        70 to "GLFW_KEY_F",
        71 to "GLFW_KEY_G",
        72 to "GLFW_KEY_H",
        73 to "GLFW_KEY_I",
        74 to "GLFW_KEY_J",
        75 to "GLFW_KEY_K",
        76 to "GLFW_KEY_L",
        77 to "GLFW_KEY_M",
        78 to "GLFW_KEY_N",
        79 to "GLFW_KEY_O",
        80 to "GLFW_KEY_P",
        81 to "GLFW_KEY_Q",
        82 to "GLFW_KEY_R",
        83 to "GLFW_KEY_S",
        84 to "GLFW_KEY_T",
        85 to "GLFW_KEY_U",
        86 to "GLFW_KEY_V",
        87 to "GLFW_KEY_W",
        88 to "GLFW_KEY_X",
        89 to "GLFW_KEY_Y",
        90 to "GLFW_KEY_Z",
        91 to "GLFW_KEY_LEFT_BRACKET",
        92 to "GLFW_KEY_BACKSLASH",
        93 to "GLFW_KEY_RIGHT_BRACKET",
        96 to "GLFW_KEY_GRAVE_ACCENT",
        161 to "GLFW_KEY_WORLD_1",
        162 to "GLFW_KEY_WORLD_2",
        // Function / control keys
        256 to "GLFW_KEY_ESCAPE",
        257 to "GLFW_KEY_ENTER",
        258 to "GLFW_KEY_TAB",
        259 to "GLFW_KEY_BACKSPACE",
        260 to "GLFW_KEY_INSERT",
        261 to "GLFW_KEY_DELETE",
        262 to "GLFW_KEY_RIGHT",
        263 to "GLFW_KEY_LEFT",
        264 to "GLFW_KEY_DOWN",
        265 to "GLFW_KEY_UP",
        266 to "GLFW_KEY_PAGE_UP",
        267 to "GLFW_KEY_PAGE_DOWN",
        268 to "GLFW_KEY_HOME",
        269 to "GLFW_KEY_END",
        280 to "GLFW_KEY_CAPS_LOCK",
        281 to "GLFW_KEY_SCROLL_LOCK",
        282 to "GLFW_KEY_NUM_LOCK",
        283 to "GLFW_KEY_PRINT_SCREEN",
        284 to "GLFW_KEY_PAUSE",
        // F-keys
        290 to "GLFW_KEY_F1",
        291 to "GLFW_KEY_F2",
        292 to "GLFW_KEY_F3",
        293 to "GLFW_KEY_F4",
        294 to "GLFW_KEY_F5",
        295 to "GLFW_KEY_F6",
        296 to "GLFW_KEY_F7",
        297 to "GLFW_KEY_F8",
        298 to "GLFW_KEY_F9",
        299 to "GLFW_KEY_F10",
        300 to "GLFW_KEY_F11",
        301 to "GLFW_KEY_F12",
        302 to "GLFW_KEY_F13",
        303 to "GLFW_KEY_F14",
        304 to "GLFW_KEY_F15",
        305 to "GLFW_KEY_F16",
        306 to "GLFW_KEY_F17",
        307 to "GLFW_KEY_F18",
        308 to "GLFW_KEY_F19",
        309 to "GLFW_KEY_F20",
        310 to "GLFW_KEY_F21",
        311 to "GLFW_KEY_F22",
        312 to "GLFW_KEY_F23",
        313 to "GLFW_KEY_F24",
        314 to "GLFW_KEY_F25",
        // Numpad
        320 to "GLFW_KEY_KP_0",
        321 to "GLFW_KEY_KP_1",
        322 to "GLFW_KEY_KP_2",
        323 to "GLFW_KEY_KP_3",
        324 to "GLFW_KEY_KP_4",
        325 to "GLFW_KEY_KP_5",
        326 to "GLFW_KEY_KP_6",
        327 to "GLFW_KEY_KP_7",
        328 to "GLFW_KEY_KP_8",
        329 to "GLFW_KEY_KP_9",
        330 to "GLFW_KEY_KP_DECIMAL",
        331 to "GLFW_KEY_KP_DIVIDE",
        332 to "GLFW_KEY_KP_MULTIPLY",
        333 to "GLFW_KEY_KP_SUBTRACT",
        334 to "GLFW_KEY_KP_ADD",
        335 to "GLFW_KEY_KP_ENTER",
        336 to "GLFW_KEY_KP_EQUAL",
        // Modifiers
        340 to "GLFW_KEY_LEFT_SHIFT",
        341 to "GLFW_KEY_LEFT_CONTROL",
        342 to "GLFW_KEY_LEFT_ALT",
        343 to "GLFW_KEY_LEFT_SUPER",
        344 to "GLFW_KEY_RIGHT_SHIFT",
        345 to "GLFW_KEY_RIGHT_CONTROL",
        346 to "GLFW_KEY_RIGHT_ALT",
        347 to "GLFW_KEY_RIGHT_SUPER",
        348 to "GLFW_KEY_MENU"
    )
}

/** A short widget/layer identifier, matching the LayerController style. */
private fun newControlUuid(): String =
    UUID.randomUUID().toString().replace("-", "").take(18)

/**
 * Layer holding ZL1 buttons that stay visible while the GUI is hidden
 * (buttons with TOGGLECTRL or VIRTUALMOUSE keycodes).
 */
const val SPECIAL_LAYER_NAME = "special"
