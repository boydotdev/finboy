package dev.boy.finboy.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boy.finboy.core.ui.DarkColors
import dev.boy.finboy.core.ui.DarkExtendedColors
import dev.boy.finboy.core.ui.FinboyMotion
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing as Space
import dev.boy.finboy.core.ui.LocalFinboyColors
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyGlassTone
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyLoader
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyBodyContentColor
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.jellySlosh
import dev.boy.finboy.core.ui.tabular
import kotlin.math.roundToInt

// Video HUD is intentionally dark-locked over playback surfaces regardless of app theme.
internal val HudInk = DarkExtendedColors.onScrim
internal val HudMuted = DarkExtendedColors.onScrimMuted
internal val HudPanel = Color(0xFF141019)
internal val HudTrack = DarkExtendedColors.progressTrackOnMedia
internal val HudAccent = DarkColors.primary
internal val HudScrimBase = Color(0xFF08050D)

@Composable
fun VideoHudContent(state: VideoHudState, actions: VideoHudActions, modifier: Modifier = Modifier) {
    if (state.isInPictureInPicture) return

    MaterialTheme(colorScheme = DarkColors) {
        CompositionLocalProvider(LocalFinboyColors provides DarkExtendedColors, LocalContentColor provides HudInk) {
            DarkVideoHudContent(state, actions, modifier)
        }
    }
}

@Composable
private fun DarkVideoHudContent(state: VideoHudState, actions: VideoHudActions, modifier: Modifier) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val reduceMotion = LocalReduceMotion.current
    val enterFade = if (reduceMotion) EnterTransition.None else fadeIn(FinboyMotion.fastTween())
    val exitFade = if (reduceMotion) ExitTransition.None else fadeOut(FinboyMotion.fastTween())
    val controls = state.controlsVisible || state.isLoading || state.error != null
    val playbackControls = state.error == null && !state.isLoading
    if (state.controlsLocked && state.error == null) {
        Box(modifier.fillMaxSize()) {
            if (controls) {
                PlayerRoundButton(
                    "Unlock controls", PlayerGlyph.LOCK, actions.onToggleLock,
                    Modifier.align(Alignment.TopEnd).padding(Space.small), visualSize = 36.dp,
                    style = JellyIconButtonStyle.Glass,
                )
            }
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < 500.dp
        val allowTitleWrap = largeText && !compact
        val shortError = state.error != null && maxHeight < 320.dp
        val next = state.nextUp.takeIf { playbackControls }
        val scrub = state.scrub.takeIf { playbackControls && next == null }
        val feedback = state.gesture.takeIf { playbackControls && next == null && scrub == null }
        val compactNext = compact && next != null
        val showTimeline = playbackControls && !compactNext
        val wide = maxWidth >= 520.dp
        val inlineTimes = if (wide && showTimeline) hudTimeWidths(state.durationMs) else null
        val hideCenter = next != null || (compact && scrub != null) ||
            (feedback != null && (feedback !is GestureFeedback.HoldSpeed || (compact && largeText)))

        val topScrim = remember {
            Brush.verticalGradient(
                0f to HudScrimBase.copy(alpha = 0.65f),
                0.63f to HudScrimBase.copy(alpha = 0.48f),
                1f to HudScrimBase.copy(alpha = 0f),
            )
        }
        val bottomScrim = remember {
            Brush.verticalGradient(listOf(HudScrimBase.copy(alpha = 0f), HudScrimBase.copy(alpha = 0.65f)))
        }

        AnimatedVisibility(controls, enter = enterFade, exit = exitFade, modifier = Modifier.align(Alignment.TopCenter)) {
            Box(Modifier.fillMaxWidth().height(56.dp).background(topScrim))
        }
        AnimatedVisibility(
            visible = controls && showTimeline || compactNext,
            enter = enterFade,
            exit = exitFade,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Box(Modifier.fillMaxWidth().height(96.dp).background(bottomScrim))
        }
        AnimatedVisibility(controls, enter = enterFade, exit = exitFade, modifier = Modifier.align(Alignment.TopCenter)) {
            HudTopBar(
                title = state.title,
                subtitle = state.subtitle,
                showOfflineBadge = wide || !playbackControls,
                offline = state.isOffline,
                canEnterPip = state.canEnterPictureInPicture && !state.isLoading && state.error == null,
                largeText = largeText,
                allowTitleWrap = allowTitleWrap,
                canLock = playbackControls,
                actions = actions,
            )
        }
        AnimatedVisibility(
            visible = controls && playbackControls && !hideCenter,
            enter = enterFade,
            exit = exitFade,
            modifier = Modifier.align(Alignment.Center),
        ) {
            HudTransport(state.skipSeconds, state.hasEnded, state.playWhenReady, state.isBuffering, wide, actions)
        }

        if (showTimeline) {
            val bottomPadding = Space.small
            Column(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 1040.dp).fillMaxWidth()
                    .padding(horizontal = if (wide) Space.large else Space.medium)
                    .padding(bottom = bottomPadding),
            ) {
                if (scrub != null) {
                    ScrubBubble(
                        preview = scrub,
                        fraction = playbackFraction(scrub.positionMs, state.durationMs),
                        chapter = state.chapters.lastOrNull { it.positionMs <= scrub.positionMs }?.name,
                        modifier = Modifier.padding(bottom = Space.xs),
                        width = if (compact) 136.dp else 168.dp,
                        inlineTimes = inlineTimes,
                    )
                } else if (next == null) {
                    state.skipPrompt?.let { prompt ->
                        HudSkipButton(prompt.kind.label, actions.onSkipSegment, Modifier.align(Alignment.End))
                    }
                }
                AnimatedVisibility(controls, enter = enterFade, exit = exitFade) {
                    Column(Modifier.fillMaxWidth()) {
                        HudTimeline(state, actions, inlineTimes)
                        HudActionRow(state, actions)
                    }
                }
            }
        }

        if (feedback != null) {
            HudGestureFeedback(feedback, compact, largeText)
        }
        if (next != null) {
            if (compact) {
                LandscapeNextUp(next, actions, largeText) {
                    HudTimeline(state, actions, null)
                }
            } else {
                NextUpCard(
                    next = next,
                    actions = actions,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = Space.medium)
                        .padding(bottom = if (largeText) 176.dp else 160.dp),
                )
            }
        }
        state.error?.let {
            HudErrorPanel(
                error = it,
                actions = actions,
                compact = compact,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(
                        start = Space.medium, end = Space.medium,
                        bottom = if (shortError) Space.small else Space.medium,
                        top = when {
                            shortError -> if (largeText) 86.dp else 66.dp
                            compact -> if (largeText) 96.dp else 80.dp
                            else -> Space.medium
                        },
                    ),
            )
        }
        if (state.isLoading && state.error == null) {
            Column(
                modifier = Modifier.align(Alignment.Center)
                    .jellyGlass(FinboyShapes.card, JellyGlassTone.Dense, tint = HudPanel)
                    .padding(horizontal = Space.large, vertical = Space.medium),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Fin(FinMood.Swim, size = 72.dp)
                Text("Loading video", style = MaterialTheme.typography.bodyMedium, color = HudInk)
            }
        }
    }
}

