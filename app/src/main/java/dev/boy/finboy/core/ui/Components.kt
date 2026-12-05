package dev.boy.finboy.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyGlassTone
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyLoader
import dev.boy.finboy.core.ui.jelly.JellySelectionBead
import dev.boy.finboy.core.ui.jelly.LiquidStorageBar
import dev.boy.finboy.core.ui.jelly.LocalJellyShellStrip
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.jellyGlowRing
import dev.boy.finboy.core.ui.jelly.jellySurfaceCard
import dev.boy.finboy.core.ui.jelly.storageOtherColors
import java.util.Locale

@Composable
fun RouteBadge(
    label: String,
    offline: Boolean = false,
    direct: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val extended = FinboyTheme.colors
    val accent = when {
        offline -> extended.accentTransferFill
        direct -> extended.routeDirect
        else -> extended.routeRemote
    }
    val colors = MaterialTheme.colorScheme
    val tint = if (offline) extended.routeOfflineContainer else Color.Unspecified
    Row(
        modifier = modifier
            .jellyGlass(FinboyShapes.pill, tint = tint, shadow = false, blurBehind = false)
            .padding(horizontal = FinboySpacing.sm, vertical = FinboySpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
    ) {
        JellySignalDot(accent)
        Text(
            text = label,
            color = if (offline) extended.onRouteOfflineContainer else colors.onSurface,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StorageBar(
    finboyBytes: Long,
    otherBytes: Long,
    totalBytes: Long,
    modifier: Modifier = Modifier,
    showLegend: Boolean = false,
) {
    val safeFinboy = finboyBytes.coerceAtLeast(0L)
    val safeOther = otherBytes.coerceAtLeast(0L)
    val safeTotal = totalBytes.coerceAtLeast(0L)
    val safeFree = (safeTotal - safeFinboy).coerceAtLeast(0L)
        .let { (it - safeOther).coerceAtLeast(0L) }
    val colors = FinboyTheme.colors

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
        Box(
            Modifier.clearAndSetSemantics {
                contentDescription =
                    "Finboy $safeFinboy bytes, other apps $safeOther bytes, total $safeTotal bytes"
            },
        ) {
            LiquidStorageBar(safeFinboy, safeOther, safeTotal.coerceAtLeast(1L))
        }
        if (showLegend) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.medium),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                StorageLegendDot(colors.liquidMid, "Finboy ${formatStorageBytes(safeFinboy)}")
                StorageLegendDot(storageOtherColors(colors).mid, "Other ${formatStorageBytes(safeOther)}")
                StorageLegendDot(colors.liquidTube, "Free ${formatStorageBytes(safeFree)}", outlined = true)
            }
        }
    }
}

@Composable
private fun StorageLegendDot(color: Color, label: String, outlined: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
    ) {
        val dotMod = Modifier
            .size(FinboySpacing.small)
            .clip(FinboyShapes.pill)
            .background(color)
            .let { if (outlined) it.border(1.dp, MaterialTheme.colorScheme.outlineVariant, FinboyShapes.pill) else it }
        Box(dotMod)
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun formatStorageBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kb = 1_000.0
    val mb = kb * 1_000.0
    val gb = mb * 1_000.0
    val tb = gb * 1_000.0
    return when {
        safe >= tb -> String.format(Locale.US, "%.1f TB", safe / tb)
        safe >= gb -> String.format(Locale.US, "%.1f GB", safe / gb)
        safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
        safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
        else -> "$safe B"
    }
}

@Composable
fun ErrorState(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onRetry: () -> Unit = {},
    compact: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val shape = if (compact) FinboyShapes.small else FinboyShapes.card
    val showAction = actionLabel != null
    val largeFont = LocalDensity.current.fontScale >= 1.5f
    val inlineAction = compact && !largeFont && showAction
    Column(
        modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .jellyGlass(
                shape,
                tone = JellyGlassTone.Dense,
                tint = colors.errorContainer,
                shadow = !compact,
                blurBehind = false,
            )
            .padding(
                horizontal = if (compact) FinboySpacing.sm else FinboySpacing.medium,
                vertical = if (compact) FinboySpacing.xs else FinboySpacing.sm,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) FinboySpacing.small else FinboySpacing.sm),
        ) {
            if (compact) {
                FinboyIcon(
                    kind = FinboyIconKind.INFO,
                    modifier = Modifier.size(16.dp),
                    tint = colors.onErrorContainer,
                )
            } else {
                Fin(mood = FinMood.Droop, size = 64.dp)
            }
            Column(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                Text(
                    text = message,
                    color = colors.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    modifier = if (compact) Modifier.padding(vertical = FinboySpacing.xs) else Modifier,
                )
                if (actionLabel != null && !inlineAction) {
                    ErrorRetryButton(actionLabel, onRetry, compact)
                }
            }
            if (inlineAction) {
                ErrorRetryButton(requireNotNull(actionLabel), onRetry, compact = true)
            }
        }
    }
}

