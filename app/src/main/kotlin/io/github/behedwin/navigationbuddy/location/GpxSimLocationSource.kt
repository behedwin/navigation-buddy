package io.github.behedwin.navigationbuddy.location

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * Plays a GPX line back as a stream of fixes, for testing without driving.
 *
 * Speed comes from GPX timestamps when present, otherwise from [defaultSpeedKmh].
 * [speedFactor] and [paused] can be changed while running.
 */
class GpxSimLocationSource(
  private val line: List<GeoPoint>,
  private val timesMs: List<Long?> = emptyList(),
  private val defaultSpeedKmh: Double = 70.0,
  private val tickMs: Long = 1000,
  /** Injected for tests so that no real waiting happens. */
  private val sleep: suspend (Long) -> Unit = { delay(it) },
  private val clock: () -> Long = { System.currentTimeMillis() },
) : LocationSource {
  override val type = LocationSourceType.SIMULATION

  val speedFactor = MutableStateFlow(1.0)
  val paused = MutableStateFlow(false)
  /** Progress along the line in meters, readable by the debug UI. */
  val progressMeters = MutableStateFlow(0.0)
  val totalMeters: Double = Geo.polylineLength(line)

  private val cumulative: DoubleArray = DoubleArray(line.size).also { c ->
    for (i in 1 until line.size) c[i] = c[i - 1] + Geo.distance(line[i - 1], line[i])
  }

  /** Speed (m/s) to use at along-distance [m]: from timestamps if available. */
  private fun speedAt(m: Double): Double {
    val i = segmentIndex(m)
    val t0 = timesMs.getOrNull(i)
    val t1 = timesMs.getOrNull(i + 1)
    if (t0 != null && t1 != null && t1 > t0) {
      val v = (cumulative[i + 1] - cumulative[i]) / ((t1 - t0) / 1000.0)
      if (v in 0.5..70.0) return v
    }
    return defaultSpeedKmh / 3.6
  }

  private fun segmentIndex(m: Double): Int {
    var lo = 0
    var hi = line.size - 1
    while (lo < hi - 1) {
      val mid = (lo + hi) / 2
      if (cumulative[mid] <= m) lo = mid else hi = mid
    }
    return lo
  }

  override fun fixes(): Flow<LocationFix> = flow {
    if (line.size < 2) return@flow
    var along = progressMeters.value
    while (true) {
      if (paused.value) {
        paused.first { !it }
      }
      val v = speedAt(along)
      val p = Geo.pointAt(line, along)
      val ahead = Geo.pointAt(line, (along + 10).coerceAtMost(totalMeters))
      val bearing = if (Geo.distance(p, ahead) > 0.5) Geo.bearing(p, ahead) else Double.NaN
      emit(LocationFix(p, clock(), speedMps = v, bearingDeg = bearing, accuracyM = 5.0))
      if (along >= totalMeters) break
      sleep(tickMs)
      along = (along + v * speedFactor.value * tickMs / 1000.0).coerceAtMost(totalMeters)
      progressMeters.value = along
    }
  }
}
