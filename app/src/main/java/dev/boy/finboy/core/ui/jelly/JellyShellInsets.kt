package dev.boy.finboy.core.ui.jelly

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Distance from the bottom of shell content to the top of its floating chrome, plus breathing room.
 * Add it to scroll content padding so the last item can clear the dock and mini-player.
 */
val LocalJellyShellBottomInset = compositionLocalOf { 0.dp }

internal val LocalJellyShellMiniPlayerInset = compositionLocalOf { 0.dp }
internal val LocalJellyShellBackdrop = compositionLocalOf { false }
/** The shell places these strips outside its Haze source, so they can sample it. */
internal val LocalJellyShellStrip = compositionLocalOf { false }

/** Standalone feature hosts retain their own background; the shell supplies the tank. */
@Composable
internal fun jellyShellPageBackground() =
    if (LocalJellyShellBackdrop.current) Color.Transparent else MaterialTheme.colorScheme.background
