package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.data.NarrationDao
import io.github.behedwin.navigationbuddy.data.NarrationEntity
import io.github.behedwin.navigationbuddy.llm.CostBlock
import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.llm.LlmClient
import io.github.behedwin.navigationbuddy.llm.LlmRequest
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.poi.PoiKind
import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.settings.StoryStyle
import io.github.behedwin.navigationbuddy.util.Clock
import io.github.behedwin.navigationbuddy.util.Log

/** Spoken-text pieces that come from string resources (so they exist in Swedish and English). */
interface NarrationTexts {
  /** "kyrka" / "church" */
  fun kindLabel(kind: PoiKind, lang: String): String
  /** Template used without AI: "Mora kyrka, kyrka." */
  fun place(title: String, kindLabel: String, lang: String): String
  /** Spoken before a story: "Till vänster, om 800 meter." [distanceM] null = no distance. */
  fun direction(side: Side, distanceM: Int?, lang: String): String
}

enum class Side { LEFT, RIGHT, AHEAD;
  companion object {
    /** From a bearing relative to the travel direction (negative = left). */
    fun of(relativeBearing: Double) = when {
      relativeBearing < -Defaults.AHEAD_ANGLE -> LEFT
      relativeBearing > Defaults.AHEAD_ANGLE -> RIGHT
      else -> AHEAD
    }

    /** Rounded for speech: 100 m steps below 1 km, half kilometres above; null when it is right here. */
    fun spokenDistance(m: Double): Int? = when {
      m < 150 -> null
      m < 1_000 -> (Math.round(m / 100) * 100).toInt()
      else -> (Math.round(m / 500) * 500).toInt()
    }
  }
}

/** Why a template was used instead of an AI text. */
enum class FallbackReason { NO_PROVIDER, NO_SOURCE, COST_LIMIT, HOURLY_CAP, ERROR }

data class Narration(
  val poi: Poi,
  /** Body text; the direction and distance prefix is added when it is spoken. */
  val text: String,
  val style: StoryStyle,
  val ai: Boolean,
  val fallback: FallbackReason? = null,
  val error: NetError? = null,
)

/**
 * Writes the text for a place (PLAN 4.3): cache first, then the LLM within the cost limits,
 * otherwise a fixed template that cannot get facts wrong.
 */
class NarrationGenerator(
  private val llm: () -> LlmClient?,
  private val dao: NarrationDao?,
  /** Source text for a place in the given language, or "" if there is none. */
  private val sourceText: suspend (Poi, String, Int) -> String,
  private val costs: CostTracker,
  private val texts: NarrationTexts,
  private val clock: Clock = Clock.System,
) {
  fun styleFor(r: RankedPoi, s: Settings): StoryStyle = when (s.narration.style) {
    StoryStyle.MIXED -> if (r.score >= Defaults.MIXED_STORY_MIN_SCORE) StoryStyle.STORY else StoryStyle.SHORT
    else -> s.narration.style
  }

  suspend fun generate(r: RankedPoi, s: Settings, lang: String): Narration {
    val poi = r.poi
    val style = styleFor(r, s)
    val client = llm() ?: return template(poi, style, lang, FallbackReason.NO_PROVIDER)
    val n = s.narration
    val key = listOf(poi.key, Defaults.PROMPT_VERSION, client.model, style, n.tone, lang, n.factMode, n.interests.sorted().joinToString(","))
      .joinToString("|")
    dao?.get(key)?.let { return Narration(poi, it.text, style, ai = true) }

    when (costs.blockFor(s.cost, llm = true)) {
      CostBlock.RIDE_LIMIT, CostBlock.MONTH_LIMIT -> return template(poi, style, lang, FallbackReason.COST_LIMIT)
      CostBlock.HOURLY_CAP -> return template(poi, style, lang, FallbackReason.HOURLY_CAP)
      null -> Unit
    }

    val maxChars = if (style == StoryStyle.STORY) Defaults.SOURCE_MAX_CHARS_STORY else Defaults.SOURCE_MAX_CHARS_SHORT
    val source = try {
      sourceText(poi, lang, maxChars)
    } catch (e: NetError) {
      Log.w(TAG, "Source text failed for ${poi.key}", e)
      ""
    }.ifBlank { poi.description.orEmpty() }
    // Nothing to tell beyond the name: the template says that for free and can't invent anything.
    if (source.length < Defaults.MIN_SOURCE_CHARS) return template(poi, style, lang, FallbackReason.NO_SOURCE)

    val request = LlmRequest(
      system = Prompt.system(n.factMode),
      user = Prompt.user(poi, texts.kindLabel(poi.kind, "en"), style, n.tone, n.interests, lang, source),
    )
    costs.countLlmCall()
    val result = try {
      client.complete(request)
    } catch (e: NetError) {
      Log.w(TAG, "LLM failed for ${poi.key}", e)
      return template(poi, style, lang, FallbackReason.ERROR, e)
    }
    costs.add(costs.llmCost(s.ai, result))
    val text = tidy(result.text)
    dao?.put(NarrationEntity(key, poi.key, text, result.model, clock.nowMs()))
    return Narration(poi, text, style, ai = true)
  }

  fun template(poi: Poi, style: StoryStyle, lang: String, reason: FallbackReason, error: NetError? = null): Narration {
    val label = texts.kindLabel(poi.kind, lang)
    // "Mora kyrka" already says it's a church.
    val text = if (poi.title.contains(label, ignoreCase = true)) "${poi.title}." else texts.place(poi.title, label, lang)
    return Narration(poi, text, StoryStyle.SHORT, ai = false, fallback = reason, error = error)
  }

  companion object {
    private const val TAG = "Narration"

    /** Removes what a speech synthesizer would read out literally. */
    fun tidy(s: String): String = s
      .replace(Regex("[*#_`]+"), "")
      .replace(Regex("\\s+"), " ")
      .trim()
      .removeSurrounding("\"")
      .removeSurrounding("”")
      .trim()
  }
}
