@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import it.homecinema.tv.R

// Inter (SIL OFL, see docs/licenses).
private val AppFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

// Neutral grays: tv-material's unset values tend towards purple.
/** Text and background when focused (light pill). */
val Light = Color(0xFFF5F5F7)
/** Surface, and text on [Light]. */
val Dark = Color(0xFF1C1C1E)
/** Background of cards and tiles without an image. */
val Raised = Color(0xFF2C2C2E)
/** Pill of the selected item without focus, the same on every screen ([Light] at 22%, text [Light]). */
val SelectedFaint = Color(0x38F5F5F7)
/** Scrims over the backdrops. */
val Scrim = Color.Black
/** Unselected round buttons (60% of [Raised]). */
val Glass = Color(0x992C2C2E)
/** Track of the progress bars (white at 30%). */
val Track = Color(0x4DFFFFFF)

// Glass of the 4K design (docs/UI_DESIGN.md §A). No blur on API 28: 78% opacity
// is enough for about 6:1 contrast even over a white backdrop.
/** Pill of the tab bar, menu button, status pill ([Dark] at 78%). */
val BarGlass = Color(0xC71C1C1E)
/** Container of the tab bar while the row has focus. */
val BarGlassFocused = Color(0xE63A3A3C)
/** Player menu, alerts, error card. */
val PopupGlass = Color(0xE62A2A2C)
/** 1 dp outline on the glass (white at 10%). */
val GlassStroke = Color(0x1AFFFFFF)
/** Already-buffered part of the player bar (white at 45%). */
val Buffered = Color(0x73FFFFFF)

private val FilmColors = darkColorScheme(
    primary = Light,
    onPrimary = Dark,
    primaryContainer = Raised,
    onPrimaryContainer = Light,
    secondary = Light,
    onSecondary = Dark,
    secondaryContainer = Raised,
    onSecondaryContainer = Light,
    background = Color.Black,
    onBackground = Light,
    surface = Dark,
    onSurface = Light,
    surfaceVariant = Raised,
    onSurfaceVariant = Color(0xFFD1D1D6), // lighter: small gray text softens with the 2x magnification
    surfaceTint = Light,
    inverseSurface = Light,
    inverseOnSurface = Dark,
    border = Light,
    borderVariant = Color(0xFF48484A),
)

private fun style(
    size: Int,
    weight: FontWeight,
    lineHeight: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
) = TextStyle(
    fontFamily = AppFontFamily,
    fontSize = size.sp,
    fontWeight = weight,
    lineHeight = lineHeight,
    letterSpacing = letterSpacing,
)

// Scale from docs/METADATA_PLAN.md §1 (tightened in the Dec 2026 style review: 36/26/20/17). No text below 12 sp.
private val FilmTypography = Typography(
    displaySmall = style(36, FontWeight.Bold, letterSpacing = (-0.5).sp), // title without a logo
    headlineMedium = style(26, FontWeight.Bold),
    titleLarge = style(20, FontWeight.SemiBold), // row titles
    titleMedium = style(17, FontWeight.Medium), // list rows
    titleSmall = style(14, FontWeight.Medium),
    bodyLarge = style(16, FontWeight.Normal, lineHeight = 22.sp), // plot summaries
    bodyMedium = style(14, FontWeight.Normal),
    bodySmall = style(13, FontWeight.Normal, lineHeight = 18.sp), // character, year (13 sp: legible from 3 m)
    labelLarge = style(14, FontWeight.SemiBold), // tabs, buttons
    labelMedium = style(12, FontWeight.SemiBold), // badges, A-Z index
)

@Composable
fun FilmTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FilmColors,
        typography = FilmTypography,
        content = content,
    )
}
