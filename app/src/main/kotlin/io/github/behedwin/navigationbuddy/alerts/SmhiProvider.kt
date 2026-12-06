package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.net.fetch
import io.github.behedwin.navigationbuddy.settings.Category
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.util.Clock
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.roundToInt

/** One hour of the SMHI point forecast, reduced to what matters on the road. */
data class WeatherHour(
  val timeMs: Long,
  val temperature: Double?,
  val gust: Double?,
  /** km */
  val visibility: Double?,
  /** mm/h */
  val precipitation: Double?,
  /** SMHI predominant_precipitation_type_at_surface: 0 none, 1 rain, 2 thunderstorm, 3 freezing rain, 5 snow... */
  val precipitationType: Int?,
  val thunderProbability: Int?,
)

/** An SMHI impact-based warning area. */
data class WeatherWarning(
  val id: String,
  val level: String,
  val eventCode: String,
  val eventSv: String,
  val eventEn: String,
  val startMs: Long?,
  val endMs: Long?,
  val published: String,
  /** Polygons as rings of points; a MultiPolygon gives several. Holes are ignored. */
  val polygons: List<List<GeoPoint>>,
)

/** Parses SMHI's snow1g point forecast and IBWW warnings. Pure, no Android. */
object SmhiParser {
  private val json = Json { ignoreUnknownKeys = true }

  fun forecast(text: String): List<WeatherHour> {
    val series = json.parseToJsonElement(text).jsonObject["timeSeries"]?.jsonArray ?: return emptyList()
    return series.mapNotNull { e ->
      val o = e.jsonObject
      val time = o["time"]?.jsonPrimitive?.content?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return@mapNotNull null
      val d = o["data"]?.jsonObject ?: return@mapNotNull null
      fun num(k: String) = d[k]?.jsonPrimitive?.doubleOrNull?.takeIf { it != MISSING }
      WeatherHour(
        timeMs = time,
        temperature = num("air_temperature"),
        gust = num("wind_speed_of_gust"),
        visibility = num("visibility_in_air"),
        precipitation = num("precipitation_amount_mean"),
        precipitationType = num("predominant_precipitation_type_at_surface")?.toInt(),
        thunderProbability = num("thunderstorm_probability")?.toInt(),
      )
    }
  }

