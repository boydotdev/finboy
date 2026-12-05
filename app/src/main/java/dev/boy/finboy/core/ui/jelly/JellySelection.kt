package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind

/**
 * A jelly check with a 48 dp tap target and native checkbox semantics. Pass a null
 * [onCheckedChange] when a containing row owns the toggle action and semantics.
 */
@Composable
fun JellyCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val haptics = rememberJellyHaptics()
    val action = if (onCheckedChange != null) {
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .toggleable(checked, source, ripple(bounded = false), enabled, Role.Checkbox) {
                haptics.toggle(it)
                onCheckedChange(it)
            }
    } else Modifier
    Box(modifier.then(action), contentAlignment = Alignment.Center) {
        Box(Modifier.jelly(source, enabled = enabled && onCheckedChange != null, depth = JellyDepth.Soft, round = true)) {
            JellySelectionBead(
                selected = checked,
                enabled = enabled,
                shape = RoundedCornerShape(7.dp),
            )
        }
    }
}

@Composable
internal fun JellySelectionBead(
    selected: Boolean,
    enabled: Boolean,
    shape: Shape,
    showUnselectedRing: Boolean = true,
) {
    val animated = jellyMotionLevel() != JellyMotionLevel.Still
    val pop = animateFloatAsState(if (selected) 1f else 0f, JellyMotion.Bounce, label = "Selection bead")
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(20.dp).then(
            if (!selected && showUnselectedRing) {
                Modifier.border(1.5.dp, colors.outline.copy(alpha = if (enabled) 1f else 0.38f), shape)
            } else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (animated || selected) {
            Box(
                Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        val scale = if (animated) pop.value.coerceAtLeast(0f) else 1f
                        scaleX = scale
                        scaleY = scale
                        alpha = scale.coerceIn(0f, 1f) * if (enabled) 1f else 0.48f
                    }
                    .jellyBody(shape, glow = false),
                contentAlignment = Alignment.Center,
            ) {
                FinboyIcon(
                    FinboyIconKind.CHECK,
                    Modifier.size(14.dp),
                    tint = jellyBodyContentColor(JellyBodyStyle.Primary),
                )
            }
        }
    }
}
