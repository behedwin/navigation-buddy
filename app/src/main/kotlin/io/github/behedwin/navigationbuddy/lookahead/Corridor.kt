package io.github.behedwin.navigationbuddy.lookahead

import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class CorridorKind { ROAD, SECTOR, GPX }

data class Sector(val apex: GeoPoint, val headingDeg: Double, val halfAngleDeg: Double, val radiusM: Double) {
  fun contains(p: GeoPoint) = Geo.inSector(p, apex, headingDeg, halfAngleDeg, radiusM)
  fun polygon() = Geo.sectorPolygon(apex, headingDeg, halfAngleDeg, radiusM)
}

/** Where a point lies relative to the corridor. */
data class CorridorHit(
  /** Distance ahead: along the path for path hits, straight-line for sector-only hits. */
  val aheadM: Double,
  /** Distance from the path (0 for sector-only hits). */
  val sideM: Double,
  /** True if the point is along the predicted road/route, false if only inside a sector. */
  val onPath: Boolean,
  /** The closest point on the path (or the point itself for sector hits). */
  val anchor: GeoPoint,
  /** Bearing from the traveller's direction to the point: negative = left, positive = right. */
  val relativeBearing: Double,
)

/** What lies ahead: a predicted path with a buffer, plus zero or more sectors. */
data class Corridor(
  val origin: GeoPoint,
  val headingDeg: Double,
  val kind: CorridorKind,
  val path: List<GeoPoint>,
  val bufferM: Double,
  val sectors: List<Sector>,
  val roadName: String? = null,
  val wayIds: List<Long> = emptyList(),
  /** OSM `ref` of the road we are on, for matching alerts beyond the corridor by road number. */
  val roadRef: String? = null,
  /** Speed limit of the road we are on, km/h, if known. */
  val maxSpeedKmh: Int? = null,
) {
  val pathLengthM: Double = Geo.polylineLength(path)

  fun locate(p: GeoPoint): CorridorHit? {
    if (path.size >= 2) {
      val pr = Geo.project(p, path)
      if (pr != null && pr.crossMeters <= bufferM) {
        // A point "level with" the start but behind us is not ahead.
        val behind = pr.alongMeters < 1.0 && abs(Geo.angleDiff(headingDeg, Geo.bearing(origin, p))) > 100
        if (!behind) {
          // Side relative to the local road direction.
          val ahead = Geo.pointAt(path, (pr.alongMeters + 15).coerceAtMost(pathLengthM))
          val roadDir = if (Geo.distance(pr.point, ahead) > 1) Geo.bearing(pr.point, ahead) else headingDeg
          val rel = if (pr.crossMeters < 5) 0.0 else Geo.angleDiff(roadDir, Geo.bearing(pr.point, p))
          return CorridorHit(pr.alongMeters, pr.crossMeters, true, pr.point, rel)
        }
      }
    }
    for (s in sectors) {
      if (s.contains(p)) {
        val d = Geo.distance(s.apex, p)
        val rel = Geo.angleDiff(headingDeg, Geo.bearing(s.apex, p))
        return CorridorHit(d * cos(Math.toRadians(rel)).coerceAtLeast(0.0), abs(d * sin(Math.toRadians(rel))), false, p, rel)
      }
    }
    return null
  }

  /** Area to fetch content for. */
  fun bbox(): BBox {
    val pts = ArrayList<GeoPoint>(path)
    pts.add(origin)
    sectors.forEach { pts.addAll(it.polygon()) }
    return BBox.of(pts).expand(bufferM)
  }

  /** Points spaced along the corridor, for tessellated searches (e.g. Wikipedia geosearch). */
  fun samplePoints(stepM: Double): List<GeoPoint> {
    val out = ArrayList<GeoPoint>()
    if (path.size >= 2) out.addAll(Geo.resample(path, stepM))
    for (s in sectors) {
      var r = stepM / 2
      while (r < s.radiusM) {
        out.add(Geo.destination(s.apex, s.headingDeg, r))
        val spread = (r * Math.toRadians(s.halfAngleDeg))
        if (spread > stepM) {
          out.add(Geo.destination(s.apex, s.headingDeg - s.halfAngleDeg * 0.6, r))
          out.add(Geo.destination(s.apex, s.headingDeg + s.halfAngleDeg * 0.6, r))
        }
        r += stepM
      }
    }
    if (out.isEmpty()) out.add(origin)
    return out
  }
}
