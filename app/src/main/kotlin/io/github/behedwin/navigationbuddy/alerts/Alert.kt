package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.settings.Category
import io.github.behedwin.navigationbuddy.settings.Settings
import kotlinx.coroutines.flow.StateFlow

/**
 * What an alert is about. [category] decides on/off and the lead distance (PLAN 4.2, 4.4);
 * [priority] orders alerts that are due at the same time (higher first). [onRoadOnly] things
 * (traffic lights, cameras, wildlife signs) count only on the road we follow, not beside it.
 */
enum class AlertType(val category: Category, val priority: Int, val onRoadOnly: Boolean = false) {
  CLOSURE(Category.INCIDENTS, 9),
  ACCIDENT(Category.INCIDENTS, 9),
  ANIMAL_ON_ROAD(Category.INCIDENTS, 8),
  OBSTACLE(Category.INCIDENTS, 8),
  WEATHER_WARNING(Category.WEATHER, 7),
  SLIPPERY(Category.ROAD_CONDITION, 7),
  TRAFFIC_MESSAGE(Category.INCIDENTS, 5),
  RESTRICTION(Category.ROADWORKS, 5),
  ROADWORK(Category.ROADWORKS, 5),
  ROAD_CONDITION(Category.ROAD_CONDITION, 4),
  SPEED_CAMERA(Category.SPEED_CAMERAS, 4, onRoadOnly = true),
  WILDLIFE_ZONE(Category.WILDLIFE, 3, onRoadOnly = true),
  FERRY(Category.FERRIES, 3),
  WEATHER(Category.WEATHER, 2),
  TRAFFIC_LIGHT(Category.TRAFFIC_LIGHTS, 2, onRoadOnly = true),
  FUEL(Category.FUEL, 1),
  CHARGING(Category.FUEL, 1),
}

/**
 * One thing worth a warning or a note. Positions are WGS84. A line ([points] with several
 * entries) is e.g. a stretch of road works. An [area] alert (weather) is matched by distance
 * and direction instead of the road.
 */
data class Alert(
  /** Unique per source, stable across refreshes. */
  val id: String,
  val source: String,
  val type: AlertType,
  val points: List<GeoPoint>,
  /** Road number as given by the source, normalized with [RoadRef.normalize]. */
  val roadRef: String? = null,
  /** Changes when the content changes, so a changed alert is told again. */
  val version: String = "",
  /** Name of the thing: fuel brand, ferry route, harbour. */
  val name: String? = null,
  /** Short text from the source, in [detailLang]; read only when it matches the narration language. */
  val detail: String? = null,
  val detailLang: String = "sv",
  /** Type-specific facts for templates: "maxspeed", "departure", "condition", "level", "event", "eta"... */
  val facts: Map<String, String> = emptyMap(),
  val validUntilMs: Long? = null,
  val area: Boolean = false,
)

/** Where an alert lies relative to us. */
data class AlertHit(
  val aheadM: Double,
  /** Bearing relative to the travel direction (negative = left), for side-of-road things. */
  val relativeBearing: Double,
  /** True when matched along the predicted road or route, false when matched by road number or area. */
  val onPath: Boolean,
  /** Distance from the road we follow, when matched along it. */
  val sideM: Double = 0.0,
)

data class DueAlert(val alert: Alert, val hit: AlertHit)

/** Everything a provider may need to decide what to fetch. */
data class AlertContext(
  val position: GeoPoint,
  val headingDeg: Double,
  val speedMps: Double,
  val corridor: Corridor?,
  /** The planned route ahead (GPX) beyond the corridor, when one is followed. */
  val routeAhead: List<GeoPoint>?,
  val nowMs: Long,
  val settings: Settings,
  val lang: String,
)

/** One source of alerts. [update] must not block: it starts fetches and returns. */
interface AlertProvider {
  val id: String
  fun enabled(settings: Settings): Boolean
  fun update(ctx: AlertContext)
  /** Alerts currently known around the ride. */
  fun current(): List<Alert>
  /** Latest fetch error, cleared after the next success. */
  val lastError: StateFlow<Exception?>
}

/** Road numbers in a form both OSM ("E 45", "70;E 45") and Trafikverket ("Väg 70", "E45") agree on. */
object RoadRef {
  private val prefix = Regex("^(länsväg|riksväg|väg|lv|rv|road)\\s*", RegexOption.IGNORE_CASE)

  fun normalize(ref: String?): String? {
    val r = ref?.trim()?.replace(prefix, "")?.replace(" ", "")?.uppercase() ?: return null
    return r.takeIf { it.isNotEmpty() && it.any(Char::isDigit) }
  }

  /** All refs of an OSM `ref` tag ("70;E 45"). */
  fun all(osmRef: String?): Set<String> = osmRef?.split(';')?.mapNotNull(::normalize)?.toSet() ?: emptySet()
}
