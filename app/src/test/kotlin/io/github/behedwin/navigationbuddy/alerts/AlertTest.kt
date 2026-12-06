package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.lookahead.CorridorKind
import io.github.behedwin.navigationbuddy.lookahead.Sector
import io.github.behedwin.navigationbuddy.osm.OsmFeature
import io.github.behedwin.navigationbuddy.settings.Category
import io.github.behedwin.navigationbuddy.settings.CategoryConfig
import io.github.behedwin.navigationbuddy.settings.ContentSettings
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app's real alert strings, read from the resource files, so templates are tested as spoken. */
class XmlAlertTexts : AlertTexts {
  private val byLang = mapOf("en" to load("values"), "sv" to load("values-sv"))

  private fun load(dir: String): Map<String, String> {
    val xml = File("src/main/res/$dir/strings.xml").readText()
    return Regex("<string name=\"([a-z_0-9]+)\">(.*?)</string>").findAll(xml)
      .associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'").replace("&amp;", "&") }
  }

  private fun s(name: String, lang: String) = byLang.getValue(lang)[name] ?: error("Missing string $name ($lang)")

  override fun get(s: AlertString, lang: String, vararg args: Any): String {
    val name = when (s) {
      AlertString.IN -> "alert_in"
      AlertString.HERE -> "alert_here"
      AlertString.ON_ROAD -> "alert_on_road"
      AlertString.ROAD_NUMBER -> "alert_road_number"
      AlertString.LEFT -> "alert_left"
      AlertString.RIGHT -> "alert_right"
      AlertString.NAMED -> "alert_named"
      AlertString.NEXT_DEPARTURE -> "alert_next_departure"
      AlertString.WEATHER_WARNING -> "alert_weather_warning"
      AlertString.WEATHER_AHEAD -> "alert_weather_ahead"
      else -> when {
        s.name.startsWith("WX_") -> "wx_" + s.name.removePrefix("WX_").lowercase()
        s.name.startsWith("ANIMAL_") && s != AlertString.ANIMAL_ON_ROAD -> "animal_" + s.name.removePrefix("ANIMAL_").lowercase()
        s.name.startsWith("LEVEL_") -> "alert_level_" + s.name.removePrefix("LEVEL_").lowercase()
        else -> "alert_" + s.name.lowercase()
      }
    }
    return String.format(java.util.Locale.ROOT, s(name, lang), *args)
  }

  override fun distance(meters: Int?, lang: String): String? = when {
    meters == null -> null
    meters < 1_000 -> String.format(s("dist_m", lang), meters)
    meters == 1_000 -> s("dist_one_km", lang)
    else -> String.format(s("dist_km", lang), java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag(lang)).format(meters / 1000.0))
  }
}

internal val START = GeoPoint(60.0, 15.0)
internal fun north(m: Double, east: Double = 0.0): GeoPoint = Geo.destination(Geo.destination(START, 0.0, m), 90.0, east)

/** A straight road due north, 5 km long, on road 70. */
internal fun corridor(ref: String? = "70") = Corridor(
  origin = START, headingDeg = 0.0, kind = CorridorKind.ROAD,
  path = listOf(START, north(5_000.0)), bufferM = 500.0,
  sectors = listOf(Sector(START, 0.0, 45.0, 1_500.0)), roadName = ref, roadRef = ref,
)

internal fun ctx(settings: Settings = Settings(), corridor: Corridor? = corridor(), route: List<GeoPoint>? = null) =
  AlertContext(START, 0.0, 25.0, corridor, route, 0L, settings, "en")

internal class FixedProvider(var alerts: List<Alert>) : AlertProvider {
  override val id = "fixed"
  override val lastError: StateFlow<Exception?> = MutableStateFlow(null)
  override fun enabled(settings: Settings) = true
  override fun update(ctx: AlertContext) = Unit
  override fun current() = alerts
}

internal fun allOn(): Settings {
  val cats = Defaults.categories.mapValues { (_, c) -> c.copy(enabled = true) }
  return Settings(content = ContentSettings(categories = cats))
}

class AlertMatcherTest {
  @Test fun `road refs agree between OSM and Trafikverket`() {
    assertEquals("E45", RoadRef.normalize("E 45"))
    assertEquals("E45", RoadRef.normalize("E45"))
    assertEquals("70", RoadRef.normalize("Väg 70"))
    assertEquals("293", RoadRef.normalize("Länsväg 293"))
    assertNull(RoadRef.normalize("Storgatan"))
    assertEquals(setOf("70", "E45"), RoadRef.all("70;E 45"))
  }

  @Test fun `on the road ahead, beside it, and behind`() {
    val a = Alert("a", "t", AlertType.ROADWORK, listOf(north(2_000.0, 30.0)))
    assertEquals(2_000.0, AlertMatcher.match(a, ctx(), 10_000.0)!!.aheadM, 5.0)
    assertNull(AlertMatcher.match(a.copy(points = listOf(north(2_000.0, 2_000.0))), ctx(), 10_000.0))
    assertNull(AlertMatcher.match(a.copy(points = listOf(north(-1_000.0))), ctx(), 10_000.0))
  }

