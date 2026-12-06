package io.github.behedwin.navigationbuddy.service

import io.github.behedwin.navigationbuddy.alerts.RideStats
import io.github.behedwin.navigationbuddy.alerts.StatusFacts
import io.github.behedwin.navigationbuddy.alerts.StatusReport
import io.github.behedwin.navigationbuddy.R
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import io.github.behedwin.navigationbuddy.AppContainer
import io.github.behedwin.navigationbuddy.location.FusedLocationSource
import io.github.behedwin.navigationbuddy.location.GpxSimLocationSource
import io.github.behedwin.navigationbuddy.location.HeadingEstimator
import io.github.behedwin.navigationbuddy.location.LocationFix
import io.github.behedwin.navigationbuddy.location.LocationSource
import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.lookahead.LookaheadEngine
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.narration.NarrationGenerator
import io.github.behedwin.navigationbuddy.narration.StoryPrep
import io.github.behedwin.navigationbuddy.narration.Guide
import io.github.behedwin.navigationbuddy.narration.NarrationScheduler
import io.github.behedwin.navigationbuddy.audio.AndroidAudioPlayer
import io.github.behedwin.navigationbuddy.audio.MediaButtons
import io.github.behedwin.navigationbuddy.data.ToldEntity
import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.poi.PoiKind
import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.TtsProvider
import io.github.behedwin.navigationbuddy.speech.SpeechEngine
import io.github.behedwin.navigationbuddy.alerts.AlertComposer
import io.github.behedwin.navigationbuddy.alerts.AlertContext
import io.github.behedwin.navigationbuddy.alerts.AlertEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.behedwin.navigationbuddy.poi.PoiEngine
import io.github.behedwin.navigationbuddy.settings.LlmProvider
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.settings.spokenLanguage
import io.github.behedwin.navigationbuddy.util.Clock
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One ride from Start to Stop. Wires location into the rest of the pipeline. */
class RideSession(
  private val c: AppContainer,
  private val state: MutableStateFlow<RideState>,
  private val commands: SharedFlow<RideCommand>,
) {
  private val heading = HeadingEstimator()
  private val stats = RideStats()
  private var lastStatusMs: Long? = null
  private var slowSinceMs: Long? = null
  private val lookahead = LookaheadEngine(c.roadNetwork)
  private val pois = PoiEngine(c.poiProviders)
  private var gpxRouteId: String? = null
  private lateinit var costs: CostTracker
  private lateinit var prep: StoryPrep
  private lateinit var speech: SpeechEngine
  private val scheduler = NarrationScheduler()
  private val alertEngine = AlertEngine(c.alertProviders)
  private lateinit var composer: AlertComposer
  private lateinit var guide: Guide
  private lateinit var scope: CoroutineScope
  /** Keys and Wikidata ids told within the repeat window. */
  private val told = HashSet<String>()
  private val recentKinds = ArrayList<PoiKind>()
  /** Stories whose audio is already being made ahead of time. */
  private val prefetched = HashSet<String>()
  /** Places the user chose to skip on the map, for this ride. */
  private val skippedPlaces = HashSet<String>()
  /** A place the user asked to hear now, waiting for its text. */
  private var wantedKey: String? = null
  private var lastRanked: List<RankedPoi> = emptyList()
  private var lastLang = "en"
  /** Latest corridor, for the content pipeline. */
  var corridor: Corridor? = null
    private set

  suspend fun run() = coroutineScope {
    val dev = c.settings.dev.value
    val source: LocationSource = if (dev.simulate) {
      c.simulation.create(dev) ?: run {
        Log.w(TAG, "Simulation route missing, falling back to GPS")
        FusedLocationSource(c.context)
      }
    } else {
      FusedLocationSource(c.context)
    }
    state.value = RideState(running = true, source = source.type)
    costs = CostTracker(Clock.System, c.settings.monthCost()) { c.settings.addCost(it) }
    val generator = NarrationGenerator(c::llm, c.db.narrations(), c::sourceText, costs, c.narrationTexts)
    prep = StoryPrep(generator, this)
    scope = this
    speech = SpeechEngine(c.speechCacheDir, c.phoneVoice, c::cloudVoice, costs)
    guide = Guide(
      this, prep, scheduler,
      clip = { text, lang -> val s = c.settings.settings.value; speech.clip(text, lang, s.voice, s.cost) },
      player = AndroidAudioPlayer(c.context),
      texts = c.narrationTexts,
      onTold = ::onTold,
      alertText = { d, lang -> composer.compose(d, lang, c.settings.settings.value) },
      onAlert = { alertEngine.markTold(it.alert) },
      stillAhead = { poi -> corridor?.locate(poi.point) != null },
    )
    composer = AlertComposer(c.alertTexts, c::llm, costs)
    loadTold()
    withContext(Dispatchers.IO) { speech.trim(Defaults.SPEECH_CACHE_BYTES) }
    val buttons = MediaButtons(c.context) { c.ride.send(it) }
    buttons.update(paused = false)

    try {
      launch {
        commands.collect { cmd ->
          when (cmd) {
            RideCommand.TOGGLE_PAUSE -> {
              val nowPaused = !state.value.userPaused
              state.update { it.copy(userPaused = nowPaused) }
              if (nowPaused) guide.pause()
              buttons.update(nowPaused)
            }
            RideCommand.SKIP -> guide.skip()
            RideCommand.REPEAT -> guide.repeat()
          }
        }
      }
      launch { c.ride.itemCommands.collect(::onItem) }
      launch { guide.speaking.collect { sp -> state.update { it.copy(speaking = sp?.text) } } }

      source.fixes().collect { fix -> onFix(fix, source) }
      Log.i(TAG, "Location stream ended")
    } finally {
      guide.stop()
      buttons.release()
    }
  }

  private suspend fun loadTold() {
    val days = c.settings.settings.value.content.repeatAfterDays
    val rows = runCatching { c.db.told().since(System.currentTimeMillis() - days * 86_400_000L) }.getOrDefault(emptyList())
    rows.sortedBy { it.timeMs }.forEach { remember(it.poiKey, it.wikidata, it.kind) }
  }

  private fun remember(key: String, wikidata: String?, kind: String) {
    told += key
    wikidata?.let { told += it }
    runCatching { PoiKind.valueOf(kind) }.getOrNull()?.let { recentKinds += it }
    while (recentKinds.size > 5) recentKinds.removeAt(0)
  }

  private suspend fun onTold(poi: Poi) {
    remember(poi.key, poi.wikidata, poi.kind.name)
    state.update { it.copy(narrationsThisRide = it.narrationsThisRide + 1) }
    runCatching { c.db.told().put(ToldEntity(poi.key, poi.wikidata, poi.kind.name, System.currentTimeMillis())) }
      .onFailure { Log.w(TAG, "Could not store told place", it) }
  }

  /** Makes the audio of a ready story that will soon be told, so it starts without delay. */
  private fun prefetch(ranked: List<RankedPoi>, settings: Settings, lang: String) {
    for (r in ranked) {
      if (r.hit.aheadM > scheduler.triggerMeters(r, settings.density) * 1.5 || r.poi.key in prefetched) continue
      val n = prep.get(r.poi.key) ?: continue
      prefetched += r.poi.key
      scope.launch {
        for (sentence in SpeechEngine.sentences(n.text)) {
          runCatching { speech.clip(sentence, lang, settings.voice, settings.cost) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        }
      }
      break
    }
  }

  private fun onFix(fix: LocationFix, source: LocationSource) {
    val h = heading.update(fix)
    val kmh = heading.speedMps * 3.6
    val settings = c.settings.settings.value
    val slow = kmh < settings.ride.pauseBelowKmh
    slowSinceMs = if (slow) slowSinceMs ?: fix.timeMs else null
    val paused = slowSinceMs?.let { fix.timeMs - it >= settings.ride.pauseAfterSeconds * 1000L } ?: false

    if (settings.ride.gpxRouteId != gpxRouteId) {
      gpxRouteId = settings.ride.gpxRouteId
      lookahead.setGpxRoute(gpxRouteId?.let { c.simulation.load(it)?.line })
    }
    val corr = lookahead.update(fix, h, paused, settings.ride)
    corridor = corr
    // With stories off only alerts are told: no places are looked up, written or read.
    val stories = settings.content.stories
    val ranked = if (!stories) emptyList()
    else (corr?.let { pois.update(it, settings, told, recentKinds) } ?: emptyList()).filter { it.poi.key !in skippedPlaces }
    lastRanked = ranked
    val userPaused = state.value.userPaused
    val lang = narrationLanguage(settings)
    if (!paused && !userPaused) {
      prep.update(ranked, settings, lang)
      prefetch(ranked, settings, lang)
    }
    val alerts = alertEngine.update(
      AlertContext(fix.point, h, heading.speedMps, corr, lookahead.routeAhead(MAX_ALERT_ROUTE_M), fix.timeMs, settings, lang),
    )
    lastLang = lang
    guide.tick(ranked, settings, lang, paused, userPaused, alerts)
    playWantedIfReady()
    stats.update(fix.point, fix.timeMs, kmh, fix.accuracyM)
    if (!paused && !userPaused) statusReport(fix, h, kmh, corr, settings, lang)
    val next = ranked.firstOrNull { prep.get(it.poi.key) != null } ?: ranked.firstOrNull()
    val cloudWanted = settings.voice.provider != TtsProvider.ANDROID
    val noTtsKey = cloudWanted && c.cloudVoice() == null
    val ttsError = cloudWanted && !noTtsKey && speech.lastError.value != null
    val aiWanted = stories && settings.ai.provider != LlmProvider.NONE
    val noKey = aiWanted && c.llm() == null
    val costBlocked = costs.blockFor(settings.cost, llm = false) != null
    val llmError = stories && prep.lastError.value != null
    val noRoad = lookahead.usingFallback && c.roadNetwork.covered(fix.point)
    val offline = c.osmTiles.lastError.value is NetError.Offline

    val sim = source as? GpxSimLocationSource
    state.update {
      it.copy(
        lastFix = fix,
        headingDeg = h,
        speedKmh = kmh,
        paused = paused,
        simProgressM = sim?.progressMeters?.value ?: 0.0,
        simTotalM = sim?.totalMeters ?: 0.0,
        roadName = corr?.roadName,
        nextTitle = next?.poi?.title,
        nextDistanceM = next?.hit?.aheadM,
        costRideUsd = costs.rideUsd,
        costMonthUsd = costs.monthUsd,
        costLimitReached = costBlocked,
        candidates = ranked.take(MAX_CANDIDATES).map { r ->
          CandidateSnapshot(
            key = r.poi.key,
            title = r.poi.title,
            point = r.poi.point,
            category = r.poi.category.name,
            source = r.poi.sources.joinToString("+"),
            score = r.score,
            distanceAheadM = r.hit.aheadM,
            status = prep.status(r.poi.key) + if (r.hit.onPath) "" else " (sector)",
            label = c.narrationTexts.kindLabel(r.poi.kind, lang),
            url = sourceUrl(r.poi, lang),
            stage = when (prep.status(r.poi.key)) {
              "writing" -> CandidateSnapshot.Stage.WRITING
              "ready", "template" -> CandidateSnapshot.Stage.READY
              else -> CandidateSnapshot.Stage.WAITING
            },
          )
        },
        alerts = alertEngine.nearby.take(MAX_CANDIDATES).map { d ->
          CandidateSnapshot(
            key = d.alert.id,
            title = d.alert.name ?: d.alert.type.name.lowercase().replace('_', ' '),
            point = d.alert.points.first(),
            category = d.alert.type.category.name,
            source = d.alert.source,
            score = d.alert.type.priority.toDouble(),
            distanceAheadM = d.hit.aheadM,
            status = if (alertEngine.isTold(d.alert)) "told" else if (d.hit.onPath) "ahead" else "by road number",
            label = composer.label(d.alert, lang),
            alert = true,
            stage = if (alertEngine.isTold(d.alert)) CandidateSnapshot.Stage.TOLD else CandidateSnapshot.Stage.READY,
          )
        },
        lookahead = corr?.let { cc ->
          LookaheadSnapshot(
            mode = cc.kind.name + if (lookahead.usingFallback) " (fallback)" else "",
            path = cc.path,
            sector = cc.sectors.firstOrNull()?.polygon() ?: emptyList(),
            widthM = cc.bufferM,
            roadSegments = if (c.debugMapVisible) c.roadNetwork.graph(settings.ride.includePaths)?.segmentsNear(fix.point, 2_500.0)?.map { s -> listOf(s.first, s.second) } ?: emptyList() else emptyList(),
          )
        },
        problems = it.problems.toMutableSet().apply {
          if (noRoad) add(Problem.NO_ROAD_DATA) else remove(Problem.NO_ROAD_DATA)
          if (offline) add(Problem.OFFLINE) else remove(Problem.OFFLINE)
          if (fix.accuracyM > 50) add(Problem.GPS_WEAK) else remove(Problem.GPS_WEAK)
          if (noKey) add(Problem.NO_LLM_KEY) else remove(Problem.NO_LLM_KEY)
          if (costBlocked) add(Problem.COST_LIMIT) else remove(Problem.COST_LIMIT)
          if (llmError && !noKey) add(Problem.LLM_ERROR) else remove(Problem.LLM_ERROR)
          if (noTtsKey) add(Problem.NO_TTS_KEY) else remove(Problem.NO_TTS_KEY)
          if (ttsError) add(Problem.TTS_ERROR) else remove(Problem.TTS_ERROR)
        },
      )
    }
  }

  /** Says a status report when one is due and nothing else is being said. */
  private fun statusReport(fix: LocationFix, headingDeg: Double, kmh: Double, corr: Corridor?, settings: Settings, lang: String) {
    val st = settings.alerts.status
    if (!st.enabled) return
    val since = lastStatusMs ?: stats.startMs ?: return
    if (fix.timeMs - since < st.everyMinutes * 60_000L || guide.busy) return
    val facts = StatusFacts(
      speedKmh = kmh,
      roadRef = corr?.roadRef,
      roadName = corr?.roadName,
      headingDeg = headingDeg,
      maxSpeedKmh = corr?.maxSpeedKmh,
      distanceM = stats.distanceM,
      elapsedMs = stats.elapsedMs(fix.timeMs),
      averageKmh = stats.averageKmh(),
      clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.forLanguageTag(lang)).format(LocalTime.now()),
    )
    val text = StatusReport.compose(facts, st.items, c.alertTexts, lang)
    if (text.isBlank() || guide.playInfo(c.context.getString(R.string.status_title), text, lang)) lastStatusMs = fix.timeMs
  }

  /** AUTO follows the phone's language: Swedish if it is Swedish, otherwise English. */
  private fun narrationLanguage(s: Settings): String = s.spokenLanguage()

  /** Play now / skip, chosen on the map. */
  private fun onItem(cmd: ItemCommand) {
    val alert = alertEngine.nearby.firstOrNull { it.alert.id == cmd.key }
    when (cmd.action) {
      ItemCommand.Action.PLAY_NOW -> {
        if (alert != null) {
          guide.playAlert(alert, lastLang)
          return
        }
        wantedKey = cmd.key
        prep.priority = cmd.key
        if (!playWantedIfReady()) prep.update(lastRanked, c.settings.settings.value, lastLang)
      }
      ItemCommand.Action.SKIP_PLACE -> {
        if (alert != null) alertEngine.markTold(alert.alert) else skippedPlaces += cmd.key
        if (wantedKey == cmd.key) wantedKey = null
        if (guide.currentKey == cmd.key || guide.currentKey == "alert:" + cmd.key) guide.skip()
        lastRanked = lastRanked.filter { it.poi.key != cmd.key }
        state.update { s -> s.copy(candidates = s.candidates.filter { it.key != cmd.key }) }
      }
    }
  }

  /** Tells the place asked for on the map once its text is ready. Returns true if it started. */
  private fun playWantedIfReady(): Boolean {
    val key = wantedKey ?: return false
    val r = lastRanked.firstOrNull { it.poi.key == key } ?: run { wantedKey = null; return false }
    val n = prep.get(key) ?: return false
    wantedKey = null
    prep.priority = null
    guide.playNow(r, n.text, lastLang)
    return true
  }

  private fun sourceUrl(p: Poi, lang: String): String? {
    p.url?.let { return it }
    val (l, title) = p.wikiTitles[lang]?.let { lang to it } ?: p.wikiTitles.entries.firstOrNull()?.toPair() ?: return null
    return "https://$l.wikipedia.org/wiki/" + java.net.URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("%2F", "/")
  }

  companion object {
    private const val TAG = "RideSession"
    private const val MAX_CANDIDATES = 30
    /** Alerts are looked for this far along a planned GPX route. */
    private const val MAX_ALERT_ROUTE_M = 25_000.0
  }
}
