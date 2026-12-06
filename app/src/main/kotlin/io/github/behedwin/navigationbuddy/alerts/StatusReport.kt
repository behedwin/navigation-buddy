package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.StatusItem
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** Distance and time of the ride so far, for status reports. Feed it every fix. Pure. */
class RideStats {
  var startMs: Long? = null
    private set
  var distanceM = 0.0
    private set
  /** Time spent moving (faster than [Defaults.STATUS_MOVING_KMH]). */
  var movingMs = 0L
    private set
  private var lastPoint: GeoPoint? = null
  private var lastMs: Long? = null

  fun update(p: GeoPoint, timeMs: Long, speedKmh: Double, accuracyM: Double) {
    if (startMs == null) startMs = timeMs
    val prevMs = lastMs
    if (prevMs != null && timeMs > prevMs && speedKmh >= Defaults.STATUS_MOVING_KMH) {
      // Long gaps (no fixes in a tunnel) still count, but not absurd ones.
      movingMs += (timeMs - prevMs).coerceAtMost(60_000)
    }
    lastMs = timeMs
    if (accuracyM > Defaults.STATUS_MAX_ACCURACY_M) return
    val prev = lastPoint
    if (prev != null && speedKmh >= Defaults.STATUS_MOVING_KMH) distanceM += Geo.distance(prev, p)
    lastPoint = p
  }

  fun elapsedMs(nowMs: Long) = startMs?.let { nowMs - it } ?: 0L
  fun averageKmh(): Double? = if (movingMs < 60_000) null else distanceM / (movingMs / 1000.0) * 3.6
}

/** What a status report can say. Null where unknown. */
data class StatusFacts(
  val speedKmh: Double?,
  val roadRef: String?,
  val roadName: String?,
  val headingDeg: Double?,
  val maxSpeedKmh: Int?,
  val distanceM: Double,
  val elapsedMs: Long,
  val averageKmh: Double?,
  /** Time of day, already formatted for [lang] ("14.32"). */
  val clock: String?,
)

/** Words a status report from [StatusFacts] for the chosen [StatusItem]s. Pure apart from [AlertTexts]. */
object StatusReport {
  fun compose(f: StatusFacts, items: Set<StatusItem>, texts: AlertTexts, lang: String): String {
    val out = ArrayList<String>()
    val speed = f.speedKmh?.takeIf { StatusItem.SPEED in items && !it.isNaN() }?.roundToInt()
    val road = if (StatusItem.ROAD in items) road(f, texts, lang) else null
    when {
      speed != null && road != null -> out += texts.get(AlertString.STATUS_SPEED_ON, lang, speed, road)
      speed != null -> out += texts.get(AlertString.STATUS_SPEED, lang, speed)
      road != null -> out += texts.get(AlertString.STATUS_ON, lang, road)
    }
    if (StatusItem.LIMIT in items) f.maxSpeedKmh?.let { out += texts.get(AlertString.STATUS_LIMIT, lang, it) }
    if (StatusItem.DIRECTION in items) f.headingDeg?.takeIf { !it.isNaN() }?.let {
      out += texts.get(AlertString.STATUS_HEADING, lang, texts.get(compass(it), lang))
    }
    val dist = if (StatusItem.DISTANCE in items && f.distanceM >= 100) km(f.distanceM, texts, lang) else null
    val time = if (StatusItem.DURATION in items && f.elapsedMs >= 60_000) duration(f.elapsedMs, texts, lang) else null
    when {
      dist != null && time != null -> out += texts.get(AlertString.STATUS_SO_FAR, lang, dist, time)
      dist != null -> out += texts.get(AlertString.STATUS_DISTANCE, lang, dist)
      time != null -> out += texts.get(AlertString.STATUS_DURATION, lang, time)
    }
    if (StatusItem.AVERAGE in items) f.averageKmh?.let { out += texts.get(AlertString.STATUS_AVERAGE, lang, it.roundToInt()) }
    if (StatusItem.CLOCK in items) f.clock?.let { out += texts.get(AlertString.STATUS_CLOCK, lang, it) }
    if (out.isEmpty()) return ""
    return (listOf(texts.get(AlertString.STATUS_INTRO, lang)) + out).joinToString(" ")
  }

  /** The road as said: "E4", "road 70", or its name. */
  fun road(f: StatusFacts, texts: AlertTexts, lang: String): String? {
    val ref = f.roadRef?.split(';')?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
    return when {
      ref == null -> f.roadName?.takeIf { it.isNotBlank() }
      ref.startsWith("E") -> ref.replace(" ", "")
      else -> texts.get(AlertString.ROAD_NUMBER, lang, ref)
    }
  }

  fun compass(deg: Double): AlertString {
    val i = (((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8
    return listOf(
      AlertString.DIR_N, AlertString.DIR_NE, AlertString.DIR_E, AlertString.DIR_SE,
      AlertString.DIR_S, AlertString.DIR_SW, AlertString.DIR_W, AlertString.DIR_NW,
    )[i]
  }

  /** "42 kilometres" (one decimal below 10 km). */
  fun km(m: Double, texts: AlertTexts, lang: String): String {
    val nf = NumberFormat.getNumberInstance(Locale.forLanguageTag(lang)).apply { maximumFractionDigits = if (m < 10_000) 1 else 0 }
    return texts.get(AlertString.KM, lang, nf.format(m / 1000.0))
  }

  /** "one hour and 5 minutes". */
  fun duration(ms: Long, texts: AlertTexts, lang: String): String {
    val total = (ms / 60_000).toInt()
    val h = total / 60
    val m = total % 60
    val hours = when (h) { 0 -> null; 1 -> texts.get(AlertString.HOUR_ONE, lang); else -> texts.get(AlertString.HOURS, lang, h) }
    val minutes = when (m) { 0 -> null; 1 -> texts.get(AlertString.MINUTE_ONE, lang); else -> texts.get(AlertString.MINUTES, lang, m) }
    return when {
      hours != null && minutes != null -> texts.get(AlertString.AND, lang, hours, minutes)
      else -> hours ?: minutes ?: texts.get(AlertString.MINUTE_ONE, lang)
    }
  }
}
