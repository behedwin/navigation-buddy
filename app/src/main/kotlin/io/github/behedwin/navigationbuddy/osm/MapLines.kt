package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.geo.MapProjection

/**
 * A tile's roads for the home map, kept light so the map can hold many tiles while you look
 * around. Each line is a flat array of lat, lon offsets from the tile's south-west corner
 * (small numbers, so floats stay precise to centimetres).
 */
class RoadLines(val tile: TileId, val major: List<FloatArray>, val minor: List<FloatArray>, val paths: List<FloatArray>) {
  companion object {
    fun of(t: OsmTileData): RoadLines {
      val south = t.tile.bbox.south
      val west = t.tile.bbox.west
      val major = ArrayList<FloatArray>()
      val minor = ArrayList<FloatArray>()
      val paths = ArrayList<FloatArray>()
      for (w in t.ways) {
        val into = when (w.highway) {
          in MapLines.MAJOR -> major
          in OverpassQuery.CAR_CLASSES -> minor
          in OverpassQuery.PATH_CLASSES -> paths
          else -> continue
        }
        val line = FloatArray(w.nodes.size * 2)
        var n = 0
        for (id in w.nodes) {
          val p = t.nodes[id] ?: continue
          line[n++] = (p.lat - south).toFloat()
          line[n++] = (p.lon - west).toFloat()
        }
        if (n >= 4) into.add(if (n == line.size) line else line.copyOf(n))
      }
      return RoadLines(t.tile, major, minor, paths)
    }

    /** Decodes a cached Overpass answer straight into lines (the full tile is not kept). */
    fun decode(tile: TileId, text: String) = of(OverpassParser.parse(tile, text))
  }
}

/**
 * The roads of one tile as polylines for drawing, in map meters (x east, y north, see
 * [MapProjection]) around a fixed origin. Each line is a flat array x0, y0, x1, y1, ... Built
 * once per tile so the map can draw them with a single transform instead of projecting every
 * segment on every frame.
 */
class MapLines(val major: List<FloatArray>, val minor: List<FloatArray>) {
  companion object {
    /** Roads drawn brighter and thicker. */
    val MAJOR = setOf(
      "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link",
    )

    fun of(tile: OsmTileData, origin: GeoPoint, includePaths: Boolean) = of(RoadLines.of(tile), origin, includePaths)

    fun of(lines: RoadLines, origin: GeoPoint, includePaths: Boolean): MapLines {
      val proj = MapProjection.Projector(origin)
      val south = lines.tile.bbox.south
      val west = lines.tile.bbox.west
      fun project(l: FloatArray) = FloatArray(l.size).also { out ->
        var i = 0
        while (i < l.size) {
          out[i] = proj.x(west + l[i + 1]).toFloat()
          out[i + 1] = proj.y(south + l[i]).toFloat()
          i += 2
        }
      }
      val minor = lines.minor.map(::project) + if (includePaths) lines.paths.map(::project) else emptyList()
      return MapLines(lines.major.map(::project), minor)
    }
  }
}
