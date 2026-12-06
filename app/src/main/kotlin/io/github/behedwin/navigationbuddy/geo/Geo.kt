package io.github.behedwin.navigationbuddy.geo

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A WGS84 coordinate in degrees. */
@Serializable
data class GeoPoint(val lat: Double, val lon: Double) {
  override fun toString(): String = "(%.5f, %.5f)".format(lat, lon)
}

/** Axis-aligned lat/lon box. */
@Serializable
data class BBox(val south: Double, val west: Double, val north: Double, val east: Double) {
  fun contains(p: GeoPoint) = p.lat in south..north && p.lon in west..east
  fun intersects(o: BBox) = !(o.west > east || o.east < west || o.south > north || o.north < south)
  fun expand(meters: Double): BBox {
    val dLat = meters / Geo.METERS_PER_DEG_LAT
    val midLat = (south + north) / 2
    val dLon = meters / (Geo.METERS_PER_DEG_LAT * cos(midLat.toRad()).coerceAtLeast(0.01))
    return BBox(south - dLat, west - dLon, north + dLat, east + dLon)
  }
  val center get() = GeoPoint((south + north) / 2, (west + east) / 2)

  companion object {
    fun of(points: Collection<GeoPoint>): BBox {
      require(points.isNotEmpty())
      return BBox(points.minOf { it.lat }, points.minOf { it.lon }, points.maxOf { it.lat }, points.maxOf { it.lon })
    }
  }
}

internal fun Double.toRad() = this * PI / 180.0
internal fun Double.toDeg() = this * 180.0 / PI

/** Result of projecting a point onto a polyline. */
data class Projection(
  /** Index of the segment start vertex. */
  val segmentIndex: Int,
  /** Fraction along the segment, 0..1. */
  val fraction: Double,
  /** The closest point on the polyline. */
  val point: GeoPoint,
  /** Distance from the polyline start to [point], in meters. */
  val alongMeters: Double,
  /** Distance from the query point to the polyline, in meters. */
  val crossMeters: Double,
)

object Geo {
  const val EARTH_RADIUS_M = 6_371_008.8
  const val METERS_PER_DEG_LAT = 111_320.0

  fun distance(a: GeoPoint, b: GeoPoint): Double {
    val dLat = (b.lat - a.lat).toRad()
    val dLon = (b.lon - a.lon).toRad()
    val h = sin(dLat / 2).let { it * it } +
      cos(a.lat.toRad()) * cos(b.lat.toRad()) * sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
  }

  /** Initial bearing from [a] to [b], degrees 0..360 (0 = north). */
  fun bearing(a: GeoPoint, b: GeoPoint): Double {
    val la = a.lat.toRad()
    val lb = b.lat.toRad()
    val dLon = (b.lon - a.lon).toRad()
    val y = sin(dLon) * cos(lb)
    val x = cos(la) * sin(lb) - sin(la) * cos(lb) * cos(dLon)
    return normalize(atan2(y, x).toDeg())
  }

  fun destination(from: GeoPoint, bearingDeg: Double, meters: Double): GeoPoint {
    val d = meters / EARTH_RADIUS_M
    val b = bearingDeg.toRad()
    val la = from.lat.toRad()
    val lo = from.lon.toRad()
    val la2 = asin(sin(la) * cos(d) + cos(la) * sin(d) * cos(b))
    val lo2 = lo + atan2(sin(b) * sin(d) * cos(la), cos(d) - sin(la) * sin(la2))
    return GeoPoint(la2.toDeg(), ((lo2.toDeg() + 540) % 360) - 180)
  }

  fun normalize(deg: Double): Double = ((deg % 360) + 360) % 360

  /** Smallest signed difference b - a in degrees, in -180..180. */
  fun angleDiff(a: Double, b: Double): Double {
    val d = normalize(b - a)
    return if (d > 180) d - 360 else d
  }

  fun polylineLength(points: List<GeoPoint>): Double {
    var sum = 0.0
    for (i in 1 until points.size) sum += distance(points[i - 1], points[i])
    return sum
  }

  /**
   * Local equirectangular projection around [origin]: returns (x east, y north) in meters.
   * Accurate to well under 1 % within tens of kilometres, which is all we need.
   */
  fun toLocal(origin: GeoPoint, p: GeoPoint): DoubleArray {
    val x = (p.lon - origin.lon).toRad() * cos(origin.lat.toRad()) * EARTH_RADIUS_M
    val y = (p.lat - origin.lat).toRad() * EARTH_RADIUS_M
    return doubleArrayOf(x, y)
  }

  fun fromLocal(origin: GeoPoint, x: Double, y: Double): GeoPoint {
    val lat = origin.lat + (y / EARTH_RADIUS_M).toDeg()
    val lon = origin.lon + (x / (EARTH_RADIUS_M * cos(origin.lat.toRad()))).toDeg()
    return GeoPoint(lat, lon)
  }

