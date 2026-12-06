package io.github.behedwin.navigationbuddy.settings

import kotlinx.serialization.Serializable

/** What a category produces: a narrated story, or a short alert/info line. */
enum class CategoryKind { STORY, ALERT }

/**
 * Content categories. Each can be turned on/off, weighted, and (for alerts) given a lead distance.
 * The order here is the order shown in settings.
 */
enum class Category(val kind: CategoryKind) {
  HISTORY(CategoryKind.STORY),
  CHURCHES_MUSEUMS(CategoryKind.STORY),
  NATURE(CategoryKind.STORY),
  PLACES(CategoryKind.STORY),
  ROADWORKS(CategoryKind.ALERT),
  INCIDENTS(CategoryKind.ALERT),
  ROAD_CONDITION(CategoryKind.ALERT),
  FERRIES(CategoryKind.ALERT),
  WEATHER(CategoryKind.ALERT),
  FUEL(CategoryKind.ALERT),
  TRAFFIC_LIGHTS(CategoryKind.ALERT),
  SPEED_CAMERAS(CategoryKind.ALERT),
  WILDLIFE(CategoryKind.ALERT),
}

enum class Weight(val factor: Double) { LOW(0.5), NORMAL(1.0), HIGH(1.5) }

@Serializable
data class CategoryConfig(
  val enabled: Boolean = true,
  val weight: Weight = Weight.NORMAL,
  /** For alerts: how far ahead (along the corridor) to announce, in meters. */
  val leadMeters: Int = 0,
)

enum class LookaheadMode { COMBINED, ROAD, SECTOR }
enum class StoryStyle { STORY, SHORT, MIXED }
enum class Tone { FACTUAL, LIGHT, HUMOR }
enum class FactMode { STRICT, CONTEXT }
enum class NarrationLanguage { AUTO, SV, EN }
enum class AlertWording { TEMPLATE, AI }
/** What a status report says. */
enum class StatusItem { SPEED, LIMIT, ROAD, DIRECTION, DISTANCE, DURATION, AVERAGE, CLOCK }
enum class Density { CALM, NORMAL, CHATTY }

enum class Interest { HISTORY, ARCHITECTURE, NATURE, GEOLOGY, CULTURE, FOOD, TECHNOLOGY, CURIOSITIES, PEOPLE }

enum class LlmProvider { NONE, ANTHROPIC, OPENAI_COMPATIBLE }

/**
 * Voice providers. ANDROID means only the phone's built-in voice. Chosen in phase 5: Azure (native
 * Swedish voices, plain key) and ElevenLabs (premium, multilingual). OpenAI's speech endpoint
 * closes in January 2027 and Google needs a service account, so neither is offered.
 */
enum class TtsProvider { ANDROID, AZURE, ELEVENLABS }

@Serializable
data class ContentSettings(
  /** Off = alerts only: no stories about places. */
  val stories: Boolean = true,
  val categories: Map<Category, CategoryConfig> = Defaults.categories,
  val wikipediaSv: Boolean = true,
  val wikipediaEn: Boolean = true,
  val osm: Boolean = true,
  val heritageBoard: Boolean = true,
  /** A place isn't narrated again within this many days. */
  val repeatAfterDays: Int = Defaults.REPEAT_AFTER_DAYS,
  /** Own Overpass instance (advanced); empty = public instances with automatic failover. */
  val overpassUrl: String = "",
) {
  fun config(c: Category): CategoryConfig = categories[c] ?: Defaults.categories.getValue(c)
}

@Serializable
data class NarrationSettings(
  val style: StoryStyle = StoryStyle.MIXED,
  val tone: Tone = Tone.LIGHT,
  val factMode: FactMode = FactMode.STRICT,
  val interests: Set<Interest> = setOf(Interest.HISTORY, Interest.NATURE, Interest.CURIOSITIES),
  val language: NarrationLanguage = NarrationLanguage.AUTO,
)

@Serializable
data class AlertSettings(
  val wording: AlertWording = AlertWording.TEMPLATE,
  val mayInterrupt: Boolean = true,
  /** Also minor alerts (traffic lights, fuel...) may interrupt; otherwise they wait for the story. */
  val minorMayInterrupt: Boolean = false,
  val status: StatusSettings = StatusSettings(),
)

