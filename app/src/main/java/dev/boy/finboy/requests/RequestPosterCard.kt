package dev.boy.finboy.requests

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import dev.boy.finboy.core.ui.DarkColors
import dev.boy.finboy.core.ui.DarkExtendedColors
import dev.boy.finboy.core.ui.FinboyCardBadge
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyMotion
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyShimmerBox
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.JellySignalDot
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.posterEdgeHairline
import dev.boy.finboy.core.ui.tabular
import java.util.Locale
import kotlinx.coroutines.delay

internal val RequestCatalogItem.catalogKey: String get() = "${mediaType.name}:$tmdbId"

@Composable
internal fun RequestPosterCard(
    item: RequestCatalogItem,
    offline: Boolean,
    onOpen: (Int, RequestMediaType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .jelly(interactionSource, enabled = !offline, depth = JellyDepth.Medium)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = !offline,
                role = Role.Button,
                onClickLabel = "View ${item.title}",
            ) {
                onOpen(item.tmdbId, item.mediaType)
            }
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
    ) {
        Box(Modifier.fillMaxWidth()) {
            RequestPoster(
                type = item.mediaType,
                url = item.posterUrl,
                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
            )
            RequestPosterAvailabilityBadge(
                availability = item.availability,
                modifier = Modifier.align(Alignment.TopStart).padding(FinboySpacing.small),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (LocalDensity.current.fontScale >= 1.5f) 3 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            val hasYear = !item.year.isNullOrBlank()
            val rating = item.rating?.takeIf { it > 0.0 }
            if (hasYear || rating != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasYear) {
                        Text(
                            text = item.year,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (hasYear && rating != null) {
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (rating != null) {
                        FinboyIcon(
                            kind = FinboyIconKind.STAR,
                            contentDescription = "Rating",
                            modifier = Modifier.size(12.dp),
                            tint = FinboyTheme.colors.accentTransfer,
                            filled = true,
                        )
                        Text(
                            text = remember(rating) { String.format(Locale.getDefault(), "%.1f", rating) },
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun RequestPosterAvailabilityBadge(
    availability: MediaAvailability,
    modifier: Modifier = Modifier,
) {
    // Artwork pills always use dark glass, so their signals use the Abyss palette in both themes.
    val (caption, dot) = when (availability) {
        MediaAvailability.AVAILABLE -> "Available" to DarkExtendedColors.accentSuccess
        MediaAvailability.PARTIALLY_AVAILABLE -> "Partial" to DarkExtendedColors.accentInfo
        MediaAvailability.PROCESSING -> "Processing" to DarkExtendedColors.accentInfo
        MediaAvailability.PENDING -> "Pending" to DarkExtendedColors.accentTransferFill
        MediaAvailability.BLACKLISTED -> "Blocked" to DarkColors.error
        MediaAvailability.UNKNOWN, MediaAvailability.DELETED -> return
    }
    FinboyCardBadge(
        label = caption,
        dotColor = dot,
        modifier = modifier,
        semanticDescription = availability.label,
        glowingDot = false,
        compactIcon = {
            if (availability == MediaAvailability.AVAILABLE) {
                FinboyIcon(
                    kind = FinboyIconKind.CHECK,
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .background(DarkExtendedColors.accentSuccessContainer, FinboyShapes.pill)
                        .padding(FinboySpacing.xxs),
                    tint = DarkExtendedColors.onAccentSuccessContainer,
                )
            } else {
                JellySignalDot(dot)
            }
        },
    )
}

@Composable
internal fun RequestPoster(
    type: RequestMediaType,
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = FinboyShapes.poster,
) {
    val loader = LocalRequestImageLoader.current
    val offline = LocalRequestsOffline.current
    val reduceMotion = LocalReduceMotion.current
    val loaded = remember(url, loader, offline, reduceMotion) { mutableStateOf(false) }
    var crossfaded by remember(loaded) { mutableStateOf(false) }
    LaunchedEffect(loaded, loaded.value) {
        if (loaded.value && !reduceMotion) delay(FinboyMotion.Fast.toLong())
        crossfaded = loaded.value
    }
    Box(modifier.posterEdgeHairline(shape).clip(shape), contentAlignment = Alignment.Center) {
        if (!loaded.value || !crossfaded) BoxWithConstraints(
            Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            FinboyIcon(
                kind = if (type == RequestMediaType.MOVIE) FinboyIconKind.MOVIE else FinboyIconKind.TV,
                contentDescription = null,
                modifier = Modifier.size((maxWidth * 0.25f).coerceAtMost(32.dp)),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RequestArtwork(url, Modifier.matchParentSize()) { loaded.value = it is AsyncImagePainter.State.Success }
    }
}

@Composable
internal fun RequestPosterSkeleton(modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
        FinboyShimmerBox(Modifier.fillMaxWidth().aspectRatio(2f / 3f), FinboyShapes.poster)
        FinboyShimmerBox(Modifier.fillMaxWidth(0.72f).height(14.dp), FinboyShapes.pill)
        FinboyShimmerBox(Modifier.fillMaxWidth(0.43f).height(10.dp), FinboyShapes.pill)
    }
}

internal val MediaAvailability.label: String get() = when (this) {
    MediaAvailability.AVAILABLE -> "Available"
    MediaAvailability.PARTIALLY_AVAILABLE -> "Partially available"
    MediaAvailability.PROCESSING -> "Processing"
    MediaAvailability.PENDING -> "Awaiting approval"
    MediaAvailability.BLACKLISTED -> "Blocked by server"
    MediaAvailability.DELETED -> "Removed"
    MediaAvailability.UNKNOWN -> "Availability unknown"
}
