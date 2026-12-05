package dev.boy.finboy.app

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.LocalJellyField
import dev.boy.finboy.core.ui.jelly.LocalJellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyBodyContentColor
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.rememberJellyHaptics
import dev.boy.finboy.core.ui.tabular
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val dockRoutes = AppRoute.entries.filter { it != AppRoute.SETTINGS }
private val DockGutter = 5.dp
private val FocusInset = 3.dp
private val DockHeight = 62.dp
private val DropletWidth = 50.dp
private val DropletHeight = 28.dp

/** The two edges are expressed as offsets from the first slot center, in slot-width units. */
internal data class DockPose(val start: Float, val end: Float, val towardEnd: Boolean = true) {
    val center get() = (start + end) / 2f
    val stretch get() = (end - start).coerceAtLeast(0f)
}

internal val LocalDockPose = staticCompositionLocalOf<DockPose?> { null }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun JellyDock(
    selected: AppRoute,
    downloadCount: Int,
    onSelect: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val level = LocalJellyMotionLevel.current
    val field = LocalJellyField.current
    val haptics = rememberJellyHaptics()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val direction = if (rtl) -1f else 1f
    val selectedIndex = dockRoutes.indexOf(selected)
    var lastSelection by remember { mutableStateOf(selectedIndex.coerceAtLeast(0)) }
    val destination = selectedIndex.takeIf { it >= 0 } ?: lastSelection
    val start = remember { Animatable(destination.toFloat()) }
    val end = remember { Animatable(destination.toFloat()) }
    var scrub by remember { mutableStateOf<DockPose?>(null) }
    var towardEnd by remember { mutableStateOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    var hover by remember { mutableStateOf<Int?>(null) }
    val currentSelect by rememberUpdatedState(onSelect)
    val injectedPose = LocalDockPose.current
    val pose: () -> DockPose = remember(injectedPose) {
        { injectedPose ?: scrub ?: DockPose(start.value, end.value, towardEnd) }
    }

    LaunchedEffect(destination, scrubbing, level, field, rtl) {
        if (scrubbing) return@LaunchedEffect
        val target = destination.toFloat()
        if (lastSelection != destination) {
            val travel = (destination - lastSelection).coerceIn(-2, 2)
            field.kick(Offset(0.24f * direction * travel, -0.08f))
            lastSelection = destination
        }
        scrub?.let {
            start.snapTo(it.start)
            end.snapTo(it.end)
            scrub = null
        }
        if (level == JellyMotionLevel.Still) {
            start.snapTo(target)
            end.snapTo(target)
        } else {
            towardEnd = target >= (start.value + end.value) / 2f
            coroutineScope {
                launch { start.animateTo(target, if (towardEnd) JellyMotion.Goo else JellyMotion.Bounce) }
                launch { end.animateTo(target, if (towardEnd) JellyMotion.Bounce else JellyMotion.Goo) }
            }
        }
    }

    BoxWithConstraints(
        modifier.fillMaxWidth().height(DockHeight).jellyGlass().selectableGroup(),
    ) {
        val slotWidth = (maxWidth - DockGutter * 2) / dockRoutes.size
        val currentDestination by rememberUpdatedState(destination)
        val fontScale = LocalDensity.current.fontScale
        val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        val dropletWidth = minOf(DropletWidth, slotWidth - 4.dp).coerceAtLeast(1.dp)
        val showGel = selectedIndex >= 0 || scrubbing
        if (showGel) {
            val dropletShape = remember(pose, rtl) { dockDropletShape(pose, rtl) }
            Box(
                Modifier.align(Alignment.CenterStart)
                    .padding(start = DockGutter + (slotWidth - dropletWidth) / 2)
                    .size(width = dropletWidth, height = DropletHeight)
                    .graphicsLayer {
                        val position = pose()
                        val width = slotWidth.toPx()
                        val slot = position.center.coerceIn(0f, dockRoutes.lastIndex.toFloat())
                        val target = (hover ?: destination).toFloat()
                        // Keep the lens clear of unrelated tabs on a multi-slot jump.
                        alpha = if (injectedPose != null) 1f else
                            (1f - ((abs(slot - target) - 0.30f) / 0.27f)).coerceIn(0f, 1f)
                        translationY = if (fontScale < 1.5f) -10.dp.toPx() else 0f
                        translationX = slot * width * direction
                        scaleX = (1f + position.stretch * width / size.width.coerceAtLeast(1f)).coerceAtMost(1.35f)
                        scaleY = 1f - (scaleX - 1f) * 0.30f
                    }
                    .quietDroplet(dropletShape, dark),
            )
        }

        Row(
            Modifier.fillMaxSize().padding(horizontal = DockGutter)
                .pointerInput(rtl, level, haptics) {
                    var anchor = 0f
                    var previousSlot = 0
                    fun updateScrub(x: Float): Int {
                        val logicalX = if (rtl) size.width - x else x
                        val center = (logicalX / size.width * dockRoutes.size - 0.5f)
                            .coerceIn(0f, dockRoutes.lastIndex.toFloat())
                        val slot = center.roundToInt()
                        if (slot != previousSlot) {
                            repeat(abs(slot - previousSlot)) { haptics.tick() }
                            previousSlot = slot
                        }
                        val tail = if (level == JellyMotionLevel.Still) center
                        else center - (center - anchor).coerceIn(-0.44f, 0.44f)
                        scrub = DockPose(minOf(tail, center), maxOf(tail, center), center >= anchor)
                        hover = slot
                        return slot
                    }
                    detectDragGestures(
                        orientationLock = Orientation.Horizontal,
                        onDragStart = { _, _, _ ->
                            anchor = pose().center
                            previousSlot = currentDestination
                            scrubbing = true
                        },
                        onDrag = { change, _ -> updateScrub(change.position.x) },
                        onDragEnd = { up ->
                            val slot = updateScrub(up.position.x)
                            hover = null
                            scrubbing = false
                            currentSelect(dockRoutes[slot])
                        },
                        onDragCancel = {
                            hover = null
                            scrubbing = false
                        },
                    )
                },
        ) {
            dockRoutes.forEachIndexed { index, route ->
                val count = if (route == AppRoute.DOWNLOADS) downloadCount else 0
                val interactions = remember { MutableInteractionSource() }
                val focused = interactions.collectIsFocusedAsState()
                DockTab(
                    route = route,
                    filled = (hover ?: selectedIndex) == index,
                    count = count,
                    fontScale = fontScale,
                    modifier = Modifier.weight(1f).height(DockHeight)
                        .selectable(
                            selected = selected == route,
                            interactionSource = interactions,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(route) },
                        )
                        .semantics {
                            if (fontScale >= 1.5f) contentDescription = route.title
                            if (count > 0) stateDescription = "$count active or queued"
                        },
                    press = Modifier.jelly(interactions, depth = JellyDepth.Soft),
                    focused = { focused.value },
                )
            }
        }
    }
}

