package dev.boy.finboy.core.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.boy.finboy.R
import dev.boy.finboy.core.ui.jelly.GelColors
import dev.boy.finboy.core.ui.jelly.LiquidColors
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.LocalJellyMotionLevel
import dev.boy.finboy.core.ui.jelly.LocalJellyTiltEnabled
import dev.boy.finboy.core.ui.jelly.resolveJellyMotionLevel

object FinboySpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val small = 8.dp
    val sm = 12.dp
    val medium = 16.dp
    val lg = 20.dp
    val large = 24.dp
    val page = 28.dp
    val section = 32.dp
}

object FinboyShapes {
    val posterSmall = RoundedCornerShape(10.dp)
    val poster = RoundedCornerShape(12.dp)
    val landscapeCard = RoundedCornerShape(16.dp)
    val card = RoundedCornerShape(18.dp)
    val hero = RoundedCornerShape(26.dp)
    val sheet = RoundedCornerShape(28.dp)
    val dialog = RoundedCornerShape(28.dp)
    val sheetTop = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val pill = CircleShape

    val xs = posterSmall
    val small = posterSmall
    val sm = posterSmall
    val medium = poster
    val md = poster
    val large = card
    val xl = dialog
}

object FinboyElevation {
    val flat = 0.dp
    val card = 0.dp
    val floating = 6.dp
    val sheet = 12.dp
}

object FinboyMotion {
    const val Fast = 140
    const val Standard = 200
    const val Slow = 300
    const val ShimmerDuration = 1250

    val Easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    val PressSpring: SpringSpec<Float> = JellyMotion.Snap
    val ExpandSpring: SpringSpec<IntSize> = JellyMotion.goo()
    val FloatSpring: SpringSpec<Float> = JellyMotion.Float

    fun <T> fastTween(): TweenSpec<T> = tween(durationMillis = Fast, easing = Easing)
    fun <T> standardTween(durationMillis: Int = Standard): TweenSpec<T> =
        tween(durationMillis = durationMillis, easing = Easing)
}

object FinboyColors {
    val Cyan = Color(0xFF7DE9EA)
    val Amber = Color(0xFFF9BF60)
    val Green = Color(0xFF6EEDB5)
}

/** Semantic and optical materials shared by both Finboy palettes. */
@Immutable
data class FinboyExtendedColors(
    val accentTransfer: Color,
    val onAccentTransfer: Color,
    val accentTransferFill: Color,
    val onAccentTransferFill: Color,
    val accentTransferContainer: Color,
    val onAccentTransferContainer: Color,
    val accentSuccess: Color,
    val onAccentSuccess: Color,
    val accentSuccessContainer: Color,
    val onAccentSuccessContainer: Color,
    val accentInfo: Color,
    val onAccentInfo: Color,
    val accentInfoContainer: Color,
    val onAccentInfoContainer: Color,
    val routeDirect: Color,
    val routeRemote: Color,
    val routeOffline: Color,
    val routeOfflineContainer: Color,
    val onRouteOfflineContainer: Color,
    val scrimDark: Color,
    val onScrim: Color,
    val onScrimMuted: Color,
    val hudPanel: Color,
    val hudDark: Color,
    val progressTrackOnMedia: Color,
    val glassSurface: Color,
    val glassBorder: Color,
    val jellyTop: Color,
    val jellyMid: Color,
    val jellyBottom: Color,
    val onJelly: Color,
    val jellyGlow: Color,
    val liquidStart: Color,
    val liquidMid: Color,
    val liquidEnd: Color,
    val liquidTube: Color,
    val glassFill: Color,
    val glassBorderTop: Color,
    val glassBorderBottom: Color,
    val sheen: Color,
    val tankTop: Color,
    val tankMid: Color,
    val tankBottom: Color,
    val blobViolet: Color,
    val blobOrchid: Color,
    val blobIndigo: Color,
    val blobAqua: Color,
    val glowAqua: Color,
    val meta: Color = onScrim,
    val metaMuted: Color = onScrimMuted,
)

