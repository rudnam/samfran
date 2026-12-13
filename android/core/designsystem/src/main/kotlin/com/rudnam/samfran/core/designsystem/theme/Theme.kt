package com.rudnam.samfran.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rudnam.samfran.core.designsystem.R

/** A pair of colours: a soft ground and the ink on it. */
@Immutable
data class Pair2(val bg: Color, val ink: Color)

/** One person's colours (styles.css --a-* / --b-*): soft ground, text, solid, and text on solid. */
@Immutable
data class PersonColors(val bg: Color, val text: Color, val solid: Color, val on: Color)

/**
 * Burnt orange: a warm cream page, deep orange for the main action and
 * links, and the icon's heart red for alerts. The tokens at the top of web/src/styles.css, light and dark, so
 * the app and the website look the same. Material 3's roles are filled from
 * these, so its components look like the app.
 */
@Immutable
data class SamFranColors(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val sunken: Color,
    /** What's picked: the tab, a notice. */
    val highlight: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val divider: Color,
    /** Burnt orange: the main action. */
    val accent: Color,
    val accentText: Color,
    /** Burnt orange as text and links. */
    val accentInk: Color,
    /** Heart red: alerts, today, and what's new. */
    val heart: Color,
    val heartText: Color,
    val star: Color,
    val starOff: Color,
    val danger: Color,
    /** The first to join (Fran) is red, the second (Sam) orange. */
    val a: PersonColors,
    val b: PersonColors,
    val tileYellow: Pair2,
    val tileGreen: Pair2,
    val tileRed: Pair2,
    val tileOrange: Pair2,
    val tileBlue: Pair2,
    val tilePurple: Pair2,
    /** A calendar day's square, by kind of shift (.cal-day.*). */
    val calEarly: Pair2,
    val calMiddle: Pair2,
    val calLate: Pair2,
    val calNight: Pair2,
    /** 有休 (paid leave): like a day off, with a faint mint wash. */
    val calLeave: Pair2,
    val calTraining: Pair2,
    /** A chart's bars, and the picked one (the screen time week). Android only: the website has no charts. */
    val bar: Color,
    val barPicked: Color,
)

/** The shift dots, the same in light and dark (.shift-dot.*). */
object ShiftDotColors {
    val early = Color(0xFFF5B301)
    val middle = Color(0xFF2E9E5B)
    val late = Color(0xFFF08A24)
    val night = Color(0xFF5B4BC4)
    val off = Color(0xFFB9E6C8)
    val leave = Color(0xFF9FD8D0)
    val training = Color(0xFF9AA4B2)
}

val LightSamFranColors = SamFranColors(
    isDark = false,
    bg = Color(0xFFFDF6EE),
    surface = Color(0xFFFFFDFA),
    sunken = Color(0xFFF5E8D8),
    highlight = Color(0xFFFBE0C6),
    text = Color(0xFF241F1C),
    muted = Color(0xFF7A6C5F),
    border = Color(0xFFF0E1CF),
    divider = Color(0xFFF4E8DA),
    accent = Color(0xFFB9520C),
    accentText = Color(0xFFFFFFFF),
    accentInk = Color(0xFFA3480B),
    heart = Color(0xFFE0402F),
    heartText = Color(0xFFFFFFFF),
    star = Color(0xFFF2A31B),
    starOff = Color(0xFFEDDCC6),
    danger = Color(0xFFB3261E),
    a = PersonColors(Color(0xFFFFE1DC), Color(0xFFA8291A), Color(0xFFE0402F), Color(0xFFFFFFFF)),
    b = PersonColors(Color(0xFFFFE7D1), Color(0xFF964400), Color(0xFFFF8A1F), Color(0xFF241F1C)),
    tileYellow = Pair2(Color(0xFFFFF0C7), Color(0xFF835500)),
    tileGreen = Pair2(Color(0xFFE0F2E2), Color(0xFF23653A)),
    tileRed = Pair2(Color(0xFFFFE1DC), Color(0xFFA8291A)),
    tileOrange = Pair2(Color(0xFFFBE6CC), Color(0xFF85490F)),
    tileBlue = Pair2(Color(0xFFE3E8FB), Color(0xFF2F4AA0)),
    tilePurple = Pair2(Color(0xFFF1E3F6), Color(0xFF7A2F8F)),
    calEarly = Pair2(Color(0xFFFFE9A8), Color(0xFF5C4300)),
    calMiddle = Pair2(Color(0xFFC9EFD6), Color(0xFF0F4D2A)),
    calLate = Pair2(Color(0xFFFFD6AD), Color(0xFF6B3100)),
    calNight = Pair2(Color(0xFFDCD6FF), Color(0xFF2F2480)),
    calLeave = Pair2(Color(0xFFEEF7F2), Color(0xFF4F7A63)),
    calTraining = Pair2(Color(0xFFDFE4EA), Color(0xFF37404C)),
    bar = Color(0xFFC8692C),
    barPicked = Color(0xFF8A3A08),
)

