package io.github.behedwin.navigationbuddy.lookahead

import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.location.LocationFix
import io.github.behedwin.navigationbuddy.osm.OsmTileStore
import io.github.behedwin.navigationbuddy.osm.OverpassQuery
import io.github.behedwin.navigationbuddy.osm.RoadGraph
import io.github.behedwin.navigationbuddy.osm.TileId
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.LookaheadMode
import io.github.behedwin.navigationbuddy.settings.RideSettings

/** Gives the lookahead a road graph and lets it ask for more area. */
interface RoadNetwork {
  /** Current graph, or null if nothing is loaded around here yet. */
  fun graph(includePaths: Boolean): RoadGraph?
  /** Ask for road data covering [b] (asynchronous). */
  fun request(b: BBox)
  /** True if every tile covering [p] has been loaded (so "no road" really means no road). */
  fun covered(p: GeoPoint): Boolean
}

/** [RoadNetwork] on top of the OSM tile store; rebuilds the graph when new tiles arrive. */
class TileRoadNetwork(private val store: OsmTileStore) : RoadNetwork {
  private var built: RoadGraph? = null
  private var builtVersion = -1
  private var builtPaths = false

  @Synchronized override fun graph(includePaths: Boolean): RoadGraph? {
    val v = store.version.value
    if (v != builtVersion || includePaths != builtPaths) {
      val tiles = store.loaded()
      val allowed = if (includePaths) OverpassQuery.CAR_CLASSES + OverpassQuery.PATH_CLASSES else OverpassQuery.CAR_CLASSES
      built = if (tiles.isEmpty()) null else RoadGraph.fromTiles(tiles, allowed)
      builtVersion = v
      builtPaths = includePaths
    }
    return built
  }

  override fun request(b: BBox) = store.request(TileId.covering(b))

  override fun covered(p: GeoPoint) = store.has(TileId.of(p))
}

/**
 * Turns position + heading into a [Corridor] according to the lookahead mode (PLAN 4.1).
 * Not thread-safe: call from one coroutine.
 */
class LookaheadEngine(private val network: RoadNetwork) {
  private var gpx: List<GeoPoint>? = null
  private var gpxAlong: Double? = null
  private var offRouteSinceMs: Long? = null
  private var lastWayId: Long? = null
  private var last: Corridor? = null

  /** True when the road mode wanted a road but found none, so the sector stood in. */
  var usingFallback = false
    private set

  fun setGpxRoute(line: List<GeoPoint>?) {
    gpx = line?.takeIf { it.size >= 2 }
    gpxAlong = null
    offRouteSinceMs = null
  }

  val gpxActive get() = gpx != null && offRouteSinceMs.let { it == null }

  /** The GPX route from our position up to [maxM] ahead, while it is being followed. */
  fun routeAhead(maxM: Double): List<GeoPoint>? {
    val line = gpx ?: return null
    val along = gpxAlong ?: return null
    if (offRouteSinceMs != null) return null
    return Geo.slice(line, along, along + maxM)
  }

  fun reset() {
    last = null; lastWayId = null; gpxAlong = null; offRouteSinceMs = null
  }

  fun update(fix: LocationFix, headingDeg: Double, paused: Boolean, s: RideSettings): Corridor? {
    if (headingDeg.isNaN()) return last
    if (paused && last != null) return last
    val p = fix.point
    val length = s.lookaheadMeters.toDouble()
    val buffer = s.corridorWidthMeters.toDouble()

    // Ask for road data ahead in good time (also used by content sources).
    network.request(areaAhead(p, headingDeg, length + 1_500))

    gpxCorridor(fix, headingDeg, length, buffer)?.let { usingFallback = false; return remember(it) }

    val fullSector = Sector(p, headingDeg, Defaults.SECTOR_HALF_ANGLE, maxOf(length, Defaults.SECTOR_DEPTH_M))
    if (s.lookahead == LookaheadMode.SECTOR) {
      usingFallback = false
      return remember(Corridor(p, headingDeg, CorridorKind.SECTOR, emptyList(), buffer, listOf(fullSector)))
    }

    val graph = network.graph(s.includePaths)
    val match = graph?.match(p, headingDeg, Defaults.MAP_MATCH_MAX_DIST_M, Defaults.MAP_MATCH_MAX_ANGLE, lastWayId)
    if (match == null) {
      usingFallback = true
      lastWayId = null
      return remember(Corridor(p, headingDeg, CorridorKind.SECTOR, emptyList(), buffer, listOf(fullSector)))
    }
    usingFallback = false
    lastWayId = match.edge.way.id
    val road = graph.pathAhead(match, length)
    val sectors = if (s.lookahead == LookaheadMode.COMBINED) {
      listOf(Sector(p, headingDeg, Defaults.NEAR_SECTOR_HALF_ANGLE, Defaults.NEAR_SECTOR_DEPTH_M))
    } else emptyList()
    return remember(Corridor(p, headingDeg, CorridorKind.ROAD, road.points, buffer, sectors, road.roadName, road.wayIds, road.roadRef, road.maxSpeedKmh))
  }

  private fun gpxCorridor(fix: LocationFix, headingDeg: Double, length: Double, buffer: Double): Corridor? {
    val line = gpx ?: return null
    val pr = Geo.project(fix.point, line, fromAlong = gpxAlong, backtrackMeters = 100.0, maxAheadMeters = 3_000.0)
      ?.takeIf { it.crossMeters <= Defaults.GPX_OFF_ROUTE_M }
      // Lost track of where we are on the route (e.g. after a detour): search the whole route.
      ?: Geo.project(fix.point, line)?.takeIf { it.crossMeters <= Defaults.GPX_OFF_ROUTE_M / 3 }
    if (pr == null) {
      val since = offRouteSinceMs ?: fix.timeMs.also { offRouteSinceMs = it }
      if (fix.timeMs - since > Defaults.GPX_OFF_ROUTE_S * 1000L) return null
      // Briefly off route: keep showing the route ahead from where we left it.
      val along = gpxAlong ?: return null
      return Corridor(fix.point, headingDeg, CorridorKind.GPX, Geo.slice(line, along, along + length), buffer, emptyList())
    }
    offRouteSinceMs = null
    gpxAlong = pr.alongMeters
    val path = listOf(fix.point) + Geo.slice(line, pr.alongMeters, pr.alongMeters + length).drop(1)
    return Corridor(fix.point, headingDeg, CorridorKind.GPX, path, buffer, emptyList())
  }

  private fun remember(c: Corridor): Corridor { last = c; return c }

  companion object {
    /** Bounding box of a wide sector ahead plus a small circle around us. */
    fun areaAhead(p: GeoPoint, heading: Double, depth: Double): BBox =
      BBox.of(Geo.sectorPolygon(p, heading, 60.0, depth, 8)).expand(1_000.0)
  }
}
