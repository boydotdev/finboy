package dev.boy.finboy.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyOptionRow
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeasonSelectionHeader(
    action: RequestAction.Seasons,
    selected: Set<Int>,
    enabled: Boolean,
    callbacks: RequestDetailSheetActions,
) {
    val regular = action.regularSelection
    val full = selected.isNotEmpty() && (selected.containsAll(regular) || selected.size == action.maxCount)
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = FinboySpacing.medium),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Seasons",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (regular.isNotEmpty() || full) {
            JellyButton(
                label = when {
                    full -> "Clear selection"
                    action.maxCount != null && regular.size < action.eligible.count { it > 0 } ->
                        "Select first ${regular.size}"
                    else -> "Select all"
                },
                onClick = if (full) callbacks.onClearSeasons else callbacks.onSelectAllSeasons,
                enabled = enabled,
                style = JellyButtonStyle.Ghost,
                compact = true,
            )
        }
    }
}

@Composable
internal fun SeasonOptionContent(
    season: RequestSeasonOption,
    selected: Boolean,
    selectable: Boolean,
    enabled: Boolean,
    title: String,
    onToggle: (Int) -> Unit,
) {
    val details = listOfNotNull(
        season.year,
        season.episodeCount.takeIf { it > 0 }?.let { if (it == 1) "1 episode" else "$it episodes" },
    ).joinToString(" · ").ifEmpty { null }
    val badge: (@Composable () -> Unit)? = when {
        season.availability == MediaAvailability.AVAILABLE -> ({
            val extended = FinboyTheme.colors
            FinboyStatusPill(
                label = "Available",
                accentColor = extended.accentSuccess,
                containerColor = extended.accentSuccessContainer,
                contentColor = extended.onAccentSuccessContainer,
                icon = FinboyIconKind.CHECK_CIRCLE,
            )
        })
        season.availability == MediaAvailability.PROCESSING -> ({
            val extended = FinboyTheme.colors
            FinboyStatusPill(
                label = "Processing",
                accentColor = extended.accentInfo,
                containerColor = extended.accentInfoContainer,
                contentColor = extended.onAccentInfoContainer,
            )
        })
        season.availability == MediaAvailability.BLACKLISTED -> ({
            val colors = MaterialTheme.colorScheme
            FinboyStatusPill(
                label = season.availability.label,
                accentColor = colors.error,
                containerColor = colors.errorContainer,
                contentColor = colors.onErrorContainer,
                icon = FinboyIconKind.INFO,
            )
        })
        season.alreadyRequested || season.availability == MediaAvailability.PENDING -> ({
            val extended = FinboyTheme.colors
            FinboyStatusPill(
                label = "Requested",
                accentColor = extended.accentTransfer,
                containerColor = extended.accentTransferContainer,
                contentColor = extended.onAccentTransferContainer,
            )
        })
        season.availability == MediaAvailability.PARTIALLY_AVAILABLE -> ({
            val extended = FinboyTheme.colors
            FinboyStatusPill(
                label = "Partially available",
                accentColor = extended.accentInfo,
                containerColor = extended.accentInfoContainer,
                contentColor = extended.onAccentInfoContainer,
            )
        })
        else -> null
    }
    FinboyOptionRow(
        title = season.name,
        detail = details,
        badge = badge,
        selected = selected,
        enabled = enabled,
        interactive = selectable,
        role = Role.Checkbox,
        onClick = { onToggle(season.seasonNumber) },
        modifier = Modifier
            .padding(horizontal = FinboySpacing.medium)
            .then(
                if (selectable) Modifier.semantics { contentDescription = "${season.name} of $title" }
                else Modifier,
            ),
    )
}
