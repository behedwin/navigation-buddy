package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Writes texts ahead of time (PLAN 4.3): when a well-ranked place enters the corridor its text is
 * generated in the background, one at a time, so it is ready when the place is near.
 */
class StoryPrep(private val generator: NarrationGenerator, private val scope: CoroutineScope) {
  private val ready = ConcurrentHashMap<String, Narration>()
  @Volatile private var working: String? = null
  private var job: Job? = null

  private val mutableLastError = MutableStateFlow<NetError?>(null)
  /** Error from the latest AI attempt; cleared by the next success. */
  val lastError: StateFlow<NetError?> = mutableLastError

  private val mutableLastFallback = MutableStateFlow<FallbackReason?>(null)
  val lastFallback: StateFlow<FallbackReason?> = mutableLastFallback

  fun get(poiKey: String): Narration? = ready[poiKey]

  fun status(poiKey: String): String = when {
    poiKey == working -> "writing"
    ready[poiKey]?.ai == true -> "ready"
    ready[poiKey] != null -> "template"
    else -> "candidate"
  }

  /** A place the user asked to hear now: written next, whatever its distance or score. */
  @Volatile var priority: String? = null

  /** Starts on the best candidate ahead that has no text yet, unless one is being written. */
  fun update(ranked: List<RankedPoi>, settings: Settings, lang: String) {
    if (job?.isActive == true) return
    val wanted = priority?.let { k -> ranked.firstOrNull { it.poi.key == k && !ready.containsKey(k) } }
    val next = wanted ?: ranked.asSequence()
      .filter { it.hit.aheadM <= Defaults.PREPARE_AHEAD_M && it.score >= Defaults.PREPARE_MIN_SCORE }
      .take(Defaults.PREPARE_TOP_N)
      .firstOrNull { !ready.containsKey(it.poi.key) } ?: return
    working = next.poi.key
    job = scope.launch {
      try {
        val n = generator.generate(next, settings, lang)
        ready[next.poi.key] = n
        mutableLastFallback.value = n.fallback
        mutableLastError.value = n.error
      } finally {
        working = null
      }
    }
  }

  /** Forgets a text (e.g. after it has been told). */
  fun remove(poiKey: String) {
    ready.remove(poiKey)
  }
}
