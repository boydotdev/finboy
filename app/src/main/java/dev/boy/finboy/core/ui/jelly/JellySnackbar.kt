package dev.boy.finboy.core.ui.jelly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing

/**
 * Glass content for a Material SnackbarHost. The host owns lifetime, animation and its
 * accessibility live region. The controls call the original [data]. Supply a localized
 * [dismissContentDescription] when the host uses translated strings.
 */
@Composable
fun JellySnackbar(
    data: SnackbarData,
    modifier: Modifier = Modifier,
    dismissContentDescription: String = "Dismiss",
) {
    JellySnackbar(
        message = data.visuals.message,
        modifier = modifier,
        actionLabel = data.visuals.actionLabel,
        onAction = data::performAction,
        dismissContentDescription = dismissContentDescription,
        onDismiss = if (data.visuals.withDismissAction) data::dismiss else null,
        blurBehind = true,
    )
}

/** Glass snackbar for a persistent notice whose visibility is controlled by the caller. */
@Composable
internal fun JellySnackbar(message: String, actionLabel: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    JellySnackbar(message, modifier, actionLabel, onAction, "Dismiss", onDismiss = null, blurBehind = false)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JellySnackbar(
    message: String,
    modifier: Modifier,
    actionLabel: String?,
    onAction: () -> Unit,
    dismissContentDescription: String,
    onDismiss: (() -> Unit)?,
    blurBehind: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val hasControls = actionLabel != null || onDismiss != null
    val stacked = hasControls && LocalDensity.current.fontScale >= 1.5f
    val verticalPadding = when {
        stacked -> FinboySpacing.sm
        hasControls -> FinboySpacing.xs
        else -> FinboySpacing.medium
    }
    FlowRow(
        modifier
            .fillMaxWidth()
            .jellyGlass(
                if (stacked) FinboyShapes.card else FinboyShapes.pill,
                JellyGlassTone.Dense,
                tint = Color.Unspecified,
                blurBehind = blurBehind,
            )
            .padding(
                start = FinboySpacing.large,
                end = if (hasControls) FinboySpacing.small else FinboySpacing.large,
                top = verticalPadding,
                bottom = verticalPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            modifier = if (stacked) Modifier.fillMaxWidth() else Modifier.weight(1f),
            color = colors.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
        actionLabel?.let { label ->
            JellyButton(label, onAction, style = JellyButtonStyle.Ghost, compact = true)
        }
        if (onDismiss != null) {
            JellyIconButton(
                icon = FinboyIconKind.CLOSE,
                contentDescription = dismissContentDescription,
                onClick = onDismiss,
                style = JellyIconButtonStyle.Ghost,
                visualSize = 34.dp,
                iconSize = 18.dp,
                contentColor = colors.onSurfaceVariant,
            )
        }
    }
}
