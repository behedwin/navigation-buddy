package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.osm.OsmTileData
import io.github.behedwin.navigationbuddy.osm.TileId
import io.github.behedwin.navigationbuddy.osm.TileStore
import io.github.behedwin.navigationbuddy.settings.ContentSettings
import io.github.behedwin.navigationbuddy.settings.NarrationLanguage
import io.github.behedwin.navigationbuddy.settings.Settings
import kotlinx.serialization.json.Json
import java.util.IdentityHashMap

/** Places per tile from one source. */
interface PoiProvider {
  /** Source id: wiki-sv, wiki-en, osm, raa. */
  val id: String
  fun enabled(c: ContentSettings): Boolean
  fun request(tiles: Collection<TileId>)
  /** Places in a tile, or null while it isn't loaded. */
  fun get(tile: TileId): List<Poi>?
  /** Changes whenever a tile is added. */
  fun version(): Int
}

/** A network source whose tiles hold [Poi] JSON (Wikipedia, heritage register). */
class StoredPoiProvider(
  override val id: String,
  private val store: TileStore<List<Poi>>,
  private val isEnabled: (ContentSettings) -> Boolean,
) : PoiProvider {
  override fun enabled(c: ContentSettings) = isEnabled(c)
  override fun request(tiles: Collection<TileId>) = store.request(tiles)
  override fun get(tile: TileId) = store.get(tile)
  override fun version() = store.version.value

  companion object {
    private val JSON = Json { ignoreUnknownKeys = true }
    fun decode(@Suppress("UNUSED_PARAMETER") t: TileId, text: String): List<Poi> = JSON.decodeFromString(text)
  }
}

/** Named features from the OSM tiles the road network already loads. */
class OsmPoiProvider(private val store: TileStore<OsmTileData>) : PoiProvider {
  override val id = "osm"
  private val memo = IdentityHashMap<OsmTileData, List<Poi>>()

  override fun enabled(c: ContentSettings) = c.osm
  override fun request(tiles: Collection<TileId>) = store.request(tiles)
  override fun version() = store.version.value

  @Synchronized override fun get(tile: TileId): List<Poi>? {
    val data = store.get(tile) ?: return null
    return memo.getOrPut(data) { fromTile(data) }.also { if (memo.size > 64) memo.clear() }
  }

  companion object {
    fun fromTile(data: OsmTileData): List<Poi> = data.features.mapNotNull { f ->
      val kind = PoiClassifier.osm(f.tags) ?: return@mapNotNull null
      val wikiTitles = f.tags["wikipedia"]?.split(':', limit = 2)?.takeIf { it.size == 2 }?.let { mapOf(it[0] to it[1]) } ?: emptyMap()
      Poi(
        key = f.key,
        source = "osm",
        title = f.tags["name:sv"] ?: f.tags.getValue("name"),
        lat = f.point.lat,
        lon = f.point.lon,
        kind = kind,
        wikidata = f.tags["wikidata"],
        // An article exists but we don't know its length yet.
        textLength = if (wikiTitles.isNotEmpty()) 1_500 else (f.tags["description"]?.length ?: 0),
        description = f.tags["description"] ?: f.tags["inscription"],
        wikiTitles = wikiTitles,
        url = "https://www.openstreetmap.org/" + when (f.type) { 'n' -> "node"; 'w' -> "way"; else -> "relation" } + "/" + f.id,
      )
    }
  }
}

/**
 * Keeps the places around the corridor up to date: asks every enabled source for the tiles the
 * corridor covers, merges duplicates when new tiles arrive, and ranks on every update.
 * Not thread-safe: call from one coroutine.
 */
class PoiEngine(private val providers: List<PoiProvider>) {
  private var mergedKey: Any? = null
  private var merged: List<Poi> = emptyList()

  /** All merged places currently loaded around the corridor (for the debug map). */
  val loaded: List<Poi> get() = merged

  fun update(
    corridor: Corridor,
    settings: Settings,
    told: Set<String> = emptySet(),
    recentKinds: List<PoiKind> = emptyList(),
  ): List<RankedPoi> {
    val tiles = TileId.covering(corridor.bbox())
    val active = providers.filter { it.enabled(settings.content) }
    active.forEach { it.request(tiles) }
    val lang = if (settings.narration.language == NarrationLanguage.EN) "en" else "sv"
    val key = listOf(tiles.toSet(), active.map { it.id to it.version() }, lang)
    if (key != mergedKey) {
      val all = active.flatMap { p -> tiles.flatMap { t -> p.get(t) ?: emptyList() } }
      merged = PoiAggregator.merge(all, lang)
      mergedKey = key
    }
    return PoiRanker.rank(merged, corridor, settings.content, settings.narration.interests, told, recentKinds)
  }
}
