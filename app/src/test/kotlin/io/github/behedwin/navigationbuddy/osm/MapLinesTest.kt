package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.geo.MapProjection
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class MapLinesTest {
  private val o = GeoPoint(60.0, 15.0)
  private fun at(eastM: Double, northM: Double) = MapProjection.fromLocal(o, eastM, northM)

  private fun tile(vararg ways: OsmWay) = OsmTileData(
    TileId.of(o),
    mapOf(1L to at(0.0, 0.0), 2L to at(0.0, 500.0), 3L to at(300.0, 500.0), 4L to at(600.0, 900.0)),
    ways.toList(), emptyList(),
  )

  @Test fun `lines are in local meters and split into major and minor roads`() {
    val t = tile(
      OsmWay(10, longArrayOf(1, 2), mapOf("highway" to "primary")),
      OsmWay(11, longArrayOf(2, 3, 4), mapOf("highway" to "residential")),
    )
    val m = MapLines.of(t, o, includePaths = false)
    assertEquals(1, m.major.size)
    assertEquals(1, m.minor.size)
    val road = m.major[0]
    assertEquals(0f, road[0], 0.5f); assertEquals(0f, road[1], 0.5f)
    assertEquals(0f, road[2], 0.5f); assertEquals(500f, road[3], 0.5f)
    assertEquals(6, m.minor[0].size)
    assertEquals(600f, m.minor[0][4], 0.5f)
  }

  @Test fun `light lines keep the roads and drop the rest`() {
    val t = tile(
      OsmWay(10, longArrayOf(1, 2), mapOf("highway" to "primary")),
      OsmWay(11, longArrayOf(2, 3, 4), mapOf("highway" to "residential")),
      OsmWay(12, longArrayOf(1, 2), mapOf("highway" to "cycleway")),
      OsmWay(14, longArrayOf(2, 3), mapOf("highway" to "footway")),
    )
    val l = RoadLines.of(t)
    assertEquals(listOf(1, 1, 1), listOf(l.major.size, l.minor.size, l.paths.size))
    // Projected around an origin far away, the lines land where the projection puts them.
    val farOrigin = MapProjection.fromLocal(o, -200_000.0, 300_000.0)
    val far = MapLines.of(l, farOrigin, includePaths = false)
    val expected = MapProjection.toLocal(farOrigin, o)
    assertEquals(expected[0].toFloat(), far.major[0][0], 1f)
    assertEquals(expected[1].toFloat(), far.major[0][1], 1f)
  }

  @Test fun `paths only when asked, and broken ways are skipped`() {
    val t = tile(
      OsmWay(12, longArrayOf(1, 2), mapOf("highway" to "cycleway")),
      OsmWay(13, longArrayOf(1, 99), mapOf("highway" to "residential")),
      OsmWay(14, longArrayOf(2, 3), mapOf("highway" to "footway")),
    )
    assertEquals(0, MapLines.of(t, o, includePaths = false).let { it.major.size + it.minor.size })
    assertEquals(1, MapLines.of(t, o, includePaths = true).minor.size)
  }
}
