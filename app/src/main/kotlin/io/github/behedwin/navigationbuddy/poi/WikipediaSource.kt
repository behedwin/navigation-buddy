package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.net.fetch
import io.github.behedwin.navigationbuddy.osm.TileFetcher
import io.github.behedwin.navigationbuddy.osm.TileId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

/**
 * Articles with coordinates inside a tile, from the MediaWiki geosearch API (no key).
 * Returns [Poi] JSON so the tile store caches our own format.
 */
class WikipediaFetcher(private val http: OkHttpClient, private val lang: String) : TileFetcher {
  override suspend fun fetch(tile: TileId): String {
    val pages = LinkedHashMap<Long, JsonObject>()
    var cont: Map<String, String> = emptyMap()
    // Property values can be split over several continuation responses; a few rounds is plenty.
    repeat(MAX_ROUNDS) {
      val url = WikipediaParser.url(lang, tile.bbox).toHttpUrl().newBuilder().apply {
        cont.forEach { (k, v) -> setQueryParameter(k, v) }
      }.build()
      val text = http.fetch(Request.Builder().url(url).build(), "Wikipedia")
      val root = runCatching { JSON.parseToJsonElement(text).jsonObject }.getOrElse { throw NetError.BadResponse("Wikipedia returned non-JSON") }
      (root["error"] as? JsonObject)?.let { err ->
        // e.g. "cirrussearch-too-busy-error" or "maxlag": try again later (the tile store backs off).
        throw NetError.BadResponse("Wikipedia: " + (err["code"]?.jsonPrimitive?.content ?: "error"))
      }
      WikipediaParser.mergePages(root, pages)
      cont = (root["continue"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
      if (cont.isEmpty()) return JSON.encodeToString(WikipediaParser.toPois(lang, pages.values))
    }
    return JSON.encodeToString(WikipediaParser.toPois(lang, pages.values))
  }

  companion object {
    private const val MAX_ROUNDS = 4
    private val JSON = Json { ignoreUnknownKeys = true }
  }
}

object WikipediaParser {
  fun url(lang: String, b: BBox): String {
    val bbox = String.format(Locale.ROOT, "%.5f|%.5f|%.5f|%.5f", b.north, b.west, b.south, b.east)
    return "https://$lang.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&maxlag=5" +
      "&generator=geosearch&ggsprimary=primary&ggslimit=500&ggsbbox=$bbox" +
      "&prop=coordinates|pageprops|info|description&ppprop=wikibase_item&colimit=max&coprop=type"
  }

  /** Adds or merges the pages of one response (continuations add properties to the same pages). */
  fun mergePages(root: JsonObject, into: MutableMap<Long, JsonObject>) {
    val pages = (root["query"] as? JsonObject)?.get("pages")?.jsonArray ?: return
    for (p in pages) {
      val o = p.jsonObject
      val id = o["pageid"]?.jsonPrimitive?.long ?: continue
      into[id] = into[id]?.let { JsonObject(it + o) } ?: o
    }
  }

  fun toPois(lang: String, pages: Collection<JsonObject>): List<Poi> = pages.mapNotNull { o ->
    val title = o["title"]?.jsonPrimitive?.content ?: return@mapNotNull null
    if ((o["ns"]?.jsonPrimitive?.intOrNull ?: 0) != 0) return@mapNotNull null
    val coord = o["coordinates"]?.jsonArray?.map { it.jsonObject }
      ?.firstOrNull { it["primary"]?.jsonPrimitive?.booleanOrNull != false } ?: return@mapNotNull null
    val description = o["description"]?.jsonPrimitive?.content
    val kind = PoiClassifier.wikipedia(title, description, coord["type"]?.jsonPrimitive?.content) ?: return@mapNotNull null
    val id = o["pageid"]!!.jsonPrimitive.long
    Poi(
      key = "wiki-$lang:$id",
      source = "wiki-$lang",
      title = title,
      lat = coord["lat"]!!.jsonPrimitive.double,
      lon = coord["lon"]!!.jsonPrimitive.double,
      kind = kind,
      wikidata = (o["pageprops"] as? JsonObject)?.get("wikibase_item")?.jsonPrimitive?.content,
      // Wikitext bytes; roughly proportional to how much there is to tell.
      textLength = o["length"]?.jsonPrimitive?.int ?: 0,
      description = description,
      wikiTitles = mapOf(lang to title),
      url = "https://$lang.wikipedia.org/wiki/" + title.replace(' ', '_'),
    )
  }
}