/** A spoken status report now and then: speed, road, distance so far... ("still here"). */
@Serializable
data class StatusSettings(
  val enabled: Boolean = false,
  val everyMinutes: Int = Defaults.STATUS_EVERY_MINUTES,
  val items: Set<StatusItem> = Defaults.STATUS_ITEMS,
)

@Serializable
data class VoiceSettings(
  val provider: TtsProvider = TtsProvider.ANDROID,
  /** Provider-specific voice id; empty = provider default for the language. */
  val voice: String = "",
  /** Azure region of the Speech resource (swedencentral), or any address of the resource. */
  val region: String = Defaults.AZURE_REGION,
  /** Cloud model id where the provider has several; empty = default. */
  val model: String = "",
  /** 0.5..2.0 */
  val speechRate: Float = 1.0f,
  /** Azure voice per spoken language ("sv"/"en" to ShortName, e.g. sv-SE-SofieNeural); missing = default. */
  val azureVoices: Map<String, String> = emptyMap(),
  /** The phone's voice per spoken language ("sv"/"en" to engine voice name); missing = engine default. */
  val phoneVoices: Map<String, String> = emptyMap(),
  /** Price per 1M characters in USD, used for the cost estimate. */
  val pricePerMChars: Double = 15.0,
)

@Serializable
data class AiSettings(
  val provider: LlmProvider = LlmProvider.ANTHROPIC,
  /** Base URL for OpenAI-compatible providers (e.g. https://api.openai.com/v1). */
  val baseUrl: String = "",
  val model: String = Defaults.ANTHROPIC_MODEL,
  /** USD per 1M tokens, for the cost estimate. */
  val priceInPerMTok: Double = 4.0,
  val priceOutPerMTok: Double = 20.0,
)

@Serializable
data class CostSettings(
  /** USD; 0 = no limit. */
  val limitPerRide: Double = 1.0,
  val limitPerMonth: Double = 10.0,
  val maxLlmCallsPerHour: Int = Defaults.MAX_LLM_CALLS_PER_HOUR,
)

@Serializable
data class RideSettings(
  val lookahead: LookaheadMode = LookaheadMode.COMBINED,
  val lookaheadMeters: Int = Defaults.LOOKAHEAD_M,
  val corridorWidthMeters: Int = Defaults.CORRIDOR_WIDTH_M,
  val pauseBelowKmh: Int = Defaults.PAUSE_BELOW_KMH,
  val pauseAfterSeconds: Int = Defaults.PAUSE_AFTER_S,
  /** Include cycleways and paths in the road network (for cycling). */
  val includePaths: Boolean = false,
  /** Id of the active GPX route, or null. */
  val gpxRouteId: String? = null,
)

@Serializable
data class DensitySettings(
  val preset: Density = Density.NORMAL,
  /** Overrides; null = use the preset. */
  val minGapMinutes: Int? = null,
  val maxPerHour: Int? = null,
  val triggerMeters: Int? = null,
) {
  val effectiveMinGapMinutes get() = minGapMinutes ?: Defaults.density(preset).minGapMinutes
  val effectiveMaxPerHour get() = maxPerHour ?: Defaults.density(preset).maxPerHour
  val effectiveTriggerMeters get() = triggerMeters ?: Defaults.density(preset).triggerMeters
}

/** Everything a profile holds. API keys are NOT part of this (see KeyVault). */
@Serializable
data class Settings(
  val content: ContentSettings = ContentSettings(),
  val narration: NarrationSettings = NarrationSettings(),
  val alerts: AlertSettings = AlertSettings(),
  val voice: VoiceSettings = VoiceSettings(),
  val ai: AiSettings = AiSettings(),
  val cost: CostSettings = CostSettings(),
  val ride: RideSettings = RideSettings(),
  val density: DensitySettings = DensitySettings(),
)

@Serializable
data class Profile(val id: String, val name: String, val settings: Settings = Settings())

/** The language stories and alerts are spoken in: AUTO follows the phone (Swedish if Swedish, else English). */
fun Settings.spokenLanguage(): String = when (narration.language) {
  NarrationLanguage.SV -> "sv"
  NarrationLanguage.EN -> "en"
  NarrationLanguage.AUTO -> if (java.util.Locale.getDefault().language == "sv") "sv" else "en"
}
