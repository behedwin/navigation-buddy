package io.github.behedwin.navigationbuddy.location

import io.github.behedwin.navigationbuddy.geo.GeoPoint
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.time.Instant
import javax.xml.parsers.SAXParserFactory

data class GpxPoint(val point: GeoPoint, val timeMs: Long? = null)

/** A parsed GPX file: all track segments and routes joined into one ordered line. */
data class GpxRoute(val name: String?, val points: List<GpxPoint>) {
  val line: List<GeoPoint> get() = points.map { it.point }
}

class GpxParseException(msg: String, cause: Throwable? = null) : Exception(msg, cause)

object GpxParser {
  /**
   * Parses tracks (trk/trkseg/trkpt) and routes (rte/rtept). Tracks win when both exist, since
   * they follow the roads; routes are often only waypoints. Waypoints (wpt) are ignored.
   */
  fun parse(input: InputStream): GpxRoute {
    val track = ArrayList<GpxPoint>()
    val route = ArrayList<GpxPoint>()
    var name: String? = null

    val handler = object : DefaultHandler() {
      var inTrkpt = false
      var inRtept = false
      var lat = 0.0
      var lon = 0.0
      var time: Long? = null
      val text = StringBuilder()
      var depthName = false

      override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
        val n = local(qName)
        text.setLength(0)
        when (n) {
          "trkpt", "rtept" -> {
            lat = attrs.getValue("lat")?.toDoubleOrNull() ?: throw GpxParseException("Point without lat")
            lon = attrs.getValue("lon")?.toDoubleOrNull() ?: throw GpxParseException("Point without lon")
            time = null
            if (n == "trkpt") inTrkpt = true else inRtept = true
          }
          "name" -> depthName = !inTrkpt && !inRtept && name == null
        }
      }

      override fun characters(ch: CharArray, start: Int, length: Int) {
        text.append(ch, start, length)
      }

      override fun endElement(uri: String?, localName: String?, qName: String) {
        when (local(qName)) {
          "time" -> if (inTrkpt || inRtept) time = runCatching { Instant.parse(text.toString().trim()).toEpochMilli() }.getOrNull()
          "name" -> if (depthName) { name = text.toString().trim().ifEmpty { null }; depthName = false }
          "trkpt" -> { track.add(GpxPoint(GeoPoint(lat, lon), time)); inTrkpt = false }
          "rtept" -> { route.add(GpxPoint(GeoPoint(lat, lon), time)); inRtept = false }
        }
      }

      private fun local(q: String) = q.substringAfter(':')
    }

    try {
      val factory = SAXParserFactory.newInstance()
      factory.isNamespaceAware = false
      // No external entities: the file comes from the user, but stay safe anyway.
      runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
      runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
      factory.newSAXParser().parse(input, handler)
    } catch (e: GpxParseException) {
      throw e
    } catch (e: Exception) {
      throw GpxParseException("Not a valid GPX file", e)
    }
    val pts = if (track.size >= 2) track else route
    if (pts.size < 2) throw GpxParseException("The GPX file contains no track or route")
    return GpxRoute(name, dedupe(pts))
  }

  private fun dedupe(pts: List<GpxPoint>): List<GpxPoint> {
    val out = ArrayList<GpxPoint>(pts.size)
    for (p in pts) if (out.isEmpty() || out.last().point != p.point) out.add(p)
    return out
  }
}