@Composable
private fun DockTab(
    route: AppRoute,
    filled: Boolean,
    count: Int,
    fontScale: Float,
    modifier: Modifier,
    press: Modifier,
    focused: () -> Boolean,
) {
    val showLabel = fontScale < 1.5f
    val motion = LocalJellyMotionLevel.current
    val hop = remember { Animatable(0f) }
    var wasFilled by remember { mutableStateOf(filled) }
    LaunchedEffect(filled, motion) {
        if (filled && !wasFilled && motion != JellyMotionLevel.Still) {
            wasFilled = true
            hop.animateTo(1f, JellyMotion.Snap)
            hop.animateTo(0f, JellyMotion.Bounce)
        } else {
            wasFilled = filled
            hop.snapTo(0f)
        }
    }

    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val iconInk = when {
        !filled -> colors.onSurfaceVariant
        dark -> Color(0xFFE4D9FF)
        else -> colors.primary
    }
    val labelInk = if (!filled) colors.onSurfaceVariant else if (dark) Color(0xFFEEE1FF) else colors.primary
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = if (fontScale > 1.15f) 9.5.sp else 11.sp,
        letterSpacing = 0.sp,
        fontWeight = FontWeight(if (filled) 600 else 550),
    )
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.matchParentSize().padding(horizontal = FocusInset, vertical = 6.dp)
                .drawWithCache {
                    val radius = CornerRadius(size.minDimension / 2f)
                    val backing = Stroke(4.dp.toPx())
                    val ring = Stroke(2.dp.toPx())
                    onDrawBehind {
                        if (focused()) {
                            drawRoundRect(colors.surface, cornerRadius = radius, style = backing)
                            drawRoundRect(colors.onSurface, cornerRadius = radius, style = ring)
                        }
                    }
                },
        )
        Column(
            press.offset(y = if (showLabel) (-0.5).dp else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(
                Modifier.size(22.dp).graphicsLayer {
                    val height = hop.value
                    translationY = -4.dp.toPx() * height
                    scaleX = 1f - height * 0.09f
                    scaleY = 1f + height * 0.15f
                },
            ) {
                FinboyIcon(
                    route.icon, Modifier.fillMaxSize(),
                    filled = filled, tint = iconInk,
                )
                if (count > 0) {
                    Box(
                        Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-4).dp)
                            .then(if (showLabel) Modifier.size(18.dp, 16.dp) else Modifier.size(8.dp))
                            .jellyBody(style = JellyBodyStyle.Transfer, glow = false),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (showLabel) Text(
                            if (count > 9) "9+" else count.toString(),
                            style = MaterialTheme.typography.labelSmall.tabular().copy(fontSize = 9.sp, lineHeight = 12.sp),
                            color = jellyBodyContentColor(JellyBodyStyle.Transfer),
                            maxLines = 1,
                        )
                    }
                }
            }
            if (showLabel) Text(
                route.title,
                Modifier.padding(horizontal = 3.dp),
                color = labelInk,
                style = labelStyle,
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 7.5.sp, maxFontSize = labelStyle.fontSize, stepSize = 0.25.sp,
                ),
            )
        }
    }
}

