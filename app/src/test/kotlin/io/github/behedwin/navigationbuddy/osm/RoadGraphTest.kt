package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Small hand-built networks. Coordinates are laid out in meters around [o] with [at].
 * Driving starts at node 1 heading north towards the junction at node 2.
 */
class RoadGraphTest {
  private val o = GeoPoint(60.0, 15.0)
  private fun at(eastM: Double, northM: Double) = Geo.fromLocal(o, eastM, northM)

  private class Net {
    val nodes = HashMap<Long, GeoPoint>()
    val ways = ArrayList<OsmWay>()
    fun node(id: Long, p: GeoPoint) { nodes[id] = p }
    fun way(id: Long, vararg n: Long, tags: Map<String, String>) { ways.add(OsmWay(id, n, tags)) }
    fun graph() = RoadGraph(nodes, ways)
  }

  private fun res(name: String? = null, ref: String? = null, hw: String = "residential", extra: Map<String, String> = emptyMap()) =
    buildMap { put("highway", hw); name?.let { put("name", it) }; ref?.let { put("ref", it) }; putAll(extra) }

  /** Drives from node 1 north and returns the way ids the predicted path uses after the junction. */
  private fun predict(net: Net, length: Double = 600.0): List<Long> {
    val g = net.graph()
    val m = g.match(at(0.0, 10.0), 0.0)
    assertNotNull("no match", m)
    return g.pathAhead(m!!, length).wayIds
  }

  private fun crossroad(): Net = Net().apply {
    node(1, at(0.0, 0.0)); node(2, at(0.0, 300.0))
    node(3, at(0.0, 600.0)); node(4, at(-300.0, 300.0)); node(5, at(300.0, 300.0))
  }

  @Test fun `junction 1 - straight through an unnamed crossroad`() {
    val n = crossroad().apply {
      way(10, 1, 2, tags = res()); way(11, 2, 3, tags = res()); way(12, 4, 2, tags = res()); way(13, 2, 5, tags = res())
    }
    assertEquals(listOf(10L, 11L), predict(n))
  }

  @Test fun `junction 2 - follow the road number when it turns`() {
    val n = crossroad().apply {
      way(10, 1, 2, tags = res(ref = "70", hw = "primary"))
      way(11, 2, 4, tags = res(ref = "70", hw = "primary")) // road 70 turns left
      way(12, 2, 3, tags = res(hw = "tertiary"))           // straight on is a smaller road
    }
    assertEquals(listOf(10L, 11L), predict(n))
  }

  @Test fun `junction 3 - follow the street name when it turns`() {
    val n = crossroad().apply {
      way(10, 1, 2, tags = res(name = "Storgatan"))
      way(11, 2, 5, tags = res(name = "Storgatan"))
      way(12, 2, 3, tags = res(name = "Kyrkvägen"))
    }
    assertEquals(listOf(10L, 11L), predict(n))
  }

  @Test fun `junction 4 - unnamed roads prefer the bigger road over a slightly straighter small one`() {
    val n = Net().apply {
      node(1, at(0.0, 0.0)); node(2, at(0.0, 300.0))
      node(3, at(170.0, 600.0)) // primary bends ~30° right
      node(4, at(0.0, 600.0))   // residential straight on
      way(10, 1, 2, tags = res(hw = "primary"))
      way(11, 2, 3, tags = res(hw = "primary"))
      way(12, 2, 4, tags = res(hw = "residential"))
    }
    assertEquals(listOf(10L, 11L), predict(n))
  }

  @Test fun `junction 5 - a one-way street against us is not taken`() {
    val n = crossroad().apply {
      way(10, 1, 2, tags = res())
      way(11, 3, 2, tags = res(extra = mapOf("oneway" to "yes"))) // straight on, but one-way towards us
      way(12, 2, 5, tags = res())
    }
    assertEquals(listOf(10L, 12L), predict(n))
  }

