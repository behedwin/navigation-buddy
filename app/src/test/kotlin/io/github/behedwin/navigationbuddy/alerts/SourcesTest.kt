package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.net.Http
import io.github.behedwin.navigationbuddy.util.Clock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

private fun resource(path: String) = SourcesTest::class.java.getResource("/$path")!!.readText()

private fun json(body: String) = MockResponse.Builder().code(200).addHeader("content-type", "application/json").body(body).build()

/** A forecast with one hourly value, repeated for a day from [startMs]. */
private fun forecast(startMs: Long, precip: Double, type: Int, temp: Double = 8.0, gust: Double = 5.0): String {
  val hours = (0 until 24).joinToString(",") { h ->
    val t = Instant.ofEpochMilli(startMs + h * 3_600_000L).toString()
    """{"time":"$t","data":{"air_temperature":$temp,"wind_speed_of_gust":$gust,"visibility_in_air":30.0,
       "precipitation_amount_mean":$precip,"predominant_precipitation_type_at_surface":$type,"thunderstorm_probability":1}}"""
  }
  return """{"timeSeries":[$hours]}"""
}

class SourcesTest {
  private lateinit var server: MockWebServer
  private val http = Http.client("test", timeoutS = 5)

  @Before fun setUp() { server = MockWebServer().apply { start() } }
  @After fun tearDown() { server.close() }

  // --- SMHI ---

  @Test fun `parses the recorded snow1g forecast`() {
    val hours = SmhiParser.forecast(resource("smhi/forecast_rattvik.json"))
    assertEquals(90, hours.size)
    assertEquals(0.4, hours[0].temperature!!, 0.001)
    assertEquals(0, hours[0].precipitationType)
    assertTrue(hours.zipWithNext().all { (a, b) -> b.timeMs > a.timeMs })
  }

  @Test fun `parses the recorded warnings`() {
    val w = SmhiParser.warnings(resource("smhi/warnings.json"))
    assertEquals(18, w.size)
    val mountains = w.filter { it.eventCode == "WIND_MOUNTAINS" }
    assertEquals(2, mountains.size)
    assertTrue(mountains.all { it.level == "YELLOW" && it.polygons.isNotEmpty() && it.endMs != null })
    assertTrue(w.all { it.polygons.all { ring -> ring.size >= 4 } })
  }

  @Test fun `weather rules`() {
    fun h(p: Double, type: Int, temp: Double = 8.0, gust: Double = 5.0, vis: Double = 30.0) = WeatherHour(0, temp, gust, vis, p, type, 1)
    assertEquals(emptySet<String>(), WeatherRules.conditions(h(0.0, 0)))
    assertEquals(setOf("rain"), WeatherRules.conditions(h(1.0, 1)))
    assertEquals(setOf("heavy_rain"), WeatherRules.conditions(h(6.0, 1)))
    assertEquals(setOf("rain", "freezing"), WeatherRules.conditions(h(1.0, 1, temp = 0.5)))
    assertEquals(setOf("snow"), WeatherRules.conditions(h(1.0, 5, temp = -3.0)))
    assertEquals(setOf("fog", "wind"), WeatherRules.conditions(h(0.0, 0, gust = 18.0, vis = 0.4)))
  }

