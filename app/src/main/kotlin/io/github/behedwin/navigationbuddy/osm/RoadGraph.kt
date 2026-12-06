package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A directed step along a way between two consecutive nodes. */
class DirEdge(val from: Long, val to: Long, val way: OsmWay, val length: Double, val bearing: Double)

/** The position snapped onto the road network. */
data class RoadMatch(
  val edge: DirEdge,
  /** Fraction 0..1 from edge.from to edge.to. */
  val fraction: Double,
  val point: GeoPoint,
  val distanceM: Double,
  val angleDiff: Double,
)

/** The predicted road ahead. */
data class RoadPath(
  val points: List<GeoPoint>,
  val roadName: String?,
  /** Along-distances (from the start of [points]) where we passed a junction and had to choose. */
  val junctionsAt: List<Double>,
  val wayIds: List<Long>,
  /** OSM `ref` of the road we start on ("70;E 45"), if any. */
  val roadRef: String? = null,
  /** Signed speed limit of the road we start on, km/h, when OSM has a plain number. */
  val maxSpeedKmh: Int? = null,
)

class RoadGraph(
  nodes: Map<Long, GeoPoint>,
  ways: Collection<OsmWay>,
  allowedClasses: Set<String> = OverpassQuery.CAR_CLASSES,
) {
  private val pos = HashMap<Long, GeoPoint>()
  private val out = HashMap<Long, MutableList<DirEdge>>()
  private val degree = HashMap<Long, Int>()

  private class Seg(val a: Long, val b: Long, val way: OsmWay)
  private val grid = HashMap<Long, MutableList<Seg>>()

  val nodeCount get() = pos.size
  val isEmpty get() = out.isEmpty()

  init {
    for (w in ways) {
      if (w.highway !in allowedClasses) continue
      val ow = w.oneway
      for (i in 0 until w.nodes.size - 1) {
        val a = w.nodes[i]
        val b = w.nodes[i + 1]
        val pa = nodes[a] ?: continue
        val pb = nodes[b] ?: continue
        if (a == b) continue
        pos[a] = pa; pos[b] = pb
        val len = Geo.distance(pa, pb)
        if (ow >= 0) out.getOrPut(a) { ArrayList(3) }.add(DirEdge(a, b, w, len, Geo.bearing(pa, pb)))
        if (ow <= 0) out.getOrPut(b) { ArrayList(3) }.add(DirEdge(b, a, w, len, Geo.bearing(pb, pa)))
        degree[a] = (degree[a] ?: 0) + 1
        degree[b] = (degree[b] ?: 0) + 1
        index(Seg(a, b, w), pa, pb)
      }
    }
  }

  private fun cellKey(y: Int, x: Int) = (y.toLong() shl 32) or (x.toLong() and 0xffffffffL)
  private fun cy(lat: Double) = floor(lat / CELL_LAT).toInt()
  private fun cx(lon: Double) = floor(lon / CELL_LON).toInt()

  private fun index(s: Seg, pa: GeoPoint, pb: GeoPoint) {
    for (y in cy(min(pa.lat, pb.lat))..cy(max(pa.lat, pb.lat))) {
      for (x in cx(min(pa.lon, pb.lon))..cx(max(pa.lon, pb.lon))) {
        grid.getOrPut(cellKey(y, x)) { ArrayList(4) }.add(s)
      }
    }
  }

  fun point(id: Long): GeoPoint? = pos[id]

  /** Segments within roughly [radiusM] of [p], for drawing. */
  fun segmentsNear(p: GeoPoint, radiusM: Double): List<Pair<GeoPoint, GeoPoint>> {
    val seen = HashSet<Seg>()
    val r = (radiusM / 200).toInt() + 1
    val y0 = cy(p.lat); val x0 = cx(p.lon)
    val res = ArrayList<Pair<GeoPoint, GeoPoint>>()
    for (y in y0 - r..y0 + r) for (x in x0 - r..x0 + r) {
      grid[cellKey(y, x)]?.forEach { s -> if (seen.add(s)) res.add(pos[s.a]!! to pos[s.b]!!) }
    }
    return res
  }

  /**
   * Snaps [p] to the closest road whose direction agrees with [headingDeg]. [preferWay] gives
   * hysteresis so we don't flip between parallel roads.
   */
  fun match(
    p: GeoPoint,
    headingDeg: Double,
    maxDistM: Double = 40.0,
    maxAngle: Double = 45.0,
    preferWay: Long? = null,
  ): RoadMatch? {
    val y0 = cy(p.lat); val x0 = cx(p.lon)
    var best: RoadMatch? = null
    var bestCost = Double.MAX_VALUE
    val seen = HashSet<Seg>()
    for (y in y0 - 1..y0 + 1) for (x in x0 - 1..x0 + 1) {
      val segs = grid[cellKey(y, x)] ?: continue
      for (s in segs) {
        if (!seen.add(s)) continue
        val pa = pos[s.a]!!; val pb = pos[s.b]!!
        val (t, d) = Geo.projectOnSegment(p, pa, pb)
        if (d > maxDistM) continue
        for (e in listOfNotNull(edge(s.a, s.b, s.way), edge(s.b, s.a, s.way))) {
          val diff = if (headingDeg.isNaN()) 0.0 else abs(Geo.angleDiff(headingDeg, e.bearing))
          if (diff > maxAngle) continue
          var cost = d + diff * 0.4
          if (preferWay != null && e.way.id == preferWay) cost -= 12
          if (cost < bestCost) {
            bestCost = cost
            val frac = if (e.from == s.a) t else 1 - t
            best = RoadMatch(e, frac, Geo.interpolate(pa, pb, t), d, diff)
          }
        }
      }
    }
    return best
  }

  private fun edge(from: Long, to: Long, way: OsmWay): DirEdge? =
    out[from]?.firstOrNull { it.to == to && it.way.id == way.id }

  /** Follows the road from [m] for [lengthM] meters, choosing a continuation at each junction. */
  fun pathAhead(m: RoadMatch, lengthM: Double): RoadPath {
    val pts = ArrayList<GeoPoint>()
    val junctions = ArrayList<Double>()
    val wayIds = ArrayList<Long>()
    pts.add(m.point)
    var cur = m.edge
    var acc = m.edge.length * (1 - m.fraction)
    pts.add(pos[cur.to]!!)
    wayIds.add(cur.way.id)
    val name = displayName(cur.way)
    val visited = hashSetOf(cur.from, cur.to)
    // Ref/name/direction we are following; kept through unnamed links and roundabouts.
    val ctx = Follow(cur.way.ref, cur.way.name, cur.bearing)
    while (acc < lengthM) {
      val options = (out[cur.to] ?: emptyList()).filter { it.to != cur.from }
      if (options.isEmpty()) break
      if ((degree[cur.to] ?: 0) > 2) junctions.add(acc)
      val next = choose(cur, options, ctx) ?: break
      if (!isRoundabout(next.way)) {
        next.way.ref?.let { ctx.ref = it }
        next.way.name?.let { ctx.name = it }
        ctx.bearing = next.bearing
      }
      if (!visited.add(next.to)) break // came back to a node we passed: a loop
      pts.add(pos[next.to]!!)
      if (wayIds.last() != next.way.id) wayIds.add(next.way.id)
      acc += next.length
      cur = next
    }
    val trimmed = if (acc > lengthM) Geo.slice(pts, 0.0, lengthM) else pts
    return RoadPath(trimmed, name, junctions.filter { it <= lengthM }, wayIds, m.edge.way.ref, m.edge.way.maxSpeedKmh)
  }

  /** What we are following through the network. */
  internal class Follow(var ref: String?, var name: String?, var bearing: Double)

  private fun isRoundabout(w: OsmWay) = w.tags["junction"] == "roundabout" || w.tags["junction"] == "circular"

  private fun refMatches(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    val bs = b.split(';').map(String::trim).toSet()
    return a.split(';').any { it.trim() in bs }
  }

  /** Does an exit further round the roundabout carry the road we follow? */
  private fun laterExitMatches(start: Long, ctx: Follow): Boolean {
    var node = start
    val seen = HashSet<Long>()
    while (seen.add(node)) {
      val opts = out[node] ?: return false
      val ring = opts.firstOrNull { isRoundabout(it.way) } ?: return false
      node = ring.to
      val exits = (out[node] ?: emptyList()).filter { !isRoundabout(it.way) }
      if (exits.any { refMatches(it.way.ref, ctx.ref) || (ctx.name != null && it.way.name == ctx.name) }) return true
    }
    return false
  }

  /** Junction rule from the plan: same ref, then same name, then the smallest turn (favouring bigger roads). */
  internal fun choose(cur: DirEdge, options: List<DirEdge>, ctx: Follow = Follow(cur.way.ref, cur.way.name, cur.bearing)): DirEdge? {
    fun turn(e: DirEdge) = abs(Geo.angleDiff(cur.bearing, e.bearing))
    val onRing = isRoundabout(cur.way)
    // In a roundabout any exit is fine; elsewhere U-turn-like options are not.
    val plausible = if (onRing) options else options.filter { turn(it) <= 135 }
    if (plausible.isEmpty()) return null
    if (plausible.size == 1) return plausible[0]
    plausible.filter { refMatches(it.way.ref, ctx.ref) }.minByOrNull(::turn)?.let { return it }
    ctx.name?.let { n -> plausible.filter { it.way.name == n }.minByOrNull(::turn)?.let { return it } }
    if (onRing && laterExitMatches(cur.to, ctx)) {
      plausible.firstOrNull { isRoundabout(it.way) }?.let { return it }
    }
    if (onRing) {
      // No exit carries our road: leave towards the direction we entered with, on the biggest road.
      val exits = plausible.filter { !isRoundabout(it.way) }
      val ring = plausible.firstOrNull { isRoundabout(it.way) }
      val best = exits.minByOrNull { abs(Geo.angleDiff(ctx.bearing, it.bearing)) - rank(it.way.highway) * 10.0 }
      return if (best != null && abs(Geo.angleDiff(ctx.bearing, best.bearing)) < 60) best else ring ?: best
    }
    // Unnamed: keep to the same way if it continues fairly straight.
    plausible.filter { it.way.id == cur.way.id && turn(it) < 60 }.minByOrNull(::turn)?.let { return it }
    val curRank = rank(cur.way.highway)
    return plausible.minByOrNull { e -> turn(e) + max(0, curRank - rank(e.way.highway)) * 15.0 }
  }

  companion object {
    const val CELL_LAT = 0.002
    const val CELL_LON = 0.004

    fun displayName(w: OsmWay): String? {
      val ref = w.ref?.split(';')?.first()?.trim()
      return when {
        ref != null && w.name != null -> "$ref (${w.name})"
        ref != null -> ref
        else -> w.name
      }
    }

    fun rank(highway: String): Int = when (highway.removeSuffix("_link")) {
      "motorway" -> 7
      "trunk" -> 6
      "primary" -> 5
      "secondary" -> 4
      "tertiary" -> 3
      "unclassified", "road" -> 2
      "residential", "living_street" -> 1
      else -> 0
    }

    fun fromTiles(tiles: Collection<OsmTileData>, allowed: Set<String>): RoadGraph {
      val nodes = HashMap<Long, GeoPoint>()
      val ways = LinkedHashMap<Long, OsmWay>()
      for (t in tiles) {
        nodes.putAll(t.nodes)
        for (w in t.ways) ways.putIfAbsent(w.id, w)
      }
      return RoadGraph(nodes, ways.values, allowed)
    }
  }
}
