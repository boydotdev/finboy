package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing

/**
 * Glass alert with an optional icon, Fredoka heading, and actions that wrap in reading order.
 * Use [JellyButton] in the action slots. [scrollContent] keeps long [text] accessible with
 * the actions in reach. Supply false when the content owns its scrolling.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JellyDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    maxContentHeight: Dp = 420.dp,
    scrollContent: Boolean = true,
) {
    JellyDialogPanel(onDismissRequest, modifier, properties) {
        val colors = MaterialTheme.colorScheme
        icon?.let {
            Box(
                Modifier.size(40.dp).jellyBody(style = JellyBodyStyle.Tonal, glow = false),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides colors.primary, content = it)
            }
        }
        title?.let {
            Box(Modifier.semantics { heading() }) {
                ProvideTextStyle(MaterialTheme.typography.headlineSmall, it)
            }
        }
        text?.let {
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = maxContentHeight)
                    .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            ) {
                CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium, it)
                }
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            dismissButton?.invoke()
            confirmButton()
        }
    }
}

/**
 * Slot-based glass dialog for custom layouts. The [content] receives a bounded height
 * and can use a weighted scroll area, or request a single scroll container with [scrollContent].
 * Set [contentPadding] when the hosted layout provides its own margins.
 */
@Composable
fun JellyDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(),
    maxContentHeight: Dp = 560.dp,
    scrollContent: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(FinboySpacing.large),
    content: @Composable ColumnScope.() -> Unit,
) {
    JellyDialogPanel(onDismissRequest, modifier.heightIn(max = maxContentHeight), properties, contentPadding) {
        Column(
            Modifier.fillMaxWidth().then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            content = content,
        )
    }
}

@Composable
private fun JellyDialogPanel(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    properties: DialogProperties,
    contentPadding: PaddingValues = PaddingValues(FinboySpacing.large),
    content: @Composable ColumnScope.() -> Unit,
) {
    val animate = jellyMotionLevel() != JellyMotionLevel.Still
    val panelWidth = (LocalConfiguration.current.screenWidthDp.dp - 40.dp).coerceIn(200.dp, 480.dp)
    Dialog(onDismissRequest, properties = properties) {
        var entered by remember { mutableStateOf(false) }
        var nativeBlur by remember { mutableStateOf(false) }
        JellyWindowBackdrop { nativeBlur = it }
        val opening = animateFloatAsState(if (entered) 1f else 0f, JellyMotion.Goo, label = "Dialog opening")
        LaunchedEffect(Unit) { entered = true }
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            // The dialog window has no access to the shell's blur source.
            CompositionLocalProvider(
                LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                LocalJellyHaze provides null,
            ) {
                Column(
                    modifier
                        .widthIn(max = panelWidth)
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.90f)
                        .graphicsLayer {
                            val progress = if (animate) opening.value else 1f
                            scaleX = 0.94f + 0.06f * progress
                            scaleY = 0.94f + 0.06f * progress
                            alpha = progress.coerceIn(0f, 1f)
                        }
                        .jellyGlass(
                            FinboyShapes.dialog, JellyGlassTone.Dense,
                            tint = Color.Unspecified,
                            nativeBackdrop = nativeBlur,
                        )
                        .padding(contentPadding),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.medium),
                    content = content,
                )
            }
        }
    }
}