  fun warnings(text: String): List<WeatherWarning> {
    val root = json.parseToJsonElement(text) as? JsonArray ?: return emptyList()
    return root.flatMap { w ->
      val wo = w.jsonObject
      val event = wo["event"]?.jsonObject
      val code = event?.str("code") ?: return@flatMap emptyList()
      (wo["warningAreas"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { a ->
        val ao = a.jsonObject
        val level = ao["warningLevel"]?.jsonObject?.str("code") ?: return@mapNotNull null
        WeatherWarning(
          id = ao.str("id") ?: return@mapNotNull null,
          level = level,
          eventCode = code,
          eventSv = event.str("sv").orEmpty(),
          eventEn = event.str("en").orEmpty(),
          startMs = ao.str("approximateStart")?.let(::instant),
          endMs = ao.str("approximateEnd")?.let(::instant),
          published = ao.str("published").orEmpty(),
          polygons = ao["area"]?.let(::polygons) ?: emptyList(),
        )
      }
    }
  }

  private fun JsonObject.str(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content
  private fun instant(s: String) = runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()

  /** GeoJSON Feature or geometry: Polygon or MultiPolygon, outer rings only. */
  private fun polygons(e: JsonElement): List<List<GeoPoint>> {
    val o = e.jsonObject
    val g = o["geometry"]?.jsonObject ?: o
    val coords = g["coordinates"]?.jsonArray ?: return emptyList()
    fun ring(r: JsonElement) = r.jsonArray.mapNotNull { p ->
      val xy = p.jsonArray
      val lon = xy.getOrNull(0)?.jsonPrimitive?.doubleOrNull
      val lat = xy.getOrNull(1)?.jsonPrimitive?.doubleOrNull
      if (lon != null && lat != null) GeoPoint(lat, lon) else null
    }
    return when (g.str("type")) {
      "Polygon" -> listOfNotNull(coords.firstOrNull()?.let(::ring))
      "MultiPolygon" -> coords.mapNotNull { poly -> poly.jsonArray.firstOrNull()?.let(::ring) }
      else -> emptyList()
    }
  }

  private const val MISSING = 9999.0
}

/**
 * Turns forecast hours into the road-relevant conditions SMHI expects at a place: "rain",
 * "heavy_rain", "snow", "sleet", "thunder", "fog", "wind", "freezing". Pure logic.
 */
object WeatherRules {
  fun conditions(h: WeatherHour): Set<String> {
    val out = LinkedHashSet<String>()
    val p = h.precipitation ?: 0.0
    val wet = p >= Defaults.WX_MIN_PRECIP_MM
    when (h.precipitationType) {
      2 -> out += "thunder"
      3, 12 -> if (wet) out += "freezing"
      5, 6, 9 -> if (wet) out += "snow"
      4, 7, 8, 10 -> if (wet) out += "sleet"
      1, 11 -> if (p >= Defaults.WX_HEAVY_RAIN_MM) out += "heavy_rain" else if (wet) out += "rain"
    }
    if ((h.thunderProbability ?: 0) >= Defaults.WX_THUNDER_PROBABILITY) out += "thunder"
    if ((h.visibility ?: 99.0) < Defaults.WX_FOG_VISIBILITY_KM) out += "fog"
    if ((h.gust ?: 0.0) >= Defaults.WX_GUST_MS) out += "wind"
    // Rain or drizzle near zero: the road may freeze.
    if (wet && (h.temperature ?: 99.0) <= Defaults.WX_FREEZING_C && h.precipitationType in setOf(1, 11)) out += "freezing"
    return out
  }

  /** The forecast hour covering [timeMs] (SMHI times mark the end of each hour). */
  fun at(hours: List<WeatherHour>, timeMs: Long): WeatherHour? =
    hours.firstOrNull { it.timeMs >= timeMs } ?: hours.lastOrNull()
}

/**
 * Weather ahead (PLAN 4.2) from SMHI open data: the point forecast a little ahead of us, compared
 * with the weather where we are, and SMHI's official warnings for areas we are heading into.
 * Forecasts are cached per 0.1° cell; warnings are refreshed every few minutes. Warnings are read
 * unchanged with SMHI named as the source, as SMHI's terms require.
 */
class SmhiProvider(
  private val http: OkHttpClient,
  private val scope: CoroutineScope,
  private val clock: Clock = Clock.System,
  private val forecastUrl: (GeoPoint) -> String = { p ->
    String.format(Locale.ROOT, "https://opendata-download-metfcst.smhi.se/api/category/snow1g/version/1/geotype/point/lon/%.4f/lat/%.4f/data.json", p.lon, p.lat)
  },
  private val warningsUrl: String = "https://opendata-download-warnings.smhi.se/ibww/api/version/1/warning.json",
) : AlertProvider {
  override val id = "smhi"
  private val mutableError = MutableStateFlow<Exception?>(null)
  override val lastError: StateFlow<Exception?> = mutableError

  private data class Cached<T>(val value: T, val atMs: Long)
  private val forecasts = ConcurrentHashMap<String, Cached<List<WeatherHour>>>()
  private val inFlight = ConcurrentHashMap.newKeySet<String>()
  @Volatile private var warnings: Cached<List<WeatherWarning>>? = null
  @Volatile private var alerts: List<Alert> = emptyList()
  @Volatile private var failedAtMs = 0L

  override fun enabled(settings: Settings) = settings.content.config(Category.WEATHER).enabled

  override fun update(ctx: AlertContext) {
    val now = clock.nowMs()
    val lead = ctx.settings.content.config(Category.WEATHER).leadMeters.toDouble().coerceAtLeast(Defaults.ALERT_MIN_LEAD_M)
    val ahead = aheadPoint(ctx, lead)
    val here = ctx.position
    val backoff = now - failedAtMs < Defaults.WX_RETRY_MS
    if (!backoff) {
      listOf(here, ahead).forEach { p -> if (stale(forecasts[cell(p)], now, Defaults.WX_FORECAST_TTL_MS)) fetchForecast(p) }
      if (stale(warnings, now, Defaults.WX_WARNINGS_TTL_MS)) fetchWarnings()
    }
    alerts = buildAlerts(ctx, here, ahead, lead, now)
  }

  override fun current(): List<Alert> = alerts

  private fun buildAlerts(ctx: AlertContext, here: GeoPoint, ahead: GeoPoint, lead: Double, now: Long): List<Alert> {
    val out = ArrayList<Alert>()
    val hereHours = forecasts[cell(here)]?.value
    val aheadHours = forecasts[cell(ahead)]?.value
    if (hereHours != null && aheadHours != null) {
      val dist = Geo.distance(here, ahead)
      val etaMs = (dist / ctx.speedMps.coerceAtLeast(Defaults.WX_MIN_SPEED_MS) * 1000).toLong()
      val now0 = WeatherRules.at(hereHours, now)?.let(WeatherRules::conditions) ?: emptySet()
      val later = WeatherRules.at(aheadHours, now + etaMs)?.let(WeatherRules::conditions) ?: emptySet()
      val news = later - now0
      if (news.isNotEmpty()) {
        val minutes = ((etaMs / 60_000.0) / 5).roundToInt().coerceAtLeast(1) * 5
        out += Alert(
          id = "smhi:wx:" + news.sorted().joinToString("+"),
          source = "smhi",
          type = AlertType.WEATHER,
          points = listOf(ahead),
          facts = mapOf("eta" to minutes.toString(), "condition" to news.joinToString(",")),
          area = true,
        )
      }
    }
    // Official warnings: the first sample point along our way that lies in a warning area.
    val samples = (0..(lead / WARNING_STEP_M).toInt()).map { i -> along(ctx, i * WARNING_STEP_M) }
    for (w in warnings?.value.orEmpty()) {
      if (w.level !in LEVELS || w.eventCode !in ROAD_EVENTS) continue
      if (w.endMs != null && w.endMs < now) continue
      if (w.startMs != null && w.startMs > now + Defaults.WX_WARNING_AHEAD_MS) continue
      val hit = samples.firstOrNull { p -> w.polygons.any { Geo.inPolygon(p, it) } } ?: continue
      out += Alert(
        id = "smhi:warn:${w.id}",
        source = "smhi",
        type = AlertType.WEATHER_WARNING,
        points = listOf(hit),
        version = w.published,
        facts = mapOf("level" to w.level, "event_sv" to lowerFirst(w.eventSv), "event_en" to lowerFirst(w.eventEn)),
        validUntilMs = w.endMs,
        area = true,
      )
    }
    return out
  }

  private fun lowerFirst(s: String) = s.replaceFirstChar { it.lowercaseChar() }

  /** The point [m] ahead: along the GPX route or the predicted road when known, else straight on. */
  private fun along(ctx: AlertContext, m: Double): GeoPoint {
    if (m <= 0 || ctx.headingDeg.isNaN()) return ctx.position
    val line = ctx.routeAhead ?: ctx.corridor?.path?.takeIf { Geo.polylineLength(it) >= m }
    return if (line != null && line.size >= 2 && Geo.polylineLength(line) >= m) Geo.pointAt(line, m) else Geo.destination(ctx.position, ctx.headingDeg, m)
  }

  private fun aheadPoint(ctx: AlertContext, lead: Double) = along(ctx, lead.coerceAtMost(Defaults.WX_AHEAD_MAX_M))

  private fun <T> stale(c: Cached<T>?, now: Long, ttl: Long) = c == null || now - c.atMs > ttl

  private fun cell(p: GeoPoint) = "${floor(p.lat / CELL_DEG).toInt()}_${floor(p.lon / CELL_DEG).toInt()}"

  private fun fetchForecast(p: GeoPoint) {
    val key = cell(p)
    if (!inFlight.add(key)) return
    // Ask for the cell centre, so all points in a cell share one request.
    val centre = GeoPoint((floor(p.lat / CELL_DEG) + 0.5) * CELL_DEG, (floor(p.lon / CELL_DEG) + 0.5) * CELL_DEG)
    scope.launch {
      try {
        val text = http.fetch(Request.Builder().url(forecastUrl(centre)).build(), TAG)
        val hours = SmhiParser.forecast(text)
        forecasts[key] = Cached(hours, clock.nowMs())
        Log.i(TAG, "Forecast: ${hours.size} hours")
        if (forecasts.size > 32) forecasts.entries.minByOrNull { it.value.atMs }?.let { forecasts.remove(it.key) }
        mutableError.value = null
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Forecast failed: ${e.javaClass.simpleName}")
        failedAtMs = clock.nowMs()
        mutableError.value = e
      } finally {
        inFlight.remove(key)
      }
    }
  }

  private fun fetchWarnings() {
    if (!inFlight.add(WARNINGS)) return
    scope.launch {
      try {
        val text = http.fetch(Request.Builder().url(warningsUrl).build(), TAG)
        val w = SmhiParser.warnings(text)
        warnings = Cached(w, clock.nowMs())
        Log.i(TAG, "Warnings: ${w.size} areas")
        mutableError.value = null
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Warnings failed: ${e.javaClass.simpleName}")
        failedAtMs = clock.nowMs()
        mutableError.value = e
      } finally {
        inFlight.remove(WARNINGS)
      }
    }
  }

  companion object {
    private const val TAG = "SMHI"
    private const val WARNINGS = "warnings"
    private const val CELL_DEG = 0.1
    private const val WARNING_STEP_M = 2_000.0
    private val LEVELS = setOf("YELLOW", "ORANGE", "RED")
    /** Warnings that matter on the road (not e.g. water shortage, fire risk or sea level). */
    private val ROAD_EVENTS = setOf(
      "THUNDER", "WIND", "WIND_MOUNTAINS", "WIND_MOUNTAINS_SNOW", "SNOW", "WIND_SNOW", "BLACK_ICE",
      "RAIN", "ICE_ACCRETION", "FLOODING", "HIGH_FLOW", "STRONG_COOLING",
    )
  }
}