internal val DarkExtendedColors = FinboyExtendedColors(
    accentTransfer = Color(0xFFF9BF60),
    onAccentTransfer = Color(0xFF2A1600),
    accentTransferFill = Color(0xFFFFB347),
    onAccentTransferFill = Color(0xFF2A1600),
    accentTransferContainer = Color(0xFF39220F),
    onAccentTransferContainer = Color(0xFFFFE1AB),
    accentSuccess = Color(0xFF6EEDB5),
    onAccentSuccess = Color(0xFF002116),
    accentSuccessContainer = Color(0xFF112F27),
    onAccentSuccessContainer = Color(0xFFA7F3D0),
    accentInfo = Color(0xFF7DE9EA),
    onAccentInfo = Color(0xFF00252D),
    accentInfoContainer = Color(0xFF10313E),
    onAccentInfoContainer = Color(0xFFB8F1FF),
    routeDirect = Color(0xFF6EEDB5),
    routeRemote = Color(0xFF7DE9EA),
    routeOffline = Color(0xFFF9BF60),
    routeOfflineContainer = Color(0xFF39220F),
    onRouteOfflineContainer = Color(0xFFFFE1AB),
    scrimDark = Color(0xB805030A),
    onScrim = Color(0xFFF5F2FA),
    onScrimMuted = Color(0xFFC0BACE),
    hudPanel = Color(0xD91B1727),
    hudDark = Color(0xFF080511),
    progressTrackOnMedia = Color(0x3DFFFFFF),
    glassSurface = Color(0xEB1B1727),
    glassBorder = Color(0x57EEE1FF),
    jellyTop = Color(0xFF7C3CE0),
    jellyMid = Color(0xFF8231E8),
    jellyBottom = Color(0xFF570CB3),
    onJelly = Color(0xFFFFFFFF),
    jellyGlow = Color(0xFF9E54FF),
    liquidStart = Color(0xFF964EF9),
    liquidMid = Color(0xFFCC72F7),
    liquidEnd = Color(0xFFFF93E1),
    liquidTube = Color(0xFF251936),
    glassFill = Color(0xFF1B1727),
    glassBorderTop = Color(0x57EEE1FF),
    glassBorderBottom = Color(0xA6070510),
    sheen = Color(0x18EEE1FF),
    tankTop = Color(0xFF0C0818),
    tankMid = Color(0xFF080511),
    tankBottom = Color(0xFF040309),
    blobViolet = Color(0xFF381A5D),
    blobOrchid = Color(0xFFDB4BD8),
    blobIndigo = Color(0xFF4C1D95),
    blobAqua = Color(0xFF7DE9EA),
    glowAqua = Color(0xFF7DE9EA),
    meta = Color(0xFF9B93AD),
    metaMuted = Color(0xFF9089A0),
)

internal val LightExtendedColors = FinboyExtendedColors(
    accentTransfer = Color(0xFF8A4B00),
    onAccentTransfer = Color(0xFFFFFFFF),
    accentTransferFill = Color(0xFFAA6414),
    onAccentTransferFill = Color(0xFF030100),
    accentTransferContainer = Color(0xFFFFF0D8),
    onAccentTransferContainer = Color(0xFF713A00),
    accentSuccess = Color(0xFF096E49),
    onAccentSuccess = Color(0xFFFFFFFF),
    accentSuccessContainer = Color(0xFFD3FAE9),
    onAccentSuccessContainer = Color(0xFF074D35),
    accentInfo = Color(0xFF086A75),
    onAccentInfo = Color(0xFFFFFFFF),
    accentInfoContainer = Color(0xFFD6F6FB),
    onAccentInfoContainer = Color(0xFF00343D),
    routeDirect = Color(0xFF096E49),
    routeRemote = Color(0xFF086A75),
    routeOffline = Color(0xFF8A4B00),
    routeOfflineContainer = Color(0xFFFFF0D8),
    onRouteOfflineContainer = Color(0xFF713A00),
    scrimDark = Color(0xB805030A),
    onScrim = Color(0xFFF5F2FA),
    onScrimMuted = Color(0xFFC0BACE),
    hudPanel = Color(0xD91B1727),
    hudDark = Color(0xFF080511),
    progressTrackOnMedia = Color(0x3DFFFFFF),
    glassSurface = Color(0xEBFAF7FD),
    glassBorder = Color(0x66AC92CF),
    jellyTop = Color(0xFF7545D6),
    jellyMid = Color(0xFF6636C5),
    jellyBottom = Color(0xFF5127A6),
    onJelly = Color(0xFFFFFFFF),
    jellyGlow = Color(0xFF7545D6),
    liquidStart = Color(0xFF642FD6),
    liquidMid = Color(0xFF8B38CC),
    liquidEnd = Color(0xFFB72C87),
    liquidTube = Color(0xFFEDE3FD),
    glassFill = Color(0xFFFAF7FD),
    glassBorderTop = Color(0xD9FFFFFF),
    glassBorderBottom = Color(0x45957DAE),
    sheen = Color(0x18FFFFFF),
    tankTop = Color(0xFFFCF9FF),
    tankMid = Color(0xFFF8F5FC),
    tankBottom = Color(0xFFF2ECFA),
    blobViolet = Color(0xFFE4D5F6),
    blobOrchid = Color(0xFFEBA6F2),
    blobIndigo = Color(0xFFB49BEA),
    blobAqua = Color(0xFFA5EBF7),
    glowAqua = Color(0xFF086A75),
    meta = Color(0xFF625473),
    metaMuted = Color(0xFF655876),
)

