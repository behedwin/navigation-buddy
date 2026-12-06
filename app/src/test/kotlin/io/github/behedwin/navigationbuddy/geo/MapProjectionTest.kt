package io.github.behedwin.navigationbuddy.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MapProjectionTest {
  private val stockholm = GeoPoint(59.33, 18.07)

  @Test fun `near the origin it matches the plain local projection`() {
    val p = Geo.fromLocal(stockholm, 2_000.0, -3_000.0)
    val m = MapProjection.toLocal(stockholm, p)
    assertEquals(2_000.0, m[0], 1.0)
    assertEquals(-3_000.0, m[1], 3.0)
  }

  @Test fun `round trip across the country`() {
    for (p in listOf(GeoPoint(67.86, 20.23), GeoPoint(55.6, 13.0), GeoPoint(57.7, 11.97))) {
      val m = MapProjection.toLocal(stockholm, p)
      val back = MapProjection.fromLocal(stockholm, m[0], m[1])
      assertEquals(p.lat, back.lat, 1e-9)
      assertEquals(p.lon, back.lon, 1e-9)
      val proj = MapProjection.Projector(stockholm)
      assertEquals(m[0], proj.x(p.lon), 1e-6)
      assertEquals(m[1], proj.y(p.lat), 1e-6)
    }
  }

  @Test fun `the built-in overview map parses and covers Sweden`() {
    val map = BaseMap.parse(File("src/main/assets/basemap.json").readText())
    assertTrue(map.land.size > 10)
    assertTrue(map.lakes.isNotEmpty())
    assertTrue(map.land.all { it.size % 2 == 0 } && map.lakes.all { it.size % 2 == 0 })
    val names = map.places.map { it.name }
    assertTrue("Stockholm" in names && "Göteborg" in names && "Kiruna" in names)
    // Largest first, so the map labels the big towns before the small ones.
    assertEquals(map.places.sortedByDescending { it.p }, map.places)
  }
}
