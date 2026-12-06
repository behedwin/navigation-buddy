package io.github.behedwin.navigationbuddy.settings

import io.github.behedwin.navigationbuddy.alerts.AlertType

/** Every tunable default in one place. */
object Defaults {
  // Lookahead (PLAN 4.1)
  const val LOOKAHEAD_M = 5_000
  const val CORRIDOR_WIDTH_M = 500
  const val SECTOR_HALF_ANGLE = 30.0
  const val SECTOR_DEPTH_M = 5_000.0
  const val NEAR_SECTOR_HALF_ANGLE = 45.0
  const val NEAR_SECTOR_DEPTH_M = 1_500.0
  const val MAP_MATCH_MAX_DIST_M = 40.0
  const val MAP_MATCH_MAX_ANGLE = 45.0
  const val GPX_OFF_ROUTE_M = 300.0
  const val GPX_OFF_ROUTE_S = 30
  const val PAUSE_BELOW_KMH = 10
  const val PAUSE_AFTER_S = 20
  /** Minimum travelled distance between fixes used for heading estimation. */
  const val HEADING_MIN_MOVE_M = 15.0

  // Content
  const val REPEAT_AFTER_DAYS = 30
  const val DEDUPE_RADIUS_M = 200.0

  // Narration / LLM (PLAN 4.3, 4.7)
  const val ANTHROPIC_MODEL = "claude-opus-5-5"
  const val ANTHROPIC_BASE_URL = "https://api.anthropic.com"

  /** A Claude model offered in the AI settings, with list prices in USD per 1M tokens (December 2026). */
  data class ClaudeModel(val id: String, val name: String, val priceIn: Double, val priceOut: Double)

  /** Cheapest first. Prices follow Anthropic's price list and fill in the cost estimate. */
  val CLAUDE_MODELS = listOf(
    ClaudeModel("claude-haiku-5-5", "Haiku 5.5", 0.10, 0.50),
    ClaudeModel("claude-sonnet-5-5", "Sonnet 5.5", 2.0, 10.0),
    ClaudeModel("claude-opus-5-5", "Opus 5.5", 4.0, 20.0),
    ClaudeModel("claude-fable-5-2", "Fable 5.2", 8.0, 40.0),
  )
  const val LLM_TIMEOUT_S = 20L

  /** OpenAI and Azure models that think first: how hard ("low" keeps answers quick and cheap). */
  const val OPENAI_REASONING_EFFORT = "low"

  /** Tokens allowed for thinking on top of the answer's limit, for those models. */
  const val OPENAI_THINKING_HEADROOM_TOKENS = 2_000
  const val MAX_LLM_CALLS_PER_HOUR = 30
  const val PROMPT_VERSION = 1
  const val STORY_MIN_WORDS = 60
  const val STORY_MAX_WORDS = 100
  /** In mixed style, places scoring at least this get a story, the rest a short fact. */
  const val MIXED_STORY_MIN_SCORE = 0.6
  const val SOURCE_MAX_CHARS_STORY = 4_000
  const val SOURCE_MAX_CHARS_SHORT = 1_200
  /** Below this much source text the template is used instead of the LLM. */
  const val MIN_SOURCE_CHARS = 40
  /** Texts are written ahead for the best few places within this distance. */
  const val PREPARE_AHEAD_M = 4_000.0
  const val PREPARE_TOP_N = 3
  const val PREPARE_MIN_SCORE = 0.2
  /** Cached texts older than this are dropped. */
  const val NARRATION_CACHE_DAYS = 90

  // Scheduling (PLAN 4.5)
  data class DensityValues(val minGapMinutes: Int, val maxPerHour: Int, val triggerMeters: Int)

  fun density(d: Density) = when (d) {
    Density.CALM -> DensityValues(minGapMinutes = 6, maxPerHour = 6, triggerMeters = 700)
    Density.NORMAL -> DensityValues(minGapMinutes = 3, maxPerHour = 10, triggerMeters = 800)
    Density.CHATTY -> DensityValues(minGapMinutes = 1, maxPerHour = 20, triggerMeters = 1000)
  }

  /** A triggered place whose text is still being written is waited for until it is this close. */
  const val WAIT_FOR_TEXT_UNTIL_M = 250.0