/** Theme-independent pigment for the shared gel, liquid and illustration materials. */
internal object JellyMaterialPalette {
    val shadow = Color(0xFF05030A)
    val beadShade = Color(0xFF281153)

    val transferInk = Color(0xFF2A1600)
    val dangerInk = Color(0xFF3D0012)
    val successInk = Color(0xFF002116)
    val transferGel = GelColors(Color(0xFFFFDEA6), Color(0xFFFFB347), Color(0xFFEA932D), Color(0xFFF4A53C))
    val dangerGel = GelColors(Color(0xFFFFBBC8), Color(0xFFFE7B90), Color(0xFFF96C8B), Color(0xFFF76B9A))
    val successGel = GelColors(Color(0xFFB6FFDE), Color(0xFF6EEDB5), Color(0xFF42C991), Color(0xFF4FDFAB))

    val darkTransferLiquid = LiquidColors(Color(0xFFEC9334), Color(0xFFFFB347), Color(0xFFFFD68B), DarkExtendedColors.liquidTube)
    val lightTransferLiquid = LiquidColors(Color(0xFF935013), Color(0xFFAD5F13), Color(0xFFAA6414), LightExtendedColors.liquidTube)
    val darkSuccessLiquid = LiquidColors(Color(0xFF36C695), Color(0xFF6EEDB5), Color(0xFFB0FFE5), DarkExtendedColors.liquidTube)
    val lightSuccessLiquid = LiquidColors(Color(0xFF0A684E), Color(0xFF087D63), Color(0xFF127C70), LightExtendedColors.liquidTube)
    val mediaLiquid = LiquidColors(
        Color(0xFF964EF9), Color(0xFFCC72F7), Color(0xFFFF93E1), Color(0xF023153B),
        quarter = Color(0xFFB25DFB), threeQuarter = Color(0xFFE882EB),
    )
    val darkStorageOther = LiquidColors(Color(0xFF8469A5), Color(0xFF9580B1), Color(0xFFAD93C5), DarkExtendedColors.liquidTube)
    val lightStorageOther = LiquidColors(Color(0xFF62537E), Color(0xFF796392), Color(0xFF725A8B), LightExtendedColors.liquidTube)
}

val LocalFinboyColors = staticCompositionLocalOf { DarkExtendedColors }

val LocalReduceMotion = compositionLocalOf { false }

internal fun readSystemReduceMotion(context: Context): Boolean {
    val scale = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
    }.getOrDefault(1f)
    return scale == 0f
}

@Composable
fun rememberSystemReduceMotion(): Boolean = rememberPlatformReduceMotion() || LocalReduceMotion.current

