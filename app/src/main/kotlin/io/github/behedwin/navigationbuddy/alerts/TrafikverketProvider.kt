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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Builds requests for and parses answers from Trafikverket's open API (Trafikinfo API v2):
 * Situation 1.6 (road works, accidents, closures), RoadCondition 1.2 and FerryRoute and
 * FerryAnnouncement 1.2. Pure, no Android.
 */
object TrafikverketApi {
  const val URL = "https://api.trafikinfo.trafikverket.se/v2/data.json"
  private val json = Json { ignoreUnknownKeys = true }

  private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

  /** Situations, road conditions and ferry routes within [radiusM] of [p], in one request. */
  fun request(key: String, p: GeoPoint, radiusM: Int, ferries: Boolean): String {
    val c = String.format(Locale.ROOT, "%.5f %.5f", p.lon, p.lat)
    val ferryQuery = if (!ferries) "" else """
      <QUERY objecttype="FerryRoute" namespace="ferry.trafficinfo" schemaversion="1.2" limit="20">
        <FILTER><INTERSECTS name="Geometry.WGS84" shape="center" value="$c" radius="${radiusM}m" /></FILTER>
        <INCLUDE>Id</INCLUDE><INCLUDE>Name</INCLUDE><INCLUDE>Geometry.WGS84</INCLUDE><INCLUDE>Deleted</INCLUDE>
      </QUERY>"""
    return """
      <REQUEST>
        <LOGIN authenticationkey="${xml(key)}" />
        <QUERY objecttype="Situation" namespace="road.trafficinfo" schemaversion="1.6" limit="300">
          <FILTER><WITHIN name="Deviation.Geometry.Point.WGS84" shape="center" value="$c" radius="${radiusM}m" /></FILTER>
        </QUERY>
        <QUERY objecttype="RoadCondition" namespace="road.trafficinfo" schemaversion="1.2" limit="300">
          <FILTER>
            <AND>
              <INTERSECTS name="Geometry.WGS84" shape="center" value="$c" radius="${radiusM}m" />
              <GTE name="ConditionCode" value="2" />
            </AND>
          </FILTER>
        </QUERY>$ferryQuery
      </REQUEST>
    """.trimIndent()
  }

  /** The smallest real request: one situation anywhere, to check that the key works. */
  fun testRequest(key: String): String = """
    <REQUEST>
      <LOGIN authenticationkey="${xml(key)}" />
      <QUERY objecttype="Situation" namespace="road.trafficinfo" schemaversion="1.6" limit="1" />
    </REQUEST>
  """.trimIndent()

  /** Checks a [testRequest] answer; throws with Trafikverket's message if it reports an error. */
  fun checkTest(text: String) {
    results(text)
  }

  /** The next departures on the given ferry routes. */
  fun departuresRequest(key: String, routeIds: Collection<String>, nowMs: Long): String {
    val ids = routeIds.joinToString("") { """<EQ name="Route.Id" value="${xml(it)}" />""" }
    val from = Instant.ofEpochMilli(nowMs).toString()
    return """
      <REQUEST>
        <LOGIN authenticationkey="${xml(key)}" />
        <QUERY objecttype="FerryAnnouncement" namespace="ferry.trafficinfo" schemaversion="1.2" orderby="DepartureTime" limit="${routeIds.size * 6}">
          <FILTER>
            <AND>
              <OR>$ids</OR>
              <GT name="DepartureTime" value="$from" />
            </AND>
          </FILTER>
        </QUERY>
      </REQUEST>
    """.trimIndent()
  }

  data class FerryRoute(val id: String, val name: String, val line: List<GeoPoint>)

  data class Parsed(val alerts: List<Alert>, val ferryRoutes: List<FerryRoute>)

  /** The RESULT array: one entry per QUERY, in order. Throws on an API error. */
  private fun results(text: String): List<JsonObject> {
    val root = json.parseToJsonElement(text).jsonObject
    val results = root.obj("RESPONSE")?.get("RESULT") as? JsonArray ?: return emptyList()
    return results.map { r ->
      val o = r.jsonObject
      o.obj("ERROR")?.let { e -> throw IllegalStateException("Trafikverket: ${e.str("SOURCE")}: ${e.str("MESSAGE")}") }
      o
    }
  }

  fun parse(text: String, nowMs: Long): Parsed {
    val alerts = ArrayList<Alert>()
    val routes = ArrayList<FerryRoute>()
    for (r in results(text)) {
      r.arr("Situation")?.forEach { s -> situation(s.jsonObject, nowMs)?.let(alerts::add) }
      r.arr("RoadCondition")?.forEach { c -> roadCondition(c.jsonObject, nowMs)?.let(alerts::add) }
      r.arr("FerryRoute")?.forEach { f ->
        val o = f.jsonObject
        if (o.bool("Deleted") == true) return@forEach
        val line = wkt(o.obj("Geometry")?.str("WGS84"))
        val id = o.str("Id") ?: return@forEach
        if (line.isNotEmpty()) routes += FerryRoute(id, o.str("Name") ?: id, line)
      }
    }
    return Parsed(alerts, routes)
  }

