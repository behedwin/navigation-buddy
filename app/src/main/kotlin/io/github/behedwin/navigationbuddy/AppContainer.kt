package io.github.behedwin.navigationbuddy

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import io.github.behedwin.navigationbuddy.net.Http
import io.github.behedwin.navigationbuddy.service.RideController
import io.github.behedwin.navigationbuddy.settings.KeyVault
import io.github.behedwin.navigationbuddy.settings.SecretStore
import io.github.behedwin.navigationbuddy.settings.SettingsRepository
import io.github.behedwin.navigationbuddy.location.RouteLibrary
import io.github.behedwin.navigationbuddy.location.SimulationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.behedwin.navigationbuddy.lookahead.TileRoadNetwork
import io.github.behedwin.navigationbuddy.geo.BaseMap
import io.github.behedwin.navigationbuddy.osm.RoadLines
import io.github.behedwin.navigationbuddy.osm.SharedTileFetcher
import io.github.behedwin.navigationbuddy.osm.TileFetcher
import io.github.behedwin.navigationbuddy.osm.TileStore
import io.github.behedwin.navigationbuddy.osm.osmTileStore
import io.github.behedwin.navigationbuddy.poi.HeritageFetcher
import io.github.behedwin.navigationbuddy.poi.OsmPoiProvider
import io.github.behedwin.navigationbuddy.poi.PoiProvider
import io.github.behedwin.navigationbuddy.poi.StoredPoiProvider
import io.github.behedwin.navigationbuddy.poi.WikipediaFetcher
import io.github.behedwin.navigationbuddy.osm.OverpassFetcher
import io.github.behedwin.navigationbuddy.data.AppDatabase
import io.github.behedwin.navigationbuddy.alerts.AlertProvider
import io.github.behedwin.navigationbuddy.alerts.AlertTexts
import io.github.behedwin.navigationbuddy.alerts.OsmAlertProvider
import io.github.behedwin.navigationbuddy.alerts.ResourceAlertTexts
import io.github.behedwin.navigationbuddy.alerts.SmhiProvider
import io.github.behedwin.navigationbuddy.alerts.TrafikverketProvider
import io.github.behedwin.navigationbuddy.llm.AnthropicLlmClient
import io.github.behedwin.navigationbuddy.llm.LlmClient
import io.github.behedwin.navigationbuddy.llm.OpenAiCompatibleClient
import io.github.behedwin.navigationbuddy.narration.NarrationTexts
import io.github.behedwin.navigationbuddy.narration.ResourceNarrationTexts
import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.poi.WikiText
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.LlmProvider
import io.github.behedwin.navigationbuddy.settings.SecretId
import io.github.behedwin.navigationbuddy.settings.TtsProvider
import io.github.behedwin.navigationbuddy.speech.AndroidTtsSynthesizer
import io.github.behedwin.navigationbuddy.speech.AzureSpeech
import io.github.behedwin.navigationbuddy.speech.ElevenLabsSpeech
import io.github.behedwin.navigationbuddy.speech.SpeechSynthesizer
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Manual dependency container: one per process, created by [NavigationBuddyApp]. */
class AppContainer(val context: Context) {
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val settings = SettingsRepository(context.dataStore, scope)
  val secrets: SecretStore = KeyVault(context)
  val http: OkHttpClient = Http.client(BuildConfig.VERSION_NAME)
  val ride = RideController(context)
  val simulation = SimulationManager(context)
  /** Imported GPX routes (Ride settings and simulation share them). */
  val routes = RouteLibrary(simulation.routesDir())

  /** Overpass queries can take a while on busy servers. */
  private val overpassHttp: OkHttpClient = http.newBuilder()
    .readTimeout(90, TimeUnit.SECONDS).callTimeout(100, TimeUnit.SECONDS).build()
  private val overpass = SharedTileFetcher(OverpassFetcher(overpassHttp) { settings.settings.value.content.overpassUrl })
  val osmTiles = osmTileStore(overpass, File(context.cacheDir, "osm"), scope)
  /**
   * The home map's roads: same fetcher and disk cache as [osmTiles], but only the lines are
   * kept, and looking around the map never pushes the ride's tiles out of memory.
   */
  val mapTiles = TileStore(
    "MapTiles", overpass, RoadLines::decode, File(context.cacheDir, "osm"), scope,
    maxInMemory = Defaults.MAP_TILES_IN_MEMORY,
  )
  /** The built-in overview map (coasts, lakes, towns). */
  val baseMap: BaseMap by lazy {
    runCatching { BaseMap.parse(context.assets.open("basemap.json").bufferedReader().use { it.readText() }) }
      .getOrElse { Log.e("AppContainer", "Could not read the overview map", it); BaseMap.EMPTY }
  }
  val roadNetwork = TileRoadNetwork(osmTiles)

