package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.indication
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.boy.finboy.R
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.tabular
import kotlin.math.abs
import kotlin.math.sin

/** Text button treatments in order of visual emphasis. */
enum class JellyButtonStyle { Primary, Tonal, Outline, Ghost, Danger }

/**
 * An action with a stable touch target and a two-line label at enlarged text sizes.
 * Use [singleLine] for short labels in compact chrome that already reflows its actions.
 */
@Composable
fun JellyButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: JellyButtonStyle = JellyButtonStyle.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: FinboyIconKind? = null,
    interactionSource: MutableInteractionSource? = null,
    trailingIcon: FinboyIconKind? = null,
    contentColor: Color = Color.Unspecified,
    compact: Boolean = false,
    singleLine: Boolean = false,
    contentDescription: String? = null,
    disabledContentColor: Color = Color.Unspecified,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val haptics = rememberJellyHaptics()
    val interactive = enabled && !loading
    val scheme = MaterialTheme.colorScheme
    val shape = FinboyShapes.pill
    val gelStyle = when (style) {
        JellyButtonStyle.Primary -> JellyBodyStyle.Primary
        JellyButtonStyle.Tonal -> JellyBodyStyle.Tonal
        JellyButtonStyle.Danger -> JellyBodyStyle.Danger
        JellyButtonStyle.Outline, JellyButtonStyle.Ghost -> null
    }
    val treatment = when {
        !enabled -> Modifier.background(scheme.surfaceContainerHigh, shape)
        gelStyle != null -> Modifier.jellyBody(shape, gelStyle)
        style == JellyButtonStyle.Outline -> Modifier.border(1.dp, scheme.outline, shape)
        else -> Modifier
    }
    val ink = when {
        !enabled -> disabledContentColor.takeOrElse { scheme.onSurfaceVariant.copy(alpha = 0.65f) }
        contentColor != Color.Unspecified -> contentColor
        gelStyle != null -> jellyBodyContentColor(gelStyle)
        else -> scheme.primary
    }
    val loadingSemantics = if (loading) {
        val description = stringResource(R.string.jelly_loading)
        Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            stateDescription = description
        }
    } else Modifier
    val labelSemantics = contentDescription?.let { description ->
        Modifier.semantics { this.contentDescription = description }
    } ?: Modifier

    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .then(loadingSemantics)
            .clickable(source, indication = null, enabled = interactive, role = Role.Button) {
                haptics.tick()
                onClick()
            },
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        val indication = ripple(color = ink)
        Row(
            Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .jellyPress(
                    source, interactive,
                    if (style == JellyButtonStyle.Primary) JellyDepth.Deep else JellyDepth.Soft,
                    round = false, hapticOnRelease = false,
                )
                .jellySlosh(if (interactive && style == JellyButtonStyle.Primary) 2.dp else 0.dp)
                .then(treatment)
                .clip(shape)
                .indication(source, indication)
                .then(labelSemantics)
                .padding(
                    horizontal = if (compact) 8.dp else if (style == JellyButtonStyle.Ghost) 12.dp else 14.dp,
                    vertical = 10.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                loading -> JellyLoader(Modifier.size(20.dp, 16.dp), color = ink)
                leadingIcon != null -> FinboyIcon(leadingIcon, Modifier.size(18.dp), tint = ink)
            }
            Text(
                text = label,
                modifier = if (trailingIcon == null) Modifier else Modifier.weight(1f, fill = false),
                color = ink,
                style = MaterialTheme.typography.labelLarge,
                maxLines = if (singleLine) 1 else 2,
                softWrap = !singleLine,
                overflow = if (singleLine) TextOverflow.Clip else TextOverflow.Ellipsis,
                textAlign = if (singleLine) TextAlign.Start else TextAlign.Center,
            )
            if (trailingIcon != null) {
                FinboyIcon(trailingIcon, Modifier.size(16.dp), tint = ink)
            }
        }
    }
}

/** Round icon treatments for play, utilities and overlay chrome. */
enum class JellyIconButtonStyle { Primary, Tonal, Glass, Ghost }