  /** Next departure time ("HH.mm" local) per route id. */
  fun departures(text: String, nowMs: Long, zone: ZoneId = ZoneId.of("Europe/Stockholm")): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (r in results(text)) {
      r.arr("FerryAnnouncement")?.forEach { a ->
        val o = a.jsonObject
        if (o.bool("Deleted") == true) return@forEach
        val route = o.obj("Route")?.str("Id") ?: return@forEach
        val t = o.str("DepartureTime")?.let(::time) ?: return@forEach
        if (t < nowMs || route in out) return@forEach
        out[route] = Instant.ofEpochMilli(t).atZone(zone).format(DateTimeFormatter.ofPattern("H.mm"))
      }
    }
    return out
  }

  /** One alert per situation, from its most important deviation. */
  fun situation(s: JsonObject, nowMs: Long): Alert? {
    if (s.bool("Deleted") == true) return null
    val sid = s.str("Id") ?: return null
    val deviations = s.arr("Deviation")?.map { it.jsonObject } ?: return null
    val typed = deviations.mapNotNull { d -> situationType(d)?.let { it to d } }
    val (type, d) = typed.maxByOrNull { it.first.priority } ?: return null
    val severity = d.int("SeverityCode") ?: 0
    if (type == AlertType.ROADWORK && severity < Defaults.TV_MIN_ROADWORK_SEVERITY) return null
    val end = d.str("EndTime")?.let(::time)
    if (end != null && end < nowMs) return null
    val geometry = d.obj("Geometry")
    val points = wkt(geometry?.obj("Line")?.str("WGS84")).ifEmpty { wkt(geometry?.obj("Point")?.str("WGS84")) }
    if (points.isEmpty()) return null
    val road = RoadRef.normalize(d.str("RoadNumber")) ?: d.int("RoadNumberNumeric")?.takeIf { it > 0 }?.toString()
    val detail = listOfNotNull(
      d.str("MessageCode")?.takeIf { type != AlertType.ROADWORK || !it.equals("Vägarbete", ignoreCase = true) },
      d.str("SeverityText")?.takeIf { severity >= 4 }?.lowercase(),
    ).joinToString(", ").takeIf { it.isNotBlank() }
    return Alert(
      id = "tv:$sid",
      source = "trafikverket",
      type = type,
      points = points,
      roadRef = road,
      version = s.str("VersionTime") ?: s.str("ModifiedTime") ?: "",
      detail = detail,
      facts = mapOfNotNull("severity" to severity.takeIf { it > 0 }?.toString()),
      validUntilMs = end,
    )
  }

  /** Maps Trafikverket's MessageType (and code, for animals and closures) to an alert type. */
  fun situationType(d: JsonObject): AlertType? {
    val code = listOfNotNull(d.str("MessageCode"), d.str("MessageCodeValue"), d.str("TrafficRestrictionType")).joinToString(" ").lowercase()
    val animal = Regex("djur|vilt|älg|ren på|animal").containsMatchIn(code)
    val closed = Regex("avstängd|roadclosed|closed").containsMatchIn(code)
    return when (d.str("MessageType")?.trim()?.lowercase()) {
      "olycka" -> AlertType.ACCIDENT
      "vägarbete" -> if (closed) AlertType.CLOSURE else AlertType.ROADWORK
      "hinder" -> if (animal) AlertType.ANIMAL_ON_ROAD else AlertType.OBSTACLE
      "restriktion" -> if (closed) AlertType.CLOSURE else AlertType.RESTRICTION
      "trafikmeddelande", "viktig trafikinformation" -> if (closed) AlertType.CLOSURE else AlertType.TRAFFIC_MESSAGE
      else -> null // "Färjor" come from the ferry objects
    }
  }

  fun roadCondition(c: JsonObject, nowMs: Long): Alert? {
    if (c.bool("Deleted") == true) return null
    val code = c.int("ConditionCode") ?: return null
    if (code < 2) return null
    val id = c.str("Id") ?: return null
    val end = c.str("EndTime")?.let(::time)
    if (end != null && end < nowMs) return null
    val points = wkt(c.obj("Geometry")?.str("WGS84"))
    if (points.isEmpty()) return null
    val warnings = c.arr("Warning")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
    val slippery = code >= 3 || warnings.any { it.contains("halka", ignoreCase = true) }
    return Alert(
      id = "tvrc:$id",
      source = "trafikverket",
      type = if (slippery) AlertType.SLIPPERY else AlertType.ROAD_CONDITION,
      points = points,
      roadRef = RoadRef.normalize(c.str("RoadNumber")) ?: c.int("RoadNumberNumeric")?.takeIf { it > 0 }?.toString(),
      version = c.str("ModifiedTime") ?: "",
      detail = warnings.filterNot { it.contains("halka", ignoreCase = true) && slippery }.joinToString(", ").takeIf { it.isNotBlank() }
        ?.replaceFirstChar { it.uppercaseChar() },
      facts = mapOf("condition" to code.toString()),
      validUntilMs = end,
    )
  }

  /** WKT POINT / LINESTRING / MULTILINESTRING (lon lat order, optional Z) to points. */
  fun wkt(s: String?): List<GeoPoint> {
    if (s.isNullOrBlank()) return emptyList()
    val body = s.substringAfter('(', "").substringBeforeLast(')', "")
    return body.split(',').mapNotNull { pair ->
      val n = pair.replace("(", " ").replace(")", " ").trim().split(Regex("\\s+")).mapNotNull(String::toDoubleOrNull)
      if (n.size >= 2) GeoPoint(n[1], n[0]) else null
    }
  }

  private fun time(s: String): Long? = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
    ?: runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()

  private fun mapOfNotNull(vararg pairs: Pair<String, String?>): Map<String, String> =
    pairs.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()

  private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.content
  private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
  private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
  private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
  /** An array, or a single object treated as one. */
  private fun JsonObject.arr(k: String): List<JsonElement>? = when (val v = this[k]) {
    is JsonArray -> v
    is JsonObject -> listOf(v)
    else -> null
  }
}