@Composable
private fun HudTopBar(
    title: String,
    subtitle: String?,
    showOfflineBadge: Boolean,
    offline: Boolean,
    canEnterPip: Boolean,
    largeText: Boolean,
    allowTitleWrap: Boolean,
    canLock: Boolean,
    actions: VideoHudActions,
) {
    val titleShadow = with(LocalDensity.current) {
        Shadow(Color.Black.copy(alpha = 0.88f), Offset(0f, 1.dp.toPx()), blurRadius = 2.dp.toPx())
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = Space.small, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        PlayerRoundButton("Back", PlayerGlyph.BACK, actions.onBack)
        Column(Modifier.weight(1f)) {
            Text(
                text = title.ifBlank { "Video player" },
                style = MaterialTheme.typography.titleMedium.copy(shadow = titleShadow),
                maxLines = if (allowTitleWrap) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            val details = listOfNotNull(subtitle, "Offline".takeIf { offline && !showOfflineBadge }).joinToString(" · ")
            if (details.isNotEmpty()) {
                Text(
                    text = details,
                    color = HudInk.copy(alpha = 0.88f),
                    style = MaterialTheme.typography.bodySmall.copy(shadow = titleShadow),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (offline && showOfflineBadge) OfflineHudBadge(iconOnly = largeText)
        if (canEnterPip) {
            PlayerRoundButton("Picture-in-picture", PlayerGlyph.PIP, actions.onEnterPictureInPicture)
        }
        if (canLock) {
            PlayerRoundButton("Lock controls", PlayerGlyph.LOCK, actions.onToggleLock)
            actions.onCast?.let { PlayerRoundButton("Cast", PlayerGlyph.CAST, it) }
        }
    }
}

@Composable
private fun HudTransport(
    skipSeconds: Int,
    ended: Boolean,
    playWhenReady: Boolean,
    buffering: Boolean,
    wide: Boolean,
    actions: VideoHudActions,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 32.dp else Space.medium)) {
        JumpButton(skipSeconds, false, actions.onSeekBack, JellyIconButtonStyle.Glass, 38.dp)
        val label = when {
            ended -> "Replay"
            playWhenReady -> "Pause"
            else -> "Play"
        }
        val glyph = when (label) {
            "Replay" -> PlayerGlyph.REPLAY
            "Pause" -> PlayerGlyph.PAUSE
            else -> PlayerGlyph.PLAY
        }
        PlayerRoundButton(
            label = label,
            glyph = glyph,
            onClick = actions.onTogglePlay,
            modifier = Modifier.size(64.dp),
            visualSize = 56.dp,
            style = if (playWhenReady && !ended) JellyIconButtonStyle.Glass else JellyIconButtonStyle.Primary,
            buffering = buffering,
        )
        JumpButton(skipSeconds, true, actions.onSeekForward, JellyIconButtonStyle.Glass, 38.dp)
    }
}

@Composable
private fun hudTimeWidths(durationMs: Long): Pair<Dp, Dp> {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.tabular()
    val maxLabel = playbackTime(durationMs)
    val density = LocalDensity.current
    return with(density) {
        measurer.measure(maxLabel, style, softWrap = false).size.width.toDp() to
            measurer.measure("−$maxLabel", style, softWrap = false).size.width.toDp()
    }
}

@Composable
private fun HudTimeline(state: VideoHudState, actions: VideoHudActions, inlineTimes: Pair<Dp, Dp>?) {
    val position = state.scrub?.positionMs ?: state.positionMs
    val elapsed = playbackTime(position)
    val remaining = if (state.durationMs > 0) "−${playbackTime(state.durationMs - position)}" else "–:––"
    val timeline: @Composable (Modifier) -> Unit = { modifier ->
        PlayerTimeline(
            positionMs = position,
            durationMs = state.durationMs,
            modifier = modifier,
            bufferedMs = state.bufferedMs,
            segments = state.segments,
            chapters = state.chapters,
            onStart = actions.onScrubStart,
            onMove = actions.onScrub,
            onCancel = actions.onScrubCancel,
            onFinish = actions.onScrubEnd,
        )
    }
    if (inlineTimes != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(inlineTimes.first)) { PlayerTimeText(elapsed, HudInk) }
            timeline(Modifier.weight(1f))
            Box(Modifier.width(inlineTimes.second), contentAlignment = Alignment.CenterEnd) {
                PlayerTimeText(remaining, HudMuted)
            }
        }
    } else {
        Box(Modifier.fillMaxWidth()) {
            timeline(Modifier)
            Row(
                Modifier.fillMaxWidth().padding(start = Space.small, end = Space.small, top = 34.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                PlayerTimeText(elapsed, HudInk)
                PlayerTimeText(remaining, HudMuted)
            }
        }
    }
}

@Composable
private fun HudActionRow(state: VideoHudState, actions: VideoHudActions) {
    val audio = state.audioTracks.firstOrNull { it.selected }?.label ?: "Audio"
    val subtitles = state.subtitleTracks.firstOrNull { it.selected }?.label ?: "Subtitles off"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        HudTextAction("Audio · Subtitles", "$audio · $subtitles", PlayerGlyph.SUBTITLES, Modifier.weight(1f)) {
            actions.onOpenSheet(PlayerSheet.TRACKS)
        }
        HudTextAction("Playback settings", "More", PlayerGlyph.SETTINGS) {
            actions.onOpenSheet(PlayerSheet.SETTINGS)
        }
    }
}

