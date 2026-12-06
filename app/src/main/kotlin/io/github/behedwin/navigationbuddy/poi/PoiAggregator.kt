package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.settings.Defaults
import java.text.Normalizer

/**
 * Merges places from several sources (PLAN 4.2): the same Wikidata id is the same place;
 * otherwise the same normalised name within [radiusM] is. The record from the most preferred
 * source stays primary and the others add their titles, text and source ids.
 */
object PoiAggregator {
  /** Lower index = preferred as the primary record. */
  private fun rank(source: String, preferLang: String) = when (source) {
    "wiki-$preferLang" -> 0
    "wiki-sv", "wiki-en" -> 1
    "osm" -> 2
    "raa" -> 3
    else -> 4
  }

  fun merge(input: List<Poi>, preferLang: String = "sv", radiusM: Double = Defaults.DEDUPE_RADIUS_M): List<Poi> {
    val sorted = input.distinctBy { it.key }.sortedBy { rank(it.source, preferLang) }
    val out = ArrayList<Poi>()
    val byWikidata = HashMap<String, Int>()
    // Grid of ~0.01° cells for the name+distance check, so this stays linear.
    val grid = HashMap<Long, MutableList<Int>>()
    fun cell(lat: Double, lon: Double) = (Math.floor(lat * 100).toLong() shl 32) xor (Math.floor(lon * 50).toLong() and 0xffffffffL)
    fun near(p: Poi): List<Int> {
      val res = ArrayList<Int>()
      for (dy in -1..1) for (dx in -1..1) {
        grid[cell(p.lat + dy * 0.01, p.lon + dx * 0.02)]?.let(res::addAll)
      }
      return res
    }

    for (p in sorted) {
      val norm = normalize(p.title)
      val existing = p.wikidata?.let(byWikidata::get)
        ?: near(p).firstOrNull { i ->
          val o = out[i]
          (o.wikidata == null || p.wikidata == null) && Geo.distance(o.point, p.point) <= radiusM &&
            (normalize(o.title) == norm || (o.category == p.category && sameName(o.title, p.title)))
        }
      if (existing != null) {
        out[existing] = combine(out[existing], p)
        p.wikidata?.let { byWikidata.putIfAbsent(it, existing) }
      } else {
        out.add(p)
        val i = out.lastIndex
        p.wikidata?.let { byWikidata[it] = i }
        grid.getOrPut(cell(p.lat, p.lon)) { ArrayList() }.add(i)
      }
    }
    return out
  }

  private fun combine(a: Poi, b: Poi) = a.copy(
    wikidata = a.wikidata ?: b.wikidata,
    textLength = maxOf(a.textLength, b.textLength),
    description = a.description ?: b.description,
    wikiTitles = b.wikiTitles + a.wikiTitles,
    sources = a.sources + b.sources,
    url = a.url ?: b.url,
    // A heritage record or OSM tag is often more specific than "landmark".
    kind = if (a.kind == PoiKind.LANDMARK) b.kind else a.kind,
  )

  /**
   * Looser match for nearby places of the same category: "Gammelgården" and "Rättviks
   * gammelgård" are the same, because every word of the shorter name (in its base form)
   * is in the longer one.
   */
  fun sameName(a: String, b: String): Boolean {
    val ta = stems(a)
    val tb = stems(b)
    if (ta.isEmpty() || tb.isEmpty()) return false
    val (short, long) = if (ta.size <= tb.size) ta to tb else tb to ta
    return long.containsAll(short)
  }

  private val definite = Regex("(arna|erna|orna|en|et)$|(?<=[aeiouy])n$")

  /** Base forms of the words: definite endings and genitive s removed. */
  private fun stems(s: String): Set<String> = normalize(s).split(' ').filter { it.length >= 3 }.map { w ->
    val noGenitive = if (w.length > 4 && w.endsWith("s")) w.dropLast(1) else w
    val base = noGenitive.replace(definite, "")
    if (base.length >= 3) base else noGenitive
  }.toSet()

  /** "Rättviks Kyrka" == "rattviks kyrka"; brackets and punctuation ignored. */
  fun normalize(s: String): String {
    val noBrackets = s.replace(Regex("\\(.*?\\)"), " ")
    val decomposed = Normalizer.normalize(noBrackets.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    return decomposed.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
  }
}
