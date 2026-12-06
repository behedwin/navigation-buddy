package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.math.floor

/** A drivable (or rideable) OSM way with its node ids. */
data class OsmWay(val id: Long, val nodes: LongArray, val tags: Map<String, String>) {
  val highway get() = tags["highway"] ?: ""
  val name get() = tags["name"]
  val ref get() = tags["ref"]
  /** "maxspeed" in km/h when it is a plain number ("70"); null for "SE:urban", mph and the like. */
  val maxSpeedKmh: Int? get() = tags["maxspeed"]?.trim()?.toIntOrNull()?.takeIf { it in 5..200 }
  /** 1 = forward only, -1 = backward only, 0 = both directions. */
  val oneway: Int get() = when (tags["oneway"]) {
    "yes", "true", "1" -> 1
    "-1", "reverse" -> -1
    else -> if (highway == "motorway" || tags["junction"] == "roundabout" || tags["junction"] == "circular") 1 else 0
  }
  override fun equals(other: Any?) = other is OsmWay && other.id == id
  override fun hashCode() = id.hashCode()
}

/** A tagged OSM feature (node, or way/relation reduced to its center) used for content. */
data class OsmFeature(val type: Char, val id: Long, val point: GeoPoint, val tags: Map<String, String>) {
  val key get() = "osm:$type$id"
}

/** Everything one tile request returns. */
class OsmTileData(
  val tile: TileId,
  val nodes: Map<Long, GeoPoint>,
  val ways: List<OsmWay>,
  val features: List<OsmFeature>,
)

/** Fixed grid of 0.05° × 0.1° tiles (about 5.5 × 5.4 km in central Sweden). */
data class TileId(val y: Int, val x: Int) {
  val bbox get() = BBox(y * LAT_STEP, x * LON_STEP, (y + 1) * LAT_STEP, (x + 1) * LON_STEP)
  override fun toString() = "${y}_$x"

  companion object {
    const val LAT_STEP = 0.05
    const val LON_STEP = 0.1
    fun of(p: GeoPoint) = TileId(floor(p.lat / LAT_STEP).toInt(), floor(p.lon / LON_STEP).toInt())
    fun covering(b: BBox): List<TileId> {
      val y0 = floor(b.south / LAT_STEP).toInt()
      val y1 = floor(b.north / LAT_STEP).toInt()
      val x0 = floor(b.west / LON_STEP).toInt()
      val x1 = floor(b.east / LON_STEP).toInt()
      return (y0..y1).flatMap { y -> (x0..x1).map { x -> TileId(y, x) } }
    }
    fun parse(s: String): TileId? = s.split('_').takeIf { it.size == 2 }?.let { runCatching { TileId(it[0].toInt(), it[1].toInt()) }.getOrNull() }
  }
}

object OverpassQuery {
  /** Road classes we fetch. Paths/cycleways are filtered out later unless the user rides a bike. */
  const val ROAD_CLASSES = "motorway|motorway_link|trunk|trunk_link|primary|primary_link|secondary|secondary_link|" +
    "tertiary|tertiary_link|unclassified|residential|living_street|road|cycleway|track|path"

  val CAR_CLASSES = setOf(
    "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link",
    "tertiary", "tertiary_link", "unclassified", "residential", "living_street", "road",
  )
  val PATH_CLASSES = setOf("cycleway", "track", "path")

  fun forTile(b: BBox): String {
    val bb = "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.ROOT, b.south, b.west, b.north, b.east)
    return """
      [out:json][timeout:60];
      way["highway"~"^($ROAD_CLASSES)$"]($bb)->.r;
      (.r;>;)->.rn;
      node.rn;
      out skel qt;
      .r out body qt;
      (
        nwr["tourism"~"^(viewpoint|attraction|museum|artwork|gallery)$"]($bb);
        nwr["historic"]($bb);
        nwr["amenity"~"^(place_of_worship|fuel|charging_station)$"]($bb);
        nwr["natural"~"^(peak|waterfall|cave_entrance|cliff|glacier|spring|bay|cape)$"]($bb);
        nwr["building"~"^(church|cathedral|chapel|castle|manor)$"]($bb);
        node["highway"~"^(traffic_signals|speed_camera)$"]($bb);
        nwr["hazard"~"^(animal_crossing|moose|deer|wild_animals)"]($bb);
        node["traffic_sign"~"SE:A19"]($bb);
        node["place"~"^(city|town|village|hamlet)$"]($bb);
        nwr["water"="lake"]["name"]($bb);
        nwr["natural"="water"]["name"]["wikidata"]($bb);
      );
      out center tags qt;
    """.trimIndent()
  }
}

object OverpassParser {
  private val json = Json { ignoreUnknownKeys = true }

  fun parse(tile: TileId, text: String): OsmTileData {
    val root = json.parseToJsonElement(text).jsonObject
    val elements = root["elements"]?.jsonArray ?: JsonArray(emptyList())
    val nodes = HashMap<Long, GeoPoint>()
    val ways = LinkedHashMap<Long, OsmWay>()
    val features = LinkedHashMap<String, OsmFeature>()
    for (e in elements) {
      val o = e.jsonObject
      val type = o["type"]?.jsonPrimitive?.content ?: continue
      val id = o["id"]?.jsonPrimitive?.long ?: continue
      val tags = (o["tags"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
      when (type) {
        "node" -> {
          val p = GeoPoint(o["lat"]!!.jsonPrimitive.double, o["lon"]!!.jsonPrimitive.double)
          nodes[id] = p
          if (tags.isNotEmpty()) features["n$id"] = OsmFeature('n', id, p, tags)
        }
        "way", "relation" -> {
          val nds = o["nodes"]?.jsonArray
          val center = (o["center"] as? JsonObject)?.let { GeoPoint(it["lat"]!!.jsonPrimitive.double, it["lon"]!!.jsonPrimitive.double) }
          if (type == "way" && nds != null && tags["highway"] != null && center == null) {
            ways[id] = OsmWay(id, LongArray(nds.size) { nds[it].jsonPrimitive.long }, tags)
          } else if (center != null && tags.isNotEmpty()) {
            features["${type[0]}$id"] = OsmFeature(type[0], id, center, tags)
          }
        }
      }
    }
    return OsmTileData(tile, nodes, ways.values.toList(), features.values.toList())
  }
}
