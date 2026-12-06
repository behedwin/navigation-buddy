package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.lookahead.CorridorKind
import io.github.behedwin.navigationbuddy.lookahead.Sector
import io.github.behedwin.navigationbuddy.osm.TileId
import io.github.behedwin.navigationbuddy.settings.Category
import io.github.behedwin.navigationbuddy.settings.CategoryConfig
import io.github.behedwin.navigationbuddy.settings.ContentSettings
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Interest
import io.github.behedwin.navigationbuddy.settings.Weight
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoiClassifierTest {
  @Test fun `wikipedia descriptions are read by their type word`() {
    assertEquals(PoiKind.CHURCH, PoiClassifier.wikipedia("Rättviks kyrka", "kyrkobyggnad i Rättviks församling i Västerås stift", "landmark"))
    assertNull(PoiClassifier.wikipedia("Rättviks församling", "församling i Falu-Nedansiljans kontrakt i Västerås stift", null))
    assertNull(PoiClassifier.wikipedia("Hotell Persborg", null, "landmark"))
    assertNull(PoiClassifier.wikipedia("Mora-Siljan flygplats", "flygplats i Mora kommun", "airport"))
    assertEquals(PoiKind.TOWN, PoiClassifier.wikipedia("Vinäs", "tätort i Mora kommun, Sverige", "city"))
    assertEquals(PoiKind.LAKE, PoiClassifier.wikipedia("Siljan", "sjö i Dalarna", "waterbody"))
    assertEquals(PoiKind.MUSEUM, PoiClassifier.wikipedia("Zornmuseet", null, "landmark"))
    assertEquals(PoiKind.VIEWPOINT, PoiClassifier.wikipedia("Vidablick", "utsiktstorn i Rättviks kommun", null))
    // No type word anywhere: the coordinate type decides.
    assertEquals(PoiKind.LANDMARK, PoiClassifier.wikipedia("Persborgs brygga", null, "landmark"))
    assertEquals(PoiKind.TOWN, PoiClassifier.wikipedia("Mora", null, "city(20000)"))
  }

  @Test fun `word boundaries work with Swedish letters`() {
    // "ö" as a word is an island, but "ö" inside a word is not.
    assertEquals(PoiKind.ISLAND, PoiClassifier.wikipedia("Långö", "ö i Siljan", null))
    assertEquals(PoiKind.LANDMARK, PoiClassifier.wikipedia("Skördevägen", "vägsträcka", null))
  }

  @Test fun `osm tags`() {
    assertEquals(PoiKind.RUNESTONE, PoiClassifier.osm(mapOf("historic" to "rune_stone", "name" to "U 1")))
    assertEquals(PoiKind.CHURCH, PoiClassifier.osm(mapOf("amenity" to "place_of_worship", "name" to "Mora kyrka")))
    assertEquals(PoiKind.CHAPEL, PoiClassifier.osm(mapOf("building" to "chapel", "name" to "Kapellet")))
    assertEquals(PoiKind.VIEWPOINT, PoiClassifier.osm(mapOf("tourism" to "viewpoint", "name" to "Utsikten")))
    assertEquals(PoiKind.VILLAGE, PoiClassifier.osm(mapOf("place" to "village", "name" to "Vikarbyn")))
    assertNull(PoiClassifier.osm(mapOf("tourism" to "viewpoint")))
    assertNull(PoiClassifier.osm(mapOf("amenity" to "fuel", "name" to "OKQ8")))
    assertNull(PoiClassifier.osm(mapOf("historic" to "memorial", "memorial" to "plaque", "name" to "Skylt")))
    assertNull(PoiClassifier.osm(mapOf("highway" to "traffic_signals", "name" to "X")))
  }

  @Test fun `heritage labels keep only story-worthy remains`() {
    assertEquals(PoiKind.BURIAL_GROUND, PoiClassifier.heritage("Gravfält"))
    assertEquals(PoiKind.BURIAL_GROUND, PoiClassifier.heritage("Hög"))
    assertEquals(PoiKind.RUNESTONE, PoiClassifier.heritage("Runristning"))
    assertEquals(PoiKind.HILLFORT, PoiClassifier.heritage("Fornborg"))
    assertEquals(PoiKind.TRADITION_SITE, PoiClassifier.heritage("Källa med tradition"))
    assertNull(PoiClassifier.heritage("Fyndplats"))
    assertNull(PoiClassifier.heritage("Kolningsanläggning"))
    assertNull(PoiClassifier.heritage("Röjningsröse"))
    assertNull(PoiClassifier.heritage("Grav - uppgift om typ saknas"))
  }
}

