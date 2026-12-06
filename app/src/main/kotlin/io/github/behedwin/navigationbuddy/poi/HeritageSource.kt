package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.net.fetch
import io.github.behedwin.navigationbuddy.osm.TileFetcher
import io.github.behedwin.navigationbuddy.osm.TileId
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.InputSource

/**
 * Ancient monuments and other remains from the Swedish National Heritage Board's register
 * (Kulturmiljöregistret via the K-samsök API, open, no key). Only story-worthy types are kept.
 */
class HeritageFetcher(private val http: OkHttpClient) : TileFetcher {
  override suspend fun fetch(tile: TileId): String {
    val out = ArrayList<Poi>()
    var start = 1
    repeat(MAX_PAGES) {
      val text = http.fetch(Request.Builder().url(HeritageParser.url(tile.bbox, start)).build(), "K-samsök")
      val page = try { HeritageParser.parse(text) } catch (e: Exception) { throw NetError.BadResponse("K-samsök: unreadable response") }
      out += page.pois
      start += PAGE
      if (start > page.totalHits) return JSON.encodeToString(out)
    }
    return JSON.encodeToString(out)
  }

  companion object {
    const val PAGE = 500
    private const val MAX_PAGES = 4
    private val JSON = Json { ignoreUnknownKeys = true }
  }
}

object HeritageParser {
  class Page(val totalHits: Int, val pois: List<Poi>)

  /** The CQL query must start with the service filter; the API rejects some other orderings. */
  fun url(b: BBox, startRecord: Int): String {
    val box = String.format(Locale.ROOT, "%.5f %.5f %.5f %.5f", b.west, b.south, b.east, b.north)
    val query = "serviceName=kmr_lamningar and boundingBox=/WGS84 \"$box\""
      .replace(" ", "%20").replace("\"", "%22")
    return "https://kulturarvsdata.se/ksamsok/api?method=search&recordSchema=presentation" +
      "&hitsPerPage=${HeritageFetcher.PAGE}&startRecord=$startRecord&query=$query"
  }

  private val boilerplate = Regex("\\s*(Beskrivningen är inte kvalitetssäkrad|Information kan saknas|Se även Inventeringsbok).*", RegexOption.DOT_MATCHES_ALL)

  fun parse(xml: String): Page {
    val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
    val handler = Handler()
    factory.newSAXParser().parse(InputSource(StringReader(xml)), handler)
    handler.error?.let { throw NetError.BadResponse("K-samsök: $it") }
    return Page(handler.total, handler.pois)
  }

  private class Handler : DefaultHandler() {
    var total = 0
    var error: String? = null
    val pois = ArrayList<Poi>()
    private val text = StringBuilder()
    private var inItem = false
    private var id: String? = null
    private var label: String? = null
    private var desc: String? = null
    private var coords: String? = null
    private var place: String? = null
    private var html: String? = null
    private var reprFormat: String? = null

    override fun startElement(uri: String?, localName: String, qName: String?, atts: Attributes) {
      text.setLength(0)
      when (localName) {
        "item" -> { inItem = true; id = null; label = null; desc = null; coords = null; place = null; html = null }
        "representation" -> reprFormat = atts.getValue("format")
      }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
      text.append(ch, start, length)
    }

    override fun endElement(uri: String?, localName: String, qName: String?) {
      val t = text.toString().trim()
      if (!inItem) {
        when (localName) {
          "totalHits" -> total = t.toIntOrNull() ?: 0
          "error" -> error = t
        }
        return
      }
      when (localName) {
        "id" -> id = t
        "itemLabel" -> label = t
        "description" -> desc = t
        "coordinates" -> if (coords == null) coords = t
        "placeLabel" -> place = t
        "representation" -> if (reprFormat == "HTML") html = t
        "item" -> { inItem = false; build()?.let(pois::add) }
      }
      text.setLength(0)
    }

    private fun build(): Poi? {
      val l = label ?: return null
      val kind = PoiClassifier.heritage(l) ?: return null
      val c = coords?.split(',', ' ')?.mapNotNull { it.toDoubleOrNull() } ?: return null
      if (c.size < 2) return null
      val placeName = place?.split(',')?.map { it.trim() }?.lastOrNull { it.isNotEmpty() }
      val cleaned = desc?.replace(boilerplate, "")?.trim()?.takeIf { it.isNotEmpty() }
      return Poi(
        key = "raa:${id ?: return null}",
        source = "raa",
        title = if (placeName != null) "$l ($placeName)" else l,
        lat = c[1],
        lon = c[0],
        kind = kind,
        textLength = cleaned?.length ?: 0,
        description = cleaned?.take(800),
        url = html,
      )
    }
  }
}
