package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.DensitySettings

/**
 * Decides when a story may start (PLAN 4.5): the place must be within the trigger distance
 * (further for things visible from afar), the minimum gap since the last story must have passed,
 * and the hourly cap must not be reached. A place that has been passed simply drops out of the
 * ranked list and is never told late. Pure logic, no Android.
 */
class NarrationScheduler {
  private var lastStoryEndMs: Long? = null
  private val storyStarts = ArrayDeque<Long>()

  fun triggerMeters(r: RankedPoi, d: DensitySettings): Double =
    d.effectiveTriggerMeters * if (r.poi.kind.farVisible) Defaults.TRIGGER_FACTOR_FAR_VISIBLE else 1.0

  fun triggered(r: RankedPoi, d: DensitySettings) = r.hit.aheadM <= triggerMeters(r, d)

  /** Why no story may start now, or null if one may. */
  fun blocked(d: DensitySettings, nowMs: Long): String? {
    lastStoryEndMs?.let { if (nowMs - it < d.effectiveMinGapMinutes * 60_000L) return "gap" }
    prune(nowMs)
    if (storyStarts.size >= d.effectiveMaxPerHour) return "hourly cap"
    return null
  }

  /**
   * The story to start now: the best-scoring triggered place whose text is ready. When the best
   * one is still being written we wait for it rather than take a weaker one, unless it is about
   * to pass.
   */
  fun pick(ranked: List<RankedPoi>, d: DensitySettings, nowMs: Long, hasText: (String) -> Boolean): RankedPoi? {
    if (blocked(d, nowMs) != null) return null
    val triggered = ranked.filter { triggered(it, d) }
    val best = triggered.maxByOrNull { it.score } ?: return null
    if (hasText(best.poi.key)) return best
    if (best.hit.aheadM > Defaults.WAIT_FOR_TEXT_UNTIL_M) return null
    return triggered.filter { hasText(it.poi.key) }.maxByOrNull { it.score }
  }

  fun storyStarted(nowMs: Long) {
    storyStarts.addLast(nowMs)
  }

  fun storyEnded(nowMs: Long) {
    lastStoryEndMs = nowMs
  }

  private fun prune(nowMs: Long) {
    while (storyStarts.isNotEmpty() && storyStarts.first() < nowMs - 3_600_000) storyStarts.removeFirst()
  }
}
