package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.llm.AnthropicLlmClient
import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.llm.LlmRequest
import io.github.behedwin.navigationbuddy.lookahead.CorridorHit
import io.github.behedwin.navigationbuddy.net.Http
import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.poi.PoiKind
import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.poi.WikiText
import io.github.behedwin.navigationbuddy.poi.WikipediaParser
import io.github.behedwin.navigationbuddy.settings.CostSettings
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.FactMode
import io.github.behedwin.navigationbuddy.settings.NarrationSettings
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.settings.StoryStyle
import io.github.behedwin.navigationbuddy.util.Clock
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Live check against the real Claude API (PLAN phase 4): ten random places along the demo route,
 * strict fact mode, and a second model call that lists any claim the source does not support.
 * Skipped when ANTHROPIC_API_KEY is not set in secrets.properties. Costs a few cents per run.
 */
class LiveStoryTest {
  private val key: String? = System.getProperty("ANTHROPIC_API_KEY")?.takeIf { it.isNotBlank() }

  private fun places(): List<Poi> = File("src/test/resources/poi/wiki-sv").listFiles()!!.flatMap { f ->
    val pages = LinkedHashMap<Long, JsonObject>()
    WikipediaParser.mergePages(Json.parseToJsonElement(GZIPInputStream(f.inputStream()).bufferedReader().readText()).jsonObject, pages)
    WikipediaParser.toPois("sv", pages.values)
  }.filter { it.textLength > 1_500 }

  private object EnglishTexts : NarrationTexts {
    override fun kindLabel(kind: PoiKind, lang: String) = kind.name.lowercase().replace('_', ' ')
    override fun place(title: String, kindLabel: String, lang: String) = "$title, $kindLabel."
    override fun direction(side: Side, distanceM: Int?, lang: String) = "$side ${distanceM ?: ""}".trim() + "."
  }

  @Test fun `ten strict stories invent nothing`() = runBlocking {
    assumeTrue("No ANTHROPIC_API_KEY in secrets.properties", key != null)
    val http = Http.client("live-test", timeoutS = 30)
    val wiki = WikiText(http)
    val llm = AnthropicLlmClient(key!!, Defaults.ANTHROPIC_MODEL, Http.userAgent("live-test"))
    val costs = CostTracker(Clock.System, 0.0) {}
    val sources = HashMap<String, String>()
    val gen = NarrationGenerator({ llm }, null, { poi, lang, max ->
      val t = poi.wikiTitles[lang] ?: poi.wikiTitles.values.first()
      (wiki.extract(lang, t, max) ?: "").also { sources[poi.key] = it }
    }, costs, EnglishTexts)
    val settings = Settings(
      narration = NarrationSettings(style = StoryStyle.STORY, factMode = FactMode.STRICT),
      cost = CostSettings(limitPerRide = 0.0, limitPerMonth = 0.0, maxLlmCallsPerHour = 0),
    )
    val sample = places().shuffled().take(10)
    val problems = ArrayList<String>()
    for (p in sample) {
      val n = gen.generate(RankedPoi(p, CorridorHit(1000.0, 0.0, true, GeoPoint(p.lat, p.lon), 0.0), 1.0), settings, "sv")
      val source = sources[p.key].orEmpty()
      println("\n== ${p.title} (ai=${n.ai}, ${n.text.split(' ').size} words)\n${n.text}")
      if (!n.ai) continue
      val verdict = llm.complete(LlmRequest(Prompt.factCheckSystem(), Prompt.factCheckUser(n.text, source), maxTokens = 2_000)).text.trim()
      println("-- check: $verdict")
      if (!verdict.startsWith("OK")) problems += "${p.title}: $verdict"
    }
    println("\nEstimated cost of the stories: ${"%.3f".format(costs.rideUsd)} USD")
    assertTrue("Unsupported claims:\n" + problems.joinToString("\n"), problems.isEmpty())
  }
}
