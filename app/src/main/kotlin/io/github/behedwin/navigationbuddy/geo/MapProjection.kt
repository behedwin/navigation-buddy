package io.github.behedwin.navigationbuddy.geo

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tan

/**
 * The home map's projection: Mercator, scaled so that one unit is one meter at [origin]'s
 * latitude, with (x east, y north) around the origin. Near the origin it matches [Geo.toLocal];
 * far away it keeps shapes right (north Sweden is not stretched sideways), like other map apps.
 */
object MapProjection {
  private fun merc(latDeg: Double) = ln(tan(PI / 4 + latDeg.toRad() / 2))

  /** Meters per radian at the origin's latitude. */
  private fun k(origin: GeoPoint) = Geo.EARTH_RADIUS_M * cos(origin.lat.toRad())

  fun toLocal(origin: GeoPoint, p: GeoPoint): DoubleArray {
    val k = k(origin)
    return doubleArrayOf((p.lon - origin.lon).toRad() * k, (merc(p.lat) - merc(origin.lat)) * k)
  }

  fun fromLocal(origin: GeoPoint, x: Double, y: Double): GeoPoint {
    val k = k(origin)
    val lat = (2 * atan(exp(merc(origin.lat) + y / k)) - PI / 2).toDeg()
    return GeoPoint(lat, origin.lon + (x / k).toDeg())
  }

  /** A projector for many points around one origin (avoids recomputing the origin's terms). */
  class Projector(origin: GeoPoint) {
    private val k = k(origin)
    private val lon0 = origin.lon
    private val y0 = merc(origin.lat)
    fun x(lon: Double) = (lon - lon0).toRad() * k
    fun y(lat: Double) = (merc(lat) - y0) * k
  }
}
