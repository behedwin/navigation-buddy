package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.llm.LlmClient
import io.github.behedwin.navigationbuddy.llm.LlmRequest
import io.github.behedwin.navigationbuddy.narration.Side
import io.github.behedwin.navigationbuddy.settings.AlertWording
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.withTimeoutOrNull

/** Text pieces for alerts; each has a string resource in sv and en. */
enum class AlertString {
  /** "%1$s: %2$s." distance phrase, what. */
  IN,
  /** "Just ahead: %1$s." */
  HERE,
  /** "%1$s on %2$s" */
  ON_ROAD,
  /** "road %1$s" (numbered roads; E-roads are said as is) */
  ROAD_NUMBER,
  LEFT, RIGHT,
  /** "%1$s, %2$s" thing and its name */
  NAMED,
  CLOSURE, ACCIDENT, ANIMAL_ON_ROAD, OBSTACLE, SLIPPERY, TRAFFIC_MESSAGE, RESTRICTION, ROADWORK,
  ROAD_CONDITION, SPEED_CAMERA, SPEED_CAMERA_LIMIT, WILDLIFE_ZONE, FERRY, NEXT_DEPARTURE, TRAFFIC_LIGHT, FUEL, CHARGING,
  /** "%1$s warning from SMHI: %2$s." level, event */
  WEATHER_WARNING,
  /** "Weather ahead in about %1$d minutes: %2$s." */
  WEATHER_AHEAD,
  LEVEL_YELLOW, LEVEL_ORANGE, LEVEL_RED,
  WX_RAIN, WX_HEAVY_RAIN, WX_SNOW, WX_SLEET, WX_THUNDER, WX_FOG, WX_WIND, WX_FREEZING,
  ANIMAL_MOOSE, ANIMAL_DEER, ANIMAL_BOAR, ANIMAL_REINDEER,
  // Status report (see StatusReport).
  STATUS_INTRO, STATUS_SPEED_ON, STATUS_SPEED, STATUS_ON, STATUS_LIMIT, STATUS_HEADING,
  DIR_N, DIR_NE, DIR_E, DIR_SE, DIR_S, DIR_SW, DIR_W, DIR_NW,
  STATUS_SO_FAR, STATUS_DISTANCE, STATUS_DURATION, STATUS_AVERAGE, STATUS_CLOCK,
  KM, MINUTE_ONE, MINUTES, HOUR_ONE, HOURS, AND,
}

interface AlertTexts {
  fun get(s: AlertString, lang: String, vararg args: Any): String
  /** "in 3 kilometres" (lower case), null when right here. */
  fun distance(meters: Int?, lang: String): String?
}

/**
 * Words an alert for speech (PLAN 4.4). The fixed template is the default: fast, free and true to
 * the source. With AI wording the template and the source text are rephrased by the language
 * model; on any problem, the template is used.
 */