class PoiAggregatorTest {
  private val o = GeoPoint(60.9, 15.1)
  private fun poi(key: String, source: String, title: String, dx: Double = 0.0, wd: String? = null, len: Int = 100) =
    Geo.fromLocal(o, dx, 0.0).let { p -> Poi(key, source, title, p.lat, p.lon, PoiKind.CHURCH, wikidata = wd, textLength = len, wikiTitles = if (source.startsWith("wiki")) mapOf(source.removePrefix("wiki-") to title) else emptyMap()) }

  @Test fun `same wikidata id merges, preferred language stays primary`() {
    val merged = PoiAggregator.merge(
      listOf(
        poi("osm:n1", "osm", "Rättviks kyrka", wd = "Q1", len = 0),
        poi("wiki-en:9", "wiki-en", "Rättvik Church", dx = 50.0, wd = "Q1", len = 3000),
        poi("wiki-sv:5", "wiki-sv", "Rättviks kyrka", dx = 20.0, wd = "Q1", len = 12000),
      ),
    )
    assertEquals(1, merged.size)
    val m = merged.single()
    assertEquals("wiki-sv:5", m.key)
    assertEquals(setOf("osm", "wiki-en", "wiki-sv"), m.sources)
    assertEquals(mapOf("sv" to "Rättviks kyrka", "en" to "Rättvik Church"), m.wikiTitles)
    assertEquals(12000, m.textLength)
  }

  @Test fun `same name merges only within 200 m`() {
    val near = PoiAggregator.merge(listOf(poi("osm:n1", "osm", "Mora Kyrka"), poi("wiki-sv:1", "wiki-sv", "Mora kyrka", dx = 150.0, wd = "Q2")))
    assertEquals(1, near.size)
    val far = PoiAggregator.merge(listOf(poi("osm:n1", "osm", "Mora kyrka"), poi("wiki-sv:1", "wiki-sv", "Mora kyrka", dx = 400.0)))
    assertEquals(2, far.size)
  }

  @Test fun `definite and genitive forms of a nearby name merge`() {
    assertTrue(PoiAggregator.sameName("Gammelgården", "Rättviks gammelgård"))
    assertTrue(PoiAggregator.sameName("Kyrkan", "Mora kyrka"))
    assertTrue(!PoiAggregator.sameName("Gammelgården", "Rättviks kyrka"))
    val m = PoiAggregator.merge(listOf(poi("osm:n1", "osm", "Gammelgården", wd = null), poi("wiki-sv:1", "wiki-sv", "Rättviks gammelgård", dx = 80.0, wd = "Q3")))
    assertEquals(listOf("Rättviks gammelgård"), m.map { it.title })
  }

  @Test fun `different wikidata ids with the same name stay apart`() {
    val m = PoiAggregator.merge(listOf(poi("a", "wiki-sv", "Kapellet", wd = "Q1"), poi("b", "osm", "Kapellet", dx = 10.0, wd = "Q2")))
    assertEquals(2, m.size)
  }

  @Test fun `normalize ignores case, accents and brackets`() {
    assertEquals(PoiAggregator.normalize("Rättviks kyrka"), PoiAggregator.normalize("RATTVIKS  Kyrka (Dalarna)"))
  }
}

