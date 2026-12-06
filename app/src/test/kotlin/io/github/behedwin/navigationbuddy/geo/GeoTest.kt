package io.github.behedwin.navigationbuddy.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
  private val stockholm = GeoPoint(59.3293, 18.0686)
  private val uppsala = GeoPoint(59.8586, 17.6389)

  @Test fun `distance Stockholm-Uppsala is about 64 km`() {
    assertEquals(64_500.0, Geo.distance(stockholm, uppsala), 1_000.0)
  }

  @Test fun `bearing north and east`() {
    val a = GeoPoint(60.0, 15.0)
    assertEquals(0.0, Geo.bearing(a, GeoPoint(60.1, 15.0)), 0.01)
    assertEquals(90.0, Geo.bearing(a, GeoPoint(60.0, 15.1)), 0.1)
    assertEquals(270.0, Geo.bearing(a, GeoPoint(60.0, 14.9)), 0.1)
  }

  @Test fun `destination round-trips with distance and bearing`() {
    val a = GeoPoint(61.0, 14.5)
    val b = Geo.destination(a, 37.0, 5_000.0)
    assertEquals(5_000.0, Geo.distance(a, b), 1.0)
    assertEquals(37.0, Geo.bearing(a, b), 0.1)
  }

  @Test fun `angleDiff wraps around north`() {
    assertEquals(20.0, Geo.angleDiff(350.0, 10.0), 1e-9)
    assertEquals(-20.0, Geo.angleDiff(10.0, 350.0), 1e-9)
    assertEquals(180.0, Geo.angleDiff(0.0, 180.0), 1e-9)
  }

  @Test fun `projection on polyline gives along and cross distance`() {
    val a = GeoPoint(60.0, 15.0)
    val b = Geo.destination(a, 90.0, 1_000.0)
    val c = Geo.destination(b, 90.0, 1_000.0)
    val p = Geo.destination(Geo.destination(a, 90.0, 1_500.0), 0.0, 100.0)
    val pr = Geo.project(p, listOf(a, b, c))
    assertNotNull(pr)
    assertEquals(1, pr!!.segmentIndex)
    assertEquals(1_500.0, pr.alongMeters, 2.0)
    assertEquals(100.0, pr.crossMeters, 1.0)
  }

  @Test fun `forward-only projection ignores earlier crossing of a self-crossing line`() {
    // A figure-of-eight style line: out east, loop north and come back west through the start area.
    val o = GeoPoint(60.0, 15.0)
    val e1 = Geo.destination(o, 90.0, 2_000.0)
    val n1 = Geo.destination(e1, 0.0, 1_000.0)
    val n2 = Geo.destination(n1, 270.0, 1_000.0)
    val s1 = Geo.destination(n2, 180.0, 2_000.0) // crosses the first leg at ~1 km
    val line = listOf(o, e1, n1, n2, s1)
    val crossing = Geo.destination(o, 90.0, 1_000.0)
    // Unconstrained: matches the first leg (~1000 m along).
    assertEquals(1_000.0, Geo.project(crossing, line)!!.alongMeters, 5.0)
    // Constrained to "after 4000 m": matches the later leg.
    val later = Geo.project(crossing, line, fromAlong = 4_000.0)!!
    assertTrue("along=${later.alongMeters}", later.alongMeters > 4_000.0)
    assertEquals(0.0, later.crossMeters, 5.0)
  }

  @Test fun `slice and pointAt`() {
    val a = GeoPoint(60.0, 15.0)
    val b = Geo.destination(a, 90.0, 1_000.0)
    val c = Geo.destination(b, 0.0, 1_000.0)
    val line = listOf(a, b, c)
    val s = Geo.slice(line, 500.0, 1_500.0)
    assertEquals(1_000.0, Geo.polylineLength(s), 2.0)
    assertEquals(0.0, Geo.distance(Geo.pointAt(line, 1_000.0), b), 1.0)
  }

  @Test fun `sector membership`() {
    val apex = GeoPoint(60.0, 15.0)
    assertTrue(Geo.inSector(Geo.destination(apex, 10.0, 2_000.0), apex, 0.0, 30.0, 5_000.0))
    assertFalse(Geo.inSector(Geo.destination(apex, 50.0, 2_000.0), apex, 0.0, 30.0, 5_000.0))
    assertFalse(Geo.inSector(Geo.destination(apex, 0.0, 6_000.0), apex, 0.0, 30.0, 5_000.0))
  }

  @Test fun `bbox expand and intersect`() {
    val b = BBox(60.0, 15.0, 60.1, 15.1)
    val e = b.expand(1_000.0)
    assertTrue(e.south < b.south && e.north > b.north && e.west < b.west && e.east > b.east)
    assertTrue(b.intersects(BBox(60.05, 15.05, 60.2, 15.2)))
    assertFalse(b.intersects(BBox(60.2, 15.2, 60.3, 15.3)))
  }
}
