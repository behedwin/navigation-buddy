package io.github.behedwin.navigationbuddy.lookahead

import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.location.LocationFix
import io.github.behedwin.navigationbuddy.osm.OsmWay
import io.github.behedwin.navigationbuddy.osm.RoadGraph
import io.github.behedwin.navigationbuddy.settings.LookaheadMode
import io.github.behedwin.navigationbuddy.settings.RideSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookaheadEngineTest {
  private val o = GeoPoint(60.0, 15.0)
  private fun at(e: Double, n: Double) = Geo.fromLocal(o, e, n)

  private class FakeNetwork(val g: RoadGraph?) : RoadNetwork {
    val requested = ArrayList<BBox>()
    override fun graph(includePaths: Boolean) = g
    override fun request(b: BBox) { requested.add(b) }
    override fun covered(p: GeoPoint) = g != null
  }

  /** A straight north-south road 10 km long. */
  private fun straightRoad(): RoadGraph {
    val nodes = (0..10).associate { it.toLong() to at(0.0, it * 1000.0) }
    return RoadGraph(nodes, listOf(OsmWay(1, LongArray(11) { it.toLong() }, mapOf("highway" to "primary", "ref" to "70"))))
  }

  private fun fix(p: GeoPoint, t: Long = 0) = LocationFix(p, t, speedMps = 20.0)

  @Test fun `combined mode follows the road and adds a near sector`() {
    val net = FakeNetwork(straightRoad())
    val e = LookaheadEngine(net)
    val c = e.update(fix(at(5.0, 1000.0)), 0.0, false, RideSettings(lookahead = LookaheadMode.COMBINED))!!
    assertEquals(CorridorKind.ROAD, c.kind)
    assertEquals(5_000.0, c.pathLengthM, 5.0)
    assertEquals(1, c.sectors.size)
    assertEquals("70", c.roadName)
    assertTrue(net.requested.isNotEmpty())
    // A castle 300 m east of the road 2 km ahead is in the corridor, on the right.
    val hit = c.locate(at(300.0, 3000.0))!!
    assertTrue(hit.onPath)
    assertEquals(2_000.0, hit.aheadM, 10.0)
    assertTrue(hit.relativeBearing > 0)
    // Something 2 km behind is not.
    assertNull(c.locate(at(0.0, -1000.0)))
  }

  @Test fun `road mode has no sector`() {
    val c = LookaheadEngine(FakeNetwork(straightRoad())).update(fix(at(0.0, 1000.0)), 0.0, false, RideSettings(lookahead = LookaheadMode.ROAD))!!
    assertTrue(c.sectors.isEmpty())
  }

  @Test fun `falls back to a sector when there is no road`() {
    val e = LookaheadEngine(FakeNetwork(null))
    val c = e.update(fix(at(0.0, 0.0)), 45.0, false, RideSettings())!!
    assertEquals(CorridorKind.SECTOR, c.kind)
    assertTrue(e.usingFallback)
    assertNotNull(c.locate(Geo.destination(at(0.0, 0.0), 50.0, 3_000.0)))
    assertNull(c.locate(Geo.destination(at(0.0, 0.0), 120.0, 3_000.0)))
  }

  @Test fun `sector mode ignores roads`() {
    val c = LookaheadEngine(FakeNetwork(straightRoad())).update(fix(at(0.0, 1000.0)), 0.0, false, RideSettings(lookahead = LookaheadMode.SECTOR))!!
    assertEquals(CorridorKind.SECTOR, c.kind)
  }

  @Test fun `frozen while paused`() {
    val e = LookaheadEngine(FakeNetwork(straightRoad()))
    val first = e.update(fix(at(0.0, 1000.0)), 0.0, false, RideSettings())
    val second = e.update(fix(at(0.0, 1500.0)), 0.0, true, RideSettings())
    assertTrue(first === second)
  }

  @Test fun `gpx route is followed forward even where it crosses itself`() {
    // East 2 km, north 1 km, west 1 km, south 2 km (crossing the first leg at 1 km).
    val a = at(0.0, 0.0); val b = at(2000.0, 0.0); val c = at(2000.0, 1000.0); val d = at(1000.0, 1000.0); val f = at(1000.0, -1000.0)
    val e = LookaheadEngine(FakeNetwork(null))
    e.setGpxRoute(listOf(a, b, c, d, f))
    val s = RideSettings(lookaheadMeters = 1500)
    // Walk the route; at the crossing on the last leg the corridor must head south, not east.
    var t = 0L
    for (p in listOf(at(500.0, 0.0), at(1500.0, 0.0), at(2000.0, 500.0), at(1500.0, 1000.0), at(1000.0, 500.0))) {
      e.update(fix(p, t), 0.0, false, s); t += 10_000
    }
    val corr = e.update(fix(at(1000.0, 0.0), t), 180.0, false, s)!!
    assertEquals(CorridorKind.GPX, corr.kind)
    val end = corr.path.last()
    assertTrue("should continue south, ended at $end", end.lat < at(1000.0, -400.0).lat)
  }

  @Test fun `leaving the gpx route for more than 30 s falls back to the road`() {
    val route = listOf(at(0.0, 0.0), at(0.0, 10_000.0))
    val road = run {
      val nodes = (0..10).associate { it.toLong() to at(3000.0, it * 1000.0) }
      RoadGraph(nodes, listOf(OsmWay(1, LongArray(11) { it.toLong() }, mapOf("highway" to "primary"))))
    }
    val e = LookaheadEngine(FakeNetwork(road))
    e.setGpxRoute(route)
    val s = RideSettings()
    assertEquals(CorridorKind.GPX, e.update(fix(at(0.0, 100.0), 0), 0.0, false, s)!!.kind)
    // Now on a parallel road 3 km away.
    assertEquals(CorridorKind.GPX, e.update(fix(at(3000.0, 1000.0), 10_000), 0.0, false, s)!!.kind)
    assertFalse(e.update(fix(at(3000.0, 2000.0), 45_000), 0.0, false, s)!!.kind == CorridorKind.GPX)
    // Back on the route: GPX again.
    assertEquals(CorridorKind.GPX, e.update(fix(at(0.0, 5000.0), 60_000), 0.0, false, s)!!.kind)
  }
}