/** Reads the platform setting independently of Finboy’s in-app motion level. */
@Composable
internal fun rememberPlatformReduceMotion(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var systemReduced by remember(context) { mutableStateOf(readSystemReduceMotion(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemReduced = readSystemReduceMotion(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return systemReduced
}

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFC9A2FD),
    onPrimary = Color(0xFF190A33),
    primaryContainer = Color(0xFF2F1854),
    onPrimaryContainer = Color(0xFFEEE1FF),
    secondary = Color(0xFFF482D6),
    onSecondary = Color(0xFF320849),
    secondaryContainer = Color(0xFF502460),
    onSecondaryContainer = Color(0xFFF7DBFF),
    tertiary = Color(0xFFFF93E1),
    onTertiary = Color(0xFF460D36),
    tertiaryContainer = Color(0xFF64234F),
    onTertiaryContainer = Color(0xFFFFD9EF),
    surfaceTint = Color(0xFFC9A2FD),
    background = Color(0xFF080511),
    onBackground = Color(0xFFF5F2FA),
    surface = Color(0xFF0E0A18),
    onSurface = Color(0xFFF5F2FA),
    surfaceVariant = Color(0xFF282236),
    onSurfaceVariant = Color(0xFFC0BACE),
    surfaceContainerLowest = Color(0xFF0A0713),
    surfaceContainerLow = Color(0xFF0E0A18),
    surfaceContainer = Color(0xFF151121),
    surfaceContainerHigh = Color(0xFF1B1727),
    surfaceContainerHighest = Color(0xFF282236),
    outline = Color(0xFF83789C),
    outlineVariant = Color(0xFF2B2540),
    error = Color(0xFFFE7B90),
    onError = Color(0xFF3D0012),
    errorContainer = Color(0xFF5A1630),
    onErrorContainer = Color(0xFFFFD9E0),
    scrim = Color(0xB805030A),
    inversePrimary = Color(0xFF6636C5),
    inverseSurface = Color(0xFFEDE1FF),
    inverseOnSurface = Color(0xFF2B1B46),
    surfaceBright = Color(0xFF282236),
    surfaceDim = Color(0xFF0A0713),
    primaryFixed = Color(0xFFE9DDFF),
    primaryFixedDim = Color(0xFFCFB5FF),
    onPrimaryFixed = Color(0xFF1B0A3D),
    onPrimaryFixedVariant = Color(0xFF402477),
    secondaryFixed = Color(0xFFF7DAFF),
    secondaryFixedDim = Color(0xFFEDB3FF),
    onSecondaryFixed = Color(0xFF320849),
    onSecondaryFixedVariant = Color(0xFF542165),
    tertiaryFixed = Color(0xFFFFD8EF),
    tertiaryFixedDim = Color(0xFFFFB0DE),
    onTertiaryFixed = Color(0xFF460D36),
    onTertiaryFixedVariant = Color(0xFF69254F),
)

internal val LightColors = lightColorScheme(
    primary = Color(0xFF6636C5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE9DDFF),
    onPrimaryContainer = Color(0xFF23104F),
    secondary = Color(0xFF9A3FD0),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF6D8FF),
    onSecondaryContainer = Color(0xFF370B50),
    tertiary = Color(0xFFC7388F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8EF),
    onTertiaryContainer = Color(0xFF4E0C37),
    surfaceTint = Color(0xFF6636C5),
    background = Color(0xFFF8F5FC),
    onBackground = Color(0xFF21172C),
    surface = Color(0xFFFFFCFF),
    onSurface = Color(0xFF21172C),
    surfaceVariant = Color(0xFFECE5F6),
    onSurfaceVariant = Color(0xFF5D506D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAF7FD),
    surfaceContainer = Color(0xFFF3EEF9),
    surfaceContainerHigh = Color(0xFFECE5F6),
    surfaceContainerHighest = Color(0xFFE4DAF2),
    outline = Color(0xFF8372A5),
    outlineVariant = Color(0xFFDCD1E9),
    error = Color(0xFFC22B55),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFD9E0),
    onErrorContainer = Color(0xFF4D0822),
    scrim = Color(0xB805030A),
    inversePrimary = Color(0xFFC9A2FD),
    inverseSurface = Color(0xFF302344),
    inverseOnSurface = Color(0xFFF6EAFF),
    surfaceBright = Color(0xFFFCF9FF),
    surfaceDim = Color(0xFFE4DAF2),
    primaryFixed = Color(0xFFE9DDFF),
    primaryFixedDim = Color(0xFFCFB5FF),
    onPrimaryFixed = Color(0xFF1B0A3D),
    onPrimaryFixedVariant = Color(0xFF402477),
    secondaryFixed = Color(0xFFF7DAFF),
    secondaryFixedDim = Color(0xFFEDB3FF),
    onSecondaryFixed = Color(0xFF320849),
    onSecondaryFixedVariant = Color(0xFF542165),
    tertiaryFixed = Color(0xFFFFD8EF),
    tertiaryFixedDim = Color(0xFFFFB0DE),
    onTertiaryFixed = Color(0xFF460D36),
    onTertiaryFixedVariant = Color(0xFF69254F),
)

