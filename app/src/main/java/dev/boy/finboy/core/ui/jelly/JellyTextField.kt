package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyTheme

/**
 * Outlined text entry with a glass container and a halo around the native focus outline.
 * Material owns the floating label, error semantics, selection, transformations and IME.
 */
@Composable
fun JellyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = FinboyShapes.poster,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val showGlow = focused && enabled
    val animate = jellyMotionLevel() != JellyMotionLevel.Still
    val halo = animateFloatAsState(if (showGlow) 1f else 0f, JellyMotion.Goo, label = "Input focus")
    val colors = MaterialTheme.colorScheme
    val palette = FinboyTheme.colors
    val ink = if (isError) colors.error else colors.primary
    val fill = palette.glassFill.copy(alpha = 0.82f)
    val supportingHeight = remember { mutableIntStateOf(0) }

    // Match the space Material reserves outside the outline for a floating label and supporting text.
    val labelInset = with(LocalDensity.current) {
        if (label == null) 0.dp else MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.jellyGlowRing(
            shape = shape,
            color = ink,
            fraction = { if (animate) halo.value else if (showGlow) 1f else 0f },
            drawRim = false,
            topInset = labelInset,
            bottomInset = {
                if (supportingText == null) 0f else maxOf(supportingHeight.intValue.toFloat(), 16.sp.toPx()) + 4.dp.toPx()
            },
        ),
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        prefix = prefix,
        suffix = suffix,
        supportingText = supportingText?.let { slot ->
            { Box(Modifier.onSizeChanged { supportingHeight.intValue = it.height }) { slot() } }
        },
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        interactionSource = source,
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.primary.copy(alpha = 0.08f).compositeOver(fill),
            unfocusedContainerColor = fill,
            disabledContainerColor = colors.surfaceContainer.copy(alpha = 0.72f),
            errorContainerColor = colors.error.copy(alpha = 0.08f).compositeOver(fill),
            focusedBorderColor = colors.primary,
            unfocusedBorderColor = colors.outline,
            disabledBorderColor = colors.outlineVariant,
            errorBorderColor = colors.error,
        ),
    )
}