  @Test fun `SMHI provider tells new weather ahead and warnings on our way`() = runBlocking {
    val now = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()
    // A warning area covering the road 6-10 km north of the start.
    val warning = """[{"id":1,"event":{"sv":"Snöfall","en":"Snowfall","code":"SNOW"},"warningAreas":[{"id":77,
      "published":"2026-12-06T10:00:00Z","approximateStart":"2026-12-06T11:00:00Z","warningLevel":{"code":"YELLOW"},
      "area":{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[14.9,60.05],[15.1,60.05],[15.1,60.09],[14.9,60.09],[14.9,60.05]]]}}}]}]"""
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        return when {
          path.startsWith("/warn") -> json(warning)
          // Where we are it is dry; 20 km ahead (further north) there is heavy rain.
          path.substringAfter("/lat/").substringBefore("/").toDouble() < 60.1 -> json(forecast(now - 3_600_000, 0.0, 0))
          else -> json(forecast(now - 3_600_000, 6.0, 1))
        }
      }
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val base = server.url("/").toString().trimEnd('/')
    val p = SmhiProvider(http, scope, Clock { now }, forecastUrl = { c -> "$base/fc/lat/%.2f/data.json".format(java.util.Locale.ROOT, c.lat) }, warningsUrl = "$base/warn")
    val c = ctx(allOn(), corridor = corridor()).copy(nowMs = now)
    p.update(c)
    waitFor { p.update(c); p.current().size >= 2 }
    val alerts = p.current()
    val wx = alerts.single { it.type == AlertType.WEATHER }
    assertEquals("heavy_rain", wx.facts["condition"])
    assertEquals("15", wx.facts["eta"]) // 20 km at 25 m/s ≈ 13 min, rounded to 5
    val warn = alerts.single { it.type == AlertType.WEATHER_WARNING }
    assertEquals("snöfall", warn.facts["event_sv"])
    assertEquals(6_000.0, io.github.behedwin.navigationbuddy.geo.Geo.distance(START, warn.points.first()), 10.0)
  }

  // --- Trafikverket ---

  @Test fun `request XML has the key, the circle and the schema versions`() {
    val x = TrafikverketApi.request("k<1>", GeoPoint(60.9, 15.05), 25_000, ferries = true)
    assertTrue(x.contains("""authenticationkey="k&lt;1&gt;""""))
    assertTrue(x.contains("""value="15.05000 60.90000" radius="25000m""""))
    assertTrue(x.contains("""objecttype="Situation" namespace="road.trafficinfo" schemaversion="1.6""""))
    assertTrue(x.contains("""objecttype="RoadCondition" namespace="road.trafficinfo" schemaversion="1.2""""))
    assertTrue(x.contains("""objecttype="FerryRoute" namespace="ferry.trafficinfo" schemaversion="1.2""""))
  }

  @Test fun `key test is one tiny query and reports API errors`() {
    val x = TrafikverketApi.testRequest("k&1")
    assertTrue(x.contains("authenticationkey=\"k&amp;1\""))
    assertTrue(x.contains("limit=\"1\""))
    TrafikverketApi.checkTest("""{"RESPONSE":{"RESULT":[{"Situation":[]}]}}""")
    val err = runCatching {
      TrafikverketApi.checkTest("""{"RESPONSE":{"RESULT":[{"ERROR":{"SOURCE":"Authentication","MESSAGE":"Invalid key"}}]}}""")
    }.exceptionOrNull()
    assertTrue(err?.message?.contains("Invalid key") == true)
  }

  @Test fun `parses situations and road conditions`() {
    val now = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()
    val r = TrafikverketApi.parse(resource("trafikverket/situations_schema.json"), now)
    val byId = r.alerts.associateBy { it.id }
    val rw = byId.getValue("tv:SE_STA_TRISSID_1_100")
    assertEquals(AlertType.ROADWORK, rw.type)
    assertEquals("70", rw.roadRef)
    assertEquals("Beläggningsarbete", rw.detail)
    assertEquals(3, rw.points.size) // the line, not just the point
    val acc = byId.getValue("tv:SE_STA_TRISSID_1_200")
    assertEquals(AlertType.ACCIDENT, acc.type) // highest priority deviation of the situation
    assertEquals("E45", acc.roadRef)
    assertEquals("Flera fordon, mycket stor påverkan", acc.detail)
    assertEquals(AlertType.ANIMAL_ON_ROAD, byId.getValue("tv:SE_STA_TRISSID_1_300").type)
    assertEquals(AlertType.CLOSURE, byId.getValue("tv:SE_STA_TRISSID_1_400").type)
    assertNull(byId["tv:SE_STA_TRISSID_1_500"]) // road works without impact
    assertNull(byId["tv:SE_STA_TRISSID_1_600"]) // ended
    val rc = byId.getValue("tvrc:RC1")
    assertEquals(AlertType.SLIPPERY, rc.type)
    assertEquals("293", rc.roadRef)
    assertEquals(1, r.ferryRoutes.size)
    assertEquals(GeoPoint(59.40, 18.35), r.ferryRoutes[0].line.first())
  }

  @Test fun `wkt shapes`() {
    assertEquals(listOf(GeoPoint(60.2, 15.1)), TrafikverketApi.wkt("POINT (15.1 60.2)"))
    assertEquals(2, TrafikverketApi.wkt("LINESTRING (15.1 60.2, 15.2 60.3)").size)
    assertEquals(4, TrafikverketApi.wkt("MULTILINESTRING ((15.1 60.2, 15.2 60.3), (15.3 60.4, 15.4 60.5))").size)
    assertEquals(listOf(GeoPoint(60.2, 15.1)), TrafikverketApi.wkt("POINT Z (15.1 60.2 30)"))
    assertTrue(TrafikverketApi.wkt(null).isEmpty())
  }

  @Test fun `ferry departures`() {
    val now = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()
    val text = """{"RESPONSE":{"RESULT":[{"FerryAnnouncement":[
      {"Id":1,"DepartureTime":"2026-12-06T13:10:00.000+01:00","Route":{"Id":"10","Name":"Vaxholmsleden"},"Deleted":false},
      {"Id":2,"DepartureTime":"2026-12-06T13:40:00.000+01:00","Route":{"Id":"10","Name":"Vaxholmsleden"},"Deleted":false},
      {"Id":3,"DepartureTime":"2026-12-06T12:30:00.000+01:00","Route":{"Id":"11","Name":"Gamla"},"Deleted":false}]}]}}"""
    assertEquals(mapOf("10" to "13.10"), TrafikverketApi.departures(text, now))
  }

  @Test fun `provider posts XML, maps alerts, and reports a bad key`() = runBlocking {
    val calls = AtomicInteger()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        calls.incrementAndGet()
        val body = request.body!!.utf8()
        return when {
          body.contains("bad-key") -> MockResponse.Builder().code(401).addHeader("content-type", "application/json").body(resource("trafikverket/error_401.json")).build()
          body.contains("FerryAnnouncement") -> json("""{"RESPONSE":{"RESULT":[{"FerryAnnouncement":[]}]}}""")
          else -> json(resource("trafikverket/situations_schema.json"))
        }
      }
    }
    val now = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var key = "good-key"
    val p = TrafikverketProvider(http, scope, { key }, Clock { now }, url = server.url("/v2/data.json").toString())
    p.update(ctx(allOn()))
    waitFor { p.current().isNotEmpty() }
    assertTrue(p.current().any { it.type == AlertType.FERRY && it.name == "Vaxholmsleden" })
    val req = server.takeRequest()
    assertEquals("POST", req.method)
    assertTrue(req.headers["Content-Type"]!!.startsWith("text/xml"))
    // A refresh within five minutes and ten kilometres is not made.
    val before = calls.get()
    p.update(ctx(allOn()))
    Thread.sleep(200)
    assertEquals(before, calls.get())

    key = "bad-key"
    val p2 = TrafikverketProvider(http, scope, { key }, Clock { now }, url = server.url("/v2/data.json").toString())
    p2.update(ctx(allOn()))
    waitFor { p2.lastError.value != null }
    assertNotNull(p2.lastError.value)
    assertTrue(p2.current().isEmpty())
  }

  /** Live: one real request near Stockholm. Skipped without TRAFIKVERKET_API_KEY in secrets.properties. */
  @Test fun `live Trafikverket request parses`() = runBlocking {
    val key = System.getProperty("TRAFIKVERKET_API_KEY")?.takeIf { it.isNotBlank() }
    assumeTrue("No TRAFIKVERKET_API_KEY in secrets.properties", key != null)
    val body = TrafikverketApi.request(key!!, GeoPoint(59.33, 18.06), 30_000, ferries = true)
    val text = Http.client("test", 30).newCall(
      okhttp3.Request.Builder().url(TrafikverketApi.URL).post(body.toRequestBody("text/xml".toMediaType())).build(),
    ).execute().use { it.body.string() }
    val r = TrafikverketApi.parse(text, System.currentTimeMillis())
    println("Live Trafikverket: ${r.alerts.groupingBy { it.type }.eachCount()}, ferry routes ${r.ferryRoutes.size}")
    assertTrue("Expected some situations around Stockholm", r.alerts.isNotEmpty())
  }

  private fun waitFor(cond: () -> Boolean) {
    val until = System.currentTimeMillis() + 5_000
    while (!cond() && System.currentTimeMillis() < until) Thread.sleep(20)
  }
}
