package dev.boy.finboy.core.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import dev.boy.finboy.core.ui.jelly.GlassFallbackAlpha
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyGlassTone
import dev.boy.finboy.core.ui.jelly.LiquidTone
import dev.boy.finboy.core.ui.jelly.backdropBlobs
import dev.boy.finboy.core.ui.jelly.jellyBodyColors
import dev.boy.finboy.core.ui.jelly.liquidColors
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class FinboyThemeContrastTest {

    @Test
    fun lightCardsSeparateFromBackground() {
        assertNotEquals(
            "Light surfaceContainerLow must separate from Light background",
            LightColors.background,
            LightColors.surfaceContainerLow,
        )
        assertNotEquals(
            "Dark surfaceContainerLow must separate from Dark background",
            DarkColors.background,
            DarkColors.surfaceContainerLow,
        )
    }

    @Test
    fun darkSchemeTextAndUiPairsMeetWcag() {
        verifyScheme("Dark", DarkColors, DarkExtendedColors)
    }

    @Test
    fun lightSchemeTextAndUiPairsMeetWcag() {
        verifyScheme("Light", LightColors, LightExtendedColors)
    }

    private fun verifyScheme(name: String, scheme: ColorScheme, ext: FinboyExtendedColors) {
        val surfaces = listOf(
            "background" to scheme.background,
            "surface" to scheme.surface,
            "surfaceContainerLowest" to scheme.surfaceContainerLowest,
            "surfaceBright" to scheme.surfaceBright,
            "surfaceDim" to scheme.surfaceDim,
            "surfaceContainerLow" to scheme.surfaceContainerLow,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
            "surfaceContainerHighest" to scheme.surfaceContainerHighest,
        )

        // Primary & secondary text on every surface step: >= 4.5:1 (WCAG AA)
        for ((surfaceName, surface) in surfaces) {
            assertContrast("$name onSurface on $surfaceName", scheme.onSurface, surface, 4.5)
            assertContrast("$name onSurfaceVariant on $surfaceName", scheme.onSurfaceVariant, surface, 4.5)
            assertContrast("$name metadata on $surfaceName", ext.meta, surface, 4.5)
            assertContrast("$name muted metadata on $surfaceName", ext.metaMuted, surface, 4.5)
        }

        // Semantic container pairs: >= 4.5:1 (WCAG AA)
        assertContrast("$name onPrimary on primary", scheme.onPrimary, scheme.primary, 4.5)
        assertContrast("$name onPrimaryContainer on primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, 4.5)
        assertContrast("$name onSecondary on secondary", scheme.onSecondary, scheme.secondary, 4.5)
        assertContrast("$name onSecondaryContainer on secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, 4.5)
        assertContrast("$name onTertiary on tertiary", scheme.onTertiary, scheme.tertiary, 4.5)
        assertContrast("$name onTertiaryContainer on tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, 4.5)
        assertContrast("$name onError on error", scheme.onError, scheme.error, 4.5)
        assertContrast("$name onErrorContainer on errorContainer", scheme.onErrorContainer, scheme.errorContainer, 4.5)

        // Extended accent containers & solid fills: >= 4.5:1
        assertContrast("$name onAccentTransfer on accentTransfer", ext.onAccentTransfer, ext.accentTransfer, 4.5)
        assertContrast("$name onAccentTransferFill on accentTransferFill", ext.onAccentTransferFill, ext.accentTransferFill, 4.5)
        assertContrast("$name onAccentTransferContainer on accentTransferContainer", ext.onAccentTransferContainer, ext.accentTransferContainer, 4.5)
        assertContrast("$name onAccentSuccess on accentSuccess", ext.onAccentSuccess, ext.accentSuccess, 4.5)
        assertContrast("$name onAccentSuccessContainer on accentSuccessContainer", ext.onAccentSuccessContainer, ext.accentSuccessContainer, 4.5)
        assertContrast("$name onAccentInfo on accentInfo", ext.onAccentInfo, ext.accentInfo, 4.5)
        assertContrast("$name onAccentInfoContainer on accentInfoContainer", ext.onAccentInfoContainer, ext.accentInfoContainer, 4.5)
        assertContrast("$name onRouteOfflineContainer on routeOfflineContainer", ext.onRouteOfflineContainer, ext.routeOfflineContainer, 4.5)

        // Accent text on main card & mini-player surfaces: >= 4.5:1
        for (accent in listOf(
            "accentTransfer" to ext.accentTransfer,
            "accentSuccess" to ext.accentSuccess,
            "accentInfo" to ext.accentInfo,
        )) {
            assertContrast("$name ${accent.first} on surfaceContainerLow", accent.second, scheme.surfaceContainerLow, 4.5)
            assertContrast("$name ${accent.first} on surfaceContainer", accent.second, scheme.surfaceContainer, 4.5)
            // Default FinboyStatusPill translucent background over surfaceContainerLow
            val pillBg = accent.second.copy(alpha = 0.14f).compositeOver(scheme.surfaceContainerLow)
            assertContrast("$name ${accent.first} pill over surfaceContainerLow", accent.second, pillBg, 4.5)
        }

        // Interactive outlines (radio circles, text inputs) on elevated card surfaces: >= 3.0:1 (WCAG 1.4.11)
        assertContrast("$name outline on surfaceContainerLow", scheme.outline, scheme.surfaceContainerLow, 3.0)
        assertContrast("$name outline on surfaceContainerHigh", scheme.outline, scheme.surfaceContainerHigh, 3.0)
        assertContrast("$name outline on surfaceContainerHighest", scheme.outline, scheme.surfaceContainerHighest, 3.0)

        // Solid transfer fills (progress bars, timeline rails, nav badge) against light/dark tracks & surfaces: >= 3.0:1
        assertContrast("$name accentTransferFill badge on surfaceContainerLow", ext.accentTransferFill, scheme.surfaceContainerLow, 3.0)
        assertContrast("$name accentTransferFill on surfaceContainer", ext.accentTransferFill, scheme.surfaceContainer, 3.0)
        assertContrast("$name accentTransferFill on surfaceContainerHighest", ext.accentTransferFill, scheme.surfaceContainerHighest, 3.0)
        assertContrast("$name accentTransferFill on outlineVariant", ext.accentTransferFill, scheme.outlineVariant, 3.0)
        // Error accent text/icon on neutral strip banner surfaceContainer: >= 4.5:1
        assertContrast("$name error on surfaceContainer", scheme.error, scheme.surfaceContainer, 4.5)

        // HUD / scrim text contrast: >= 4.5:1
        val solidHud = ext.hudPanel.compositeOver(ext.hudDark)
        assertContrast("$name onScrim on hudPanel", ext.onScrim, solidHud, 4.5)
        assertContrast("$name onScrimMuted on hudPanel", ext.onScrimMuted.compositeOver(solidHud), solidHud, 4.5)
    }

    @Test
    fun darkJellyMaterialsMeetWcag() = verifyMaterials("Abyss", DarkColors, DarkExtendedColors)

    @Test
    fun lightJellyMaterialsMeetWcag() = verifyMaterials("Milk", LightColors, LightExtendedColors)

    private fun verifyMaterials(name: String, scheme: ColorScheme, ext: FinboyExtendedColors) {
        val gel = jellyBodyColors(JellyBodyStyle.Primary, ext, scheme)
        for ((stop, color) in listOf("top" to gel.top, "mid" to gel.mid, "bottom" to gel.bottom)) {
            assertContrast("$name onJelly on $stop", ext.onJelly, color, 4.5)
        }

        for (peak in backdropExtremes(ext)) {
            assertContrast("$name onSurfaceVariant over tank extreme", scheme.onSurfaceVariant, peak, 4.5)
            for (alpha in JellyGlassTone.entries.map { it.tintAlpha } + GlassFallbackAlpha) {
                val glass = ext.glassFill.copy(alpha = alpha).compositeOver(peak)
                val litGlass = ext.sheen.copy(alpha = ext.sheen.alpha * 0.45f).compositeOver(glass)
                assertContrast("$name onSurface on glass $alpha", scheme.onSurface, litGlass, 4.5)
                assertContrast("$name onSurfaceVariant on glass $alpha", scheme.onSurfaceVariant, litGlass, 4.5)
            }
        }

        // White and saturated art exercise the actual tint floor, including software chrome.
        val artworks = listOf(Color.White, Color.Black, Color(0xFFFF8200), Color(0xFF005CFF))
        val dark = scheme == DarkColors
        val selectedLabel = if (dark) Color(0xFFEEE1FF) else scheme.primary
        val selectedIcon = if (dark) Color(0xFFE4D9FF) else scheme.primary
        val droplet = if (dark) Color(0x625F3B90) else Color(0x2A9A70DE)
        val clear = jellyBodyColors(JellyBodyStyle.Clear, ext, scheme).mid
        for (artwork in artworks) {
            for (alpha in JellyGlassTone.entries.map { it.tintAlpha } + GlassFallbackAlpha) {
                val glass = ext.glassFill.copy(alpha = alpha).compositeOver(artwork)
                assertContrast("$name dock art label", scheme.onSurfaceVariant, glass, 4.5)
                assertContrast("$name selected dock art label", selectedLabel, glass, 4.5)
                assertContrast("$name selected dock art icon", selectedIcon, droplet.compositeOver(glass), 3.0)
            }
            assertContrast("$name clear gel art label", Color(0xFFF5F2FA), clear.compositeOver(artwork), 4.5)
        }
        for (tone in LiquidTone.entries) {
            val liquid = liquidColors(tone, ext)
            val tube = liquid.tube.compositeOver(Color.White)
            for (stop in liquid.stops) {
                assertContrast("$name $tone liquid on tube", stop, tube, 3.0)
            }
        }

        assertContrast("$name inverse ink", scheme.inverseOnSurface, scheme.inverseSurface, 4.5)
        assertContrast("$name inverse primary", scheme.inversePrimary, scheme.inverseSurface, 4.5)
        for ((base, dim, ink) in listOf(
            Triple(scheme.primaryFixed, scheme.primaryFixedDim, scheme.onPrimaryFixed),
            Triple(scheme.secondaryFixed, scheme.secondaryFixedDim, scheme.onSecondaryFixed),
            Triple(scheme.tertiaryFixed, scheme.tertiaryFixedDim, scheme.onTertiaryFixed),
            Triple(scheme.primaryFixed, scheme.primaryFixedDim, scheme.onPrimaryFixedVariant),
            Triple(scheme.secondaryFixed, scheme.secondaryFixedDim, scheme.onSecondaryFixedVariant),
            Triple(scheme.tertiaryFixed, scheme.tertiaryFixedDim, scheme.onTertiaryFixedVariant),
        )) {
            assertContrast("$name fixed ink", ink, base, 4.5)
            assertContrast("$name fixed dim ink", ink, dim, 4.5)
        }
    }

    @Test
    fun abyssPoolPreservesTheLightnessCeilingUnderArtworkTint() {
        val colors = DarkExtendedColors
        val base = backdropBlobs(colors)
        assertTrue("A single light well should lead", base.count { it.alpha > 0f } == 1)
        val accents = listOf(null, Color.White, Color(0xFFFF8200), Color(0xFF005CFF), Color.Cyan)
        for (tint in accents) {
            val pool = backdropBlobs(colors, tint).first()
            // Use the brightest tank stop and the shader's maximum positive grain.
            val peak = pool.color.copy(alpha = pool.alpha).compositeOver(colors.tankTop)
            val grain = 0.5f / 220f
            val brightest = Color(peak.red + grain, peak.green + grain, peak.blue + grain)
            val lightness = brightest.convert(ColorSpaces.Oklab).red
            assertTrue("Pool lightness was $lightness for $tint", lightness <= 0.22f)
        }
    }

    private fun backdropExtremes(colors: FinboyExtendedColors): List<Color> {
        val pool = backdropBlobs(colors).first()
        return listOf(
            colors.tankBottom,
            pool.color.copy(alpha = pool.alpha).compositeOver(colors.tankTop),
            colors.tankTop,
        )
    }

    private fun assertContrast(label: String, fg: Color, bg: Color, minimum: Double) {
        val effectiveFg = if (fg.alpha < 1f) fg.compositeOver(bg) else fg
        val ratio = contrastRatio(effectiveFg, bg)
        assertTrue(
            "$label contrast was ${"%.2f".format(ratio)}:1, expected >= ${"%.1f".format(minimum)}:1",
            ratio >= minimum,
        )
    }

    private fun contrastRatio(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun relativeLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
