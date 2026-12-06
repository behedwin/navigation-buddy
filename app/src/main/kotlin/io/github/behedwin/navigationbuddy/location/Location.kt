package io.github.behedwin.navigationbuddy.location

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.settings.Defaults
import kotlinx.coroutines.flow.Flow

/** One position sample. */
data class LocationFix(
  val point: GeoPoint,
  val timeMs: Long,
  /** m/s, NaN when unknown. */
  val speedMps: Double = Double.NaN,
  /** Degrees from the device, NaN when unknown. Noisy at low speed: prefer [HeadingEstimator]. */
  val bearingDeg: Double = Double.NaN,
  val accuracyM: Double = 10.0,
) {
  val speedKmh get() = if (speedMps.isNaN()) Double.NaN else speedMps * 3.6
}

enum class LocationSourceType { GPS, SIMULATION }

interface LocationSource {
  val type: LocationSourceType
  /** Cold flow of fixes, about one per second while collected. */
  fun fixes(): Flow<LocationFix>
}

/**
 * Estimates heading and speed from recent positions rather than trusting the device bearing,
 * which jumps around at low speed. Keeps the last heading while standing still.
 */
class HeadingEstimator(private val minMoveM: Double = Defaults.HEADING_MIN_MOVE_M) {
  private val history = ArrayDeque<LocationFix>()
  var headingDeg: Double = Double.NaN
    private set
  var speedMps: Double = 0.0
    private set

  fun update(fix: LocationFix): Double {
    history.addLast(fix)
    while (history.size > 20) history.removeFirst()
    // Use the most recent earlier fix that is at least minMoveM away.
    val anchor = history.asReversed().drop(1).firstOrNull { Geo.distance(it.point, fix.point) >= minMoveM }
    if (anchor != null) {
      val b = Geo.bearing(anchor.point, fix.point)
      headingDeg = if (headingDeg.isNaN()) b else smooth(headingDeg, b, 0.6)
    } else if (headingDeg.isNaN() && !fix.bearingDeg.isNaN() && !fix.speedMps.isNaN() && fix.speedMps > 3) {
      headingDeg = fix.bearingDeg
    }
    speedMps = when {
      !fix.speedMps.isNaN() -> fix.speedMps
      history.size >= 2 -> {
        val prev = history[history.size - 2]
        val dt = (fix.timeMs - prev.timeMs) / 1000.0
        if (dt > 0) Geo.distance(prev.point, fix.point) / dt else speedMps
      }
      else -> 0.0
    }
    return headingDeg
  }

  fun reset() {
    history.clear(); headingDeg = Double.NaN; speedMps = 0.0
  }

  private fun smooth(old: Double, new: Double, alpha: Double): Double =
    Geo.normalize(old + alpha * Geo.angleDiff(old, new))
}