  /**
   * Alerts at least this important may cut a story short (speed cameras and up). Lesser ones
   * (traffic lights, fuel, charging, ferries, wildlife zones, weather) wait for the story to end,
   * unless the user allows them to interrupt too.
   */
  const val ALERT_INTERRUPT_MIN_PRIORITY = 4

  /** A story cut short this recently is finished even if we have turned away from the place. */
  const val RESUME_INTERRUPTED_WITHIN_MS = 120_000L
  /** Directions within this angle of straight ahead are spoken as "ahead". */
  const val AHEAD_ANGLE = 20.0

  // Alerts (PLAN 4.4)
  /** Beyond the corridor, an alert on our road number counts within this angle of straight ahead. */
  const val ALERT_ROAD_REF_ANGLE = 30.0
  /** Area alerts (weather) count within this angle of straight ahead... */
  const val ALERT_AREA_ANGLE = 60.0
  /** ...or when this close, whatever the direction. */
  const val ALERT_AREA_HERE_M = 3_000.0
  /** Traffic lights, cameras and wildlife signs must be this close to the road we follow. */
  const val ALERT_ON_ROAD_M = 40.0
  /** Lead distances are never shorter than this. */
  const val ALERT_MIN_LEAD_M = 100.0
  /** Alert texts written by the AI wait at most this long before the template is used. */
  const val ALERT_AI_TIMEOUT_MS = 6_000L

  // Trafikverket
  /** Situations and road conditions are fetched within this radius. */
  const val TV_RADIUS_M = 25_000
  const val TV_REFRESH_MS = 5 * 60_000L
  const val TV_REFRESH_MOVE_M = 10_000.0
  const val TV_RETRY_MS = 2 * 60_000L
  /** Road works with severity 1 ("Ingen påverkan") are left out. */
  const val TV_MIN_ROADWORK_SEVERITY = 2

  // Weather (SMHI)
  /** Precipitation below this (mm/h) is ignored; at or above the heavy value rain is "heavy". */
  const val WX_MIN_PRECIP_MM = 0.3
  const val WX_HEAVY_RAIN_MM = 4.0
  const val WX_THUNDER_PROBABILITY = 50
  const val WX_FOG_VISIBILITY_KM = 1.0
  const val WX_GUST_MS = 15.0
  /** Rain at or below this temperature may freeze on the road. */
  const val WX_FREEZING_C = 1.0
  /** The forecast is checked this far ahead at most (or the weather lead distance if shorter). */
  const val WX_AHEAD_MAX_M = 20_000.0
  /** Speed assumed for the arrival time when moving slower than this. */
  const val WX_MIN_SPEED_MS = 8.0
  /** Warnings starting within this time are told. */
  const val WX_WARNING_AHEAD_MS = 2 * 3_600_000L
  const val WX_FORECAST_TTL_MS = 30 * 60_000L
  const val WX_WARNINGS_TTL_MS = 10 * 60_000L
  const val WX_RETRY_MS = 2 * 60_000L

  /** Minimum distance between two told alerts of the same type (clusters are told once). */
  fun alertSpacing(t: AlertType): Double = when (t) {
    AlertType.TRAFFIC_LIGHT -> 200.0
    AlertType.SPEED_CAMERA -> 300.0
    AlertType.WILDLIFE_ZONE -> 3_000.0
    AlertType.FUEL, AlertType.CHARGING -> 15_000.0
    AlertType.WEATHER -> 30_000.0
    else -> 0.0
  }

  /** Viewpoints and peaks are visible from further away. */
  const val TRIGGER_FACTOR_FAR_VISIBLE = 2.0