@Composable
private fun HudTextAction(
    description: String,
    label: String,
    glyph: PlayerGlyph,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(FinboyShapes.pill).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }.padding(horizontal = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIcon(glyph, Modifier.size(19.dp), HudInk)
        Text(label, color = HudInk, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun PlayerRoundButton(
    label: String,
    glyph: PlayerGlyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    visualSize: Dp = 48.dp,
    style: JellyIconButtonStyle = JellyIconButtonStyle.Ghost,
    buffering: Boolean = false,
    enabled: Boolean = true,
    gelGlow: Boolean = true,
) {
    PlayerRoundButton(label, onClick, modifier, visualSize, style, enabled, gelGlow) { ink ->
        if (buffering) {
            val loaderWidth = if (visualSize >= 56.dp) 38.dp else 25.dp
            JellyLoader(Modifier.size(loaderWidth, 22.dp), ink)
        } else {
            PlayerPlaybackGlyph(glyph, if (visualSize >= 56.dp) 28.dp else 23.dp, ink)
        }
    }
}

@Composable
private fun PlayerRoundButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    visualSize: Dp,
    style: JellyIconButtonStyle,
    enabled: Boolean = true,
    gelGlow: Boolean = true,
    content: @Composable (Color) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val gel = when (style) {
        JellyIconButtonStyle.Primary -> JellyBodyStyle.Primary
        JellyIconButtonStyle.Tonal -> JellyBodyStyle.Tonal
        else -> null
    }
    val ink = when {
        gel != null -> jellyBodyContentColor(gel)
        else -> HudInk.copy(alpha = if (enabled) 1f else 0.38f)
    }
    val shape = FinboyShapes.pill
    val material = when {
        gel != null -> Modifier.jellyBody(shape, gel, glow = gelGlow && gel == JellyBodyStyle.Primary)
        style == JellyIconButtonStyle.Glass -> Modifier.hudClearGel(shape)
        else -> Modifier
    }
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(visualSize)
                .jelly(source, enabled = enabled, depth = JellyDepth.Soft, round = true)
                .then(if (gel == null) Modifier else Modifier.jellySlosh(2.dp))
                .then(material)
                .clip(shape)
                .indication(source, ripple(color = ink)),
            contentAlignment = Alignment.Center,
        ) {
            content(ink)
        }
    }
}