class PoiRankerTest {
  private val o = GeoPoint(60.0, 15.0)
  private fun at(e: Double, n: Double) = Geo.fromLocal(o, e, n)
  private val corridor = Corridor(
    origin = o, headingDeg = 0.0, kind = CorridorKind.ROAD,
    path = listOf(o, at(0.0, 5000.0)), bufferM = 500.0,
    sectors = listOf(Sector(o, 0.0, 45.0, 1500.0)),
  )
  private fun poi(key: String, e: Double, n: Double, kind: PoiKind = PoiKind.CHURCH, len: Int = 3000) =
    at(e, n).let { Poi(key, "wiki-sv", key, it.lat, it.lon, kind, textLength = len) }

  @Test fun `scores by weight, distance from the road and text`() {
    val r = PoiRanker.rank(
      listOf(poi("close", 50.0, 2000.0), poi("side", 450.0, 2000.0), poi("short", 50.0, 3000.0, len = 0), poi("outside", 900.0, 2000.0)),
      corridor, ContentSettings(), emptySet(),
    )
    assertEquals(listOf("close", "side", "short"), r.map { it.poi.key })
    assertEquals(2000.0, r.first().hit.aheadM, 5.0)
  }

  @Test fun `disabled categories and told places are left out`() {
    val content = ContentSettings(categories = Defaults.categories + (Category.NATURE to CategoryConfig(enabled = false)))
    val r = PoiRanker.rank(
      listOf(poi("lake", 0.0, 1000.0, PoiKind.LAKE), poi("church", 0.0, 1000.0), poi("told", 0.0, 1200.0)),
      corridor, content, emptySet(), told = setOf("told"),
    )
    assertEquals(listOf("church"), r.map { it.poi.key })
  }

  @Test fun `category weight and interests lift a place`() {
    val content = ContentSettings(categories = Defaults.categories + (Category.NATURE to CategoryConfig(weight = Weight.HIGH)))
    val pois = listOf(poi("church", 0.0, 1000.0), poi("peak", 0.0, 1000.0, PoiKind.PEAK))
    assertEquals("peak", PoiRanker.rank(pois, corridor, content, emptySet()).first().poi.key)
    val plain = PoiRanker.rank(pois, corridor, ContentSettings(), emptySet())
    val boosted = PoiRanker.rank(pois, corridor, ContentSettings(), setOf(Interest.NATURE))
    assertTrue(boosted.first { it.poi.key == "peak" }.score > plain.first { it.poi.key == "peak" }.score)
  }

  @Test fun `sector-only hits and recently told kinds score lower`() {
    // 1 km ahead, 800 m to the side: outside the road buffer but inside the near sector.
    val r = PoiRanker.rank(listOf(poi("road", 0.0, 1000.0), poi("sector", 800.0, 1000.0)), corridor, ContentSettings(), emptySet())
    val road = r.first { it.poi.key == "road" }
    val sector = r.first { it.poi.key == "sector" }
    assertTrue(!sector.hit.onPath && road.score - sector.score > PoiRanker.SECTOR_ONLY_PENALTY)
    val again = PoiRanker.rank(listOf(poi("road", 0.0, 1000.0)), corridor, ContentSettings(), emptySet(), recentKinds = listOf(PoiKind.CHURCH))
    assertEquals(road.score - PoiRanker.RECENT_KIND_PENALTY, again.single().score, 1e-9)
  }
}

class PoiParserTest {
  private fun resource(path: String) = javaClass.classLoader!!.getResourceAsStream(path)?.let { java.util.zip.GZIPInputStream(it).bufferedReader().readText() }