  /** Closest point on segment a-b to p, as fraction 0..1 and the distance. */
  fun projectOnSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): Pair<Double, Double> {
    val pa = toLocal(a, p)
    val ba = toLocal(a, b)
    val len2 = ba[0] * ba[0] + ba[1] * ba[1]
    val t = if (len2 < 1e-9) 0.0 else ((pa[0] * ba[0] + pa[1] * ba[1]) / len2).coerceIn(0.0, 1.0)
    val dx = pa[0] - t * ba[0]
    val dy = pa[1] - t * ba[1]
    return t to sqrt(dx * dx + dy * dy)
  }

  fun interpolate(a: GeoPoint, b: GeoPoint, t: Double) =
    GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)

  /**
   * Projects [p] onto [line]. When [fromAlong] is given, only the part of the line at or after
   * that along-distance is considered (minus [backtrackMeters]), which keeps the projection
   * moving forward on routes that cross themselves.
   */
  fun project(
    p: GeoPoint,
    line: List<GeoPoint>,
    fromAlong: Double? = null,
    backtrackMeters: Double = 50.0,
    maxAheadMeters: Double = Double.MAX_VALUE,
  ): Projection? {
    if (line.size < 2) return null
    val start = fromAlong?.let { max(0.0, it - backtrackMeters) } ?: 0.0
    val end = fromAlong?.let { it + maxAheadMeters } ?: Double.MAX_VALUE
    var best: Projection? = null
    var along = 0.0
    for (i in 0 until line.size - 1) {
      val segLen = distance(line[i], line[i + 1])
      val segEnd = along + segLen
      if (segEnd >= start && along <= end) {
        val (t, d) = projectOnSegment(p, line[i], line[i + 1])
        val a = along + t * segLen
        if (a >= start - 1e-6 && (best == null || d < best.crossMeters)) {
          best = Projection(i, t, interpolate(line[i], line[i + 1], t), a, d)
        }
      }
      along = segEnd
      if (along > end) break
    }
    return best
  }

  /** Ray casting; [polygon] as a ring of points (closing point optional). */
  fun inPolygon(p: GeoPoint, polygon: List<GeoPoint>): Boolean {
    var inside = false
    var j = polygon.size - 1
    for (i in polygon.indices) {
      val a = polygon[i]
      val b = polygon[j]
      if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside
      j = i
    }
    return inside
  }

  /** The part of [line] between along-distances [fromM] and [toM]. */
  fun slice(line: List<GeoPoint>, fromM: Double, toM: Double): List<GeoPoint> {
    if (line.size < 2 || toM <= fromM) return emptyList()
    val out = ArrayList<GeoPoint>()
    var along = 0.0
    for (i in 0 until line.size - 1) {
      val a = line[i]
      val b = line[i + 1]
      val len = distance(a, b)
      val segEnd = along + len
      if (segEnd >= fromM && along <= toM && len > 0) {
        val t0 = ((fromM - along) / len).coerceIn(0.0, 1.0)
        val t1 = ((toM - along) / len).coerceIn(0.0, 1.0)
        val p0 = interpolate(a, b, t0)
        if (out.isEmpty() || distance(out.last(), p0) > 0.01) out.add(p0)
        out.add(interpolate(a, b, t1))
      }
      along = segEnd
      if (along > toM) break
    }
    return out
  }

  /** Point at along-distance [m] on [line] (clamped to its ends). */
  fun pointAt(line: List<GeoPoint>, m: Double): GeoPoint {
    if (line.size == 1 || m <= 0) return line.first()
    var along = 0.0
    for (i in 0 until line.size - 1) {
      val len = distance(line[i], line[i + 1])
      if (along + len >= m) return interpolate(line[i], line[i + 1], if (len == 0.0) 0.0 else (m - along) / len)
      along += len
    }
    return line.last()
  }

  /** Is [p] within the circular sector at [apex] facing [bearingDeg] ± [halfAngleDeg], up to [radiusM]? */
  fun inSector(p: GeoPoint, apex: GeoPoint, bearingDeg: Double, halfAngleDeg: Double, radiusM: Double): Boolean {
    val d = distance(apex, p)
    if (d > radiusM) return false
    if (d < 1.0) return true
    return abs(angleDiff(bearingDeg, bearing(apex, p))) <= halfAngleDeg
  }

  /** Polygon approximating a sector, for drawing and bbox calculation. */
  fun sectorPolygon(apex: GeoPoint, bearingDeg: Double, halfAngleDeg: Double, radiusM: Double, steps: Int = 12): List<GeoPoint> {
    val pts = ArrayList<GeoPoint>(steps + 2)
    pts.add(apex)
    for (i in 0..steps) {
      val b = bearingDeg - halfAngleDeg + 2 * halfAngleDeg * i / steps
      pts.add(destination(apex, b, radiusM))
    }
    return pts
  }

  /** Simple point-to-point resampling at roughly [stepM] spacing (used to tessellate corridors). */
  fun resample(line: List<GeoPoint>, stepM: Double): List<GeoPoint> {
    if (line.size < 2) return line
    val total = polylineLength(line)
    val n = max(1, (total / stepM).toInt())
    return (0..n).map { pointAt(line, total * it / n) }
  }
}
