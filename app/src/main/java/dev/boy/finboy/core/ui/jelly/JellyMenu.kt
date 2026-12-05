package dev.boy.finboy.core.ui.jelly

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme

/** Defaults for glass menus that need to use Material's popup or exposed-dropdown APIs directly. */
object JellyMenuDefaults {
    val shape = FinboyShapes.poster
    val tonalElevation = 0.dp
    val shadowElevation = 8.dp

    @Composable
    fun containerColor(): Color = FinboyTheme.colors.glassFill.copy(alpha = 0.96f)

    @Composable
    fun border(): BorderStroke {
        val colors = FinboyTheme.colors
        return BorderStroke(
            1.dp,
            Brush.verticalGradient(listOf(colors.glassBorder, colors.glassBorderBottom)),
        )
    }
}

/** Anchored glass popup that retains Material's placement, scrolling and dismissal. */
@Composable
fun JellyMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = JellyMenuDefaults.shape,
        containerColor = JellyMenuDefaults.containerColor(),
        tonalElevation = JellyMenuDefaults.tonalElevation,
        shadowElevation = JellyMenuDefaults.shadowElevation,
        border = JellyMenuDefaults.border(),
        content = content,
    )
}

/**
 * A menu action in Fredoka. Supply [selected] for choices to expose selection to accessibility
 * and light the current value with a violet tint.
 */
@Composable
fun JellyMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    selected: Boolean? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = FinboySpacing.medium),
    interactionSource: MutableInteractionSource? = null,
) {
    val colors = MaterialTheme.colorScheme
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val selection = if (selected != null) Modifier.semantics { this.selected = selected } else Modifier
    val highlight = if (selected == true) {
        Modifier.background(colors.primary.copy(alpha = if (enabled) 0.16f else 0.07f), FinboyShapes.small)
    } else Modifier
    DropdownMenuItem(
        text = { ProvideTextStyle(MaterialTheme.typography.labelLarge, text) },
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp)
            .then(selection)
            .padding(horizontal = FinboySpacing.xs)
            .jelly(source, enabled = enabled, depth = JellyDepth.Soft)
            .clip(FinboyShapes.small)
            .then(highlight),
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = MenuDefaults.itemColors(
            textColor = if (selected == true) colors.onPrimaryContainer else colors.onSurface,
        ),
        contentPadding = contentPadding,
        interactionSource = source,
    )
}