/**
 * Road works, accidents, closures, road conditions and ferries from Trafikverket (PLAN 4.2).
 * Needs the user's own API key. Fetches everything within [Defaults.TV_RADIUS_M] and refreshes
 * every few minutes or after moving a good distance.
 */
class TrafikverketProvider(
  private val http: OkHttpClient,
  private val scope: CoroutineScope,
  private val key: () -> String?,
  private val clock: Clock = Clock.System,
  private val url: String = TrafikverketApi.URL,
) : AlertProvider {
  override val id = "trafikverket"
  private val mutableError = MutableStateFlow<Exception?>(null)
  override val lastError: StateFlow<Exception?> = mutableError

  @Volatile private var alerts: List<Alert> = emptyList()
  @Volatile private var ferries: List<Alert> = emptyList()
  @Volatile private var lastCentre: GeoPoint? = null
  @Volatile private var lastFetchMs = 0L
  @Volatile private var failedAtMs = 0L
  @Volatile private var busy = false

  override fun enabled(settings: Settings) = !key().isNullOrBlank() && CATEGORIES.any { settings.content.config(it).enabled }

  override fun update(ctx: AlertContext) {
    val k = key() ?: return
    val now = clock.nowMs()
    if (busy || now - failedAtMs < Defaults.TV_RETRY_MS) return
    val moved = lastCentre?.let { Geo.distance(it, ctx.position) } ?: Double.MAX_VALUE
    if (now - lastFetchMs < Defaults.TV_REFRESH_MS && moved < Defaults.TV_REFRESH_MOVE_M) return
    busy = true
    val centre = ctx.position
    val wantFerries = ctx.settings.content.config(Category.FERRIES).enabled
    scope.launch {
      try {
        val text = post(TrafikverketApi.request(k, centre, Defaults.TV_RADIUS_M, wantFerries))
        val parsed = TrafikverketApi.parse(text, now)
        val f = if (parsed.ferryRoutes.isEmpty()) emptyList() else ferryAlerts(k, parsed.ferryRoutes, centre, now)
        ferries = f
        alerts = parsed.alerts
        Log.i(TAG, "${parsed.alerts.size} situations and road conditions, ${f.size} ferry routes")
        lastCentre = centre
        lastFetchMs = now
        mutableError.value = null
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Fetch failed: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
        failedAtMs = clock.nowMs()
        mutableError.value = e
      } finally {
        busy = false
      }
    }
  }

  /** A ferry alert at the end of each route nearest to us, with the next departure if known. */
  private suspend fun ferryAlerts(k: String, routes: List<TrafikverketApi.FerryRoute>, here: GeoPoint, now: Long): List<Alert> {
    val next = runCatching { TrafikverketApi.departures(post(TrafikverketApi.departuresRequest(k, routes.map { it.id }, now)), now) }
      .onFailure { Log.w(TAG, "Ferry departures failed: ${it.javaClass.simpleName}") }
      .getOrDefault(emptyMap())
    return routes.map { r ->
      val harbour = listOf(r.line.first(), r.line.last()).minBy { Geo.distance(it, here) }
      Alert(
        id = "tvferry:${r.id}",
        source = "trafikverket",
        type = AlertType.FERRY,
        points = listOf(harbour),
        name = r.name,
        facts = next[r.id]?.let { mapOf("departure" to it) } ?: emptyMap(),
      )
    }
  }

  private suspend fun post(body: String): String =
    http.fetch(Request.Builder().url(url).post(body.toRequestBody("text/xml; charset=utf-8".toMediaType())).build(), TAG)

  override fun current(): List<Alert> = alerts + ferries

  /** Sends one tiny request with the saved key; throws if it is wrong or the service fails. */
  suspend fun test() {
    val k = key() ?: throw IllegalStateException("No Trafikverket key")
    TrafikverketApi.checkTest(post(TrafikverketApi.testRequest(k)))
  }

  companion object {
    private const val TAG = "Trafikverket"
    /** Alert categories that need the Trafikverket key. */
    val CATEGORIES = listOf(Category.INCIDENTS, Category.ROADWORKS, Category.ROAD_CONDITION, Category.FERRIES)
  }
}