@Composable
private fun ErrorRetryButton(label: String, onClick: () -> Unit, compact: Boolean) {
    JellyButton(
        label = label,
        onClick = onClick,
        style = if (compact) JellyButtonStyle.Ghost else JellyButtonStyle.Tonal,
        contentColor = if (compact) MaterialTheme.colorScheme.onErrorContainer else Color.Unspecified,
        compact = compact,
    )
}

@Composable
fun LoadingState(
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
    ) {
        JellyLoader()
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Quiet translucent content surface with a violet hairline and soft press feedback. */
@Composable
fun FinboySurfaceCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.80f),
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    shape: Shape = FinboyShapes.card,
    contentPadding: PaddingValues = PaddingValues(FinboySpacing.medium),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interactive = if (onClick != null) {
        val source = remember { MutableInteractionSource() }
        Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .jelly(source, depth = JellyDepth.Soft)
            .clip(shape)
            .clickable(source, ripple(), onClick = onClick)
    } else Modifier.clip(shape)
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Column(
            modifier.then(interactive).jellySurfaceCard(shape, containerColor, borderColor).padding(contentPadding),
            content = content,
        )
    }
}

/** Unified semantic pill for route, media request, download, and update statuses. */
@Composable
fun FinboyStatusPill(
    label: String,
    accentColor: Color,
    containerColor: Color = accentColor.copy(alpha = 0.14f),
    icon: FinboyIconKind? = null,
    modifier: Modifier = Modifier,
    contentColor: Color = accentColor,
    showIndicator: Boolean = true,
    tabular: Boolean = false,
    wrap: Boolean = false,
) {
    val textStyle = if (tabular) MaterialTheme.typography.labelSmall.tabular() else MaterialTheme.typography.labelSmall
    Surface(
        modifier = modifier,
        shape = FinboyShapes.pill,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(
            1.dp,
            Brush.verticalGradient(listOf(accentColor.copy(alpha = 0.38f), accentColor.copy(alpha = 0.18f))),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = FinboySpacing.sm, vertical = FinboySpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            if (icon != null) {
                FinboyIcon(
                    kind = icon,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = contentColor,
                )
            } else if (showIndicator) {
                JellySignalDot(accentColor)
            }
            Text(
                text = label,
                style = textStyle,
                maxLines = if (wrap) 2 else 1,
                softWrap = wrap,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Neutral metadata pill (file size, codec, policy) sharing one surface language. */
@Composable
fun FinboyMetaPill(
    label: String,
    modifier: Modifier = Modifier,
    tabular: Boolean = false,
    wrap: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = FinboyShapes.pill,
        color = colors.primary.copy(alpha = 0.10f),
        contentColor = colors.onSurfaceVariant,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = FinboySpacing.sm, vertical = FinboySpacing.xs),
            style = if (tabular) MaterialTheme.typography.labelMedium.tabular() else MaterialTheme.typography.labelMedium,
            maxLines = if (wrap) Int.MAX_VALUE else 1,
            softWrap = wrap,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Frosted glass overlay badge for poster and artwork cards, auto-collapsing to an icon when narrow. */
@Composable
fun FinboyCardBadge(
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    semanticDescription: String = label,
    glowingDot: Boolean = false,
    compactIcon: @Composable () -> Unit = { Box(Modifier.size(7.dp).background(dotColor, FinboyShapes.pill)) },
) {
    val style = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val fitsLabel = !compact && with(LocalDensity.current) {
            val textWidth = measurer.measure(label, style, softWrap = false).size.width
            // Two 8dp insets, the 7dp dot and its 6dp gap.
            textWidth + 29.dp.roundToPx() <= constraints.maxWidth
        }
        val palette = FinboyTheme.colors
        Box(
            Modifier.jellyGlass(FinboyShapes.pill, tint = palette.hudDark, shadow = false, blurBehind = false),
        ) {
            if (fitsLabel) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = FinboySpacing.small, vertical = FinboySpacing.xs)
                        .semantics(mergeDescendants = true) {
                            if (semanticDescription != label) contentDescription = semanticDescription
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                ) {
                    if (glowingDot) {
                        Box(Modifier.size(7.dp), contentAlignment = Alignment.Center) {
                            JellySignalDot(dotColor, Modifier.requiredSize(14.dp))
                        }
                    } else {
                        Box(Modifier.size(7.dp).background(dotColor, FinboyShapes.pill))
                    }
                    Text(label, style = style, color = palette.onScrim, softWrap = false, maxLines = 1)
                }
            } else {
                Box(
                    Modifier.size(28.dp).semantics { contentDescription = semanticDescription },
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalContentColor provides palette.onScrim, content = compactIcon)
                }
            }
        }
    }
}

