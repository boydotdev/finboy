package dev.boy.finboy.browse

import dev.boy.finboy.core.data.ArtworkRef
import dev.boy.finboy.core.data.primaryArtwork
import dev.boy.finboy.core.data.thumbArtwork
import dev.boy.finboy.core.data.backdropArtwork
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription as describe
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.ui.BlurHash
import dev.boy.finboy.core.ui.FinboyCardBadge
import dev.boy.finboy.core.ui.FinboyEmptyState
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyMotion
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.BubblePopState
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyMenu
import dev.boy.finboy.core.ui.jelly.JellyMenuItem
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.JellyProgressRing
import dev.boy.finboy.core.ui.jelly.LiquidProgress
import dev.boy.finboy.core.ui.jelly.LiquidTone
import dev.boy.finboy.core.ui.jelly.bubblePop
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyBodyContentColor
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jellyScroll
import dev.boy.finboy.core.ui.jelly.jellySlosh
import dev.boy.finboy.core.ui.jelly.rememberBubblePop
import dev.boy.finboy.core.ui.jelly.rememberJellyScrollState
import dev.boy.finboy.core.ui.jelly.posterEdgeHairline
import kotlin.math.roundToInt

@Composable
fun BrowseArtwork(
    ref: ArtworkRef?,
    aspectRatio: Float,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    widthPx: Int = 600,
    localUri: String? = null,
) {
    val ratio = aspectRatio.takeIf { it.isFinite() && it > 0f } ?: (2f / 3f)
    ArtworkFill(
        ref = ref,
        modifier = modifier.aspectRatio(ratio).then(
            if (contentDescription == null) Modifier else Modifier.semantics {
                describe = contentDescription
                role = Role.Image
            },
        ),
        widthPx = widthPx,
        localUri = localUri,
    )
}