  @Test fun `wikipedia geosearch response`() {
    val text = """
      {"batchcomplete":true,"query":{"pages":[
        {"pageid":1,"ns":0,"title":"Rättviks kyrka","coordinates":[{"lat":60.8909,"lon":15.0964,"primary":true,"type":"landmark"}],
         "pageprops":{"wikibase_item":"Q10658555"},"length":12261,"description":"kyrkobyggnad i Rättvik, Sverige"},
        {"pageid":2,"ns":0,"title":"Rättviks församling","coordinates":[{"lat":60.89,"lon":15.09,"primary":true}],"length":3902,
         "description":"församling i Falu-Nedansiljans kontrakt"},
        {"pageid":3,"ns":0,"title":"Utan koordinat","length":100}
      ]}}
    """.trimIndent()
    val pages = LinkedHashMap<Long, kotlinx.serialization.json.JsonObject>()
    WikipediaParser.mergePages(Json.parseToJsonElement(text).jsonObject, pages)
    val pois = WikipediaParser.toPois("sv", pages.values)
    assertEquals(1, pois.size)
    val p = pois.single()
    assertEquals("wiki-sv:1", p.key)
    assertEquals(PoiKind.CHURCH, p.kind)
    assertEquals("Q10658555", p.wikidata)
    assertEquals(12261, p.textLength)
    assertEquals(mapOf("sv" to "Rättviks kyrka"), p.wikiTitles)
  }

  @Test fun `heritage register response`() {
    val xml = """<?xml version="1.0" encoding="UTF-8"?><result><version>1.0</version><totalHits>3</totalHits><records>
      <record><pres:item xmlns:pres="http://kulturarvsdata.se/presentation#"><georss:where xmlns:georss="http://www.georss.org/georss"><gml:Point xmlns:gml="http://www.opengis.net/gml"><gml:coordinates cs="," decimal="." ts=" ">15.0941,60.8673</gml:coordinates></gml:Point></georss:where>
      <pres:context><pres:event>Belägen</pres:event><pres:placeLabel>Sverige, Dalarna, Rättvik</pres:placeLabel></pres:context>
      <pres:description>Gravfält bestående av 12 högar. Beskrivningen är inte kvalitetssäkrad. Information kan saknas.</pres:description>
      <pres:id>abc</pres:id><pres:itemLabel>Gravfält</pres:itemLabel>
      <pres:representations><pres:representation format="HTML">http://kulturarvsdata.se/raa/lamning/HTML/abc</pres:representation></pres:representations></pres:item></record>
      <record><pres:item xmlns:pres="http://kulturarvsdata.se/presentation#"><pres:id>def</pres:id><pres:itemLabel>Fyndplats</pres:itemLabel>
      <georss:where xmlns:georss="http://www.georss.org/georss"><gml:Point xmlns:gml="http://www.opengis.net/gml"><gml:coordinates>15.0,60.8</gml:coordinates></gml:Point></georss:where></pres:item></record>
      </records></result>"""
    val page = HeritageParser.parse(xml)
    assertEquals(3, page.totalHits)
    val p = page.pois.single()
    assertEquals("raa:abc", p.key)
    assertEquals("Gravfält (Rättvik)", p.title)
    assertEquals(PoiKind.BURIAL_GROUND, p.kind)
    assertEquals(60.8673, p.lat, 1e-6)
    assertEquals(15.0941, p.lon, 1e-6)
    assertEquals("Gravfält bestående av 12 högar.", p.description)
    assertEquals("http://kulturarvsdata.se/raa/lamning/HTML/abc", p.url)
  }

  @Test fun `heritage error is reported`() {
    val r = runCatching { HeritageParser.parse("""<?xml version="1.0"?><result><version>1.0</version><error>Parserfel</error></result>""") }
    assertTrue(r.exceptionOrNull() is io.github.behedwin.navigationbuddy.net.NetError.BadResponse)
  }

  @Test fun `recorded responses parse`() {
    val tile = TileId(1219, 145)
    resource("poi/wiki-sv/$tile.json.gz")?.let { text ->
      val pages = LinkedHashMap<Long, kotlinx.serialization.json.JsonObject>()
      WikipediaParser.mergePages(Json.parseToJsonElement(text).jsonObject, pages)
      assertTrue(WikipediaParser.toPois("sv", pages.values).isNotEmpty())
    }
    resource("poi/raa/$tile.xml.gz")?.let { assertTrue(HeritageParser.parse(it).totalHits > 0) }
  }
}
