package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.osm.OsmFeature
import io.github.behedwin.navigationbuddy.osm.OsmTileData
import io.github.behedwin.navigationbuddy.osm.TileId
import io.github.behedwin.navigationbuddy.osm.TileStore
import io.github.behedwin.navigationbuddy.settings.Category
import io.github.behedwin.navigationbuddy.settings.Settings
import kotlinx.coroutines.flow.StateFlow
import java.util.IdentityHashMap

/**
 * Fuel and charging stations, traffic lights, speed cameras and wildlife signs from the OSM tiles
 * the lookahead already loads (PLAN 4.2). Positions only: no prices, no live signal state.
 */
class OsmAlertProvider(private val store: TileStore<OsmTileData>) : AlertProvider {
  override val id = "osm"
  override val lastError: StateFlow<Exception?> get() = store.lastError
  private val memo = IdentityHashMap<OsmTileData, List<Alert>>()
  private var tiles: List<TileId> = emptyList()

  override fun enabled(settings: Settings) = settings.content.osm && OSM_CATEGORIES.any { settings.content.config(it).enabled }

  override fun update(ctx: AlertContext) {
    val c = ctx.corridor ?: return
    tiles = TileId.covering(c.bbox())
    store.request(tiles)
  }

  @Synchronized override fun current(): List<Alert> = tiles.flatMap { t ->
    val data = store.get(t) ?: return@flatMap emptyList()
    memo.getOrPut(data) { fromTile(data) }.also { if (memo.size > 64) memo.clear() }
  }

  companion object {
    private val OSM_CATEGORIES = listOf(Category.FUEL, Category.TRAFFIC_LIGHTS, Category.SPEED_CAMERAS, Category.WILDLIFE)

    fun fromTile(data: OsmTileData): List<Alert> = data.features.mapNotNull(::fromFeature)

    fun fromFeature(f: OsmFeature): Alert? {
      val t = f.tags
      val type = when {
        t["amenity"] == "fuel" -> AlertType.FUEL
        t["amenity"] == "charging_station" -> AlertType.CHARGING
        t["highway"] == "traffic_signals" -> AlertType.TRAFFIC_LIGHT
        t["highway"] == "speed_camera" || t["enforcement"] == "maxspeed" -> AlertType.SPEED_CAMERA
        wildlife(t) != null -> AlertType.WILDLIFE_ZONE
        else -> return null
      }
      val name = when (type) {
        AlertType.FUEL -> t["brand"] ?: t["name"]
        AlertType.CHARGING -> t["operator"] ?: t["brand"] ?: t["name"]
        else -> null
      }
      val facts = buildMap {
        if (type == AlertType.SPEED_CAMERA) t["maxspeed"]?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }?.let { put("maxspeed", it) }
        if (type == AlertType.WILDLIFE_ZONE) wildlife(t)?.takeIf { it != "any" }?.let { put("animal", it) }
      }
      return Alert(id = f.key, source = "osm", type = type, points = listOf(f.point), name = name, facts = facts)
    }

    /**
     * Wildlife warnings: the Swedish sign A19 "Varning för djur" in `traffic_sign` (A19-1 is moose),
     * or `hazard=animal_crossing|moose|deer|wild_animals` (optionally with `animal=*`). Returns the
     * animal ("moose", "deer", "boar", "reindeer"), "any" when unknown, or null when the feature is
     * not a wildlife warning. OSM coverage is sparse (a few hundred in Sweden), so this is a bonus.
     */
    fun wildlife(t: Map<String, String>): String? {
      val sign = t["traffic_sign"].orEmpty()
      val hazard = t["hazard"].orEmpty()
      val isSign = Regex("SE:A19(?![0-9])").containsMatchIn(sign)
      val isHazard = hazard.split(';').any { it.trim() in HAZARDS }
      if (!isSign && !isHazard) return null
      val animal = (t["animal"] ?: t["hazard:animal"]).orEmpty().lowercase()
      return when {
        animal in setOf("moose", "elk") || Regex("SE:A19-1(?![0-9])").containsMatchIn(sign) || hazard.startsWith("moose") -> "moose"
        animal == "deer" || hazard == "deer" -> "deer"
        animal == "reindeer" -> "reindeer"
        animal in setOf("wild_boar", "boar") -> "boar"
        else -> "any"
      }
    }

    private val HAZARDS = setOf("animal_crossing", "moose", "deer", "wild_animals")
  }
}