  private fun poiStore(id: String, fetcher: TileFetcher) =
    TileStore(id, fetcher, StoredPoiProvider::decode, File(context.cacheDir, "poi/$id"), scope)
  val poiProviders: List<PoiProvider> = listOf(
    StoredPoiProvider("wiki-sv", poiStore("wiki-sv", WikipediaFetcher(http, "sv"))) { it.wikipediaSv },
    StoredPoiProvider("wiki-en", poiStore("wiki-en", WikipediaFetcher(http, "en"))) { it.wikipediaEn },
    OsmPoiProvider(osmTiles),
    StoredPoiProvider("raa", poiStore("raa", HeritageFetcher(http))) { it.heritageBoard },
  )

  val db = AppDatabase.create(context)
  val wikiText = WikiText(http)
  val narrationTexts: NarrationTexts = ResourceNarrationTexts(context)
  val alertTexts: AlertTexts = ResourceAlertTexts(context)
  val trafikverket = TrafikverketProvider(http, scope, { secrets.get(SecretId.TRAFIKVERKET) })
  val alertProviders: List<AlertProvider> = listOf(
    OsmAlertProvider(osmTiles),
    trafikverket,
    SmhiProvider(http, scope),
  )

  private var llmCache: Pair<List<Any?>, LlmClient?>? = null

  /** The configured language model, or null when AI is off or there is no key. Rebuilt when settings change. */
  @Synchronized fun llm(): LlmClient? {
    val ai = settings.settings.value.ai
    val key = secrets.get(SecretId.LLM)
    val id = listOf(ai.provider, ai.model, ai.baseUrl, key?.hashCode())
    llmCache?.let { (cachedId, client) -> if (cachedId == id) return client }
    val client = if (key.isNullOrBlank()) null else when (ai.provider) {
      LlmProvider.NONE -> null
      LlmProvider.ANTHROPIC -> AnthropicLlmClient(key, ai.model, Http.userAgent(BuildConfig.VERSION_NAME), baseUrl = ai.baseUrl.ifBlank { Defaults.ANTHROPIC_BASE_URL })
      LlmProvider.OPENAI_COMPATIBLE -> if (ai.baseUrl.isBlank()) null else OpenAiCompatibleClient(http, key, ai.model, ai.baseUrl)
    }
    llmCache = id to client
    return client
  }

  /** The phone's own voice: always there, used when no cloud voice is set or it fails. */
  val phoneVoice = AndroidTtsSynthesizer(context)
  val speechCacheDir = File(context.cacheDir, "speech")
  private val ttsHttp: OkHttpClient = Http.client(BuildConfig.VERSION_NAME, Defaults.TTS_TIMEOUT_S)
  private var ttsCache: Pair<List<Any?>, SpeechSynthesizer?>? = null

  /** The configured cloud voice, or null for the phone's voice or when there is no key. */
  @Synchronized fun cloudVoice(): SpeechSynthesizer? {
    val v = settings.settings.value.voice
    val key = secrets.get(SecretId.TTS)
    val id = listOf(v.provider, key?.hashCode())
    ttsCache?.let { (cachedId, s) -> if (cachedId == id) return s }
    val s = if (key.isNullOrBlank()) null else when (v.provider) {
      TtsProvider.ANDROID -> null
      TtsProvider.AZURE -> AzureSpeech(ttsHttp, key)
      TtsProvider.ELEVENLABS -> ElevenLabsSpeech(ttsHttp, key)
    }
    ttsCache = id to s
    return s
  }

  /** Source text for a story: the Wikipedia article (narration language first) plus the source's own description. */
  suspend fun sourceText(poi: Poi, lang: String, maxChars: Int): String {
    val (wikiLang, title) = poi.wikiTitles[lang]?.let { lang to it } ?: poi.wikiTitles.entries.firstOrNull()?.toPair() ?: (null to null)
    val article = if (wikiLang != null && title != null) wikiText.extract(wikiLang, title, maxChars).orEmpty() else ""
    val description = poi.description?.takeIf { it.isNotBlank() && !article.contains(it) }.orEmpty()
    return listOf(article, description).filter { it.isNotBlank() }.joinToString(separator = "\n\n")
  }

  init {
    scope.launch {
      runCatching { db.narrations().deleteOlderThan(System.currentTimeMillis() - Defaults.NARRATION_CACHE_DAYS * 86_400_000L) }
    }
  }

}

class NavigationBuddyApp : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
  }
}

val Context.app: NavigationBuddyApp get() = applicationContext as NavigationBuddyApp