  val categories: Map<Category, CategoryConfig> = mapOf(
    Category.HISTORY to CategoryConfig(weight = Weight.HIGH),
    Category.CHURCHES_MUSEUMS to CategoryConfig(),
    Category.NATURE to CategoryConfig(),
    Category.PLACES to CategoryConfig(weight = Weight.LOW),
    Category.ROADWORKS to CategoryConfig(leadMeters = 3_000),
    Category.INCIDENTS to CategoryConfig(weight = Weight.HIGH, leadMeters = 10_000),
    Category.ROAD_CONDITION to CategoryConfig(leadMeters = 10_000),
    Category.FERRIES to CategoryConfig(leadMeters = 15_000),
    Category.WEATHER to CategoryConfig(weight = Weight.LOW, leadMeters = 20_000),
    Category.FUEL to CategoryConfig(enabled = false, leadMeters = 5_000),
    Category.TRAFFIC_LIGHTS to CategoryConfig(enabled = false, weight = Weight.LOW, leadMeters = 300),
    Category.SPEED_CAMERAS to CategoryConfig(enabled = false, leadMeters = 800),
    Category.WILDLIFE to CategoryConfig(enabled = false, leadMeters = 2_000),
  )

  // Voice (PLAN 4.6)
  const val AZURE_REGION = "swedencentral"
  const val AZURE_VOICE_SV = "sv-SE-SofieNeural"
  const val AZURE_VOICE_EN = "en-GB-SoniaNeural"
  const val AZURE_PRICE_PER_M_CHARS = 15.0
  const val ELEVENLABS_MODEL = "eleven_flash_v2_5"
  const val ELEVENLABS_PRICE_PER_M_CHARS = 40.0
  const val TTS_TIMEOUT_S = 20L
  /** Spoken audio kept on disk. */
  const val SPEECH_CACHE_BYTES = 150L * 1024 * 1024

  // Simulation
  const val SIM_SPEED_FACTOR = 1.0

  // Home map.
  /** Meters from the centre to the nearest edge when the map opens. */
  const val MAP_START_RADIUS_M = 1_500f
  const val MAP_MIN_RADIUS_M = 200f
  /** Far enough out to see all of Sweden. */
  const val MAP_MAX_RADIUS_M = 800_000f
  /** Roads are loaded for the whole visible area when zoomed in at least this far (also when no ride runs). */
  const val MAP_LOAD_MAX_RADIUS_M = 4_000f
  /**
   * Zoomed out between these, the loaded roads fade out and the overview map's coasts and lakes
   * fade in (they are too coarse to show together). Town names show from [MAP_LOAD_MAX_RADIUS_M].
   */
  const val MAP_COAST_FADE_START_M = 30_000f
  const val MAP_COAST_FADE_END_M = 45_000f
  /** The map waits this long after you stop moving it before it loads roads. */
  const val MAP_LOAD_DELAY_MS = 600L
  /** Most road tiles loaded for one view (fair use of the public Overpass servers). */
  const val MAP_LOAD_MAX_TILES = 12
  /** How often the map asks again for roads that failed to load while they are still in view. */
  const val MAP_LOAD_RETRY_MS = 10_000L
  /** Road tiles the map keeps in memory (lines only, about 5 x 5 km each). */
  const val MAP_TILES_IN_MEMORY = 100
  /** The map's coordinates are recentred when the view is this far from their origin. */
  const val MAP_REORIGIN_M = 40_000.0
  /** Where the map opens when it has no position: all of Sweden. */
  const val MAP_OVERVIEW_LAT = 62.5
  const val MAP_OVERVIEW_LON = 16.5
  const val MAP_OVERVIEW_RADIUS_M = 700_000f

  // Phone voices.
  /** The country whose voices are listed first for each spoken language. */
  val PHONE_VOICE_COUNTRY = mapOf("sv" to "SE", "en" to "GB")
  enum class Gender { FEMALE, MALE }
  /** Google's Swedish speakers (per the engine's voice list, 2026). */
  val PHONE_VOICE_GENDER = mapOf(
    "lfs" to Gender.FEMALE, "afp" to Gender.FEMALE, "cfg" to Gender.FEMALE,
    "cmh" to Gender.MALE, "dmc" to Gender.MALE,
  )

  // Status report.
  const val STATUS_EVERY_MINUTES = 15
  val STATUS_MINUTE_STEPS = listOf(5, 10, 15, 20, 30, 45, 60)
  val STATUS_ITEMS = setOf(StatusItem.SPEED, StatusItem.ROAD, StatusItem.DISTANCE)
  /** Moving faster than this counts as driving time (km/h). */
  const val STATUS_MOVING_KMH = 5.0
  /** Fixes less accurate than this don't add to the distance driven (meters). */
  const val STATUS_MAX_ACCURACY_M = 40.0
}
