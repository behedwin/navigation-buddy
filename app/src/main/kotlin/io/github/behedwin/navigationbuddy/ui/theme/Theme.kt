package io.github.behedwin.navigationbuddy.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** The app's palette. Dark only: the app is used glanced at in a holder or not at all. */
object Palette {
  val Background = Color(0xFF0E1116)
  val Surface = Color(0xFF161B22)
  val SurfaceRaised = Color(0xFF1E2530)
  val Outline = Color(0xFF2A313C)
  val TextPrimary = Color(0xFFE6E8EB)
  val TextSecondary = Color(0xFF9AA4B2)
  val Accent = Color(0xFF4FD1C5)
  val AccentDim = Color(0xFF1F4F4B)
  val OnAccent = Color(0xFF06201E)
  val Warning = Color(0xFFF5B544)
  val WarningDim = Color(0xFF4A3A17)
  val Error = Color(0xFFFF6B6B)
  val ErrorDim = Color(0xFF4A2020)
}

private val colors = darkColorScheme(
  primary = Palette.Accent,
  onPrimary = Palette.OnAccent,
  primaryContainer = Palette.AccentDim,
  onPrimaryContainer = Palette.TextPrimary,
  secondary = Palette.TextSecondary,
  onSecondary = Palette.Background,
  secondaryContainer = Palette.SurfaceRaised,
  onSecondaryContainer = Palette.TextPrimary,
  tertiary = Palette.Warning,
  onTertiary = Palette.Background,
  tertiaryContainer = Palette.WarningDim,
  onTertiaryContainer = Palette.TextPrimary,
  error = Palette.Error,
  onError = Palette.Background,
  errorContainer = Palette.ErrorDim,
  onErrorContainer = Palette.TextPrimary,
  background = Palette.Background,
  onBackground = Palette.TextPrimary,
  surface = Palette.Background,
  onSurface = Palette.TextPrimary,
  surfaceVariant = Palette.Surface,
  onSurfaceVariant = Palette.TextSecondary,
  surfaceContainerLowest = Palette.Background,
  surfaceContainerLow = Palette.Surface,
  surfaceContainer = Palette.Surface,
  surfaceContainerHigh = Palette.SurfaceRaised,
  surfaceContainerHighest = Palette.SurfaceRaised,
  outline = Palette.Outline,
  outlineVariant = Palette.Outline,
  inverseSurface = Palette.TextPrimary,
  inverseOnSurface = Palette.Background,
  inversePrimary = Palette.AccentDim,
  scrim = Color.Black,
)

private val base = Typography()

private val typography = Typography(
  displaySmall = base.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
  headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
  headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
  titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
  titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium, fontSize = 17.sp),
  bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
  bodyMedium = base.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp),
  labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp),
)

@Immutable
data class ExtraColors(val warning: Color, val warningDim: Color, val textSecondary: Color)

val LocalExtraColors = staticCompositionLocalOf {
  ExtraColors(Palette.Warning, Palette.WarningDim, Palette.TextSecondary)
}

@Composable
fun NavigationBuddyTheme(content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = colors, typography = typography) {
    // Text outside a Surface would otherwise default to black.
    CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
  }
}

/** Small helper for secondary text without hunting in the color scheme. */
val SecondaryText: TextStyle
  @Composable get() = MaterialTheme.typography.bodyMedium.copy(color = Palette.TextSecondary)
