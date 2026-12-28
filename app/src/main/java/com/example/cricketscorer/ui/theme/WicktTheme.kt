package com.example.cricketscorer.ui.theme

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.cricketscorer.R

/**
 * "Nordic Ice / Mint": #1A3636, #40534C and #76ABAE. Every colour in the app comes from here, so
 * light and dark mode always match. Text pairs reach at least 4.5:1 contrast.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF1A3636), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E8E7), onPrimaryContainer = Color(0xFF12292A),
    inversePrimary = Color(0xFF9BCBCD),
    secondary = Color(0xFF40534C), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0EBE9), onSecondaryContainer = Color(0xFF1F302B),
    tertiary = Color(0xFF2F6B6E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFF76ABAE), onTertiaryContainer = Color(0xFF0B1F1F),
    background = Color(0xFFF3F8F7), onBackground = Color(0xFF152625),
    surface = Color(0xFFF3F8F7), onSurface = Color(0xFF152625),
    surfaceVariant = Color(0xFFE2ECEA), onSurfaceVariant = Color(0xFF475A56),
    inverseSurface = Color(0xFF1A3636), inverseOnSurface = Color(0xFFF3F8F7),
    error = Color(0xFFB3312B), onError = Color.White,
    errorContainer = Color(0xFFFADFDC), onErrorContainer = Color(0xFF5C1410),
    outline = Color(0xFF6F827E), outlineVariant = Color(0xFFCBD9D6),
    surfaceBright = Color.White, surfaceDim = Color(0xFFDCE7E5),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE2ECEA)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9BCBCD), onPrimary = Color(0xFF0C2A2B),
    primaryContainer = Color(0xFF2B4A4A), onPrimaryContainer = Color(0xFFD3EAEA),
    inversePrimary = Color(0xFF1A3636),
    secondary = Color(0xFFB5CCC5), onSecondary = Color(0xFF20332D),
    secondaryContainer = Color(0xFF33453F), onSecondaryContainer = Color(0xFFD5E6E0),
    tertiary = Color(0xFF8FC4C7), onTertiary = Color(0xFF0C2A2B),
    tertiaryContainer = Color(0xFF2F5F61), onTertiaryContainer = Color(0xFFD8F0F0),
    background = Color(0xFF0F1B1B), onBackground = Color(0xFFE1EBE9),
    surface = Color(0xFF0F1B1B), onSurface = Color(0xFFE1EBE9),
    surfaceVariant = Color(0xFF263836), onSurfaceVariant = Color(0xFFB4C5C1),
    inverseSurface = Color(0xFFE1EBE9), inverseOnSurface = Color(0xFF152625),
    error = Color(0xFFFFB3AB), onError = Color(0xFF5F1410),
    errorContainer = Color(0xFF7A2620), onErrorContainer = Color(0xFFFFDAD5),
    outline = Color(0xFF7E918C), outlineVariant = Color(0xFF344845),
    surfaceBright = Color(0xFF263836), surfaceDim = Color(0xFF0F1B1B),
    surfaceContainerLowest = Color(0xFF172626), surfaceContainerLow = Color(0xFF172626),
    surfaceContainer = Color(0xFF172626), surfaceContainerHigh = Color(0xFF1C2E2D),
    surfaceContainerHighest = Color(0xFF263836)
)

/** Cricket colours Material has no name for: the scoreboard and what happened on a ball. */
@Immutable
class CricketColors(
    val board: Color, val onBoard: Color, val onBoardQuiet: Color,
    val highlight: Color, val onHighlight: Color,
    val dot: Color, val onDot: Color,
    val four: Color, val onFour: Color,
    val six: Color, val onSix: Color,
    val wicket: Color, val onWicket: Color,
    val extra: Color, val onExtra: Color,
    /** Won / synced / "you're scoring", as text on the page. */
    val good: Color
)

private val LightCricket = CricketColors(
    board = Color(0xFF1A3636), onBoard = Color.White, onBoardQuiet = Color(0xFFB9D3D2),
    highlight = Color(0xFF76ABAE), onHighlight = Color(0xFF0B1F1F),
    dot = Color(0xFFDCE7E5), onDot = Color(0xFF24403F),
    four = Color(0xFF1F7A4D), onFour = Color.White,
    six = Color(0xFF6A4C93), onSix = Color.White,
    wicket = Color(0xFFB3312B), onWicket = Color.White,
    extra = Color(0xFFE9C46A), onExtra = Color(0xFF2A1F00),
    good = Color(0xFF1F7A4D)
)

private val DarkCricket = CricketColors(
    board = Color(0xFF234040), onBoard = Color.White, onBoardQuiet = Color(0xFFB9D3D2),
    highlight = Color(0xFF76ABAE), onHighlight = Color(0xFF0B1F1F),
    dot = Color(0xFF344845), onDot = Color(0xFFE1EBE9),
    four = Color(0xFF86D8AB), onFour = Color(0xFF00391F),
    six = Color(0xFFD5BBF5), onSix = Color(0xFF33194F),
    wicket = Color(0xFFFFB3AB), onWicket = Color(0xFF5F1410),
    extra = Color(0xFFF0D48A), onExtra = Color(0xFF2A1F00),
    good = Color(0xFF86D8AB)
)

private val LocalCricketColors = staticCompositionLocalOf { LightCricket }

val MaterialTheme.cricket: CricketColors
    @Composable get() = LocalCricketColors.current

/** Scores and big numbers. Bundled, so it also works without internet. */
val ScoreFont = FontFamily(Font(R.font.barlow_condensed_bold, FontWeight.Bold))

private fun score(size: Int, line: Int) =
    TextStyle(fontFamily = ScoreFont, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = line.sp)

private val WicktTypography = Typography(
    displayLarge = score(64, 64),
    displayMedium = score(48, 50),
    displaySmall = score(36, 40),
    headlineLarge = score(32, 36),
    headlineMedium = score(28, 32),
    headlineSmall = score(24, 28),
    // 12 sp is the smallest text anywhere in the app.
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
)

private val WicktShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

enum class ThemeMode(val label: String) { SYSTEM("Same as phone"), LIGHT("Light"), DARK("Dark") }

/** My account → Appearance. Kept on this phone only. */
object ThemeStore {
    private const val PREFS = "wickt_theme"
    private const val KEY = "mode"

    var mode by mutableStateOf(ThemeMode.SYSTEM)
        private set

    fun load(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        mode = ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.SYSTEM
    }

    fun set(context: Context, value: ThemeMode) {
        mode = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value.name).apply()
    }
}

@Composable
fun WicktTheme(content: @Composable () -> Unit) {
    val dark = when (ThemeStore.mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = if (dark) DarkColors else LightColors
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        window.statusBarColor = colors.background.toArgb()
        window.navigationBarColor = colors.surfaceContainer.toArgb()
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    CompositionLocalProvider(LocalCricketColors provides if (dark) DarkCricket else LightCricket) {
        MaterialTheme(colorScheme = colors, typography = WicktTypography, shapes = WicktShapes, content = content)
    }
}
