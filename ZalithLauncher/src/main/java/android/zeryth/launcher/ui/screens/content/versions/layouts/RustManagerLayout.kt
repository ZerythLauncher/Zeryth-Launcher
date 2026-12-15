package android.zeryth.launcher.ui.screens.content.versions.layouts

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.ui.components.marquee
import android.zeryth.launcher.ui.screens.content.versions.elements.ByteArrayIcon
import android.zeryth.launcher.ui.screens.content.versions.elements.MinecraftColorTextNormal
import android.zeryth.launcher.ui.theme.itemColor
import android.zeryth.launcher.ui.theme.onItemColor
import android.zeryth.launcher.utils.animation.getAnimateTween
import androidx.compose.animation.core.animateDpAsState

/**
 * List row for the Rust-engine managers, built from the exact same elements
 * as `ResourcePackItemLayout` in ResourcePackManageScreen (Surface with
 * itemColor() + shapes.large + scale-in, 48dp rounded icon, marquee title,
 * trailing actions row). Generalized over title/subtitle/icon/trailing so
 * Mods, Content Library, Skins and Native Mods rows share one element.
 */
@Composable
fun RustManagerItemRow(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String? = null,
    iconBytes: ByteArray? = null,
    selected: Boolean = false,
    onClick: () -> Unit = {},
    itemColor: Color = itemColor(),
    itemContentColor: Color = onItemColor(),
    borderColor: Color = MaterialTheme.colorScheme.primary,
    shape: Shape = MaterialTheme.shapes.large,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val borderWidth: Dp by animateDpAsState(
        if (selected) 2.dp
        else (-1).dp
    )

    val scale = remember { Animatable(initialValue = 0.95f) }
    LaunchedEffect(Unit) {
        scale.animateTo(targetValue = 1f, animationSpec = getAnimateTween())
    }

    Surface(
        modifier = modifier
            .graphicsLayer(scaleY = scale.value, scaleX = scale.value)
            .border(
                width = borderWidth,
                color = borderColor,
                shape = shape
            ),
        onClick = onClick,
        shape = shape,
        color = itemColor,
        contentColor = itemContentColor,
    ) {
        Row(
            modifier = Modifier.padding(all = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ByteArrayIcon(
                modifier = Modifier
                    .size(48.dp)
                    .clip(shape = RoundedCornerShape(10.dp)),
                triggerRefresh = title,
                icon = iconBytes
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                MinecraftColorTextNormal(
                    modifier = Modifier.marquee(),
                    inputText = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1
                )
                if (!subtitle.isNullOrBlank()) {
                    MinecraftColorTextNormal(
                        inputText = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2
                    )
                }
            }

            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = trailing
            )
        }
    }
}
