package io.github.behedwin.navigationbuddy.geo

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The overview map built into the app (assets/basemap.json, from Natural Earth, public domain):
 * land and lake outlines and larger towns around Sweden, so you can find your way when zoomed
 * far out. Rings are flat arrays lon0, lat0, lon1, lat1, ... Rebuild with tools/build_basemap.py.
 */
class BaseMap(val land: List<DoubleArray>, val lakes: List<DoubleArray>, val places: List<Place>) {
  /** A town, largest first in [places]. */
  @Serializable
  data class Place(val n: String, val lat: Double, val lon: Double, val p: Long) {
    val name get() = n
    val point get() = GeoPoint(lat, lon)
  }

  @Serializable
  private class Raw(val land: List<DoubleArray>, val lakes: List<DoubleArray>, val places: List<Place>)

  companion object {
    val EMPTY = BaseMap(emptyList(), emptyList(), emptyList())

    fun parse(text: String): BaseMap {
      val raw = Json { ignoreUnknownKeys = true }.decodeFromString(Raw.serializer(), text)
      return BaseMap(raw.land, raw.lakes, raw.places)
    }
  }
}
