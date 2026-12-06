package io.github.behedwin.navigationbuddy.llm

import io.github.behedwin.navigationbuddy.settings.AiSettings
import io.github.behedwin.navigationbuddy.settings.CostSettings
import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import io.github.behedwin.navigationbuddy.util.Clock

/** Why a paid call isn't allowed right now. */
enum class CostBlock { RIDE_LIMIT, MONTH_LIMIT, HOURLY_CAP }

/**
 * Estimated spend per ride and per month (PLAN 4.7), from token and character counts and the
 * user's price table. It is an estimate, not the invoice.
 */
class CostTracker(
  private val clock: Clock,
  /** Month total stored so far (from settings storage). */
  monthUsdAtStart: Double,
  /** Persists an amount to the month total. */
  private val persist: suspend (Double) -> Unit,
) {
  var rideUsd = 0.0
    private set
  var monthUsd = monthUsdAtStart
    private set
  private val llmCalls = ArrayDeque<Long>()

  fun llmCost(ai: AiSettings, r: LlmResult) =
    r.inputTokens * ai.priceInPerMTok / 1_000_000 + r.outputTokens * ai.priceOutPerMTok / 1_000_000

  fun ttsCost(voice: VoiceSettings, chars: Int) = chars * voice.pricePerMChars / 1_000_000

  /** Null if a paid call may be made now. Limits of 0 mean no limit. */
  @Synchronized fun blockFor(c: CostSettings, llm: Boolean): CostBlock? {
    if (c.limitPerRide > 0 && rideUsd >= c.limitPerRide) return CostBlock.RIDE_LIMIT
    if (c.limitPerMonth > 0 && monthUsd >= c.limitPerMonth) return CostBlock.MONTH_LIMIT
    if (llm) {
      prune()
      if (c.maxLlmCallsPerHour > 0 && llmCalls.size >= c.maxLlmCallsPerHour) return CostBlock.HOURLY_CAP
    }
    return null
  }

  /** Counts an LLM call against the hourly cap (also failed ones: they may be billed). */
  @Synchronized fun countLlmCall() {
    prune()
    llmCalls.addLast(clock.nowMs())
  }

  suspend fun add(usd: Double) {
    if (usd <= 0) return
    synchronized(this) {
      rideUsd += usd
      monthUsd += usd
    }
    persist(usd)
  }

  private fun prune() {
    val cutoff = clock.nowMs() - 3_600_000
    while (llmCalls.isNotEmpty() && llmCalls.first() < cutoff) llmCalls.removeFirst()
  }
}