  @Test fun `junction 6 - roundabout continues around and exits on the same ref`() {
    val n = Net().apply {
      node(1, at(0.0, 0.0)); node(2, at(0.0, 280.0))
      node(20, at(20.0, 300.0)); node(21, at(0.0, 320.0)); node(22, at(-20.0, 300.0))
      node(3, at(0.0, 640.0)); node(4, at(-340.0, 300.0))
      way(10, 1, 2, tags = res(ref = "E45", hw = "trunk"))
      // Counter-clockwise ring: 2 → 20 → 21 → 22 → 2
      way(30, 2, 20, 21, 22, 2, tags = res(hw = "trunk", extra = mapOf("junction" to "roundabout")))
      way(11, 22, 4, tags = res(ref = "E45", hw = "trunk")) // E45 exits west
      way(12, 21, 3, tags = res(hw = "tertiary"))           // north exit is a small road
    }
    val ids = predict(n, 1_000.0)
    assertEquals(11L, ids.last())
  }

  @Test fun `dead end stops the path`() {
    val n = Net().apply {
      node(1, at(0.0, 0.0)); node(2, at(0.0, 300.0))
      way(10, 1, 2, tags = res())
    }
    val g = n.graph()
    val p = g.pathAhead(g.match(at(0.0, 10.0), 0.0)!!, 5_000.0)
    assertEquals(290.0, Geo.polylineLength(p.points), 2.0)
  }

  @Test fun `map matching uses heading to pick the right carriageway`() {
    val n = Net().apply {
      node(1, at(0.0, 0.0)); node(2, at(0.0, 1000.0))
      node(3, at(25.0, 1000.0)); node(4, at(25.0, 0.0))
      way(10, 1, 2, tags = res(hw = "motorway_link", extra = mapOf("oneway" to "yes")))  // northbound
      way(11, 3, 4, tags = res(hw = "motorway_link", extra = mapOf("oneway" to "yes")))  // southbound, 25 m east
    }
    val g = n.graph()
    // We are between the two, slightly closer to the southbound one, but heading north.
    val m = g.match(at(15.0, 500.0), 2.0)
    assertEquals(10L, m!!.edge.way.id)
    val south = g.match(at(15.0, 500.0), 180.0)
    assertEquals(11L, south!!.edge.way.id)
  }

  @Test fun `no match when the heading disagrees with every road`() {
    val n = Net().apply {
      node(1, at(0.0, 0.0)); node(2, at(1000.0, 0.0))
      way(10, 1, 2, tags = res())
    }
    assertNull(n.graph().match(at(10.0, 5.0), 0.0)) // road runs east-west, we head north
  }

  @Test fun `paths are ignored for cars`() {
    val n = Net().apply {
      node(1, at(0.0, 0.0)); node(2, at(0.0, 1000.0))
      way(10, 1, 2, tags = res(hw = "cycleway"))
    }
    assertTrue(n.graph().isEmpty)
    assertNotNull(RoadGraph(n.nodes, n.ways, OverpassQuery.CAR_CLASSES + OverpassQuery.PATH_CLASSES).match(at(0.0, 10.0), 0.0))
  }

  @Test fun `overpass json is parsed into ways, nodes and features`() {
    val json = """{"elements":[
      {"type":"node","id":1,"lat":60.0,"lon":15.0},
      {"type":"node","id":2,"lat":60.01,"lon":15.0},
      {"type":"node","id":3,"lat":60.005,"lon":15.0,"tags":{"highway":"traffic_signals"}},
      {"type":"way","id":10,"nodes":[1,3,2],"tags":{"highway":"primary","ref":"70"}},
      {"type":"way","id":20,"center":{"lat":60.002,"lon":15.001},"tags":{"historic":"church","name":"Mora kyrka","wikidata":"Q1"}}
    ]}"""
    val d = OverpassParser.parse(TileId(0, 0), json)
    assertEquals(3, d.nodes.size)
    assertEquals(1, d.ways.size)
    assertEquals("70", d.ways[0].ref)
    assertEquals(setOf("osm:n3", "osm:w20"), d.features.map { it.key }.toSet())
  }

  @Test fun `tile ids cover a bbox`() {
    val t = TileId.of(GeoPoint(60.89, 15.11))
    assertTrue(t.bbox.contains(GeoPoint(60.89, 15.11)))
    assertEquals(4, TileId.covering(io.github.behedwin.navigationbuddy.geo.BBox(60.04, 15.09, 60.06, 15.11)).size)
  }
}