@Composable
internal fun JumpButton(
    seconds: Int,
    forward: Boolean,
    onClick: () -> Unit,
    style: JellyIconButtonStyle,
    size: Dp = 48.dp,
) {
    val label = if (forward) "Forward $seconds seconds" else "Back $seconds seconds"
    PlayerRoundButton(label, onClick, Modifier, size, style) { ink ->
        PlayerIcon(if (forward) PlayerGlyph.SEEK_FORWARD else PlayerGlyph.SEEK_BACK, Modifier.size(32.dp), ink)
        // Digits are embedded inside the circular arrow glyph at fixed optical scale.
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
            val baseStyle = MaterialTheme.typography.labelSmall.tabular().copy(letterSpacing = 0.sp)
            Text(
                text = seconds.toString(),
                modifier = Modifier.offset(y = Space.xxs),
                color = ink,
                style = if (seconds >= 100) baseStyle.copy(fontSize = 9.sp) else baseStyle,
            )
        }
    }
}

@Composable
private fun ScrubBubble(
    preview: ScrubPreview, fraction: Float, chapter: String?, modifier: Modifier, width: Dp,
    inlineTimes: Pair<Dp, Dp>?,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val label = playbackTime(preview.positionMs)
        val labelStyle = MaterialTheme.typography.labelMedium.tabular()
        val measured = measurer.measure(label, labelStyle, softWrap = false).size.width
        val labelWidth = with(LocalDensity.current) { measured.toDp() } + Space.small * 2 + 2.dp
        val bubbleWidth = maxOf(if (preview.frame == null && chapter.isNullOrBlank()) 104.dp else width, labelWidth).coerceAtMost(maxWidth)
        val start = Space.small + (inlineTimes?.first ?: 0.dp)
        val end = Space.small + (inlineTimes?.second ?: 0.dp)
        val x = (start + (maxWidth - start - end) * fraction - bubbleWidth / 2)
            .coerceIn(0.dp, (maxWidth - bubbleWidth).coerceAtLeast(0.dp))
        Column(
            modifier = Modifier.absoluteOffset(x = x).width(bubbleWidth),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            preview.frame?.let { frame ->
                Box(
                    Modifier.fillMaxWidth()
                        .jellyGlass(FinboyShapes.posterSmall, tint = HudPanel)
                        .padding(3.dp)
                        .clip(FinboyShapes.posterSmall),
                ) {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                        drawImage(
                            image = frame.sheet,
                            srcOffset = IntOffset(frame.src.left, frame.src.top),
                            srcSize = IntSize(frame.src.width, frame.src.height),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        )
                    }
                }
            }
            Column(
                Modifier.hudClearGel(FinboyShapes.card).padding(horizontal = Space.small, vertical = Space.xs),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PlayerTimeText(label, HudInk, labelStyle)
                if (!chapter.isNullOrBlank()) {
                    Text(chapter, color = HudMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
