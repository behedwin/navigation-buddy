package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.settings.Category
import kotlinx.serialization.Serializable

/**
 * Fine-grained place type. Decides the content category and how interesting the type is by
 * itself ([typeWeight], 0..1). Viewpoints and peaks are visible from further away ([farVisible]).
 */
enum class PoiKind(val category: Category, val typeWeight: Double, val farVisible: Boolean = false) {
  CASTLE(Category.HISTORY, 1.0),
  MANOR(Category.HISTORY, 0.8),
  RUIN(Category.HISTORY, 0.9),
  FORT(Category.HISTORY, 0.9),
  HILLFORT(Category.HISTORY, 0.9),
  RUNESTONE(Category.HISTORY, 0.9),
  ROCK_CARVING(Category.HISTORY, 0.9),
  BURIAL_GROUND(Category.HISTORY, 0.7),
  ARCHAEOLOGICAL_SITE(Category.HISTORY, 0.6),
  BATTLEFIELD(Category.HISTORY, 0.9),
  MONUMENT(Category.HISTORY, 0.6),
  MEMORIAL(Category.HISTORY, 0.4),
  TRADITION_SITE(Category.HISTORY, 0.6),
  HISTORIC_OTHER(Category.HISTORY, 0.4),
  /** Something with an article but no clearer type. */
  LANDMARK(Category.HISTORY, 0.5),
  ATTRACTION(Category.HISTORY, 0.6),
  ARTWORK(Category.CHURCHES_MUSEUMS, 0.4),
  CHURCH(Category.CHURCHES_MUSEUMS, 0.8),
  CHAPEL(Category.CHURCHES_MUSEUMS, 0.5),
  MONASTERY(Category.CHURCHES_MUSEUMS, 0.9),
  MUSEUM(Category.CHURCHES_MUSEUMS, 0.9),
  VIEWPOINT(Category.NATURE, 0.7, farVisible = true),
  PEAK(Category.NATURE, 0.7, farVisible = true),
  WATERFALL(Category.NATURE, 0.8),
  LAKE(Category.NATURE, 0.6, farVisible = true),
  RIVER(Category.NATURE, 0.5),
  ISLAND(Category.NATURE, 0.5, farVisible = true),
  NATURE_RESERVE(Category.NATURE, 0.6),
  NATURE_OTHER(Category.NATURE, 0.5),
  CITY(Category.PLACES, 0.9),
  TOWN(Category.PLACES, 0.8),
  VILLAGE(Category.PLACES, 0.6),
  HAMLET(Category.PLACES, 0.3),
  PARISH(Category.PLACES, 0.4),
  MUNICIPALITY(Category.PLACES, 0.6),
}

/**
 * A place that may be worth telling about. Sources produce these; the aggregator merges
 * duplicates (same Wikidata id, or same name within 200 m) into one.
 */
@Serializable
data class Poi(
  /** Unique per source: "wiki-sv:123", "osm:n456", "raa:uuid". */
  val key: String,
  /** Source id of the primary record: wiki-sv, wiki-en, osm, raa. */
  val source: String,
  val title: String,
  val lat: Double,
  val lon: Double,
  val kind: PoiKind,
  val wikidata: String? = null,
  /** Size of the source text in characters (article length, description length); 0 = no text. */
  val textLength: Int = 0,
  /** Short description from the source (Wikipedia short description, RAÄ text, OSM tags). */
  val description: String? = null,
  /** Wikipedia article titles per language, used to fetch the text when narrating. */
  val wikiTitles: Map<String, String> = emptyMap(),
  /** Every source that contributed after merging. */
  val sources: Set<String> = setOf(source),
  /** Link for the user (article, register entry). */
  val url: String? = null,
) {
  val point get() = GeoPoint(lat, lon)
  val category get() = kind.category
}
