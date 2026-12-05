package dev.boy.finboy.player

import dev.boy.finboy.core.data.primaryArtwork
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioNowPlaying
import dev.boy.finboy.core.data.PlaybackController
import dev.boy.finboy.core.ui.BlurHash
import dev.boy.finboy.core.ui.DarkColors
import dev.boy.finboy.core.ui.DarkExtendedColors
import dev.boy.finboy.core.ui.FinboyModalSheet
import dev.boy.finboy.core.ui.FinboyMotion
import dev.boy.finboy.core.ui.FinboyOptionRow
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing as Space
import dev.boy.finboy.core.ui.LocalFinboyColors
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.LiquidProgress
import dev.boy.finboy.core.ui.jelly.LiquidTone
import dev.boy.finboy.core.ui.jelly.LocalJellyShellMiniPlayerInset
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import dev.boy.finboy.core.ui.tabular
import kotlinx.coroutines.delay

private val AudioFloor = Color(0xFF080511)
private val AudioSecondary = Color(0xFFC0BACE)

@Composable
fun MiniPlayerBarContent(
    nowPlaying: AudioNowPlaying,
    buffering: Boolean,
    nowMillis: Long,
    actions: AudioBarActions,
    artwork: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val fraction = playbackFraction(nowPlaying.positionMs, nowPlaying.durationMs)
    val shellInset = LocalJellyShellMiniPlayerInset.current
    val shellPadding = if (shellInset == 0.dp) Modifier.padding(horizontal = Space.small, vertical = Space.xs) else Modifier
    val shape = RoundedCornerShape(18.dp)
    val remaining = if (nowPlaying.durationMs > 0) "${playbackTime(nowPlaying.durationMs - nowPlaying.positionMs)} left" else null
    val status = listOfNotNull(remaining, nowPlaying.sleepLabel(nowMillis), "Offline".takeIf { nowPlaying.isOffline })
        .ifEmpty { listOfNotNull(nowPlaying.artistLine()) }
    Box(
        modifier.fillMaxWidth().then(shellPadding)
            .jellyGlass(shape, tint = AudioFloor)
            .background(AudioFloor.copy(alpha = 0.54f), shape)
            .heightIn(min = 56.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(shape)
                    .clickable(role = Role.Button, onClick = actions.onExpand)
                    .semantics { contentDescription = "Open audio player" }
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AudioArtwork(nowPlaying, Modifier.size(38.dp), artwork)
                Column(Modifier.weight(1f)) {
                    Text(
                        nowPlaying.item.name, color = HudInk, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (status.isNotEmpty()) {
                        Text(
                            status.joinToString(" · "), color = AudioSecondary,
                            style = MaterialTheme.typography.bodySmall.tabular(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            AudioPlayButton(nowPlaying.isPlaying, buffering, actions)
        }
        LiquidProgress(
            progress = { fraction },
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 3.dp),
            height = 2.dp,
            tone = LiquidTone.OnMedia,
        )
    }
}

@Composable
fun AudioPlayerSheetContent(
    nowPlaying: AudioNowPlaying,
    buffering: Boolean,
    nowMillis: Long,
    actions: AudioBarActions,
    artwork: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    canSeek: Boolean = true,
    canSetSleepTimer: Boolean = true,
) {
    AudioPlayerSheet(
        nowPlaying, buffering, nowMillis, actions, artwork, modifier, canSeek, canSetSleepTimer,
        output = rememberAudioOutput(),
    )
}

private enum class AudioPanel { Main, Sleep, Output, Queue }

@Composable
private fun AudioPlayerSheet(
    nowPlaying: AudioNowPlaying,
    buffering: Boolean,
    nowMillis: Long,
    actions: AudioBarActions,
    artwork: @Composable (() -> Unit)?,
    modifier: Modifier,
    canSeek: Boolean,
    canSetSleepTimer: Boolean,
    output: AudioOutput,
    queue: List<MediaItem> = listOf(nowPlaying.item),
    onPlayTrack: (String) -> Unit = {},
    coverTint: Color? = null,
) {
    val item = nowPlaying.item
    val chapters = remember(item, nowPlaying.durationMs) { item.chapterMarkers(nowPlaying.durationMs) }
    val queueIndex = queue.indexOfFirst { it.id == item.id }
    val prevChapter = chapters.lastOrNull { it.positionMs < nowPlaying.positionMs - 3_000L }
    val nextChapter = chapters.firstOrNull { it.positionMs > nowPlaying.positionMs }
    val activeChapter = chapters.lastOrNull { it.positionMs <= nowPlaying.positionMs }
    val coverLimit = if (LocalDensity.current.fontScale >= 1.5f) 240.dp else 340.dp
    var panel by rememberSaveable(item.id) { mutableStateOf(AudioPanel.Main) }
    val placeholder = rememberAudioPlaceholder(item)
    val ambient = coverTint ?: remember(placeholder) { placeholder?.coverColor() }
    val coverWash = (ambient ?: AudioFloor).copy(alpha = 0.19f).compositeOver(AudioFloor)
    val darkModifier = modifier.background(AudioFloor)
    val queueLabel = if (chapters.isEmpty()) "Queue" else "Chapters"

    MaterialTheme(colorScheme = DarkColors) {
        CompositionLocalProvider(LocalFinboyColors provides DarkExtendedColors, LocalContentColor provides HudInk) {
            when (panel) {
                AudioPanel.Sleep -> PlayerSheetBody("Sleep timer", darkModifier, onDismiss = { panel = AudioPanel.Main }) {
                    SleepTimerChoices(nowPlaying, nowMillis, actions)
                }
                AudioPanel.Output -> PlayerSheetBody("Output", darkModifier, onDismiss = { panel = AudioPanel.Main }) {
                    if (output.routes.isEmpty()) {
                        Text(output.current, style = MaterialTheme.typography.bodyMedium)
                    }
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        output.routes.forEach { route ->
                            val selected = route == output.selected
                            FinboyOptionRow(
                                title = if (selected) output.current else route.name.toString(),
                                selected = selected,
                                onClick = {
                                    output.select(route)
                                    panel = AudioPanel.Main
                                },
                            )
                        }
                    }
                }
                AudioPanel.Queue -> PlayerSheetBody(queueLabel, darkModifier, onDismiss = { panel = AudioPanel.Main }) {
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        if (chapters.isNotEmpty()) {
                            val starts = listOf(ChapterMarker(0, item.chapters.firstOrNull { it.startPositionTicks == 0L }?.name)) + chapters
                            starts.forEachIndexed { index, chapter ->
                                FinboyOptionRow(
                                    title = chapter.name?.takeIf(String::isNotBlank) ?: "Chapter ${index + 1}",
                                    detail = playbackTime(chapter.positionMs),
                                    selected = chapter.positionMs == (activeChapter?.positionMs ?: 0L),
                                    enabled = canSeek,
                                    onClick = {
                                        actions.onSeekTo(chapter.positionMs)
                                        panel = AudioPanel.Main
                                    },
                                )
                            }
                        } else {
                            queue.forEach { track ->
                                FinboyOptionRow(
                                    title = track.name,
                                    selected = track.id == item.id,
                                    onClick = {
                                        if (track.id != item.id) onPlayTrack(track.id)
                                        panel = AudioPanel.Main
                                    },
                                )
                            }
                        }
                    }
                }
                AudioPanel.Main -> PlayerSheetBody(
                    "Now playing",
                    modifier.drawBehind {
                        drawRect(AudioFloor)
                        drawRect(Brush.verticalGradient(listOf(coverWash, AudioFloor), endY = 460.dp.toPx()))
                    },
                    sectionSpacing = 0.dp,
                    headerActions = {
                        PlayerRoundButton("Stop", PlayerGlyph.STOP, actions.onStop, visualSize = 38.dp)
                        PlayerRoundButton("Close", PlayerGlyph.CLOSE, actions.onCollapse, visualSize = 38.dp)
                    },
                ) {
                    AudioArtwork(
                        nowPlaying,
                        Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp)
                            .widthIn(max = coverLimit).fillMaxWidth().aspectRatio(1f),
                        artwork, expanded = true,
                    )
                    Text(
                        item.name, Modifier.padding(top = 20.dp), color = HudInk,
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight(650)),
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    val artist = listOfNotNull(nowPlaying.artistLine(), "Offline".takeIf { nowPlaying.isOffline }).joinToString(" · ")
                    if (artist.isNotEmpty()) {
                        Text(artist, color = AudioSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (canSeek) AudioTimeline(nowPlaying, chapters, actions)
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        val transport = if (maxWidth < 256.dp) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                        Row(transport, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            if (canSeek) JumpButton(10, false, { actions.onSeekBy(-10_000) }, JellyIconButtonStyle.Ghost)
                            PlayerRoundButton(
                                "Previous", PlayerGlyph.PREVIOUS,
                                onClick = {
                                    if (chapters.isNotEmpty()) actions.onSeekTo(prevChapter?.positionMs ?: 0L)
                                    else queue.getOrNull(queueIndex - 1)?.let { onPlayTrack(it.id) }
                                },
                                enabled = (canSeek && chapters.isNotEmpty()) || queueIndex > 0,
                            )
                            AudioPlayButton(nowPlaying.isPlaying, buffering, actions, expanded = true)
                            PlayerRoundButton(
                                "Next", PlayerGlyph.NEXT,
                                onClick = {
                                    if (nextChapter != null) actions.onSeekTo(nextChapter.positionMs)
                                    else queue.getOrNull(queueIndex + 1)?.let { onPlayTrack(it.id) }
                                },
                                enabled = (canSeek && nextChapter != null) || (queueIndex >= 0 && queueIndex < queue.lastIndex),
                            )
                            if (canSeek) JumpButton(30, true, { actions.onSeekBy(30_000) }, JellyIconButtonStyle.Ghost)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canSetSleepTimer) {
                            AudioUtility(nowPlaying.sleepLabel(nowMillis) ?: "Sleep", PlayerGlyph.TIMER, Modifier.weight(1f)) {
                                panel = AudioPanel.Sleep
                            }
                        }
                        AudioUtility("Output · ${output.current}", PlayerGlyph.OUTPUT, Modifier.weight(1.45f)) {
                            if (!output.showSystemPicker()) panel = AudioPanel.Output
                        }
                        AudioUtility(queueLabel, PlayerGlyph.QUEUE, Modifier.weight(1f)) { panel = AudioPanel.Queue }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioTimeline(nowPlaying: AudioNowPlaying, chapters: List<ChapterMarker>, actions: AudioBarActions) {
    var scrubbing by remember(nowPlaying.item.id) { mutableStateOf<Long?>(null) }
    val position = scrubbing ?: nowPlaying.positionMs
    Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        PlayerTimeline(
            positionMs = position,
            durationMs = nowPlaying.durationMs,
            chapters = chapters,
            showScrubTime = true,
            onStart = { scrubbing = it },
            onMove = { scrubbing = it },
            onCancel = { scrubbing = null },
            onFinish = {
                scrubbing = null
                actions.onSeekTo(it)
            },
        )
        Row(
            Modifier.fillMaxWidth().padding(start = Space.small, end = Space.small, top = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PlayerTimeText(playbackTime(position), HudInk)
            PlayerTimeText(
                if (nowPlaying.durationMs > 0) "−${playbackTime(nowPlaying.durationMs - position)}" else "–:––",
                AudioSecondary,
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SleepTimerChoices(nowPlaying: AudioNowPlaying, nowMillis: Long, actions: AudioBarActions) {
    val activeTimer = nowPlaying.sleepTimerEndsAtMillis?.takeIf { it > nowMillis }
    val remaining = activeTimer?.let { ((it - nowMillis - 1) / 60_000L + 1).toInt() }
    var chosen by rememberSaveable(nowPlaying.item.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(activeTimer) { if (activeTimer == null) chosen = null }
    val active = remaining?.let { minutes ->
        chosen?.takeIf { it >= minutes } ?: SLEEP_TIMER_MINUTES.firstOrNull { it >= minutes } ?: SLEEP_TIMER_MINUTES.last()
    }
    nowPlaying.sleepLabel(nowMillis)?.let { Text(it, color = AudioSecondary, style = MaterialTheme.typography.bodyMedium.tabular()) }
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Space.small),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        PlayerChoiceChip("Off", active == null) {
            chosen = null
            actions.onSetSleepTimer(null)
        }
        SLEEP_TIMER_MINUTES.forEach { minutes ->
            PlayerChoiceChip("$minutes min", active == minutes) {
                chosen = minutes
                actions.onSetSleepTimer(minutes)
            }
        }
    }
}

@Composable
private fun AudioUtility(label: String, glyph: PlayerGlyph, modifier: Modifier = Modifier, onClick: () -> Unit) {
    BoxWithConstraints(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(FinboyShapes.card)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val stacked = maxWidth < 76.dp || (label.length > 10 && maxWidth < 132.dp) || LocalDensity.current.fontScale >= 1.5f
        val icon: @Composable () -> Unit = { PlayerIcon(glyph, Modifier.size(18.dp), AudioSecondary) }
        val text: @Composable () -> Unit = {
            Text(label, color = AudioSecondary, style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center, maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        if (stacked) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                icon()
                text()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                icon()
                text()
            }
        }
    }
}

@Composable
fun MiniPlayerBar(playback: PlaybackController, modifier: Modifier = Modifier, imageLoader: ImageLoader? = null) =
    MiniPlayerBar(playback, modifier, imageLoader, System::currentTimeMillis, ::delay)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MiniPlayerBar(
    playback: PlaybackController,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader? = null,
    clockMillis: () -> Long,
    waitForTick: suspend (Long) -> Unit,
) {
    val nowPlaying by playback.nowPlayingAudio.collectAsStateWithLifecycle()
    val motion = jellyMotionLevel()
    var lastPlaying by remember { mutableStateOf(nowPlaying) }
    if (nowPlaying != null) lastPlaying = nowPlaying
    val displayed = nowPlaying ?: lastPlaying
    var expandedItemId by rememberSaveable { mutableStateOf<String?>(null) }
    val id = nowPlaying?.item?.id
    LaunchedEffect(id) {
        if (id != null && expandedItemId != id) expandedItemId = null
    }
    AnimatedVisibility(
        visible = nowPlaying != null,
        enter = when (motion) {
            JellyMotionLevel.Still -> EnterTransition.None
            JellyMotionLevel.Calm -> fadeIn(FinboyMotion.standardTween())
            JellyMotionLevel.Lively -> fadeIn(FinboyMotion.standardTween()) +
                expandVertically(JellyMotion.goo(), expandFrom = Alignment.Bottom, clip = false)
        },
        exit = when (motion) {
            JellyMotionLevel.Still -> ExitTransition.None
            JellyMotionLevel.Calm -> fadeOut(FinboyMotion.fastTween())
            JellyMotionLevel.Lively -> fadeOut(FinboyMotion.fastTween()) +
                shrinkVertically(JellyMotion.goo(), shrinkTowards = Alignment.Bottom, clip = false)
        },
    ) {
        val current = displayed ?: return@AnimatedVisibility
        val controller = playback as? FinboyPlaybackController
        val transport = playback as? AudioTransport
        val buffering = transport?.audioBuffering?.collectAsStateWithLifecycle()?.value ?: false
        val nowMillis by produceState(clockMillis(), current.sleepTimerEndsAtMillis) {
            while (true) {
                value = clockMillis()
                val deadline = current.sleepTimerEndsAtMillis ?: break
                val remaining = deadline - value
                if (remaining <= 0) break
                waitForTick((remaining % 60_000L).takeIf { it > 0 } ?: 60_000L)
            }
        }
        val actions = AudioBarActions(
            onTogglePlay = playback::toggleAudioPlayPause,
            onSeekBy = { transport?.seekAudioBy(it) },
            onSeekTo = { transport?.seekAudioTo(it) },
            onStop = { expandedItemId = null; playback.stopAudio() },
            onExpand = { expandedItemId = current.item.id },
            onCollapse = { expandedItemId = null },
            onSetSleepTimer = { transport?.setSleepTimer(it) },
        )
        val context = LocalContext.current
        val ref = current.item.primaryArtwork()
        val request = remember(context, controller, ref, current.artworkUri) {
            if (controller != null) controller.artworkRequest(current)
            else current.artworkUri?.let { ImageRequest.Builder(context).data(it).build() }
        }
        val artwork: @Composable (() -> Unit)? = if (imageLoader != null && request != null) {
            { AudioCoverImage(request, imageLoader, null) }
        } else null
        MiniPlayerBarContent(current, buffering, nowMillis, actions, artwork, modifier)
        if (id != null && expandedItemId == id) {
            val queue by produceState(listOf(current.item), id, current.isOffline, controller) {
                value = controller?.audioQueue(current) ?: listOf(current.item)
            }
            var tint by remember(request) { mutableStateOf<Color?>(null) }
            val expandedArt: @Composable (() -> Unit)? = if (imageLoader != null && request != null) {
                { AudioCoverImage(request, imageLoader) { tint = it } }
            } else null
            val output = rememberAudioOutput()
            MaterialTheme(colorScheme = DarkColors) {
                CompositionLocalProvider(LocalFinboyColors provides DarkExtendedColors) {
                    FinboyModalSheet(
                        onDismissRequest = actions.onCollapse,
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    ) {
                        AudioPlayerSheet(
                            current, buffering, nowMillis, actions, expandedArt, Modifier, transport != null, transport != null,
                            output, queue,
                            onPlayTrack = { trackId ->
                                expandedItemId = trackId
                                playback.playAudio(trackId)
                            },
                            coverTint = tint,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioCoverImage(request: ImageRequest, loader: ImageLoader, onTint: ((Color) -> Unit)?) {
    val model = remember(request, onTint != null) {
        if (onTint != null) request.newBuilder().allowHardware(false).build() else request
    }
    AsyncImage(
        model = model,
        contentDescription = null,
        imageLoader = loader,
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
        onSuccess = { state ->
            if (onTint != null) {
                (state.result.drawable as? BitmapDrawable)?.bitmap
                    ?.takeUnless { it.config == Bitmap.Config.HARDWARE }
                    ?.coverColor()
                    ?.let(onTint)
            }
        },
    )
}

@Composable
private fun AudioPlayButton(playing: Boolean, buffering: Boolean, actions: AudioBarActions, expanded: Boolean = false) {
    val playRequested = playing || buffering
    val pool = if (expanded) Modifier.size(64.dp).drawBehind {
        drawCircle(Brush.radialGradient(listOf(Color(0x448D41F1), Color.Transparent), radius = 47.dp.toPx()), radius = 47.dp.toPx())
    } else Modifier
    PlayerRoundButton(
        label = if (playRequested) "Pause" else "Play",
        glyph = if (playRequested) PlayerGlyph.PAUSE else PlayerGlyph.PLAY,
        onClick = actions.onTogglePlay,
        modifier = pool,
        visualSize = if (expanded) 60.dp else 42.dp,
        style = if (expanded) JellyIconButtonStyle.Primary else JellyIconButtonStyle.Ghost,
        buffering = buffering,
        gelGlow = false,
    )
}

@Composable
private fun AudioArtwork(nowPlaying: AudioNowPlaying, modifier: Modifier, artwork: @Composable (() -> Unit)?, expanded: Boolean = false) {
    val placeholder = rememberAudioPlaceholder(nowPlaying.item)
    val shape = RoundedCornerShape(if (expanded) 18.dp else 8.dp)
    Box(
        modifier.then(if (expanded) Modifier.shadow(8.dp, shape, clip = false) else Modifier)
            .clip(shape).background(Color(0xFF231D2D)),
        contentAlignment = Alignment.Center,
    ) {
        if (placeholder != null) {
            Image(placeholder.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            PlayerIcon(PlayerGlyph.MUSIC, Modifier.size(if (expanded) 52.dp else 22.dp), AudioSecondary)
        }
        artwork?.invoke()
    }
}

@Composable
private fun rememberAudioPlaceholder(item: MediaItem): Bitmap? {
    val hash = item.primaryArtwork()?.blurHash
    return remember(hash) { BlurHash.decode(hash, width = 16, height = 16) }
}

private fun Bitmap.coverColor(): Color {
    var red = 0f
    var green = 0f
    var blue = 0f
    var total = 0f
    for (row in 1..5) {
        for (column in 1..5) {
            val color = Color(getPixel((width - 1) * column / 6, (height - 1) * row / 6))
            val weight = color.alpha * (0.25f + maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue))
            red += color.red * weight
            green += color.green * weight
            blue += color.blue * weight
            total += weight
        }
    }
    return if (total > 0f) Color(red / total, green / total, blue / total) else AudioFloor
}

private fun AudioNowPlaying.artistLine(): String? =
    item.artists.takeIf { it.isNotEmpty() }?.joinToString(", ")
        ?: item.artistItems.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name }
        ?: item.seriesName ?: item.album

private fun AudioNowPlaying.sleepLabel(nowMillis: Long): String? =
    sleepTimerEndsAtMillis?.takeIf { it > nowMillis }?.let { deadline ->
        val minutes = (deadline - nowMillis - 1) / 60_000L + 1
        "Sleep in $minutes min"
    }
