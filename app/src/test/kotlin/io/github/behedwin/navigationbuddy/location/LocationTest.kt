package io.github.behedwin.navigationbuddy.location

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LocationTest {
  private fun gpx(body: String) = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">$body</gpx>""".byteInputStream()

  @Test fun `parses track with times and name`() {
    val r = GpxParser.parse(gpx("""
      <metadata><name>Tur</name></metadata>
      <trk><name>Ignored</name><trkseg>
        <trkpt lat="60.0" lon="15.0"><ele>100</ele><time>2026-06-01T10:00:00Z</time></trkpt>
        <trkpt lat="60.001" lon="15.0"><time>2026-06-01T10:00:10Z</time></trkpt>
        <trkpt lat="60.002" lon="15.0"/>
      </trkseg></trk>"""))
    assertEquals("Tur", r.name)
    assertEquals(3, r.points.size)
    assertEquals(10_000L, r.points[1].timeMs!! - r.points[0].timeMs!!)
    assertNull(r.points[2].timeMs)
  }

  @Test fun `uses route when there is no track`() {
    val r = GpxParser.parse(gpx("""<rte><rtept lat="60" lon="15"/><rtept lat="60.1" lon="15.1"/></rte>"""))
    assertEquals(2, r.points.size)
  }

  @Test fun `prefers track over route and joins segments`() {
    val r = GpxParser.parse(gpx("""
      <rte><rtept lat="1" lon="1"/><rtept lat="2" lon="2"/></rte>
      <trk><trkseg><trkpt lat="60" lon="15"/><trkpt lat="60.1" lon="15"/></trkseg>
           <trkseg><trkpt lat="60.2" lon="15"/></trkseg></trk>"""))
    assertEquals(3, r.points.size)
    assertEquals(60.0, r.points[0].point.lat, 1e-9)
  }

  @Test(expected = GpxParseException::class)
  fun `rejects garbage`() {
    GpxParser.parse("not xml".byteInputStream())
  }

  @Test(expected = GpxParseException::class)
  fun `rejects file without points`() {
    GpxParser.parse(gpx("<wpt lat=\"60\" lon=\"15\"/>"))
  }

  @Test fun `bundled demo route parses and is about 38 km`() {
    val f = File("src/main/assets/routes/rattvik_mora.gpx")
    val r = f.inputStream().use(GpxParser::parse)
    assertEquals(38_000.0, Geo.polylineLength(r.line), 1_000.0)
  }

  @Test fun `heading estimator follows movement and holds when standing still`() {
    val h = HeadingEstimator(minMoveM = 10.0)
    var p = GeoPoint(60.0, 15.0)
    var t = 0L
    repeat(5) {
      p = Geo.destination(p, 90.0, 20.0); t += 1000
      h.update(LocationFix(p, t))
    }
    assertEquals(90.0, h.headingDeg, 2.0)
    assertEquals(20.0, h.speedMps, 0.5)
    // Standing still with a jumpy device bearing: keep the old heading.
    repeat(5) { t += 1000; h.update(LocationFix(p, t, speedMps = 0.0, bearingDeg = 200.0)) }
    assertEquals(90.0, h.headingDeg, 2.0)
  }

  @Test fun `simulation walks the line at the given speed and factor`() = runTest {
    val a = GeoPoint(60.0, 15.0)
    val b = Geo.destination(a, 0.0, 1_000.0)
    var now = 0L
    val sim = GpxSimLocationSource(listOf(a, b), defaultSpeedKmh = 36.0, sleep = { now += it }, clock = { now })
    sim.speedFactor.value = 10.0
    val fixes = sim.fixes().toList()
    // 10 m/s × 10 = 100 m per tick → 10 steps plus the start fix.
    assertTrue("size=${fixes.size}", fixes.size in 11..12)
    assertEquals(0.0, Geo.distance(fixes.last().point, b), 1.0)
    assertTrue(fixes.all { it.bearingDeg.isNaN() || kotlin.math.abs(Geo.angleDiff(0.0, it.bearingDeg)) < 1 })
  }

  @Test fun `simulation uses GPX timestamps for speed`() = runTest {
    val a = GeoPoint(60.0, 15.0)
    val b = Geo.destination(a, 0.0, 1_000.0)
    var now = 0L
    val sim = GpxSimLocationSource(listOf(a, b), listOf(0L, 50_000L), defaultSpeedKmh = 200.0, sleep = { now += it }, clock = { now })
    val first = sim.fixes().take(2).toList()
    assertEquals(20.0, first[0].speedMps, 0.01)
  }
}
