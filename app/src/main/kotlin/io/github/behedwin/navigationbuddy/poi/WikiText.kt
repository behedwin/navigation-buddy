package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.net.fetch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Plain-text article extracts from Wikipedia, the source text for stories. */
class WikiText(private val http: OkHttpClient, private val baseUrl: (String) -> String = { "https://$it.wikipedia.org" }) {
  private val cache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 50
  }

  /** The article as plain text, cut to [maxChars] at a sentence end; null if it doesn't exist. */
  suspend fun extract(lang: String, title: String, maxChars: Int = 4_000): String? {
    val key = "$lang:$title"
    synchronized(cache) { cache[key] }?.let { return cut(it, maxChars) }
    val url = "${baseUrl(lang)}/w/api.php".toHttpUrl().newBuilder()
      .addQueryParameter("action", "query").addQueryParameter("format", "json").addQueryParameter("formatversion", "2")
      .addQueryParameter("prop", "extracts").addQueryParameter("explaintext", "1").addQueryParameter("redirects", "1")
      .addQueryParameter("exsectionformat", "plain").addQueryParameter("titles", title)
      .build()
    val text = http.fetch(Request.Builder().url(url).build(), "Wikipedia")
    val page = runCatching { Json.parseToJsonElement(text).jsonObject["query"]!!.jsonObject["pages"]!!.jsonArray.first().jsonObject }
      .getOrElse { throw NetError.BadResponse("Wikipedia extract unreadable", it) }
    val extract = page["extract"]?.jsonPrimitive?.contentOrNull?.let(::clean)?.takeIf { it.isNotBlank() } ?: return null
    synchronized(cache) { cache[key] = extract }
    return cut(extract, maxChars)
  }

  companion object {
    /** Drops reference/link sections and blank lines. */
    fun clean(s: String): String {
      val stop = Regex("^(Referenser|Källor|Noter|Externa länkar|Se även|Litteratur|References|External links|See also|Notes|Further reading|Sources)\\s*$", RegexOption.MULTILINE)
      val body = stop.find(s)?.let { s.substring(0, it.range.first) } ?: s
      return body.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    fun cut(s: String, max: Int): String {
      if (s.length <= max) return s
      val head = s.substring(0, max)
      val end = head.lastIndexOfAny(charArrayOf('.', '!', '?'))
      return if (end > max / 2) head.substring(0, end + 1) else head
    }
  }
}
