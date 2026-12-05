package dev.boy.finboy.downloads.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyDivider
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellySwitch
import dev.boy.finboy.core.ui.jelly.LiquidProgress
import dev.boy.finboy.core.ui.jelly.LiquidTone
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellySurfaceCard
import dev.boy.finboy.core.ui.jelly.rememberJellyHaptics
import dev.boy.finboy.core.ui.tabular

@Composable
internal fun DownloadSheetSurface(
    error: String?,
    submitLabel: String,
    canSubmit: Boolean,
    onSubmit: () -> Unit,
    insideModal: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().then(
            if (insideModal) Modifier else Modifier.jellySurfaceCard(FinboyShapes.sheetTop),
        ),
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = FinboySpacing.lg,
                    top = FinboySpacing.sm,
                    end = FinboySpacing.lg,
                    bottom = FinboySpacing.medium,
                ),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            content = content,
        )
        JellyDivider()
        Column(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = FinboySpacing.lg, vertical = FinboySpacing.sm),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            if (error != null) ErrorState(error, Modifier.fillMaxWidth())
            JellyButton(submitLabel, onSubmit, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = canSubmit)
        }
    }
}

@Composable
internal fun DownloadChoice(
    title: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    detail: String? = null,
    supporting: String? = null,
    badge: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = FinboyShapes.card
    val source = remember { MutableInteractionSource() }
    val haptics = rememberJellyHaptics()
    Row(
        Modifier.fillMaxWidth()
            .jelly(source, enabled, JellyDepth.Soft)
            .jellySurfaceCard(shape, colors.surfaceContainerLow, if (selected) colors.primary else colors.outlineVariant)
            .clip(shape)
            .selectable(selected, source, ripple(), enabled, Role.RadioButton) {
                haptics.tick()
                onClick()
            }
            .heightIn(min = 56.dp)
            .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title, style = MaterialTheme.typography.labelLarge.tabular(),
                    color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                )
                badge?.invoke()
            }
            if (detail != null) DownloadSupportingText(detail)
            if (supporting != null) Text(
                supporting, style = MaterialTheme.typography.bodySmall.tabular(), color = colors.onSurfaceVariant,
            )
        }
        RadioButton(selected = selected, onClick = null, enabled = enabled)
    }
}

@Composable
internal fun DownloadExpandableHeader(
    title: String,
    current: String? = null,
    expanded: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val rotation = animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = JellyMotion.Bounce,
        label = "expandChevron",
    )
    val shape = FinboyShapes.poster
    Row(
        modifier = Modifier.fillMaxWidth()
            .jelly(interaction, enabled, JellyDepth.Soft)
            .jellySurfaceCard(shape, colors.surfaceContainer, if (expanded) colors.primary else colors.outlineVariant)
            .clip(shape)
            .heightIn(min = 48.dp)
            .clickable(interaction, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (!expanded && current != null) {
                Text(current, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        FinboyIcon(
            kind = FinboyIconKind.CHEVRON_RIGHT,
            contentDescription = null,
            modifier = Modifier.size(18.dp).graphicsLayer {
                rotationZ = if (reduceMotion) (if (expanded) 90f else 0f) else rotation.value
            },
            tint = if (expanded) colors.primary else colors.onSurfaceVariant,
        )
    }
}

@Composable
internal fun DownloadPickerPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        content = content,
    )
}

@Composable
internal fun DownloadSpaceMeter(bytes: Long, freeAfter: Long?, fits: Boolean, modifier: Modifier = Modifier) {
    if (freeAfter == null || bytes <= 0L) return
    val available = bytes.toDouble() + freeAfter.coerceAtLeast(0)
    Box(modifier.clearAndSetSemantics {}) {
        LiquidProgress(
            progress = { (bytes / available).toFloat() },
            height = 5.dp,
            tone = if (fits) LiquidTone.Jelly else LiquidTone.Transfer,
        )
    }
}

@Composable
internal fun DownloadSwitch(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    note: String? = null,
) {
    val haptics = rememberJellyHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch) {
                haptics.toggle(it)
                onChange(it)
            }
            .padding(vertical = FinboySpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (note != null) DownloadSupportingText(note)
        }
        JellySwitch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun DownloadSupportingText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium.tabular(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