/** A round visual inside a minimum 48 dp target. Supply the action's accessible name. */
@Composable
fun JellyIconButton(
    icon: FinboyIconKind,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: JellyIconButtonStyle = JellyIconButtonStyle.Tonal,
    enabled: Boolean = true,
    visualSize: Dp = 44.dp,
    interactionSource: MutableInteractionSource? = null,
    contentColor: Color = Color.Unspecified,
    iconSize: Dp = 22.dp,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val haptics = rememberJellyHaptics()
    val shape = FinboyShapes.pill
    val scheme = MaterialTheme.colorScheme
    val treatment = when {
        !enabled -> Modifier.background(scheme.surfaceContainerHigh, shape)
        style == JellyIconButtonStyle.Primary -> Modifier.jellyBody(shape)
        style == JellyIconButtonStyle.Tonal -> Modifier.jellyBody(shape, JellyBodyStyle.Tonal)
        style == JellyIconButtonStyle.Glass -> Modifier.jellyBody(shape, JellyBodyStyle.Clear)
        else -> Modifier
    }
    val ink = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.65f)
        contentColor != Color.Unspecified -> contentColor
        style == JellyIconButtonStyle.Primary -> jellyBodyContentColor(JellyBodyStyle.Primary)
        style == JellyIconButtonStyle.Glass -> jellyBodyContentColor(JellyBodyStyle.Clear)
        else -> scheme.onSurface
    }
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button) {
                haptics.tick()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(visualSize)
                .jellyPress(
                    source, enabled,
                    if (style == JellyIconButtonStyle.Primary) JellyDepth.Deep else JellyDepth.Soft,
                    round = true, hapticOnRelease = false,
                )
                .jellySlosh(if (enabled && style == JellyIconButtonStyle.Primary) 2.dp else 0.dp)
                .then(treatment)
                .clip(shape)
                .indication(source, ripple(color = ink)),
            contentAlignment = Alignment.Center,
        ) {
            FinboyIcon(icon, contentDescription, modifier = Modifier.size(iconSize), tint = ink)
        }
    }
}

