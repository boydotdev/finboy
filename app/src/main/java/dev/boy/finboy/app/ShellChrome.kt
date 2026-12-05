package dev.boy.finboy.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boy.finboy.core.ui.FinboyBrandMark
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyMotion
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.FinboyWordmarkFamily
import dev.boy.finboy.core.ui.FinboyColors
import dev.boy.finboy.core.ui.RouteBadge
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyField
import dev.boy.finboy.core.ui.jelly.JellyGlassTone
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.LocalJellyField
import dev.boy.finboy.core.ui.jelly.LocalJellyHaze
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBackdrop
import dev.boy.finboy.core.ui.jelly.LocalJellyShellMiniPlayerInset
import dev.boy.finboy.core.ui.jelly.ProvideJellyPerformance
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.jellyHazeSource
import dev.boy.finboy.core.ui.jelly.rememberJellyField
import dev.chrisbanes.haze.rememberHazeState

internal val ShellGutter = 14.dp
private val MiniPlayerGap = 8.dp

@Composable
internal fun ShellTank(
    field: JellyField? = null,
    monitorPerformance: Boolean = false,
    content: @Composable () -> Unit,
) {
    val haze = rememberHazeState()
    ProvideJellyPerformance(monitorPerformance) {
        CompositionLocalProvider(
            LocalJellyField provides (field ?: rememberJellyField()),
            LocalJellyHaze provides haze,
            LocalJellyShellBackdrop provides true,
        ) {
            Box(Modifier.fillMaxSize()) {
                // An independent source also covers chrome positioned outside the route's bounds.
                JellyBackdrop(Modifier.matchParentSize().jellyHazeSource(zIndex = -1f))
                content()
            }
        }
    }
}

@Composable
internal fun ShellTopBar(
    selected: AppRoute,
    serverName: String,
    routeLabel: String,
    offline: Boolean,
    updateAvailable: Boolean,
    onBack: () -> Unit,
    onSettings: () -> Unit,
) {
    val colors = FinboyTheme.colors
    val stackRouteBadge = LocalDensity.current.fontScale >= 1.5f
    val headline = MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp, fontWeight = FontWeight(680))
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val fade = Brush.verticalGradient(0f to Color.Black, 0.62f to Color.Black, 1f to Color.Transparent)
                    onDrawWithContent {
                        drawContent()
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                }
                .jellyGlass(RectangleShape, JellyGlassTone.Dense, tint = colors.tankTop, shadow = false),
        )
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = ShellGutter, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected == AppRoute.SETTINGS) {
                JellyIconButton(
                    FinboyIconKind.BACK, "Back", onBack,
                    style = JellyIconButtonStyle.Ghost, visualSize = 42.dp,
                )
            }
            Column(Modifier.weight(1f)) {
                if (selected == AppRoute.HOME) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FinboyBrandMark(24.dp)
                        Text(
                            "Finboy", Modifier.semantics { heading() },
                            style = headline.copy(fontFamily = FinboyWordmarkFamily, fontWeight = FontWeight(650)),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        serverName, color = colors.meta,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        selected.title, Modifier.semantics { heading() },
                        style = headline, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (offline && stackRouteBadge && selected != AppRoute.SETTINGS) {
                    RouteBadge(routeLabel, offline = true, modifier = Modifier.padding(top = 3.dp))
                }
            }
            if (selected != AppRoute.SETTINGS) {
                if (offline && !stackRouteBadge) RouteBadge(routeLabel, offline = true)
                Box {
                    val connected = !offline && (routeLabel == "Direct" || routeLabel == "Remote")
                    JellyIconButton(
                        FinboyIconKind.SETTINGS, "Settings", onSettings,
                        modifier = Modifier.semantics {
                            stateDescription = if (updateAvailable) "$routeLabel, update available" else routeLabel
                        },
                        style = JellyIconButtonStyle.Ghost,
                        visualSize = 42.dp,
                    )
                    if (connected || updateAvailable) {
                        val signal = if (connected) FinboyColors.Cyan else colors.accentTransferFill
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 8.dp).size(8.dp)
                                .drawWithCache {
                                    val halo = Brush.radialGradient(listOf(signal.copy(alpha = 0.50f), Color.Transparent))
                                    onDrawBehind {
                                        drawCircle(halo)
                                        drawCircle(signal, radius = 2.1.dp.toPx())
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShellBottomDock(
    miniPlayer: @Composable () -> Unit,
    dock: @Composable () -> Unit,
) {
    val tankBottom = FinboyTheme.colors.tankBottom
    Layout(
        modifier = Modifier.fillMaxWidth()
            .drawWithCache {
                val fadeDepth = 62.dp.toPx()
                val fade = Brush.verticalGradient(
                    0f to Color.Transparent, 1f to tankBottom.copy(alpha = 0.95f),
                    startY = (size.height - fadeDepth).coerceAtLeast(0f),
                    endY = size.height.coerceAtLeast(1f),
                )
                onDrawBehind { if (size.height > 0f) drawRect(fade) }
            }
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = ShellGutter, end = ShellGutter, bottom = 10.dp),
        content = {
            Box(Modifier.fillMaxWidth()) {
                CompositionLocalProvider(LocalJellyShellMiniPlayerInset provides ShellGutter, content = miniPlayer)
            }
            Box(Modifier.fillMaxWidth()) { dock() }
        },
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minHeight = 0)
        val mini = measurables[0].measure(childConstraints)
        val nav = measurables[1].measure(childConstraints)
        val gap = if (mini.height == 0 || nav.height == 0) 0 else MiniPlayerGap.roundToPx()
        layout(constraints.maxWidth, mini.height + gap + nav.height) {
            if (mini.height != 0) mini.placeRelative(0, 0)
            nav.placeRelative(0, mini.height + gap)
        }
    }
}

internal fun JellyMotionLevel.stripEnter(): EnterTransition = when (this) {
    JellyMotionLevel.Still -> EnterTransition.None
    JellyMotionLevel.Calm -> fadeIn(FinboyMotion.standardTween())
    JellyMotionLevel.Lively -> fadeIn(FinboyMotion.standardTween()) +
        slideInVertically(JellyMotion.goo()) { -it / 3 } +
        expandVertically(JellyMotion.goo())
}

internal fun JellyMotionLevel.stripExit(): ExitTransition = when (this) {
    JellyMotionLevel.Still -> ExitTransition.None
    JellyMotionLevel.Calm -> fadeOut(FinboyMotion.fastTween())
    JellyMotionLevel.Lively -> fadeOut(FinboyMotion.fastTween()) + shrinkVertically(JellyMotion.goo())
}

@Composable
fun AppLoadingContent(failed: Boolean = false, onRetry: () -> Unit = {}) {
    ShellTank {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp)) {
            Row(
                Modifier.align(Alignment.TopStart),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FinboyBrandMark(24.dp)
                Text(
                    "Finboy",
                    style = MaterialTheme.typography.titleLarge.copy(fontFamily = FinboyWordmarkFamily),
                )
            }
            Column(
                Modifier.align(Alignment.Center).padding(top = 56.dp)
                    .widthIn(max = 360.dp).verticalScroll(rememberScrollState())
                    .padding(bottom = if (failed) 24.dp else 0.dp)
                    .then(if (failed) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Fin(if (failed) FinMood.Droop else FinMood.Swim, size = 120.dp)
                Text(
                    if (failed) "We couldn’t open your saved library. Check available storage, then try again."
                    else "Opening your library",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = if (failed) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                if (failed) JellyButton("Try again", onRetry)
            }
        }
    }
}
