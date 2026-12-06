package io.github.behedwin.navigationbuddy.ui

import java.util.Locale
import kotlin.math.roundToInt

/** "350 m", "1,2 km", "12 km" – follows the device locale for the decimal mark. */
fun formatDistance(m: Double, locale: Locale = Locale.getDefault()): String = when {
  m < 950 -> "${((m / 50).roundToInt() * 50).coerceAtLeast(50)} m"
  m < 9_950 -> String.format(locale, "%.1f km", m / 1000)
  else -> "${(m / 1000).roundToInt()} km"
}

fun formatUsd(v: Double, locale: Locale = Locale.getDefault()): String =
  if (v < 0.995) String.format(locale, "%.2f USD", v) else String.format(locale, "%.1f USD", v)