  @Test fun `a stretch crossing the road counts where it meets it`() {
    val line = listOf(north(3_000.0, -800.0), north(3_000.0, 800.0))
    val hit = AlertMatcher.match(Alert("l", "t", AlertType.CLOSURE, line), ctx(), 10_000.0)!!
    assertEquals(3_000.0, hit.aheadM, 100.0)
  }

  @Test fun `beyond the corridor only on the same road number and straight ahead`() {
    val far = Alert("f", "t", AlertType.ACCIDENT, listOf(north(8_000.0)), roadRef = "70")
    assertEquals(8_000.0, AlertMatcher.match(far, ctx(), 10_000.0)!!.aheadM, 5.0)
    assertNull(AlertMatcher.match(far.copy(roadRef = "E45"), ctx(), 10_000.0))
    assertNull(AlertMatcher.match(far, ctx(), 5_000.0)) // beyond the lead distance
    assertNull(AlertMatcher.match(far.copy(points = listOf(north(6_000.0, 6_000.0))), ctx(), 10_000.0)) // 45° off
  }

  @Test fun `on a planned GPX route`() {
    val route = listOf(START, north(5_000.0), north(5_000.0, 10_000.0))
    val a = Alert("r", "t", AlertType.ROADWORK, listOf(north(5_050.0, 6_000.0)))
    assertEquals(11_000.0, AlertMatcher.match(a, ctx(corridor = null, route = route), 15_000.0)!!.aheadM, 100.0)
  }

  @Test fun `area alerts by distance and direction`() {
    val w = Alert("w", "smhi", AlertType.WEATHER, listOf(north(15_000.0)), area = true)
    assertNotNull(AlertMatcher.match(w, ctx(), 20_000.0))
    assertNull(AlertMatcher.match(w.copy(points = listOf(north(-15_000.0))), ctx(), 20_000.0))
    assertNotNull(AlertMatcher.match(w.copy(points = listOf(north(-1_000.0))), ctx(), 20_000.0)) // right here
  }
}

class AlertEngineTest {
  @Test fun `due within the lead distance, told once, again when changed`() {
    val a = Alert("a", "t", AlertType.ROADWORK, listOf(north(2_500.0)), version = "1")
    val p = FixedProvider(listOf(a))
    val e = AlertEngine(listOf(p))
    assertEquals(1, e.update(ctx(allOn())).size) // road works lead 3 km
    e.markTold(a)
    assertTrue(e.update(ctx(allOn())).isEmpty())
    p.alerts = listOf(a.copy(version = "2"))
    assertEquals(1, e.update(ctx(allOn())).size)
    p.alerts = listOf(a.copy(points = listOf(north(4_000.0)), id = "b"))
    assertTrue(e.update(ctx(allOn())).isEmpty())
    assertEquals(1, e.nearby.size)
  }

  @Test fun `disabled categories, expiry, priority`() {
    val lights = Alert("l", "osm", AlertType.TRAFFIC_LIGHT, listOf(north(200.0)))
    val accident = Alert("x", "t", AlertType.ACCIDENT, listOf(north(4_000.0)))
    val old = Alert("o", "t", AlertType.ROADWORK, listOf(north(1_000.0)), validUntilMs = -1)
    val e = AlertEngine(listOf(FixedProvider(listOf(lights, accident, old))))
    assertEquals(listOf("x"), e.update(ctx()).map { it.alert.id }) // lights are off by default
    assertEquals(listOf("x", "l"), e.update(ctx(allOn())).map { it.alert.id })
    val noIncidents = allOn().let { s -> s.copy(content = s.content.copy(categories = s.content.categories + (Category.INCIDENTS to CategoryConfig(enabled = false)))) }
    assertEquals(listOf("l"), e.update(ctx(noIncidents)).map { it.alert.id })
  }

  @Test fun `clusters are told once and on-road things must be on the road`() {
    val l1 = Alert("l1", "osm", AlertType.TRAFFIC_LIGHT, listOf(north(250.0)))
    val l2 = Alert("l2", "osm", AlertType.TRAFFIC_LIGHT, listOf(north(260.0, 15.0)))
    val side = Alert("l3", "osm", AlertType.TRAFFIC_LIGHT, listOf(north(200.0, 300.0)))
    val e = AlertEngine(listOf(FixedProvider(listOf(l1, l2, side))))
    val due = e.update(ctx(allOn()))
    assertEquals(listOf("l1", "l2"), due.map { it.alert.id })
    e.markTold(due.first().alert)
    assertTrue(e.update(ctx(allOn())).isEmpty())
  }
}

class AlertComposerTest {
  private val composer = AlertComposer(XmlAlertTexts(), { null }, null)
  private fun due(a: Alert, ahead: Double, rel: Double = 0.0) = DueAlert(a, AlertHit(ahead, rel, true))

