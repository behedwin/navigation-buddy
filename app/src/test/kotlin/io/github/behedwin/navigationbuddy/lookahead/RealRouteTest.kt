package io.github.behedwin.navigationbuddy.lookahead

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.location.GpxParser
import io.github.behedwin.navigationbuddy.osm.OsmTileData
import io.github.behedwin.navigationbuddy.osm.OverpassParser
import io.github.behedwin.navigationbuddy.osm.OverpassQuery
import io.github.behedwin.navigationbuddy.osm.RoadGraph
import io.github.behedwin.navigationbuddy.osm.TileId
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Road-ahead prediction on real OpenStreetMap data along the Rättvik–Mora demo route
 * (recorded Overpass responses in test resources). Drives the route, predicts 3 km ahead
 * every 400 m and checks the prediction against where the route actually goes.
 */
class RealRouteTest {
  private val fixtures = File("src/test/resources/osm")

  private fun tiles(): List<OsmTileData> = fixtures.listFiles { f -> f.name.endsWith(".json.gz") }!!.map { f ->
    val t = TileId.parse(f.name.removeSuffix(".json.gz"))!!
    OverpassParser.parse(t, GZIPInputStream(f.inputStream()).bufferedReader().readText())
  }

  @Test fun `road ahead follows the real route`() {
    val route = File("src/main/assets/routes/rattvik_mora.gpx").inputStream().use(GpxParser::parse).line
    val missing = route.map(TileId::of).toSet().filter { !File(fixtures, "$it.json.gz").exists() }
    assumeTrue("OSM fixtures missing: $missing", missing.isEmpty())
    val graph = RoadGraph.fromTiles(tiles(), OverpassQuery.CAR_CLASSES)
    val total = Geo.polylineLength(route)

    var samples = 0
    var good = 0
    var matched = 0
    var junctionsCorrect = 0
    val report = StringBuilder()
    var along = 200.0
    var lastWay: Long? = null
    while (along < total - 3_200) {
      samples++
      val p = Geo.pointAt(route, along)
      val heading = Geo.bearing(p, Geo.pointAt(route, along + 30))
      val m = graph.match(p, heading, preferWay = lastWay)
      if (m == null) { report.append("no match at ${along.toInt()}\n"); along += 400; continue }
      matched++
      lastWay = m.edge.way.id
      val path = graph.pathAhead(m, 3_000.0)
      // Share of the prediction that lies on the true route.
      val checks = Geo.resample(path.points, 100.0)
      val onRoute = checks.count { q -> (Geo.project(q, route, fromAlong = along, backtrackMeters = 100.0, maxAheadMeters = 4_000.0)?.crossMeters ?: 999.0) < 30 }
      val share = onRoute.toDouble() / checks.size
      if (share >= 0.9) {
        good++
        junctionsCorrect += path.junctionsAt.size
      } else {
        report.append("at ${along.toInt()} m: ${"%.0f".format(share * 100)} % on route, road=${path.roadName}\n")
      }
      along += 400
    }
    val rate = good.toDouble() / samples
    println("Samples $samples, matched $matched, good $good (${"%.0f".format(rate * 100)} %), junctions passed correctly $junctionsCorrect\n$report")
    assertTrue("matched only $matched of $samples", matched >= samples * 0.95)
    assertTrue("prediction agreed with the route only ${"%.0f".format(rate * 100)} %:\n$report", rate >= 0.85)
    assertTrue("too few junctions passed: $junctionsCorrect", junctionsCorrect >= 5)
  }
}
