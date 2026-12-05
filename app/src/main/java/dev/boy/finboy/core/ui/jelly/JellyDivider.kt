package dev.boy.finboy.core.ui.jelly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A horizontal hairline that fades into the surrounding surface at both ends. */
@Composable
fun JellyDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
    color: Color = MaterialTheme.colorScheme.outlineVariant,
) {
    val lineHeight = if (thickness == Dp.Hairline) with(LocalDensity.current) { 1f.toDp() } else thickness
    Canvas(modifier.fillMaxWidth().height(lineHeight)) {
        val brush = Brush.horizontalGradient(
            0f to Color.Transparent,
            0.22f to color,
            0.78f to color,
            1f to Color.Transparent,
        )
        drawLine(brush, Offset(0f, center.y), Offset(size.width, center.y), strokeWidth = size.height)
    }
}