class AlertComposer(
  private val texts: AlertTexts,
  private val llm: () -> LlmClient?,
  private val costs: CostTracker?,
) {
  fun template(d: DueAlert, lang: String): String {
    val a = d.alert
    if (a.type == AlertType.WEATHER) {
      val minutes = a.facts["eta"]?.toIntOrNull()
      val what = a.facts["condition"]?.split(',')?.mapNotNull { weather(it, lang) }?.joinToString(", ") ?: return ""
      return texts.get(AlertString.WEATHER_AHEAD, lang, minutes ?: 0, what)
    }
    var what = what(a, lang)
    a.roadRef?.let { what = texts.get(AlertString.ON_ROAD, lang, what, road(it, lang)) }
    if (a.type in SIDED && d.hit.onPath) {
      when (Side.of(d.hit.relativeBearing)) {
        Side.LEFT -> what = texts.get(AlertString.LEFT, lang, what)
        Side.RIGHT -> what = texts.get(AlertString.RIGHT, lang, what)
        Side.AHEAD -> Unit
      }
    }
    val dist = if (a.area && d.hit.aheadM < Defaults.ALERT_AREA_HERE_M) null else texts.distance(Side.spokenDistance(d.hit.aheadM), lang)
    val main = if (dist == null) texts.get(AlertString.HERE, lang, what) else texts.get(AlertString.IN, lang, capitalize(dist), what)
    val extra = buildList {
      a.facts["departure"]?.let { add(texts.get(AlertString.NEXT_DEPARTURE, lang, it)) }
      if (a.detailLang == lang) a.detail?.let { firstSentence(it) }?.let { add(it) }
    }
    return (listOf(main) + extra).joinToString(" ")
  }

  /** What the alert is about, e.g. "road works on road 70" (for the map card). */
  fun label(a: Alert, lang: String): String = what(a, lang)

  private fun what(a: Alert, lang: String): String {
    val base = when (a.type) {
      AlertType.CLOSURE -> AlertString.CLOSURE
      AlertType.ACCIDENT -> AlertString.ACCIDENT
      AlertType.ANIMAL_ON_ROAD -> AlertString.ANIMAL_ON_ROAD
      AlertType.OBSTACLE -> AlertString.OBSTACLE
      AlertType.SLIPPERY -> AlertString.SLIPPERY
      AlertType.TRAFFIC_MESSAGE -> AlertString.TRAFFIC_MESSAGE
      AlertType.RESTRICTION -> AlertString.RESTRICTION
      AlertType.ROADWORK -> AlertString.ROADWORK
      AlertType.ROAD_CONDITION -> AlertString.ROAD_CONDITION
      AlertType.FERRY -> AlertString.FERRY
      AlertType.TRAFFIC_LIGHT -> AlertString.TRAFFIC_LIGHT
      AlertType.FUEL -> AlertString.FUEL
      AlertType.CHARGING -> AlertString.CHARGING
      AlertType.SPEED_CAMERA -> {
        val limit = a.facts["maxspeed"]?.toIntOrNull()
        return if (limit != null) texts.get(AlertString.SPEED_CAMERA_LIMIT, lang, limit) else texts.get(AlertString.SPEED_CAMERA, lang)
      }
      AlertType.WILDLIFE_ZONE -> {
        val animal = when (a.facts["animal"]) {
          "moose" -> AlertString.ANIMAL_MOOSE
          "deer" -> AlertString.ANIMAL_DEER
          "boar" -> AlertString.ANIMAL_BOAR
          "reindeer" -> AlertString.ANIMAL_REINDEER
          else -> null
        }
        val w = texts.get(AlertString.WILDLIFE_ZONE, lang)
        return if (animal != null) texts.get(AlertString.NAMED, lang, w, texts.get(animal, lang)) else w
      }
      AlertType.WEATHER_WARNING -> {
        val level = when (a.facts["level"]) {
          "RED" -> AlertString.LEVEL_RED
          "ORANGE" -> AlertString.LEVEL_ORANGE
          else -> AlertString.LEVEL_YELLOW
        }
        val event = a.facts["event_$lang"] ?: a.facts["event_sv"] ?: ""
        return texts.get(AlertString.WEATHER_WARNING, lang, texts.get(level, lang), event)
      }
      AlertType.WEATHER -> AlertString.WEATHER_AHEAD // handled in template()
    }
    val w = texts.get(base, lang)
    return if (a.name != null && a.type in NAMED_TYPES) texts.get(AlertString.NAMED, lang, w, a.name) else w
  }

  private fun weather(code: String, lang: String): String? = when (code.trim()) {
    "rain" -> texts.get(AlertString.WX_RAIN, lang)
    "heavy_rain" -> texts.get(AlertString.WX_HEAVY_RAIN, lang)
    "snow" -> texts.get(AlertString.WX_SNOW, lang)
    "sleet" -> texts.get(AlertString.WX_SLEET, lang)
    "thunder" -> texts.get(AlertString.WX_THUNDER, lang)
    "fog" -> texts.get(AlertString.WX_FOG, lang)
    "wind" -> texts.get(AlertString.WX_WIND, lang)
    "freezing" -> texts.get(AlertString.WX_FREEZING, lang)
    else -> null
  }

  private fun road(ref: String, lang: String) = if (ref.startsWith("E")) ref else texts.get(AlertString.ROAD_NUMBER, lang, ref)

  /** The spoken text: AI-worded when chosen and possible, otherwise the template. */
  suspend fun compose(d: DueAlert, lang: String, settings: Settings): String {
    val template = template(d, lang)
    // SMHI's terms: warnings are passed on unchanged.
    if (settings.alerts.wording != AlertWording.AI || d.alert.type == AlertType.WEATHER_WARNING) return template
    val client = llm() ?: return template
    if (costs?.blockFor(settings.cost, llm = true) != null) return template
    return try {
      costs?.countLlmCall()
      val r = withTimeoutOrNull(Defaults.ALERT_AI_TIMEOUT_MS) {
        client.complete(LlmRequest(system(lang), user(template, d.alert), maxTokens = 200))
      } ?: return template
      costs?.add(costs.llmCost(settings.ai, r))
      r.text.trim().takeIf { it.length in 10..400 } ?: template
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "AI wording failed, using the template", e)
      template
    }
  }

  companion object {
    private const val TAG = "AlertComposer"
    private val SIDED = setOf(AlertType.FUEL, AlertType.CHARGING)
    private val NAMED_TYPES = setOf(AlertType.FUEL, AlertType.CHARGING, AlertType.FERRY)

    private fun capitalize(s: String) = s.replaceFirstChar { it.uppercaseChar() }

    /** The source's first sentence, if short enough to be worth saying. */
    fun firstSentence(text: String): String? {
      val t = text.trim().replace(Regex("\\s+"), " ")
      val first = Regex("^.+?[.!?](?=\\s|$)").find(t)?.value ?: t
      return first.takeIf { it.length in 2..140 }?.let { if (it.last() in ".!?") it else "$it." }
    }

    fun system(lang: String): String {
      val language = if (lang == "sv") "Swedish" else "English"
      return """
        You turn traffic and road information into one or two short spoken sentences for a driver, in $language.
        Keep every fact: what, where, the distance and the road. Put the distance first. Add nothing that is not in the input.
        No greetings, lists, markdown or advice to look at a screen. Use plain words that sound natural when read aloud.
      """.trimIndent()
    }

    fun user(template: String, a: Alert): String = buildString {
      appendLine("Message: $template")
      a.detail?.let { appendLine("Source text (${a.detailLang}): ${it.take(500)}") }
      if (a.facts.isNotEmpty()) appendLine("Facts: " + a.facts.entries.joinToString { "${it.key}=${it.value}" })
    }
  }
}
