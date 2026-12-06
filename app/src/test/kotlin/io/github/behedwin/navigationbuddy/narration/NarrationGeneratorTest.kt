package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.data.NarrationDao
import io.github.behedwin.navigationbuddy.data.NarrationEntity
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.llm.LlmClient
import io.github.behedwin.navigationbuddy.llm.LlmRequest
import io.github.behedwin.navigationbuddy.llm.LlmResult
import io.github.behedwin.navigationbuddy.lookahead.CorridorHit
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.poi.PoiKind
import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.settings.CostSettings
import io.github.behedwin.navigationbuddy.settings.NarrationSettings
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.settings.StoryStyle
import io.github.behedwin.navigationbuddy.settings.Tone
import io.github.behedwin.navigationbuddy.util.Clock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NarrationGeneratorTest {
  private var now = 0L
  private val clock = Clock { now }

  private class FakeLlm(var fail: NetError? = null) : LlmClient {
    override val model = "test-model"
    val requests = ArrayList<LlmRequest>()
    override suspend fun complete(request: LlmRequest): LlmResult {
      requests += request
      fail?.let { throw it }
      return LlmResult("**Rättviks kyrka** byggdes om på 1790-talet.", model, inputTokens = 1_000_000, outputTokens = 100_000)
    }
    override suspend fun listModels() = listOf(model)
  }

  private class MemoryDao : NarrationDao {
    val map = HashMap<String, NarrationEntity>()
    override suspend fun get(key: String) = map[key]
    override suspend fun put(n: NarrationEntity) { map[n.cacheKey] = n }
    override suspend fun deleteOlderThan(beforeMs: Long) { map.values.removeIf { it.createdMs < beforeMs } }
    override suspend fun clear() = map.clear()
  }

  private object Texts : NarrationTexts {
    override fun kindLabel(kind: PoiKind, lang: String) = if (lang == "sv") kind.name.lowercase().replace("church", "kyrka") else kind.name.lowercase()
    override fun place(title: String, kindLabel: String, lang: String) = "$title, $kindLabel."
    override fun direction(side: Side, distanceM: Int?, lang: String) = "$side ${distanceM ?: ""}".trim() + "."
  }

  private val church = Poi("wiki-sv:1", "wiki-sv", "Rättviks kyrka", 60.89, 15.09, PoiKind.CHURCH, textLength = 12_000, wikiTitles = mapOf("sv" to "Rättviks kyrka"))
  private val hit = CorridorHit(800.0, 50.0, true, GeoPoint(60.89, 15.09), -30.0)
  private val source = "Rättviks kyrka är en kyrkobyggnad vid Siljan. Den byggdes om på 1790-talet."

  private var persisted = 0.0
  private val costs = CostTracker(clock, monthUsdAtStart = 0.0) { persisted += it }

  private fun gen(llm: LlmClient?, dao: NarrationDao? = MemoryDao(), src: String = source) =
    NarrationGenerator({ llm }, dao, { _, _, _ -> src }, costs, Texts, clock)

  private fun settings(style: StoryStyle = StoryStyle.STORY, cost: CostSettings = CostSettings(limitPerRide = 0.0, limitPerMonth = 0.0)) =
    Settings(narration = NarrationSettings(style = style, tone = Tone.FACTUAL), cost = cost)

  @Test fun `generates, tidies, charges and caches`() = runBlocking {
    val llm = FakeLlm()
    val dao = MemoryDao()
    val g = gen(llm, dao)
    val n = g.generate(RankedPoi(church, hit, 1.0), settings(), "sv")
    assertTrue(n.ai)
    assertEquals("Rättviks kyrka byggdes om på 1790-talet.", n.text)
    // 1M input × $4 + 0.1M output × $20 = $6
    assertEquals(6.0, costs.rideUsd, 1e-9)
    assertEquals(6.0, persisted, 1e-9)
    assertTrue(llm.requests.single().user.contains(source))
    assertTrue(llm.requests.single().user.contains("Language: Swedish"))
    assertTrue(llm.requests.single().system.contains("Use only facts that are in the SOURCE"))
    // Second time: from the cache, no new call or cost.
    g.generate(RankedPoi(church, hit, 1.0), settings(), "sv")
    assertEquals(1, llm.requests.size)
    assertEquals(6.0, costs.rideUsd, 1e-9)
    // Another tone is another text.
    g.generate(RankedPoi(church, hit, 1.0), settings().copy(narration = NarrationSettings(tone = Tone.HUMOR, style = StoryStyle.STORY)), "sv")
    assertEquals(2, llm.requests.size)
  }

  @Test fun `cost limit reached falls back to the template without calling`() = runBlocking {
    val llm = FakeLlm()
    val g = gen(llm)
    val limits = CostSettings(limitPerRide = 5.0)
    g.generate(RankedPoi(church, hit, 1.0), settings(cost = limits), "sv") // $6 spent
    val other = church.copy(key = "wiki-sv:2", title = "Mora kyrka")
    val n = g.generate(RankedPoi(other, hit, 1.0), settings(cost = limits), "sv")
    assertFalse(n.ai)
    assertEquals(FallbackReason.COST_LIMIT, n.fallback)
    assertEquals("Mora kyrka.", n.text)
    assertEquals(1, llm.requests.size)
  }

  @Test fun `hourly cap`() = runBlocking {
    val llm = FakeLlm()
    val g = gen(llm)
    val cap = CostSettings(limitPerRide = 0.0, limitPerMonth = 0.0, maxLlmCallsPerHour = 2)
    repeat(3) { i -> g.generate(RankedPoi(church.copy(key = "k$i"), hit, 1.0), settings(cost = cap), "sv") }
    assertEquals(2, llm.requests.size)
    now += 3_600_001
    g.generate(RankedPoi(church.copy(key = "k9"), hit, 1.0), settings(cost = cap), "sv")
    assertEquals(3, llm.requests.size)
  }

  @Test fun `errors and missing key fall back to the template`() = runBlocking {
    val n1 = gen(FakeLlm(fail = NetError.Unauthorized(401, ""))).generate(RankedPoi(church, hit, 1.0), settings(), "sv")
    assertEquals(FallbackReason.ERROR, n1.fallback)
    assertTrue(n1.error is NetError.Unauthorized)
    val n2 = gen(null).generate(RankedPoi(church.copy(title = "Vikarbyn", kind = PoiKind.TOWN), hit, 1.0), settings(), "sv")
    assertEquals(FallbackReason.NO_PROVIDER, n2.fallback)
    assertEquals("Vikarbyn, town.", n2.text)
  }

  @Test fun `no source text means no AI call`() = runBlocking {
    val llm = FakeLlm()
    val n = gen(llm, src = "").generate(RankedPoi(church.copy(description = null), hit, 1.0), settings(), "sv")
    assertEquals(FallbackReason.NO_SOURCE, n.fallback)
    assertTrue(llm.requests.isEmpty())
  }

  @Test fun `mixed style gives stories to high scores only`() {
    val g = gen(FakeLlm())
    assertEquals(StoryStyle.STORY, g.styleFor(RankedPoi(church, hit, 0.9), settings(StoryStyle.MIXED)))
    assertEquals(StoryStyle.SHORT, g.styleFor(RankedPoi(church, hit, 0.3), settings(StoryStyle.MIXED)))
  }

  @Test fun `short style asks for one sentence`() = runBlocking {
    val llm = FakeLlm()
    gen(llm).generate(RankedPoi(church, hit, 1.0), settings(StoryStyle.SHORT), "en")
    assertTrue(llm.requests.single().user.contains("one sentence"))
    assertTrue(llm.requests.single().user.contains("Language: English"))
  }
}
