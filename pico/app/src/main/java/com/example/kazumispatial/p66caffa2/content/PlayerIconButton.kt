package com.example.kazumispatial.p66caffa2.content

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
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
) {
    // Lift the artwork a few dp while the parent owns the hit target.
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        modifier = Modifier.size(size).offset(z = if (raised) 7.dp else 3.dp)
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
    val interaction = colors.interaction
    val hover = remember { SpatialHoverEffectGroup.obtain() }
    IconButton(
        modifier = if (enabled) Modifier.spatialHoverTrigger(hover) else Modifier,
        onClick = onClick,
        enabled = enabled,
        size = IconButtonDefaults.iconButtonSize(if (primary) hitSize + 4.dp else hitSize),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = when {
                primary -> interaction
                selected -> interaction.copy(alpha = 0.14f)
                else -> Color.Transparent
            },
            contentColor = when {
                primary -> Color.White
                selected -> interaction
                else -> colors.labelPrimary
            },
        ),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialActionIcon(
                icon = icon,
                contentDescription = stringResource(label),
                size = if (counter == null) 24.dp else 16.dp,
                raised = enabled && (primary || selected),
                hoverGroup = hover,
            )
            if (counter != null) Text(counter, modifier = Modifier.clearAndSetSemantics {}, fontSize = 11.sp)
        }
    }
}