@Composable
internal fun ArtworkFill(ref: ArtworkRef?, modifier: Modifier, widthPx: Int, localUri: String?, softFocus: Boolean = false) {
    val env = LocalBrowseArtwork.current
    val context = LocalContext.current
    val reduceMotion = LocalReduceMotion.current
    val placeholder = remember(ref?.blurHash) { BlurHash.decode(ref?.blurHash, 32, 32)?.asImageBitmap() }
    val model = remember(env.resolver, ref, widthPx, localUri, reduceMotion, softFocus) {
        val crossfadeMs = if (reduceMotion) 0 else FinboyMotion.Fast
        when {
            localUri != null -> ImageRequest.Builder(context).data(localUri)
            ref != null -> env.resolver?.request(ref, widthPx)?.newBuilder()
            else -> null
        }?.apply {
            crossfade(crossfadeMs)
            // Resolve against the request size so a matchParentSize child can start before its first draw.
            size(widthPx)
            if (softFocus) precision(Precision.EXACT)
        }?.build()
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (placeholder != null) {
            Image(placeholder, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        if (model != null) {
            val painter = rememberAsyncImagePainter(
                model = model,
                imageLoader = env.imageLoader ?: context.imageLoader,
                contentScale = ContentScale.Crop,
            )
            Image(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
internal fun ClearLogoArtwork(
    ref: ArtworkRef?,
    title: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 72.dp,
    maxLines: Int = 3,
) {
    val env = LocalBrowseArtwork.current
    val context = LocalContext.current
    // A stable request size lets Home and Detail reuse the same online and offline cache entries.
    val model = remember(env.resolver, ref) {
        ref?.let { env.resolver?.request(it, 720) }?.newBuilder()?.size(Size.ORIGINAL)?.crossfade(false)?.build()
    }
    val painter = model?.let {
        key(it) { rememberAsyncImagePainter(it, env.imageLoader ?: context.imageLoader, contentScale = ContentScale.Fit) }
    }
    val state = painter?.state
    if (painter != null && state is AsyncImagePainter.State.Success) {
        val drawable = state.result.drawable
        val ratio = (drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight)
            .takeIf { it.isFinite() && it > 0f } ?: 3f
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val width = minOf(maxWidth * 0.68f, height * ratio)
            Image(
                painter = painter,
                contentDescription = title,
                modifier = Modifier.size(width, width / ratio).semantics { heading() },
                alignment = Alignment.CenterStart,
                contentScale = ContentScale.Fit,
            )
        }
    } else {
        Text(
            text = title,
            modifier = modifier.semantics { heading() },
            color = color,
            style = style,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal val BrowseInk = Color(0xFF080511)

internal fun neutralArtworkFade(start: Float, end: Color = BrowseInk) = Brush.verticalGradient(
    start to Color.Transparent,
    (start + (1f - start) * 0.55f) to end.copy(alpha = 0.66f),
    1f to end,
)

@Composable
fun BrowseCard(
    item: MediaItem,
    aspectRatio: Float = item.cardAspectRatio(),
    width: Dp = 144.dp,
    title: String = item.name,
    subtitle: String? = null,
    progress: Float? = null,
    downloadState: ItemDownloadState = ItemDownloadState(),
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    offlineReady: Boolean = false,
    showWatched: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .width(width)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .jelly(interactionSource, depth = JellyDepth.Medium)
            .jellySlosh(2.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
    ) {
        PosterArtwork(
            item, aspectRatio, progress, downloadState,
            offlineReady = offlineReady,
            showWatched = showWatched,
        )
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                minLines = if (subtitle != null && aspectRatio <= 1f) 2 else 1,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailing?.invoke()
        }
    }
}

@Composable
internal fun PosterArtwork(
    item: MediaItem,
    aspect: Float,
    progress: Float?,
    download: ItemDownloadState,
    offlineReady: Boolean = false,
    showWatched: Boolean = false,
    modifier: Modifier = Modifier,
    hero: Boolean = false,
    widthPx: Int = if (hero) 960 else 600,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val wide = hero || aspect > 1f
    val artwork = when {
        item.isAudio -> item.primaryArtwork() ?: item.backdropArtwork()
        hero -> item.thumbArtwork()?.copy(blurHash = null)
        wide -> item.thumbArtwork()
        else -> item.primaryArtwork() ?: item.backdropArtwork()
    }
    val shape = when {
        hero -> FinboyShapes.hero
        wide -> FinboyShapes.landscapeCard
        else -> FinboyShapes.poster
    }
    Box(
        modifier.fillMaxWidth()
            .then(if (hero) Modifier else Modifier.aspectRatio(aspect))
            .posterEdgeHairline(shape)
            .clip(shape),
    ) {
        ArtworkFill(
            ref = artwork,
            modifier = Modifier.matchParentSize(),
            widthPx = widthPx,
            localUri = LocalBrowseArtwork.current.offlineCopies[item.id]?.artworkUri(wide && !item.isAudio),
        )
        if (hero) Box(Modifier.matchParentSize().background(neutralArtworkFade(0.57f, Color(0xFF05030A))))
        val transfer = download.activeTransfer
        if (offlineReady || download.completedCopy != null) {
            Box(Modifier.padding(if (hero) 12.dp else 6.dp)) { OfflineReadyBadge(compact = offlineReady) }
        } else if (transfer?.status == DownloadStatus.DOWNLOADING) {
            FinboyCardBadge(
                label = "${percent(transfer.progress)}%",
                dotColor = FinboyTheme.colors.accentTransferFill,
                modifier = Modifier.padding(if (hero) 12.dp else 6.dp),
            )
        }
        if (showWatched && item.userData.played) {
            WatchedBead(Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        overlay()
        if (progress != null && progress.isFinite()) {
            LiquidProgress(
                progress = { progress },
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(start = if (hero) 16.dp else 7.dp, end = if (hero) 84.dp else 7.dp, bottom = if (hero) 14.dp else 5.dp),
                height = if (hero) 4.dp else 2.5.dp,
                tone = LiquidTone.OnMedia,
                showBead = hero,
            )
        }
    }
}

@Composable
internal fun MediaGlassPill(label: String, modifier: Modifier = Modifier) {
    Text(
        text = label,
        modifier = modifier.background(Color(0xCC05030A), FinboyShapes.pill)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        maxLines = 1,
    )
}

@Composable
internal fun SuccessBead(modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Box(
        modifier.size(size).jellyBody(style = JellyBodyStyle.Success, glow = false),
        contentAlignment = Alignment.Center,
    ) {
        FinboyIcon(
            FinboyIconKind.CHECK,
            modifier = Modifier.size(size * 0.7f),
            tint = jellyBodyContentColor(JellyBodyStyle.Success),
        )
    }
}

@Composable
internal fun WatchedBead(modifier: Modifier = Modifier) {
    val palette = FinboyTheme.colors
    Box(
        modifier.size(25.dp)
            .jellyGlass(FinboyShapes.pill, tint = palette.hudDark, shadow = false, blurBehind = false)
            .semantics { describe = "Watched" },
        contentAlignment = Alignment.Center,
    ) {
        SuccessBead(size = 16.dp)
    }
}

@Composable
internal fun OfflineReadyBadge(compact: Boolean = false) {
    FinboyCardBadge(
        label = "Offline ready",
        dotColor = FinboyTheme.colors.accentSuccess,
        compact = compact,
        compactIcon = { SuccessBead() },
    )
}

@Composable
fun SectionHeader(title: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FinboySpacing.medium),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (onAction != null) {
            Row(
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onAction),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(actionLabel ?: "See all", color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium)
                FinboyIcon(FinboyIconKind.CHEVRON_RIGHT, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun <T> Shelf(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    onAction: (() -> Unit)? = null,
    snap: Boolean = false,
    itemContent: @Composable (T) -> Unit,
) {
    val scroll = rememberJellyScrollState()
    val list = rememberLazyListState()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionHeader(title, onAction = onAction)
        LazyRow(
            modifier = Modifier.nestedScroll(scroll.connection),
            state = list,
            flingBehavior = if (snap) rememberSnapFlingBehavior(list, SnapPosition.Start)
                else ScrollableDefaults.flingBehavior(),
            contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        ) {
            items(items, key = key) { item ->
                Box(Modifier.jellyScroll(scroll, Orientation.Horizontal)) { itemContent(item) }
            }
        }
    }
}

@Composable
internal fun Modifier.browseMatte(
    shape: Shape = FinboyShapes.pill,
    selected: Boolean = false,
): Modifier {
    val colors = MaterialTheme.colorScheme
    return background(if (selected) colors.secondaryContainer else colors.surfaceContainer, shape)
        .border(1.dp, if (selected) colors.primary.copy(alpha = 0.48f) else colors.outlineVariant.copy(alpha = 0.45f), shape)
}

@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingDot: Color? = null,
    trailingIcon: FinboyIconKind? = null,
    showCheck: Boolean = false,
    role: Role = Role.Checkbox,
    leadingContent: (@Composable (Color) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val ink = if (selected) colors.onSecondaryContainer else colors.onSurface
    val shape = FinboyShapes.pill
    val interaction = when {
        role == Role.Button -> Modifier.clickable(role = role, onClick = onClick)
        showCheck -> Modifier.toggleable(value = selected, role = role) { onClick() }
        else -> Modifier.selectable(selected = selected, role = role, onClick = onClick)
    }
    val labelStyle = if (showCheck) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(shape).then(interaction),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.browseMatte(shape, selected).padding(horizontal = if (showCheck) 8.dp else 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showCheck && selected) FinboyIcon(FinboyIconKind.CHECK, Modifier.size(12.dp), tint = ink)
            if (leadingDot != null) Box(Modifier.size(6.dp).background(leadingDot, shape))
            leadingContent?.invoke(ink)
            Text(label, style = labelStyle, color = ink, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (trailingIcon != null) FinboyIcon(trailingIcon, Modifier.size(14.dp), tint = ink)
        }
    }
}

@Composable
internal fun BrowseMenuTrigger(
    label: String,
    expanded: Boolean,
    onClick: () -> Unit,
    selected: Boolean = false,
    description: String? = null,
) {
    val target = if (expanded) 180f else 0f
    val rotation = if (jellyMotionLevel() == JellyMotionLevel.Still) null else animateFloatAsState(
        target, JellyMotion.Snap, label = "Menu chevron",
    )
    val colors = MaterialTheme.colorScheme
    val ink = if (selected) colors.onSecondaryContainer else colors.onSurface
    val shape = FinboyShapes.pill
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp, maxWidth = 220.dp)
            .clip(shape).clickable(role = Role.Button, onClick = onClick)
            .semantics {
                if (selected) this.selected = true
                if (description != null) describe = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.browseMatte(shape, selected).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelMedium,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FinboyIcon(
                FinboyIconKind.CHEVRON_DOWN,
                Modifier.size(14.dp).graphicsLayer { rotationZ = rotation?.value ?: target },
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun RouteStatusPill(pill: RoutePill, serverName: String) {
    val colors = FinboyTheme.colors
    val (label, accent) = when (pill) {
        RoutePill.DIRECT -> "Direct" to colors.routeDirect
        RoutePill.REMOTE -> "Remote" to colors.routeRemote
        RoutePill.OFFLINE -> "Offline" to colors.routeOffline
    }
    FinboyStatusPill(if (serverName.isBlank()) label else "$label · $serverName", accent)
}

private fun percent(progress: Float): Int = (progress.coerceIn(0f, 1f) * 100).roundToInt()

@Composable
fun DownloadStateButton(
    state: ItemDownloadState,
    onDownload: () -> Unit,
    onLongPressDownload: () -> Unit,
    onAction: (downloadId: String, action: DownloadAction) -> Unit,
    compact: Boolean = false,
    contentDescription: String? = null,
    allowNewDownload: Boolean = true,
) {
    val transfer = state.activeTransfer
    val copy = state.completedCopy
    val enabled = allowNewDownload || transfer != null || copy != null
    var expanded by remember(transfer?.downloadId, transfer?.status, copy?.downloadId) { mutableStateOf(false) }
    val label = when (transfer?.status) {
        DownloadStatus.QUEUED -> "Queued"
        DownloadStatus.DOWNLOADING -> "${percent(transfer.progress)}%"
        DownloadStatus.PAUSED -> "Paused"
        DownloadStatus.FAILED -> "Retry"
        else -> if (copy == null) "Download" else "Downloaded · ${formatBytes(copy.onDiskBytes)}"
    }
    val progress = transfer?.takeIf { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.PAUSED }?.progress
    val haptics = LocalHapticFeedback.current
    val click = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when {
            transfer == null && copy == null -> onDownload()
            transfer?.status == DownloadStatus.FAILED -> onAction(transfer.downloadId, DownloadAction.RETRY)
            else -> expanded = true
        }
    }
    Box {
        TransferGel(
            enabled = enabled,
            completed = copy != null && transfer == null,
            progress = progress,
            label = label.takeIf { !compact || transfer != null },
            compact = compact,
            onClick = click,
            onLongClick = if (allowNewDownload) ({
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPressDownload()
            }) else null,
            onLongClickLabel = "Choose download quality",
            modifier = Modifier.semantics {
                if (contentDescription != null || compact) describe = contentDescription ?: label
                if (transfer != null || copy != null) stateDescription = label
            },
        )
        JellyMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            fun act(downloadId: String, action: DownloadAction) {
                expanded = false
                onAction(downloadId, action)
            }
            if (transfer != null) {
                when (transfer.status) {
                    DownloadStatus.PAUSED -> JellyMenuItem(
                        text = { Text("Resume") },
                        onClick = { act(transfer.downloadId, DownloadAction.RESUME) },
                    )
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> JellyMenuItem(
                        text = { Text("Pause") },
                        onClick = { act(transfer.downloadId, DownloadAction.PAUSE) },
                    )
                    else -> Unit
                }
                JellyMenuItem(text = { Text("Cancel") }, onClick = { act(transfer.downloadId, DownloadAction.CANCEL) })
            }
            if (copy != null) {
                JellyMenuItem(
                    text = { Text("Delete downloaded copy") },
                    onClick = { act(copy.downloadId, DownloadAction.DELETE) },
                )
                if (transfer == null && allowNewDownload) {
                    JellyMenuItem(
                        text = { Text("Change quality") },
                        onClick = {
                            expanded = false
                            onLongPressDownload()
                        },
                    )
                }
            }
        }
    }
}

/**
 * Shared visual for browse transfers. Home opens its menu on tap; detail can pause or resume
 * directly, so each caller supplies its own actions and descriptions.
 */
@Composable
internal fun TransferGel(
    enabled: Boolean,
    completed: Boolean,
    progress: Float?,
    label: String?,
    compact: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    onLongClickLabel: String?,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    actionIcon: FinboyIconKind = FinboyIconKind.DOWNLOADS,
    height: Dp = 48.dp,
) {
    val source = remember { MutableInteractionSource() }
    val pop = rememberActivationPop(completed)
    val scheme = MaterialTheme.colorScheme
    val palette = FinboyTheme.colors
    val ink = if (enabled) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.65f)
    val treatment = if (enabled) Modifier.browseMatte()
        else Modifier.background(scheme.surfaceContainerLow, FinboyShapes.pill)
    Row(
        modifier.sizeIn(minWidth = 48.dp, minHeight = height)
            .jelly(source, enabled, JellyDepth.Medium, round = label == null)
            .jellySlosh(if (enabled) 2.dp else 0.dp)
            .bubblePop(pop)
            .then(treatment)
            .clip(FinboyShapes.pill)
            .combinedClickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onClickLabel = onClickLabel,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
            .padding(horizontal = if (label == null) 8.dp else 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (progress != null) {
                JellyProgressRing({ progress }, size = 28.dp, strokeWidth = 2.dp, tone = LiquidTone.Transfer)
            }
            if (completed) {
                SuccessBead(size = 25.dp)
            } else {
                FinboyIcon(actionIcon, Modifier.size(if (progress != null) 14.dp else 19.dp), tint = ink)
            }
        }
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (progress != null) palette.accentTransfer else ink,
                modifier = Modifier.widthIn(max = if (compact) 100.dp else 222.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun rememberActivationPop(active: Boolean): BubblePopState {
    val pop = rememberBubblePop()
    var previous by remember { mutableStateOf(active) }
    LaunchedEffect(active) {
        if (!previous && active) pop.fire()
        previous = active
    }
    return pop
}

@Composable
fun EmptyState(
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: FinboyIconKind? = null,
    mood: FinMood = if (icon == FinboyIconKind.CLOUD_OFF) FinMood.Droop else FinMood.Float,
) {
    FinboyEmptyState(
        title = title,
        message = message,
        icon = icon,
        actionLabel = actionLabel,
        onAction = onAction,
        mood = mood,
    )
}