val DarkSamFranColors = SamFranColors(
    isDark = true,
    bg = Color(0xFF17120E),
    surface = Color(0xFF221B15),
    sunken = Color(0xFF2D241C),
    highlight = Color(0xFF45291A),
    text = Color(0xFFF7EFE4),
    muted = Color(0xFFAE9F8F),
    border = Color(0xFF382C22),
    divider = Color(0xFF2E251D),
    accent = Color(0xFFFF9A4D),
    accentText = Color(0xFF1C1714),
    accentInk = Color(0xFFFFB27A),
    heart = Color(0xFFFF6B57),
    heartText = Color(0xFF1C1714),
    star = Color(0xFFF2A31B),
    starOff = Color(0xFF463A30),
    danger = Color(0xFFFFB4A9),
    a = PersonColors(Color(0xFF4A1D16), Color(0xFFFFB4A6), Color(0xFFFF6B57), Color(0xFF1C1714)),
    b = PersonColors(Color(0xFF45290F), Color(0xFFFFC58F), Color(0xFFFF9A3D), Color(0xFF1C1714)),
    tileYellow = Pair2(Color(0xFF3D3214), Color(0xFFFFD877)),
    tileGreen = Pair2(Color(0xFF183424), Color(0xFF8FDCAB)),
    tileRed = Pair2(Color(0xFF44201A), Color(0xFFFFAB9B)),
    tileOrange = Pair2(Color(0xFF3E2A14), Color(0xFFF0C48E)),
    tileBlue = Pair2(Color(0xFF1D2747), Color(0xFFA9BBFF)),
    tilePurple = Pair2(Color(0xFF34203B), Color(0xFFE2B4F0)),
    calEarly = Pair2(Color(0xFF57440A), Color(0xFFFFE08A)),
    calMiddle = Pair2(Color(0xFF1C4A30), Color(0xFFA6E8BF)),
    calLate = Pair2(Color(0xFF5C3410), Color(0xFFFFC993)),
    calNight = Pair2(Color(0xFF37307A), Color(0xFFD3CCFF)),
    calLeave = Pair2(Color(0xFF1F2C26), Color(0xFFA6CDB7)),
    calTraining = Pair2(Color(0xFF3A424D), Color(0xFFD5DBE3)),
    bar = Color(0xFFA0552A),
    barPicked = Color(0xFFDD7F3A),
)

private val LocalSamFranColors = staticCompositionLocalOf { LightSamFranColors }

private fun SamFranColors.asColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = accentText,
        primaryContainer = highlight,
        onPrimaryContainer = text,
        secondary = muted,
        onSecondary = surface,
        secondaryContainer = sunken,
        onSecondaryContainer = text,
        tertiary = b.solid,
        onTertiary = b.on,
        tertiaryContainer = b.bg,
        onTertiaryContainer = b.text,
        background = bg,
        onBackground = text,
        surface = bg,
        onSurface = text,
        surfaceVariant = sunken,
        onSurfaceVariant = muted,
        surfaceTint = Color.Transparent,
        surfaceBright = surface,
        surfaceDim = bg,
        surfaceContainerLowest = surface,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = sunken,
        inverseSurface = text,
        inverseOnSurface = bg,
        inversePrimary = accentInk,
        // Field borders: a soft warm line, not the grey of muted text, so outlined fields sit as quietly as the website's.
        outline = if (isDark) Color(0xFF4C3B2D) else Color(0xFFE0C8AE),
        outlineVariant = border,
        error = danger,
        onError = surface,
        scrim = Color(0xFF1C140C).copy(alpha = 0.42f),
    )
}

/** Plus Jakarta Sans, as on the website (converted by android/fonts.py). Japanese falls back to the phone's font. */
val Jakarta = FontFamily(
    Font(R.font.jakarta_regular, FontWeight.Normal),
    Font(R.font.jakarta_semibold, FontWeight.SemiBold),
    Font(R.font.jakarta_bold, FontWeight.Bold),
    Font(R.font.jakarta_extrabold, FontWeight.ExtraBold),
)

private val base = TextStyle(fontFamily = Jakarta)

/**
 * The website's type: 30sp extra-bold display headings with tight tracking
 * (.display), bold section headings (h2), 16sp text.
 */
val SamFranTypography = Typography(
    displaySmall = base.copy(fontSize = 30.sp, lineHeight = 35.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em),
    headlineMedium = base.copy(fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em),
    headlineSmall = base.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
    titleLarge = base.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
    titleMedium = base.copy(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold),
    titleSmall = base.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.copy(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = base.copy(fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = base.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
    labelLarge = base.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = base.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = base.copy(fontSize = 11.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.04.em),
)

/** The website's radii: 12 for fields and buttons (--radius), 20 for cards (--radius-lg). */
private val SamFranShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** The app's theme. [darkTheme] follows Us › Appearance; by default, the phone. No dynamic colour: SamFran has its own. */
@Composable
fun SamFranTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) DarkSamFranColors else LightSamFranColors
    CompositionLocalProvider(LocalSamFranColors provides colors) {
        MaterialTheme(colorScheme = colors.asColorScheme(), typography = SamFranTypography, shapes = SamFranShapes, content = content)
    }
}

/** The app's own colours, for what Material's roles don't name (the two people, stars, tiles, shifts). */
object SamFranTheme {
    val colors: SamFranColors
        @Composable @ReadOnlyComposable
        get() = LocalSamFranColors.current
}
