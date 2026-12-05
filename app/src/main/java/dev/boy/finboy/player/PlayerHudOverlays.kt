@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.boy.finboy.player

import dev.boy.finboy.core.data.ArtworkRef
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.browse.ArtworkFill
import dev.boy.finboy.browse.LocalBrowseArtwork
import dev.boy.finboy.browse.artworkUri
import dev.boy.finboy.core.ui.DarkExtendedColors
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing as Space
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyGlassTone
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyProgressRing
import dev.boy.finboy.core.ui.jelly.LiquidColors
import dev.boy.finboy.core.ui.jelly.LiquidPaint
import dev.boy.finboy.core.ui.jelly.LiquidTone
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyBodyContentColor
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.liquidRim
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PlayerGlyphButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: PlayerGlyph,
    style: JellyBodyStyle,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val color = jellyBodyContentColor(style)
    Row(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .jelly(interactionSource, depth = JellyDepth.Deep)
            .jellyBody(style = style, glow = style == JellyBodyStyle.Primary)
            .clip(FinboyShapes.pill)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = color),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = Space.medium, vertical = Space.small),
        horizontalArrangement = Arrangement.spacedBy(Space.small, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIcon(glyph, Modifier.size(18.dp), color)
        Text(label, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

internal fun Modifier.hudClearGel(shape: Shape = FinboyShapes.pill): Modifier =
    clip(shape)
        .background(HudScrimBase.copy(alpha = 0.58f))
        .border(1.dp, Color.White.copy(alpha = 0.32f), shape)

@Composable
internal fun HudSkipButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).clip(FinboyShapes.pill)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.hudClearGel().padding(horizontal = Space.medium, vertical = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerIcon(PlayerGlyph.NEXT, Modifier.size(16.dp), HudInk)
            Text(label, color = HudInk, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun OfflineHudBadge(iconOnly: Boolean = false) {
    val extended = DarkExtendedColors
    if (!iconOnly) {
        FinboyStatusPill(
            label = "Offline",
            accentColor = extended.routeOffline,
            containerColor = extended.routeOfflineContainer,
            contentColor = extended.onRouteOfflineContainer,
            icon = FinboyIconKind.DOWNLOADS,
        )
    } else {
        Row(
            modifier = Modifier
                .clip(FinboyShapes.pill)
                .background(extended.routeOfflineContainer)
                .border(1.dp, extended.routeOffline.copy(alpha = 0.42f), FinboyShapes.pill)
                .semantics { contentDescription = "Offline" }
                .padding(horizontal = Space.small, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerIcon(PlayerGlyph.DOWNLOAD, Modifier.size(16.dp), extended.onRouteOfflineContainer)
        }
    }
}

@Composable
internal fun LandscapeNextUp(
    next: NextUpState,
    actions: VideoHudActions,
    largeText: Boolean,
    timeline: @Composable () -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val margin = Space.large.roundToPx()
        val gap = Space.medium.roundToPx()
        val dockWidth = (if (largeText) 456.dp else 360.dp).roundToPx()
        val topBar = (if (largeText) 96.dp else 80.dp).roundToPx()
        val timelineWidth = (840.dp.roundToPx().coerceAtMost(width) - margin * 2).coerceAtLeast(0)
        val bottom = Space.small.roundToPx()
        val rail = subcompose("timeline", timeline).single().measure(Constraints.fixedWidth(timelineWidth))
        val nextHeight = height - topBar - rail.height - bottom - gap
        val docked = if (width >= 540.dp.roundToPx() && nextHeight > 0) {
            subcompose("docked") { NextUpCard(next, actions, docked = true) }
                .single().measure(Constraints.fixedWidth(dockWidth)).takeIf { it.height <= nextHeight }
        } else null

        if (docked != null) {
            layout(width, height) {
                val railTop = height - bottom - rail.height
                docked.placeRelative(width - margin - docked.width, railTop - gap - docked.height)
                rail.placeRelative((width - rail.width) / 2, railTop)
            }
        } else {
            val centeredWidth = 400.dp.roundToPx().coerceAtMost((width - gap * 2).coerceAtLeast(0))
            val centered = subcompose("centered") {
                Box(Modifier.verticalScroll(rememberScrollState())) { NextUpCard(next, actions) }
            }.single().measure(
                Constraints(minWidth = centeredWidth, maxWidth = centeredWidth, maxHeight = height),
            )
            layout(width, height) {
                val y = ((height - centered.height) / 2 + gap).coerceAtMost(height - centered.height)
                centered.placeRelative((width - centered.width) / 2, y)
            }
        }
    }
}

@Composable
internal fun NextUpCard(
    next: NextUpState,
    actions: VideoHudActions,
    modifier: Modifier = Modifier,
    docked: Boolean = false,
) {
    Column(
        modifier = modifier.widthIn(max = if (docked) 456.dp else 400.dp)
            .fillMaxWidth().hudPanel()
            .padding(horizontal = Space.medium, vertical = if (docked) Space.sm else Space.medium),
        verticalArrangement = Arrangement.spacedBy(if (docked) Space.xs else Space.small),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (docked) Space.small else Space.medium),
        ) {
            NextEpisodeThumbnail(next.episodeId, next.artwork)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(
                    text = "Next episode",
                    color = HudAccent,
                    style = if (docked) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = next.title,
                    color = HudInk,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                next.subtitle?.takeUnless { docked }?.let {
                    Text(
                        text = it,
                        color = HudMuted,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            next.secondsRemaining?.let { Countdown(it, next.totalSeconds, if (docked) 48.dp else 60.dp) }
        }
        if (docked && next.subtitle != null) {
            Text(
                text = next.subtitle,
                color = HudMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (next.offline) OfflineHudBadge()
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Space.small, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            JellyButton("Cancel", actions.onDismissNext, style = JellyButtonStyle.Ghost, contentColor = HudMuted)
            JellyButton("Play now", actions.onPlayNext, leadingIcon = FinboyIconKind.PLAY)
        }
    }
}

@Composable
private fun NextEpisodeThumbnail(episodeId: String?, artwork: ArtworkRef?) {
    val copies = LocalBrowseArtwork.current.offlineCopies
    val localUri = episodeId?.let(copies::get)?.artworkUri(wide = true)
    val shape = FinboyShapes.posterSmall
    Box(
        Modifier.size(width = 60.dp, height = 44.dp)
            .jellyGlass(shape, tint = HudPanel, shadow = false)
            .padding(2.dp)
            .clip(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (artwork != null || localUri != null) {
            ArtworkFill(artwork, Modifier.fillMaxSize(), widthPx = 192, localUri = localUri)
        } else {
            PlayerIcon(PlayerGlyph.NEXT, Modifier.size(19.dp), HudAccent)
        }
    }
}

@Composable
private fun Countdown(seconds: Int, total: Int, diameter: Dp) {
    val fraction = (seconds.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
    Box(
        modifier = Modifier.size(diameter).semantics(mergeDescendants = true) { contentDescription = "$seconds seconds remaining" },
        contentAlignment = Alignment.Center,
    ) {
        JellyProgressRing(progress = { fraction }, size = diameter, tone = LiquidTone.OnMedia)
        PlayerTimeText(seconds.toString(), HudInk, MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun HudErrorPanel(
    error: PlayerError,
    actions: VideoHudActions,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val actionLineHeight = MaterialTheme.typography.labelLarge.lineHeight
    val actionsHeight = maxOf(48.dp, with(LocalDensity.current) { actionLineHeight.toDp() } + 20.dp)
    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = if (compact) 504.dp else 416.dp)
            .fillMaxWidth()
            .hudPanel()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(
                horizontal = if (compact) Space.sm else Space.medium,
                vertical = if (compact) Space.small else Space.medium,
            ),
    ) {
        val gap = if (compact) Space.xs else Space.small
        // Reserve a row for the actions. The message can scroll independently at short heights.
        val headerLimit = if (compact) {
            Modifier.heightIn(max = (maxHeight - actionsHeight - gap).coerceAtLeast(56.dp))
        } else Modifier
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            Row(
                modifier = headerLimit,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Fin(FinMood.Droop, size = 56.dp)
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("Playback unavailable", color = HudInk, style = MaterialTheme.typography.titleMedium)
                    Text(
                        error.message,
                        color = HudMuted,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                    )
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.xs, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                JellyButton("Back", actions.onBack, style = JellyButtonStyle.Ghost, contentColor = HudMuted)
                if (error.canRetry) JellyButton("Try again", actions.onRetry)
            }
        }
    }
}

@Composable
internal fun BoxScope.HudGestureFeedback(feedback: GestureFeedback, compact: Boolean, largeText: Boolean) {
    when (feedback) {
        is GestureFeedback.Brightness -> Meter(
            label = "Brightness",
            glyph = PlayerGlyph.SUN,
            level = feedback.level,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = Space.medium)
                .offset(y = if (compact) (-16).dp else 0.dp),
        )
        is GestureFeedback.Volume -> Meter(
            label = "Volume",
            glyph = PlayerGlyph.VOLUME,
            level = feedback.level,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = Space.medium)
                .offset(y = if (compact) (-16).dp else 0.dp),
        )
        is GestureFeedback.Seek -> {
            val forward = feedback.deltaSeconds > 0
            val alignment = if (forward) Alignment.CenterEnd else Alignment.CenterStart
            val reduceMotion = LocalReduceMotion.current
            val ripple = remember { Animatable(if (reduceMotion) 1f else 0f) }
            LaunchedEffect(feedback.deltaSeconds, reduceMotion) {
                if (reduceMotion) {
                    ripple.snapTo(1f)
                } else {
                    ripple.snapTo(0f)
                    ripple.animateTo(1f, animationSpec = JellyMotion.Goo)
                }
            }
            val delta = "${if (forward) "+" else "−"}${abs(feedback.deltaSeconds.toLong())}s"
            Box(
                modifier = Modifier
                    .align(alignment)
                    .padding(horizontal = Space.large)
                    .offset(y = if (compact) (-16).dp else 0.dp)
                    .size(112.dp)
                    .jellyGlass(FinboyShapes.pill, tint = HudPanel),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val expansion = ripple.value.coerceIn(0f, 1f)
                    drawCircle(
                        color = HudAccent.copy(alpha = 0.48f - expansion * 0.20f),
                        radius = size.minDimension / 2 - (12.dp - 11.dp * expansion).toPx(),
                        style = Stroke(1.dp.toPx()),
                    )
                    drawCircle(
                        color = HudAccent.copy(alpha = 0.28f - expansion * 0.10f),
                        radius = size.minDimension / 2 - (16.dp - 9.dp * expansion).toPx(),
                        style = Stroke(1.dp.toPx()),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PlayerIcon(if (forward) PlayerGlyph.SEEK_FORWARD else PlayerGlyph.SEEK_BACK, tint = HudAccent)
                    Text(delta, color = HudInk, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        is GestureFeedback.HoldSpeed -> Toast(
            label = "${multiplier(feedback.speed)} speed",
            glyph = PlayerGlyph.SPEED,
            modifier = Modifier.align(Alignment.TopCenter).padding(
                top = when {
                    largeText && !compact -> 152.dp
                    largeText -> 116.dp
                    compact -> 88.dp
                    else -> 104.dp
                },
            ),
        )
        is GestureFeedback.Zoom -> Toast(
            label = feedback.mode.label,
            glyph = PlayerGlyph.ZOOM,
            modifier = Modifier.align(Alignment.Center).offset(y = if (compact) (-16).dp else 0.dp),
        )
    }
}

@Composable
private fun Meter(label: String, glyph: PlayerGlyph, level: Float, modifier: Modifier) {
    val fraction = level.coerceIn(0f, 1f)
    val percentage = "${(fraction * 100).roundToInt()}%"
    val still = LocalReduceMotion.current
    val animated = remember { Animatable(fraction) }
    LaunchedEffect(fraction, still) {
        if (still) animated.snapTo(fraction) else animated.animateTo(fraction, JellyMotion.Snap)
    }
    val colors = FinboyTheme.colors
    val liquidColors = LiquidColors(colors.jellyTop, colors.onScrim, colors.jellyTop, HudTrack)
    Column(
        modifier = modifier
            .jellyGlass(FinboyShapes.pill, tint = HudPanel)
            .semantics(mergeDescendants = true) { contentDescription = "$label $percentage" }
            .padding(horizontal = Space.small, vertical = Space.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.small),
    ) {
        Box(
            Modifier.size(32.dp).jellyGlass(FinboyShapes.pill, tint = colors.glassFill, shadow = false),
            contentAlignment = Alignment.Center,
        ) {
            PlayerIcon(glyph, Modifier.size(17.dp), HudInk)
        }
        Box(
            Modifier.size(12.dp, 72.dp).drawWithCache {
                val liquid = LiquidPaint(liquidColors, size.width)
                val tube = Size(size.height, size.width)
                val rounding = CornerRadius(tube.height / 2f)
                val rim = liquidRim(tube.height)
                onDrawBehind {
                    // The shared horizontal tube rises from the bottom when turned counterclockwise.
                    rotate(-90f) {
                        translate(center.x - tube.width / 2f, center.y - tube.height / 2f) {
                            drawRoundRect(liquidColors.tube, size = tube, cornerRadius = rounding)
                            val width = tube.width * (if (still) fraction else animated.value).coerceIn(0f, 1f)
                            if (width > 0f) {
                                liquid.fill(width, 0f, if (still) 0.34f else 0.34f + animated.velocity * 0.12f, tube.width)
                                liquid.drawGlow(this)
                                liquid.draw(this, 0f, width, glossy = true)
                            }
                            drawRoundRect(rim, size = tube, cornerRadius = rounding)
                        }
                    }
                }
            },
        )
        PlayerTimeText(percentage, HudInk)
    }
}

@Composable
private fun Toast(label: String, glyph: PlayerGlyph, modifier: Modifier) {
    Row(
        modifier = modifier
            .jellyGlass(FinboyShapes.pill, tint = HudPanel)
            .padding(horizontal = Space.medium, vertical = Space.small),
        horizontalArrangement = Arrangement.spacedBy(Space.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIcon(glyph, Modifier.size(20.dp), HudAccent)
        Text(label, color = HudInk, style = MaterialTheme.typography.labelLarge)
    }
}

private fun Modifier.hudPanel(): Modifier =
    jellyGlass(FinboyShapes.card, JellyGlassTone.Dense, tint = HudPanel)