/** Compact glass strip with a tinted leading glyph and actions that reflow at large font scales. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinboyStripBanner(
    title: String,
    accentColor: Color,
    icon: FinboyIconKind,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    actionLabel: String? = null,
    actionContentDescription: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    secondaryActionContentDescription: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    dismissContentDescription: String = "Dismiss",
    tabularSupporting: Boolean = false,
    politeLiveRegion: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val largeFont = LocalDensity.current.fontScale >= 1.5f
    val hasPrimary = actionLabel != null && onAction != null
    val hasSecondary = secondaryActionLabel != null && onSecondaryAction != null
    val hasActions = hasPrimary || hasSecondary
    val hasTrailing = hasActions || onDismiss != null
    val supportingStyle = MaterialTheme.typography.bodySmall.let { if (tabularSupporting) it.tabular() else it }
    val textContent: @Composable (Modifier) -> Unit = { textModifier ->
        Column(textModifier, verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            if (!supporting.isNullOrBlank()) {
                Text(supporting, style = supportingStyle, color = colors.onSurfaceVariant)
            }
        }
    }
    val actions: @Composable () -> Unit = {
        if (actionLabel != null && onAction != null) {
            JellyButton(
                label = actionLabel,
                onClick = onAction,
                style = JellyButtonStyle.Tonal,
                compact = true,
                singleLine = true,
                contentDescription = actionContentDescription,
            )
        }
        if (secondaryActionLabel != null && onSecondaryAction != null) {
            JellyButton(
                label = secondaryActionLabel,
                onClick = onSecondaryAction,
                style = JellyButtonStyle.Ghost,
                contentColor = colors.onSurfaceVariant,
                compact = true,
                singleLine = true,
                contentDescription = secondaryActionContentDescription,
            )
        }
    }
    val shape = RoundedCornerShape(22.dp)
    val shellHosted = LocalJellyShellStrip.current
    Column(
        modifier
            .fillMaxWidth()
            .then(if (politeLiveRegion) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
            .jellyGlass(
                shape,
                tone = if (shellHosted) JellyGlassTone.Dense else JellyGlassTone.Floating,
                tint = Color.Unspecified,
                blurBehind = shellHosted,
            )
            .padding(
                start = FinboySpacing.sm,
                top = if (largeFont || !hasTrailing) FinboySpacing.small else FinboySpacing.xs,
                end = if (hasTrailing) FinboySpacing.xs else FinboySpacing.sm,
                bottom = if (hasTrailing) FinboySpacing.xs else FinboySpacing.small,
            ),
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = if (largeFont) Alignment.Top else Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            JellyGlyphBubble(icon, accentColor, size = 30.dp, glyphSize = 16.dp)
            textContent(Modifier.weight(1f).padding(vertical = FinboySpacing.xs))
            if (!largeFont && hasActions) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) { actions() }
            }
            if (onDismiss != null) {
                JellyDismissButton(onDismiss, dismissContentDescription, colors.onSurfaceVariant)
            }
        }
        if (largeFont && hasActions) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(start = 38.dp, end = FinboySpacing.small),
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) { actions() }
        }
    }
}

@Composable
private fun JellyDismissButton(onClick: () -> Unit, description: String, ink: Color) {
    JellyIconButton(
        icon = FinboyIconKind.CLOSE,
        contentDescription = description,
        onClick = onClick,
        style = JellyIconButtonStyle.Ghost,
        visualSize = 34.dp,
        iconSize = 18.dp,
        contentColor = ink,
    )
}

/** Unified sleek banner for Offline mode, HEVC tips, and Update prompts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinboyBanner(
    title: String,
    message: String,
    accentColor: Color,
    containerColor: Color = accentColor.copy(alpha = 0.14f),
    icon: FinboyIconKind? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    actionContentColor: Color = MaterialTheme.colorScheme.onPrimary,
    actionContentDescription: String? = null,
    secondaryActionContentDescription: String? = null,
    dismissContentDescription: String = "Dismiss",
    footer: (@Composable () -> Unit)? = null,
) {
    val hasPrimary = actionLabel != null && onAction != null
    val hasSecondary = secondaryActionLabel != null && onSecondaryAction != null
    val messageColor = contentColor.copy(alpha = 0.86f)
    val colors = MaterialTheme.colorScheme
    val largeFont = LocalDensity.current.fontScale >= 1.5f
    val tint = containerColor.compositeOver(FinboyTheme.colors.glassFill)
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .jellyGlass(FinboyShapes.card, JellyGlassTone.Dense, tint = tint, blurBehind = false)
                .padding(
                    horizontal = FinboySpacing.medium,
                    vertical = if (compact) FinboySpacing.sm else FinboySpacing.medium,
                ),
            verticalArrangement = Arrangement.spacedBy(if (compact) FinboySpacing.small else FinboySpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            ) {
                if (icon != null) {
                    JellyGlyphBubble(icon, accentColor, size = if (compact) 30.dp else 36.dp)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentColor,
                    )
                    if (!largeFont && message.isNotBlank()) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = messageColor,
                        )
                    }
                }
                if (onDismiss != null) {
                    JellyDismissButton(onDismiss, dismissContentDescription, messageColor)
                }
            }
            if (largeFont && message.isNotBlank()) {
                Text(message, color = messageColor, style = MaterialTheme.typography.bodySmall)
            }
            footer?.invoke()
            if (hasPrimary || hasSecondary) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                ) {
                    if (hasPrimary) {
                        JellyButton(
                            label = requireNotNull(actionLabel),
                            onClick = requireNotNull(onAction),
                            contentColor = if (actionContentColor != colors.onPrimary) actionContentColor else Color.Unspecified,
                            contentDescription = actionContentDescription,
                        )
                    }
                    if (hasSecondary) {
                        JellyButton(
                            label = requireNotNull(secondaryActionLabel),
                            onClick = requireNotNull(onSecondaryAction),
                            style = JellyButtonStyle.Ghost,
                            contentColor = contentColor,
                            contentDescription = secondaryActionContentDescription,
                        )
                    }
                }
            }
        }
    }
}

/** Empty state led by Fin, with an optional emblem bubble and primary action. */
@Composable
fun FinboyEmptyState(
    title: String,
    message: String,
    icon: FinboyIconKind? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    mood: FinMood = FinMood.Float,
) {
    FinboySurfaceCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(FinboySpacing.large),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        ) {
            Box(Modifier.size(width = 132.dp, height = 104.dp), contentAlignment = Alignment.Center) {
                Fin(mood = mood, size = 104.dp)
                if (icon != null) {
                    JellyGlyphBubble(
                        icon,
                        MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 12.dp),
                        size = 34.dp,
                        glyphSize = 17.dp,
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                Text(
                    text = title,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (actionLabel != null && onAction != null) {
                JellyButton(label = actionLabel, onClick = onAction)
            }
        }
    }
}

/** Clean Settings/navigation row aligned to the shared horizontal grid. */
@Composable
fun FinboyPreferenceRow(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    icon: FinboyIconKind? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = FinboySpacing.medium,
        vertical = FinboySpacing.sm,
    ),
) {
    val largeFont = LocalDensity.current.fontScale >= 1.5f
    val interactiveMod = if (onClick != null) {
        val source = remember { MutableInteractionSource() }
        modifier
            .fillMaxWidth()
            .jelly(source, depth = JellyDepth.Soft)
            .clickable(source, ripple(), onClick = onClick)
            .semantics(mergeDescendants = true) {}
    } else {
        modifier.fillMaxWidth()
    }
    Row(
        modifier = interactiveMod
            .heightIn(min = 52.dp)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
    ) {
        if (icon != null) {
            JellyGlyphBubble(icon, MaterialTheme.colorScheme.primary)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (largeFont && trailing == null && value != null) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                if (!largeFont && value != null) {
                    Text(
                        text = value,
                        modifier = Modifier.widthIn(max = 140.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onClick != null) {
                    FinboyIcon(
                        kind = FinboyIconKind.CHEVRON_RIGHT,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    )
                }
            }
        }
    }
}

/** Unified selectable option row for quality, audio, subtitle, speed, season, and settings pickers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinboyOptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    supporting: String? = null,
    enabled: Boolean = true,
    showUnselectedRing: Boolean = true,
    badge: (@Composable () -> Unit)? = null,
    role: Role = Role.RadioButton,
    interactive: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val titleColor = when {
        !interactive -> colors.onSurface
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.64f)
        selected -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    val detailColor = if (interactive && selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    val source = remember { MutableInteractionSource() }
    val indication = ripple()
    val select = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    val interactionModifier = when {
        !interactive -> Modifier
        role == Role.Checkbox -> Modifier.toggleable(selected, source, indication = null, enabled, Role.Checkbox) { select() }
        else -> Modifier.selectable(selected, source, indication = null, enabled, role, select)
    }
    val highlighted = interactive && selected
    val shape = FinboyShapes.card
    val fill = if (highlighted) {
        colors.primary.copy(alpha = 0.16f).compositeOver(colors.surfaceContainer.copy(alpha = 0.80f))
    } else {
        colors.surfaceContainer.copy(alpha = 0.80f)
    }
    val border = if (highlighted) colors.primary.copy(alpha = 0.78f) else colors.outlineVariant
    val halo = if (highlighted) {
        Modifier.jellyGlowRing(shape, colors.primary, fraction = { 1f }, drawRim = false)
    } else Modifier
    CompositionLocalProvider(LocalContentColor provides titleColor) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .then(interactionModifier)
                .heightIn(min = 48.dp)
                .jelly(source, enabled = enabled && interactive, depth = JellyDepth.Soft)
                .then(halo)
                .jellySurfaceCard(shape, fill, border)
                .clip(shape)
                .indication(source, indication)
                .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        color = titleColor,
                        style = MaterialTheme.typography.labelLarge.tabular(),
                    )
                    if (badge != null) badge()
                }
                if (detail != null) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = detailColor.copy(alpha = if (!interactive || enabled) 1f else 0.64f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (supporting != null) {
                    Text(
                        text = supporting,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = detailColor.copy(alpha = if (!interactive || enabled) 0.88f else 0.56f),
                    )
                }
            }
            if (interactive) {
                JellySelectionBead(
                    selected = selected,
                    enabled = enabled,
                    showUnselectedRing = showUnselectedRing,
                    shape = if (role == Role.Checkbox) RoundedCornerShape(7.dp) else FinboyShapes.pill,
                )
            }
        }
    }
}

/** Crisp section heading with optional trailing action link; adapts cleanly at large font scale. */
@Composable
fun FinboySectionLabel(
    text: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    actionContentDescription: String? = null,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.5f
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val actionMaxWidth = maxWidth * 0.52f
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            Text(
                text = text,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (largeFont) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (actionLabel != null && onAction != null) {
                JellyButton(
                    label = actionLabel,
                    onClick = onAction,
                    modifier = Modifier.widthIn(max = actionMaxWidth),
                    style = JellyButtonStyle.Ghost,
                    trailingIcon = FinboyIconKind.CHEVRON_RIGHT,
                    compact = true,
                    contentDescription = actionContentDescription,
                )
            }
        }
    }
}

@Composable
private fun JellyGlyphBubble(
    icon: FinboyIconKind,
    accent: Color,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    glyphSize: Dp = 18.dp,
) {
    Box(
        modifier.size(size)
            .jellyBody(FinboyShapes.pill, JellyBodyStyle.Tonal, glow = false)
            .background(accent.copy(alpha = 0.10f), FinboyShapes.pill),
        contentAlignment = Alignment.Center,
    ) {
        FinboyIcon(icon, Modifier.size(glyphSize), tint = accent)
    }
}
