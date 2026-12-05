package dev.boy.finboy.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boy.finboy.R
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.JellyPullIndicator
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.jellyGlowRing
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import dev.boy.finboy.core.ui.jelly.JellyWindowBackdrop
import dev.boy.finboy.core.ui.jelly.jellySheetRim
import dev.boy.finboy.core.ui.jelly.rememberJellyClock
import dev.boy.finboy.core.ui.jelly.jellyPress
import dev.boy.finboy.core.ui.jelly.pointerJellyPress

private val LocalShimmerProgress = compositionLocalOf<(() -> Float)?> { null }

/**
 * Shares one animation clock across all nested [FinboyShimmerBox] skeletons so loading
 * grids never allocate one infinite transition per placeholder box.
 */
@Composable
fun FinboyShimmerScope(loading: Boolean = true, content: @Composable () -> Unit) {
    val animate = loading && jellyMotionLevel() != JellyMotionLevel.Still
    val clock = rememberJellyClock(animate)
    val shared = remember(clock, animate) { if (animate) ({ clock.floatValue }) else null }
    CompositionLocalProvider(LocalShimmerProgress provides shared, content = content)
}

/** Rounded violet skeleton with a slow, draw-phase lavender sweep. */
@Composable
fun FinboyShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = FinboyShapes.medium,
) {
    val colors = MaterialTheme.colorScheme
    val palette = FinboyTheme.colors
    val base = colors.primary.copy(alpha = 0.10f).compositeOver(colors.surfaceContainerHigh)
    val highlight = palette.sheen.copy(alpha = 0.19f).compositeOver(
        colors.primary.copy(alpha = 0.22f).compositeOver(base),
    )
    val animate = jellyMotionLevel() != JellyMotionLevel.Still
    val sharedClock = LocalShimmerProgress.current
    if (!animate) {
        Box(modifier.background(base, shape))
        return
    }
    val seconds = if (sharedClock != null) sharedClock else {
        val clock = rememberJellyClock(true)
        remember(clock) { { clock.floatValue } }
    }
    Box(
        modifier
            .clip(shape)
            .drawWithCache {
                val band = (size.width * 0.68f).coerceIn(40.dp.toPx(), 216.dp.toPx())
                val slant = (size.height * 0.20f).coerceAtMost(band * 0.35f)
                val sweep = Brush.linearGradient(
                    0f to base,
                    0.33f to base,
                    0.62f to highlight,
                    1f to base,
                    start = Offset.Zero,
                    end = Offset(band, slant),
                )
                onDrawBehind {
                    drawRect(base)
                    val fraction = (seconds() % 2.6f) / 2.6f
                    val start = -band - slant + (size.width + band + 2f * slant) * fraction
                    translate(left = start) {
                        drawRect(sweep, topLeft = Offset(0f, 0f), size = Size(band + slant, size.height))
                    }
                }
            },
    )
}

/**
 * Glass search pill with a steady placeholder, a focus halo, and a 48 dp clear action.
 */
@Composable
fun FinboySearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    clearDescription: String = "Clear search",
    onSearch: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val shape = FinboyShapes.pill
    val showFocus = focused && enabled && !readOnly
    val animate = jellyMotionLevel() != JellyMotionLevel.Still
    val focus = animateFloatAsState(if (showFocus) 1f else 0f, JellyMotion.Goo, label = "Search focus")
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.hasFocus }
            .jellyGlowRing(shape, colors.primary, fraction = { if (animate) focus.value else if (showFocus) 1f else 0f })
            .jellyGlass(shape),
        enabled = enabled,
        readOnly = readOnly,
        shape = shape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        placeholder = {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            FinboyIcon(
                kind = FinboyIconKind.SEARCH,
                tint = if (showFocus) colors.primary else colors.onSurfaceVariant,
            )
        },
        trailingIcon = if (value.isNotEmpty() && enabled) {
            {
                JellyIconButton(
                    icon = FinboyIconKind.CLOSE,
                    contentDescription = clearDescription,
                    onClick = { onValueChange("") },
                    style = JellyIconButtonStyle.Ghost,
                    visualSize = 32.dp,
                    iconSize = 18.dp,
                    contentColor = colors.onSurfaceVariant,
                )
            }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
    )
}

/**
 * Pull-to-refresh container that disables itself when offline or [onRefresh] is null
 * and replaces the spinning indicator with a calm status pill when [LocalReduceMotion] is true.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinboyRefreshBox(
    refreshing: Boolean,
    onRefresh: (() -> Unit)?,
    modifier: Modifier = Modifier,
    offline: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (offline || onRefresh == null) {
        Box(modifier) { content() }
        return
    }
    val still = jellyMotionLevel() == JellyMotionLevel.Still
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
        indicator = {
            if (!still) {
                JellyPullIndicator(pullState, refreshing, Modifier.align(Alignment.TopCenter))
            } else if (refreshing) {
                val colors = MaterialTheme.colorScheme
                Row(
                    Modifier.align(Alignment.TopCenter)
                        .padding(FinboySpacing.small)
                        .jellyGlass()
                        .padding(horizontal = FinboySpacing.sm, vertical = FinboySpacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    JellySignalDot(colors.primary)
                    Text(
                        text = stringResource(R.string.jelly_refreshing),
                        color = colors.onSurface,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        },
    ) { content() }
}

/**
 * Glass modal bottom sheet with 34 dp top corners and a glossy drag bead. Material owns
 * drag, predictive back, accessibility actions and window inset handling.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinboyModalSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    sheetGesturesEnabled: Boolean = true,
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.windowInsets },
    glassOpacity: Float = 0.92f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var nativeBlur by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetGesturesEnabled = sheetGesturesEnabled,
        shape = FinboyShapes.sheetTop,
        containerColor = FinboyTheme.colors.glassFill.copy(alpha = if (nativeBlur) glassOpacity - 0.14f else glassOpacity),
        contentColor = colors.onSurface,
        scrimColor = FinboyTheme.colors.hudDark.copy(alpha = 0.68f),
        tonalElevation = FinboyElevation.flat,
        contentWindowInsets = contentWindowInsets,
        dragHandle = { FinboySheetDragHandle() },
    ) {
        JellyWindowBackdrop { nativeBlur = it }
        content()
    }
}

@Composable
private fun FinboySheetDragHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .jellySheetRim(FinboyShapes.sheetTop),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(7.dp)
                .jellyBody(FinboyShapes.pill, JellyBodyStyle.Primary, glow = false),
        )
    }
}

/** Compatibility entry point for existing card and row press feedback. */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    targetScale: Float = 0.97f,
): Modifier = jellyPress(interactionSource, enabled, JellyDepth.Soft, false, squash = 1f - targetScale)

/** Observes press feedback without taking over an existing touch gesture. */
fun Modifier.pressScale(
    enabled: Boolean = true,
    targetScale: Float = 0.97f,
): Modifier = pointerJellyPress(enabled, JellyDepth.Soft, squash = 1f - targetScale)

@Composable
internal fun JellySignalDot(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(12.dp)) {
        val radius = size.minDimension / 2f
        drawCircle(
            Brush.radialGradient(
                0f to color.copy(alpha = 0.45f),
                0.50f to color.copy(alpha = 0.26f),
                1f to Color.Transparent,
                center = center,
                radius = radius,
            ),
        )
        drawCircle(color, radius = radius * 0.48f)
    }
}
