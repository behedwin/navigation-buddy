package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.location.GpxParser
import io.github.behedwin.navigationbuddy.location.LocationFix
import io.github.behedwin.navigationbuddy.lookahead.LookaheadEngine
import io.github.behedwin.navigationbuddy.lookahead.RoadNetwork
import io.github.behedwin.navigationbuddy.osm.OverpassParser
import io.github.behedwin.navigationbuddy.osm.TileId
import io.github.behedwin.navigationbuddy.settings.ContentSettings
import io.github.behedwin.navigationbuddy.settings.RideSettings
import io.github.behedwin.navigationbuddy.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Content along the Rättvik–Mora demo route from recorded Wikipedia, heritage register and
 * OSM responses: which places come up, without duplicates, and how dense they are.
 */
class RouteContentTest {
  private val res = File("src/test/resources")

  private fun read(f: File) = GZIPInputStream(f.inputStream()).bufferedReader().readText()

  /** Serves recorded tiles; missing tiles are simply empty. */
  private inner class Fixture(override val id: String, private val parse: (File) -> List<Poi>, private val dir: String, private val ext: String) : PoiProvider {
    private val cache = HashMap<TileId, List<Poi>>()
    override fun enabled(c: ContentSettings) = true
    override fun request(tiles: Collection<TileId>) = Unit
    override fun version() = 0
    override fun get(tile: TileId) = cache.getOrPut(tile) { File(res, "$dir/$tile.$ext").takeIf { it.exists() }?.let(parse) ?: emptyList() }
  }

  private fun wiki(lang: String) = Fixture("wiki-$lang", { f ->
    val pages = LinkedHashMap<Long, JsonObject>()
    WikipediaParser.mergePages(Json.parseToJsonElement(read(f)).jsonObject, pages)
    WikipediaParser.toPois(lang, pages.values)
  }, "poi/wiki-$lang", "json.gz")

  private val providers = listOf(
    wiki("sv"),
    wiki("en"),
    Fixture("osm", { f -> OsmPoiProvider.fromTile(OverpassParser.parse(TileId.parse(f.name.removeSuffix(".json.gz"))!!, read(f))) }, "osm", "json.gz"),
    Fixture("raa", { f -> HeritageParser.parse(read(f)).pois }, "poi/raa", "xml.gz"),
  )

  private object NoRoads : RoadNetwork {
    override fun graph(includePaths: Boolean) = null
    override fun request(b: BBox) = Unit
    override fun covered(p: GeoPoint) = false
  }

  @Test fun `places along Rattvik - Mora`() {
    assumeTrue("POI fixtures missing", File(res, "poi/wiki-sv").listFiles()?.isNotEmpty() == true)
    val route = File("src/main/assets/routes/rattvik_mora.gpx").inputStream().use(GpxParser::parse).line
    val total = Geo.polylineLength(route)
    val look = LookaheadEngine(NoRoads).apply { setGpxRoute(route) }
    val engine = PoiEngine(providers)
    val settings = Settings()

    // What a listener would hear: at each step the best place within 1 km ahead that hasn't been told yet.
    val told = LinkedHashMap<String, RankedPoi>()
    var along = 0.0
    var t = 0L
    while (along < total) {
      val p = Geo.pointAt(route, along)
      val h = Geo.bearing(p, Geo.pointAt(route, minOf(along + 30, total)))
      val corr = look.update(LocationFix(p, t, speedMps = 20.0), h, false, RideSettings())!!
      val ranked = engine.update(corr, settings, told = told.keys)
      ranked.firstOrNull { it.hit.aheadM < 1_000 && it.score > 0.2 }?.let { r ->
        told[r.poi.key] = r
        r.poi.wikidata?.let { told[it] = r }
      }
      along += 250; t += 12_500
    }
    val heard = told.values.distinct()
    val report = heard.joinToString("\n") { r ->
      "  %-45s %-20s %-20s %.2f %s".format(r.poi.title, r.poi.kind, r.poi.sources.joinToString("+"), r.score, r.poi.description?.take(50) ?: "")
    }
    println("Route ${"%.1f".format(total / 1000)} km, ${heard.size} places (${"%.1f".format(heard.size / (total / 10_000))} per 10 km):\n$report")
    println("Loaded around the route: " + engine.loaded.groupingBy { it.source }.eachCount())

    // No duplicates: no two places share a Wikidata id, or a name within 200 m.
    val wd = heard.mapNotNull { it.poi.wikidata }
    assertEquals("duplicate wikidata: $wd", wd.size, wd.toSet().size)
    for (a in heard) for (b in heard) if (a !== b) {
      assertTrue("duplicate ${a.poi.title}", PoiAggregator.normalize(a.poi.title) != PoiAggregator.normalize(b.poi.title) || Geo.distance(a.poi.point, b.poi.point) > 200)
    }
    val titles = heard.map { it.poi.title }
    for (expected in EXPECTED) assertTrue("expected $expected in $titles", titles.any { it.contains(expected, ignoreCase = true) })
    assertTrue("too few places: ${heard.size}", heard.size >= 10)
  }

  companion object {
    /** Well-known places right by the road (checked against the map). */
    val EXPECTED = listOf("Rättviks kyrka", "Rättviks gammelgård", "Vikarbyn", "Mora kyrka", "Zornsamlingarna")
  }
}