private fun Modifier.quietDroplet(shape: Shape, dark: Boolean): Modifier = drawWithCache {
    val fill = if (dark) Color(0x625F3B90) else Color(0x2A9A70DE)
    val rim = Brush.verticalGradient(
        listOf(Color(0x80EEE1FF), Color.Transparent, if (dark) Color(0x760E091B) else Color(0x32A28BC7)),
    )
    val innerStroke = Stroke(2.dp.toPx())
    onDrawBehind {
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@onDrawBehind)) }
        drawPath(outline, fill)
        clipPath(outline) { drawPath(outline, rim, style = innerStroke) }
    }
}

private fun dockDropletShape(pose: () -> DockPose, rtl: Boolean): Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val edges = pose()
        val tension = (edges.stretch * 0.08f).coerceAtMost(0.17f)
        if (tension < 0.006f) return FinboyShapes.pill.createOutline(size, layoutDirection, density)
        val w = size.width
        val h = size.height
        val reverse = rtl.xor(!edges.towardEnd)
        val path = Path().apply {
            fun x(fraction: Float) = (if (reverse) 1f - fraction else fraction) * w
            moveTo(x(0f), h * 0.5f)
            cubicTo(x(0f), h * 0.15f, x(0.13f), 0f, x(0.30f), h * tension)
            cubicTo(x(0.46f), h * (tension * 2.3f), x(0.58f), h * 0.01f, x(0.73f), 0f)
            cubicTo(x(0.90f), 0f, x(1f), h * 0.18f, x(1f), h * 0.5f)
            cubicTo(x(1f), h * 0.82f, x(0.90f), h, x(0.73f), h)
            cubicTo(x(0.58f), h * 0.99f, x(0.46f), h * (1f - tension * 2.3f), x(0.30f), h * (1f - tension))
            cubicTo(x(0.13f), h, x(0f), h * 0.85f, x(0f), h * 0.5f)
            close()
        }
        return Outline.Generic(path)
    }
}