private val FinboyMaterialShapes = Shapes(
    extraSmall = FinboyShapes.xs,
    small = FinboyShapes.small,
    medium = FinboyShapes.card,
    large = FinboyShapes.hero,
    extraLarge = FinboyShapes.dialog,
)

@OptIn(ExperimentalTextApi::class)
val FinboyWordmarkFamily = FontFamily(
    listOf(500, 550, 600, 650).map { weight ->
        Font(
            resId = R.font.fredoka,
            weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
        )
    },
)

@OptIn(ExperimentalTextApi::class)
private fun googleSansFlex(roundness: Float, vararg weights: Int) = FontFamily(
    weights.map { weight ->
        Font(
            resId = R.font.google_sans_flex,
            weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight),
                FontVariation.Setting("ROND", roundness),
            ),
        )
    },
)

private val DisplayFamily = googleSansFlex(60f, 650, 680, 700)
private val HeadlineFamily = googleSansFlex(52f, 600, 650, 680, 700)
private val TitleFamily = googleSansFlex(25f, 550, 600, 650, 680, 700)
private val TextFamily = googleSansFlex(0f, 400, 500, 550, 600, 650, 700)

private fun flex(family: FontFamily, size: Int, height: Int, weight: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = family,
    fontWeight = FontWeight(weight),
    fontSynthesis = FontSynthesis.None,
    fontSize = size.sp,
    lineHeight = height.sp,
    letterSpacing = tracking.sp,
)

private val FinboyTypography = Typography(
    displayLarge = flex(DisplayFamily, 57, 64, 680, -0.8),
    displayMedium = flex(DisplayFamily, 45, 52, 680, -0.65),
    displaySmall = flex(DisplayFamily, 36, 42, 650, -0.4),
    headlineLarge = flex(HeadlineFamily, 32, 38, 680, -0.4),
    headlineMedium = flex(HeadlineFamily, 26, 32, 680, -0.3),
    headlineSmall = flex(HeadlineFamily, 22, 28, 650, -0.2),
    titleLarge = flex(TitleFamily, 20, 26, 650, -0.2),
    titleMedium = flex(TitleFamily, 16, 22, 600),
    titleSmall = flex(TitleFamily, 14, 20, 600),
    bodyLarge = flex(TextFamily, 16, 24, 400),
    bodyMedium = flex(TextFamily, 14, 20, 400, 0.1),
    bodySmall = flex(TextFamily, 12, 17, 400, 0.15),
    labelLarge = flex(TextFamily, 14, 20, 600, 0.1),
    labelMedium = flex(TextFamily, 12, 16, 600, 0.1),
    labelSmall = flex(TextFamily, 11, 15, 550, 0.1),
)

/** Google Sans Flex supplies its own tabular figures for changing counts and times. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

object FinboyTheme {
    val colors: FinboyExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFinboyColors.current
}

/** Dark is the product default. Callers explicitly resolve System mode. */
@Composable
fun FinboyTheme(
    darkTheme: Boolean = true,
    reduceMotion: Boolean = rememberSystemReduceMotion(),
    motionLevel: JellyMotionLevel = LocalJellyMotionLevel.current,
    tiltEnabled: Boolean = LocalJellyTiltEnabled.current,
    content: @Composable () -> Unit,
) {
    val resolvedMotion = resolveJellyMotionLevel(motionLevel, reduceMotion || LocalReduceMotion.current)
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors
    val scheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(
        LocalFinboyColors provides extended,
        LocalContentColor provides scheme.onSurface,
        LocalReduceMotion provides (resolvedMotion == JellyMotionLevel.Still),
        LocalJellyMotionLevel provides resolvedMotion,
        LocalJellyTiltEnabled provides tiltEnabled,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = FinboyTypography,
            shapes = FinboyMaterialShapes,
            content = content,
        )
    }
}