/** A selectable pill. [leadingContent] receives the chip ink for a custom glyph or state indicator. */
@Composable
fun JellyChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.RadioButton,
    leadingDot: Color? = null,
    leadingIcon: FinboyIconKind? = null,
    trailingIcon: FinboyIconKind? = null,
    badge: String? = null,
    interactionSource: MutableInteractionSource? = null,
    leadingContent: (@Composable (Color) -> Unit)? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val shape = FinboyShapes.pill
    val scheme = MaterialTheme.colorScheme
    val level = jellyMotionLevel()
    val pop = remember { Animatable(1f, visibilityThreshold = 0.001f) }
    var previous by remember { mutableStateOf(selected) }
    LaunchedEffect(selected, enabled, level) {
        val changed = previous != selected
        previous = selected
        if (changed && selected && enabled && level != JellyMotionLevel.Still) {
            pop.snapTo(0.985f)
            pop.animateTo(1f, JellyMotion.Snap)
        } else {
            pop.snapTo(1f)
        }
    }
    val ink = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.65f)
        selected && scheme.background.luminance() < 0.5f -> Color.White
        else -> scheme.onSurface
    }

    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .selectable(selected, source, null, enabled, role, onClick),
        contentAlignment = Alignment.Center,
    ) {
        val treatment = when {
            selected && enabled -> Modifier.jellySurfaceCard(
                shape, scheme.surfaceContainerHighest, scheme.primary.copy(alpha = 0.34f),
            )
            enabled -> Modifier.jellyBody(shape, JellyBodyStyle.Surface)
            else -> Modifier
                .background(scheme.surfaceContainerHigh, shape)
                .border(if (selected) 2.dp else 1.dp, scheme.outline, shape)
        }
        Row(
            Modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 38.dp)
                .graphicsLayer {
                    val scale = if (level == JellyMotionLevel.Still) 1f else pop.value
                    scaleX = scale
                    scaleY = scale
                }
                .jelly(source, enabled, JellyDepth.Medium)
                .then(treatment)
                .clip(shape)
                .indication(source, ripple(color = ink))
                .padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingContent != null) {
                leadingContent(ink)
            } else if (leadingIcon != null) {
                FinboyIcon(leadingIcon, Modifier.size(16.dp), tint = ink)
            } else if (leadingDot != null) {
                Box(Modifier.size(7.dp).background(if (enabled) leadingDot else ink, shape))
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (trailingIcon != null) FinboyIcon(trailingIcon, Modifier.size(15.dp), tint = ink)
            if (!badge.isNullOrEmpty()) {
                Text(
                    badge,
                    Modifier
                        .then(
                            Modifier.background(ink.copy(alpha = if (enabled) 0.12f else 0.10f), shape),
                        )
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = ink,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * A switch with native toggle semantics, RTL-aware dragging and a liquid track.
 * Pass a null callback when a containing row owns the toggle.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun JellySwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val level = jellyMotionLevel()
    val still = level == JellyMotionLevel.Still
    val haptics = rememberJellyHaptics()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val trackWidth = 56.dp
    val trackHeight = 32.dp
    val inset = 5.dp
    val thumbSize = trackHeight - inset * 2
    val travel = trackWidth - thumbSize - inset * 2
    val travelPx = with(LocalDensity.current) { travel.toPx() }
    val target = if (checked) 1f else 0f
    val latestChecked by rememberUpdatedState(checked)
    val latestChange by rememberUpdatedState(onCheckedChange)
    val position = remember { Animatable(target, visibilityThreshold = 0.001f) }
    val direction = if (rtl) -1f else 1f
    val latestTarget by rememberUpdatedState(target)
    var dragFraction by remember { mutableFloatStateOf(Float.NaN) }
    var settleFrom by remember { mutableFloatStateOf(Float.NaN) }
    var settleRequest by remember { mutableIntStateOf(0) }
    val displayed: () -> Float = remember(position, still) {
        {
            when {
                !dragFraction.isNaN() -> dragFraction
                still -> latestTarget
                !settleFrom.isNaN() -> settleFrom
                else -> position.value
            }
        }
    }
    LaunchedEffect(target, enabled, still, settleRequest) {
        if (!enabled) dragFraction = Float.NaN
        if (!still && enabled && !settleFrom.isNaN()) position.snapTo(settleFrom)
        settleFrom = Float.NaN
        if (still || !enabled) position.snapTo(target)
        else position.animateTo(target, JellyMotion.Bounce)
    }
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val thumbIdle = (if (dark) Color(0xFFC0BACE) else Color(0xFF665874))
        .copy(alpha = if (enabled) 1f else 0.38f)
    val thumbOn = Color(0xFFF5F2FA)
    val tank = FinboyTheme.colors
    val track = LiquidColors(tank.jellyTop, tank.jellyMid, tank.jellyBottom, tank.liquidTube)

    val action = if (onCheckedChange == null) Modifier else Modifier
        .toggleable(checked, enabled = enabled, role = Role.Switch) {
            haptics.toggle(it)
            latestChange?.invoke(it)
        }
        .then(if (enabled) Modifier.pointerInput(direction, travelPx, displayed, haptics) {
            val tracker = VelocityTracker()
            fun moveThumb(delta: Float) {
                dragFraction = (dragFraction + delta * direction / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
            }
            fun settle() {
                if (dragFraction.isNaN()) return
                settleFrom = dragFraction
                dragFraction = Float.NaN
                settleRequest++
            }
            try {
                detectDragGestures(
                    orientationLock = Orientation.Horizontal,
                    onDragStart = { down, _, _ ->
                        dragFraction = displayed().coerceIn(0f, 1f)
                        tracker.resetTracking()
                        tracker.addPointerInputChange(down)
                    },
                    onDrag = { change, delta ->
                        tracker.addPointerInputChange(change)
                        moveThumb(delta.x)
                    },
                    onDragEnd = { up ->
                        tracker.addPointerInputChange(up)
                        moveThumb(up.position.x - up.previousPosition.x)
                        val velocity = tracker.calculateVelocity().x * direction
                        val next = if (abs(velocity) > travelPx * 8f) velocity > 0f else dragFraction >= 0.5f
                        settle()
                        if (next != latestChecked) {
                            haptics.toggle(next)
                            latestChange?.invoke(next)
                        }
                    },
                    onDragCancel = ::settle,
                )
            } finally {
                settle()
            }
        } else Modifier)

    Box(
        modifier.sizeIn(minWidth = 60.dp, minHeight = 48.dp).then(action),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(trackWidth, trackHeight).clip(FinboyShapes.pill)) {
            Box(
                Modifier
                    .matchParentSize()
                    .liquidTrack(
                        progress = displayed,
                        wave = { 0f },
                        gloss = false,
                        muted = !enabled,
                        reverse = rtl,
                        trackColors = track,
                    )
                    .border(1.dp, scheme.outline, FinboyShapes.pill),
            )
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(thumbSize)
                    .graphicsLayer {
                        val raw = displayed()
                        val fraction = raw.coerceIn(0f, 1f)
                        val moving = !still && (position.isRunning || !dragFraction.isNaN())
                        val travelStretch = if (moving) sin(fraction * kotlin.math.PI).toFloat() * 0.21f else 0f
                        val endSquash = if (moving) abs(raw - fraction).coerceAtMost(0.09f) * 1.4f else 0f
                        translationX = (fraction - 0.5f) * travel.toPx() * if (rtl) -1f else 1f
                        scaleX = 1f + travelStretch - endSquash
                        scaleY = 1f - travelStretch * 0.50f + endSquash
                    }
                    .background(thumbIdle, FinboyShapes.pill),
            ) {
                if (enabled) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .graphicsLayer { alpha = displayed().coerceIn(0f, 1f) }
                            .background(thumbOn, FinboyShapes.pill),
                    )
                }
            }
        }
    }
}
