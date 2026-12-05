package dev.boy.finboy.requests

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyMetaPill
import dev.boy.finboy.core.ui.FinboyMotion
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.posterEdgeHairline
import dev.boy.finboy.core.ui.tabular
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RequestTitleHeader(detail: RequestMediaDetail) {
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    val loader = LocalRequestImageLoader.current
    val reduceMotion = LocalReduceMotion.current
    var backdropLoaded by remember(detail.backdropUrl, loader) { mutableStateOf(false) }
    val hasBackdrop = backdropLoaded && detail.backdropUrl != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (reduceMotion) Modifier else Modifier.animateContentSize(FinboyMotion.ExpandSpring)),
    ) {
        if (detail.posterUrl != null || detail.backdropUrl != null) {
            val heroShape = FinboyShapes.card
            Box(
                modifier = Modifier
                    .padding(horizontal = FinboySpacing.medium)
                    .testTag("request-detail-artwork")
                    .fillMaxWidth()
                    .then(
                        when {
                            hasBackdrop -> Modifier.aspectRatio(2.2f).posterEdgeHairline(heroShape).clip(heroShape)
                                .background(colors.surfaceContainerHigh)
                            detail.posterUrl == null -> Modifier.heightIn(min = 1.dp)
                            else -> Modifier
                        },
                    ),
            ) {
                if (detail.backdropUrl != null) {
                    RequestArtwork(
                        url = detail.backdropUrl,
                        modifier = Modifier.matchParentSize(),
                        onState = { backdropLoaded = it is AsyncImagePainter.State.Success },
                    )
                }
                if (detail.posterUrl != null) {
                    RequestPoster(
                        type = detail.mediaType,
                        url = detail.posterUrl,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(if (hasBackdrop) FinboySpacing.sm else 0.dp)
                            .size(64.dp, 96.dp),
                    )
                }
                RequestPosterAvailabilityBadge(
                    availability = detail.availability,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(if (hasBackdrop) FinboySpacing.sm else 0.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.small),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            Text(
                text = detail.title,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            val metadata = buildList {
                add(if (detail.mediaType == RequestMediaType.MOVIE) "Movie" else "Series")
                detail.year?.let(::add)
                detail.runtimeMinutes?.takeIf { it > 0 }?.let { add(formatRuntime(it)) }
                if (detail.mediaType == RequestMediaType.TV) {
                    val count = detail.seasons.count { it.seasonNumber > 0 }
                    if (count > 0) add(if (count == 1) "1 season" else "$count seasons")
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = metadata.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = colors.onSurfaceVariant,
                )
                detail.rating?.takeIf { it > 0 }?.let { score ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    ) {
                        FinboyIcon(
                            kind = FinboyIconKind.STAR,
                            contentDescription = "Rating",
                            tint = extended.accentTransfer,
                            filled = true,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "${formatRating(score)} / 10",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = colors.onSurface,
                        )
                    }
                }
            }
            if (detail.genres.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                ) {
                    detail.genres.forEach { genre ->
                        FinboyMetaPill(genre, wrap = true)
                    }
                }
            }
            if (!detail.overview.isNullOrBlank()) {
                Text(
                    text = detail.overview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

internal fun formatRating(rating: Double): String = String.format(Locale.US, "%.1f", rating)

internal fun formatRuntime(minutes: Int): String {
    val hours = minutes / 60
    val remainder = minutes % 60
    return when {
        hours == 0 -> "${minutes}m"
        remainder == 0 -> "${hours}h"
        else -> "${hours}h ${remainder}m"
    }
}
