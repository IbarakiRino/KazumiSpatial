package com.example.kazumispatial.p66caffa2.content

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.LocalContentColor
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween
import com.pico.spatial.ui.foundation.layout.offset

internal fun Modifier.spatialLiftOnHover(hoverScale: Float, rise: Dp): Modifier = spatialHoverEffect { state ->
    animation(tween(durationMillis = 180, delayMillis = if (state.isActive) 60 else 0)) {
        scale(scale = if (state.isActive) hoverScale else 1f)
        offset(y = if (state.isActive) -rise else 0.dp)
    }
}

internal fun Modifier.spatialHoverTrigger(group: SpatialHoverEffectGroup): Modifier =
    spatialHoverEffectGroup(group.behavior(SpatialHoverEffectGroup.Behavior.Trigger))
        .spatialHoverEffect { alpha(if (it.isActive) 0.999f else 1f) }

@Composable
internal fun SpatialActionIcon(
    icon: ImageVector,
    contentDescription: String? = null,
    size: Dp = 20.dp,
    raised: Boolean = false,
    hoverGroup: SpatialHoverEffectGroup? = null,
    depth: Dp = if (raised) 7.dp else 3.dp,
    tint: Color = LocalContentColor.current,
) {
    // Playback glyphs share the toolbar surface so translucent colors blend in place.
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = tint,
        modifier = Modifier.size(size)
            .then(if (depth == 0.dp) Modifier else Modifier.offset(z = depth))
            .then(if (hoverGroup != null) {
                Modifier.spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
            } else Modifier)
            .spatialLiftOnHover(hoverScale = 1.12f, rise = 2.dp),
    )
}

@Composable
internal fun PlayerIconButton(
    icon: ImageVector,
    @StringRes label: Int,
    enabled: Boolean = true,
    primary: Boolean = false,
    selected: Boolean = false,
    counter: String? = null,
    hitSize: Dp = 44.dp,
    onClick: () -> Unit,
) {
    val colors = PicoTheme.colorScheme
    val tint = when {
        !enabled -> colors.labelPrimary.copy(alpha = 0.38f)
        primary || selected -> colors.interaction
        else -> colors.labelPrimary
    }
    val hover = remember { SpatialHoverEffectGroup.obtain() }
    Box(
        modifier = Modifier.size(if (primary) hitSize + 4.dp else hitSize)
            .then(if (enabled) Modifier.spatialHoverTrigger(hover) else Modifier)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialActionIcon(
                icon = icon,
                contentDescription = stringResource(label),
                size = if (counter == null) 24.dp else 16.dp,
                hoverGroup = hover,
                depth = 0.dp,
                tint = tint,
            )
            if (counter != null) Text(counter, modifier = Modifier.clearAndSetSemantics {}, color = tint, fontSize = 11.sp)
        }
    }
}