  @Test fun `templates in English and Swedish`() {
    val rw = Alert("a", "t", AlertType.ROADWORK, listOf(START), roadRef = "70", detail = "Begränsad framkomlighet. Ett körfält avstängt.")
    assertEquals("In 3 kilometres: road works on road 70.", composer.template(due(rw, 3_100.0), "en"))
    assertEquals("Om 3 kilometer: vägarbete på väg 70. Begränsad framkomlighet.", composer.template(due(rw, 3_100.0), "sv"))
    val acc = Alert("b", "t", AlertType.ACCIDENT, listOf(START), roadRef = "E45")
    assertEquals("Om 9,5 kilometer: olycka på E45.", composer.template(due(acc, 9_400.0), "sv"))
    assertEquals("Strax framför: olycka på E45.", composer.template(due(acc, 100.0), "sv"))
  }

  @Test fun `names, sides, limits and departures`() {
    val fuel = Alert("f", "osm", AlertType.FUEL, listOf(START), name = "Circle K")
    assertEquals("In 5 kilometres: fuel station, Circle K on the right.", composer.template(due(fuel, 5_000.0, 60.0), "en"))
    val cam = Alert("c", "osm", AlertType.SPEED_CAMERA, listOf(START), facts = mapOf("maxspeed" to "70"))
    assertEquals("Om 800 meter: fartkamera, 70 kilometer i timmen.", composer.template(due(cam, 800.0), "sv"))
    val moose = Alert("m", "osm", AlertType.WILDLIFE_ZONE, listOf(START), facts = mapOf("animal" to "moose"))
    assertEquals("Om 2 kilometer: viltvarning, älg.", composer.template(due(moose, 2_000.0), "sv"))
    val ferry = Alert("ferry", "t", AlertType.FERRY, listOf(START), name = "Vaxholmsleden", facts = mapOf("departure" to "14.30"))
    assertEquals("Om 15 kilometer: färja, Vaxholmsleden. Nästa avgång 14.30.", composer.template(due(ferry, 15_000.0), "sv"))
  }

  @Test fun `weather ahead and warnings`() {
    val wx = Alert("w", "smhi", AlertType.WEATHER, listOf(START), area = true, facts = mapOf("eta" to "15", "condition" to "heavy_rain,wind"))
    assertEquals("Weather ahead in about 15 minutes: heavy rain, strong wind.", composer.template(due(wx, 20_000.0), "en"))
    val warn = Alert("ww", "smhi", AlertType.WEATHER_WARNING, listOf(START), area = true, facts = mapOf("level" to "YELLOW", "event_sv" to "snöfall", "event_en" to "snowfall"))
    assertEquals("Strax framför: Gul varning från SMHI: snöfall.", composer.template(due(warn, 1_000.0), "sv"))
    assertEquals("In 10 kilometres: Yellow warning from SMHI: snowfall.", composer.template(due(warn, 10_000.0), "en"))
  }

  @Test fun `first sentence of the source`() {
    assertEquals("Vägen är avstängd.", AlertComposer.firstSentence("Vägen är avstängd. Omledning via väg 68."))
    assertEquals("Kö.", AlertComposer.firstSentence("Kö"))
    assertNull(AlertComposer.firstSentence("x".repeat(300)))
  }
}

class OsmAlertTest {
  private fun f(vararg tags: Pair<String, String>) = OsmFeature('n', 1, START, mapOf(*tags))

  @Test fun `features become alerts`() {
    assertEquals(AlertType.FUEL, OsmAlertProvider.fromFeature(f("amenity" to "fuel", "brand" to "OKQ8"))!!.let { assertEquals("OKQ8", it.name); it.type })
    assertEquals(AlertType.CHARGING, OsmAlertProvider.fromFeature(f("amenity" to "charging_station"))!!.type)
    assertEquals(AlertType.TRAFFIC_LIGHT, OsmAlertProvider.fromFeature(f("highway" to "traffic_signals"))!!.type)
    val cam = OsmAlertProvider.fromFeature(f("highway" to "speed_camera", "maxspeed" to "80"))!!
    assertEquals("80", cam.facts["maxspeed"])
    assertNull(OsmAlertProvider.fromFeature(f("historic" to "castle")))
  }

  @Test fun `wildlife signs`() {
    assertEquals("moose", OsmAlertProvider.wildlife(mapOf("traffic_sign" to "SE:A19-1")))
    assertEquals("any", OsmAlertProvider.wildlife(mapOf("traffic_sign" to "SE:A19-4")))
    assertEquals("moose", OsmAlertProvider.wildlife(mapOf("hazard" to "moose;deer")))
    assertNull(OsmAlertProvider.wildlife(mapOf("traffic_sign" to "SE:A20")))
    assertEquals("any", OsmAlertProvider.wildlife(mapOf("hazard" to "animal_crossing")))
    assertEquals("deer", OsmAlertProvider.wildlife(mapOf("hazard" to "animal_crossing", "animal" to "deer")))
    assertNull(OsmAlertProvider.wildlife(mapOf("traffic_sign" to "SE:A190")))
    assertFalse(OsmAlertProvider.fromFeature(f("hazard" to "animal_crossing"))!!.facts.containsKey("animal"))
  }
}
