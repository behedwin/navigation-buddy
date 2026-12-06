package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint

/**
 * The roads of one tile as polylines for drawing, in local meters (x east, y north) around a
 * fixed origin. Each line is a flat array x0, y0, x1, y1, ... Built once per tile so the map can
 * draw them with a single transform instead of projecting every segment on every frame.
 */
class MapLines(val major: List<FloatArray>, val minor: List<FloatArray>) {
  companion object {
    /** Roads drawn brighter and thicker. */
    val MAJOR = setOf(
      "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link",
    )

    fun of(tile: OsmTileData, origin: GeoPoint, includePaths: Boolean): MapLines {
      val allowed = if (includePaths) OverpassQuery.CAR_CLASSES + OverpassQuery.PATH_CLASSES else OverpassQuery.CAR_CLASSES
      val major = ArrayList<FloatArray>()
      val minor = ArrayList<FloatArray>()
      for (w in tile.ways) {
        if (w.highway !in allowed) continue
        val xy = FloatArray(w.nodes.size * 2)
        var n = 0
        for (id in w.nodes) {
          val p = tile.nodes[id] ?: continue
          val l = Geo.toLocal(origin, p)
          xy[n++] = l[0].toFloat()
          xy[n++] = l[1].toFloat()
        }
        if (n < 4) continue
        (if (w.highway in MAJOR) major else minor).add(if (n == xy.size) xy else xy.copyOf(n))
      }
      return MapLines(major, minor)
    }
  }
}
