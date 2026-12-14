package com.cricketsim.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The app's look: quiet, warm and high-contrast.
 *
 * PALETTE. A warm off-white "paper" background and a deep pitch green for
 * the primary colour, with a muted cricket-ball red kept for one small
 * decorative touch. There is a full dark scheme that follows the system
 * setting. Every text pairing was chosen to clear a comfortable margin
 * above WCAG AA rather than just scrape it, because a large part of this
 * app's audience has low vision rather than no vision:
 *   light: body text on paper 15.82:1, secondary text 9.01:1, the green on
 *          paper 8.17:1, white on the green 8.67:1, a control outline 4.41:1,
 *          a hairline 3.63:1 (the 3:1 that borders and controls need).
 *   dark:  body text 16.05:1, secondary text 11.69:1, the mint on the page
 *          11.33:1, a control outline 6.11:1, a hairline 3.83:1.
 * Patch 425 measured every pairing in both schemes and again through four
 * colour-blindness simulations; none falls below its floor. The ball red and the
 * error red were within one percent of each other and are now a clear step apart.
 * Colour is never the only carrier of meaning anywhere in the app.
 *
 * TYPE. Headings use the platform's serif (no font files to ship) for a
 * calmer, more editorial feel; body text is the system sans at a slightly
 * larger size and looser line height than Material's default, because long
 * passages (the About page, the scorecard) are read a lot. All sizes are in
 * `sp`, so they scale with the user's system font size.
 */
// Patch 396: the spacing, touch, shape and size tokens that go with this palette live in Design.kt, in this same
// package. Between this file and that one, every colour, every text size, every spacing value and every minimum
// touch target is decided.
// Patch 425: measured, not picked. Seventeen text and control pairings in each scheme, in light and in dark, and again
// through four colour-blindness simulations; the full table is in the design File of 14 December. No pairing falls
// below its floor. The two reds are now a clear step apart: the ball at A3352A, the error at 8A1C15.

private val LightColors = lightColorScheme(
    primary = Color(0xFF14563A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCEBDD),
    onPrimaryContainer = Color(0xFF0C2B19),
    secondary = Color(0xFF43594B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2EAE3),
    onSecondaryContainer = Color(0xFF14251B),
    tertiary = Color(0xFFA3352A),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFBF8F1),
    onBackground = Color(0xFF14201A),
    surface = Color(0xFFFBF8F1),
    onSurface = Color(0xFF14201A),
    surfaceVariant = Color(0xFFE9EEE7),
    onSurfaceVariant = Color(0xFF3D483F),
    outline = Color(0xFF6B776E),
    outlineVariant = Color(0xFF79857B),
    error = Color(0xFF8A1C15),
    onError = Color(0xFFFFFFFF)
)

// Patch 425: the dark counterpart, measured the same way. Body text 16.05:1, secondary text 11.69:1, a control
// outline 6.11:1, a hairline 3.83:1.

private val DarkColors = darkColorScheme(
    primary = Color(0xFF93D8AC),
    onPrimary = Color(0xFF08210F),
    primaryContainer = Color(0xFF1E4A31),
    onPrimaryContainer = Color(0xFFD5EFDD),
    secondary = Color(0xFFB2CCBA),
    onSecondary = Color(0xFF1D3326),
    secondaryContainer = Color(0xFF2E4A39),
    onSecondaryContainer = Color(0xFFD5EFDD),
    tertiary = Color(0xFFE4695E),
    onTertiary = Color(0xFF3A0A06),
    background = Color(0xFF0D1310),
    onBackground = Color(0xFFE8EFE8),
    surface = Color(0xFF0D1310),
    onSurface = Color(0xFFE8EFE8),
    surfaceVariant = Color(0xFF1E2A22),
    onSurfaceVariant = Color(0xFFC3CFC6),
    outline = Color(0xFF8A968D),
    outlineVariant = Color(0xFF66746B),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF5A120E)
)

private val CricketTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 38.sp,
        lineHeight = 44.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 38.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 31.sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    bodyLarge = TextStyle(
        fontSize = 17.sp,
        lineHeight = 27.sp,
        letterSpacing = 0.1.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 23.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    )
)

/**
 * Patch 453: the disabled state of a control, in this palette's own colours.
 *
 * Material's default disabled button is the text colour at 12 per cent for the fill and 38 per cent for the label. Measured,
 * that is a label at 2.23 to 1 on its own fill in light and 3.06 to 1 in dark: the fill dims, but the label falls well below
 * the 4.5 the rest of this app keeps. Disabled text is exempt from WCAG's contrast rule, which is why it is easy to leave, and
 * why a low-vision player ends up looking at a word they cannot read on a button they cannot press.
 *
 * These two colours keep the state honest and the word legible. The fill is a quiet grey that is clearly not the primary
 * green (light D5D9D1 on paper 1.35 to 1, dark 2A372F on the page 1.51 to 1, so the shape of the button still shows), and
 * the label clears 5.06 to 1 on that fill in light and 5.96 to 1 in dark. The label is dimmer than the enabled white on
 * green at 8.67, so the state is still carried by the colour of the whole control and never by the label alone.
 */
object DisabledControl {
    val fill: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFF2A372F) else Color(0xFFD5D9D1)
    val label: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFFA9B7AC) else Color(0xFF4E5A50)

    /**
     * Patch 455: the edge of a disabled outlined button. Material draws it in the outline colour at 12 per cent, which is
     * 1.15 to 1 on paper and 1.17 to 1 on the dark page: no edge at all, so the control has no shape to see. This is faint
     * on purpose (light A9B0A6, 2.10 to 1 against paper; dark 4A5A50, 2.57 to 1 against the page) and sits at roughly half
     * the strength of the enabled outline at 4.41 and 6.11, so the border still says "off" while the shape of the button
     * survives for a player who cannot see the label's colour.
     */
    val border: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFF4A5A50) else Color(0xFFA9B0A6)
}

@Composable
fun CricketTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = CricketTypography,
        content = content
    )
}
