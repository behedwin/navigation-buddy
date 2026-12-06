package io.github.behedwin.navigationbuddy.location

import io.github.behedwin.navigationbuddy.geo.Geo
import java.io.File
import java.io.InputStream
import java.text.Normalizer

/**
 * Imported GPX routes, stored as files in the app's private folder (never uploaded or
 * committed). A file is parsed before it is kept, so only usable routes end up in the list.
 */
class RouteLibrary(private val dir: File) {
  data class Route(val id: String, val name: String, val lengthM: Double)

  private val cache = HashMap<String, Pair<Long, Route>>()

  @Synchronized fun list(): List<Route> {
    val files = dir.listFiles { f -> f.extension.equals("gpx", ignoreCase = true) }?.toList() ?: emptyList()
    return files.mapNotNull { f ->
      val id = f.nameWithoutExtension
      cache[id]?.takeIf { it.first == f.lastModified() }?.let { return@mapNotNull it.second }
      val route = runCatching { f.inputStream().use(GpxParser::parse) }.getOrNull() ?: return@mapNotNull null
      Route(id, route.name?.takeIf { it.isNotBlank() } ?: id, Geo.polylineLength(route.line)).also { cache[id] = f.lastModified() to it }
    }.sortedBy { it.name.lowercase() }
  }

  /** Parses and stores a GPX file. Throws [GpxParseException] if it holds no usable track or route. */
  @Synchronized fun import(input: InputStream, fileName: String?): Route {
    val bytes = input.readBytes()
    if (bytes.size > MAX_BYTES) throw GpxParseException("File too large")
    val route = bytes.inputStream().use(GpxParser::parse)
    if (route.points.size < 2) throw GpxParseException("No track or route in the file")
    val name = route.name?.takeIf { it.isNotBlank() } ?: fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "route"
    var id = slug(name)
    var n = 2
    while (File(dir, "$id.gpx").exists()) id = slug(name) + "-" + n++
    dir.mkdirs()
    File(dir, "$id.gpx").writeBytes(bytes)
    return Route(id, name, Geo.polylineLength(route.line))
  }

  @Synchronized fun delete(id: String) {
    File(dir, "$id.gpx").delete()
    cache.remove(id)
  }

  companion object {
    private const val MAX_BYTES = 20 * 1024 * 1024

    /** A safe file name: lower case ASCII letters, digits and dashes. */
    fun slug(name: String): String {
      val ascii = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
      return ascii.replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "route" }
    }
  }
}
