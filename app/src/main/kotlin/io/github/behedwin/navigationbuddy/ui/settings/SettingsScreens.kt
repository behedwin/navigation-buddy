package io.github.behedwin.navigationbuddy.ui.settings

import android.app.LocaleManager
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.behedwin.navigationbuddy.AppContainer
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.location.GpxParseException
import io.github.behedwin.navigationbuddy.settings.AlertWording
import io.github.behedwin.navigationbuddy.settings.Category
import io.github.behedwin.navigationbuddy.settings.CategoryKind
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Density
import io.github.behedwin.navigationbuddy.settings.FactMode
import io.github.behedwin.navigationbuddy.settings.Interest
import io.github.behedwin.navigationbuddy.settings.LlmProvider
import io.github.behedwin.navigationbuddy.settings.LookaheadMode
import io.github.behedwin.navigationbuddy.settings.NarrationLanguage
import io.github.behedwin.navigationbuddy.settings.SecretId
import io.github.behedwin.navigationbuddy.settings.StatusSettings
import io.github.behedwin.navigationbuddy.settings.StatusItem
import io.github.behedwin.navigationbuddy.alerts.TrafikverketProvider
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.settings.StoryStyle
import io.github.behedwin.navigationbuddy.settings.Tone
import io.github.behedwin.navigationbuddy.settings.TtsProvider
import io.github.behedwin.navigationbuddy.settings.Weight
import io.github.behedwin.navigationbuddy.ui.components.ChoiceRow
import io.github.behedwin.navigationbuddy.ui.components.DropdownRow
import io.github.behedwin.navigationbuddy.ui.components.MultiChoiceRow
import io.github.behedwin.navigationbuddy.ui.components.NavRow
import io.github.behedwin.navigationbuddy.ui.components.NoteText
import io.github.behedwin.navigationbuddy.ui.components.SecretRow
import io.github.behedwin.navigationbuddy.ui.components.SettingRow
import io.github.behedwin.navigationbuddy.ui.components.SettingsScaffold
import io.github.behedwin.navigationbuddy.ui.components.StepSliderRow
import io.github.behedwin.navigationbuddy.ui.components.SwitchRow
import io.github.behedwin.navigationbuddy.ui.components.TextFieldRow
import io.github.behedwin.navigationbuddy.ui.components.section
import io.github.behedwin.navigationbuddy.ui.formatDistance
import io.github.behedwin.navigationbuddy.ui.formatUsd
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The settings groups of PLAN 4.8. */
enum class SettingsGroup(val title: Int, val summary: Int) {
  CONTENT(R.string.group_content, R.string.group_content_summary),
  ALERTS(R.string.group_alerts, R.string.group_alerts_summary),
  STYLE(R.string.group_style, R.string.group_style_summary),
  VOICE(R.string.group_voice, R.string.group_voice_summary),
  CONNECTIONS(R.string.group_connections, R.string.group_connections_summary),
  COST(R.string.group_cost, R.string.group_cost_summary),
  RIDE(R.string.group_ride, R.string.group_ride_summary),
  DENSITY(R.string.group_density, R.string.group_density_summary),
}

@Composable
private fun container(): AppContainer {
  val ctx = LocalContext.current
  return remember { ctx.app.container }
}

/** Settings state plus a function that changes the active profile right away. */
@Composable
private fun rememberSettings(): Pair<Settings, ((Settings) -> Settings) -> Unit> {
  val c = container()
  val s by c.settings.settings.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  return s to { block -> scope.launch { c.settings.update(block) } }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, openGroup: (SettingsGroup) -> Unit, openProfiles: () -> Unit, openAbout: () -> Unit) {
  val c = container()
  val profiles by c.settings.profiles.collectAsStateWithLifecycle()
  SettingsScaffold(stringResource(R.string.settings_title), onBack) {
    section(null) {
      NavRow(stringResource(R.string.profiles_title), profiles.active.name.ifBlank { stringResource(R.string.profile_default_name) }, openProfiles)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) section(null) { AppLanguageRow() }
    section(null) {
      SettingsGroup.entries.forEachIndexed { i, g ->
        if (i > 0) HorizontalDivider(color = Palette.Outline)
        NavRow(stringResource(g.title), stringResource(g.summary)) { openGroup(g) }
      }
    }
    section(null) { NavRow(stringResource(R.string.about_title), stringResource(R.string.about_summary), openAbout) }
  }
}

/** The app's own language, independent of the phone's (Android 13 and later). */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AppLanguageRow() {
  val ctx = LocalContext.current
  val lm = remember { ctx.getSystemService(LocaleManager::class.java) }
  val current = remember { lm.applicationLocales.get(0)?.language ?: "" }
  ChoiceRow(
    stringResource(R.string.app_language), null, stringResource(R.string.app_language_info),
    listOf("" to stringResource(R.string.lang_auto), "sv" to "Svenska", "en" to "English"),
    current,
  ) { tag -> lm.applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(if (tag == "sv") "sv-SE" else "en-GB") }
}

@Composable
fun SettingsGroupScreen(group: SettingsGroup, onBack: () -> Unit) {
  when (group) {
    SettingsGroup.CONTENT -> ContentSettingsScreen(onBack)
    SettingsGroup.ALERTS -> AlertSettingsScreen(onBack)
    SettingsGroup.STYLE -> StyleSettingsScreen(onBack)
    SettingsGroup.VOICE -> VoiceSettingsScreen(onBack)
    SettingsGroup.CONNECTIONS -> ConnectionsScreen(onBack)
    SettingsGroup.COST -> CostSettingsScreen(onBack)
    SettingsGroup.RIDE -> RideSettingsScreen(onBack)
    SettingsGroup.DENSITY -> DensitySettingsScreen(onBack)
  }
}

@Composable
fun categoryName(c: Category): String = stringResource(
  when (c) {
    Category.HISTORY -> R.string.cat_history
    Category.CHURCHES_MUSEUMS -> R.string.cat_churches_museums
    Category.NATURE -> R.string.cat_nature
    Category.PLACES -> R.string.cat_places
    Category.ROADWORKS -> R.string.cat_roadworks
    Category.INCIDENTS -> R.string.cat_incidents
    Category.ROAD_CONDITION -> R.string.cat_road_condition
    Category.FERRIES -> R.string.cat_ferries
    Category.WEATHER -> R.string.cat_weather
    Category.FUEL -> R.string.cat_fuel
    Category.TRAFFIC_LIGHTS -> R.string.cat_traffic_lights
    Category.SPEED_CAMERAS -> R.string.cat_speed_cameras
    Category.WILDLIFE -> R.string.cat_wildlife
  },
)

@Composable
private fun categoryInfo(c: Category): String = stringResource(
  when (c) {
    Category.HISTORY -> R.string.cat_history_info
    Category.CHURCHES_MUSEUMS -> R.string.cat_churches_museums_info
    Category.NATURE -> R.string.cat_nature_info
    Category.PLACES -> R.string.cat_places_info
    Category.ROADWORKS -> R.string.cat_roadworks_info
    Category.INCIDENTS -> R.string.cat_incidents_info
    Category.ROAD_CONDITION -> R.string.cat_road_condition_info
    Category.FERRIES -> R.string.cat_ferries_info
    Category.WEATHER -> R.string.cat_weather_info
    Category.FUEL -> R.string.cat_fuel_info
    Category.TRAFFIC_LIGHTS -> R.string.cat_traffic_lights_info
    Category.SPEED_CAMERAS -> R.string.cat_speed_cameras_info
    Category.WILDLIFE -> R.string.cat_wildlife_info
  },
)

private fun Settings.withCategory(c: Category, f: (io.github.behedwin.navigationbuddy.settings.CategoryConfig) -> io.github.behedwin.navigationbuddy.settings.CategoryConfig) =
  copy(content = content.copy(categories = content.categories + (c to f(content.config(c)))))

@Composable
private fun ContentSettingsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val res = LocalResources.current
  val weights = listOf(Weight.LOW to stringResource(R.string.weight_low), Weight.NORMAL to stringResource(R.string.weight_normal), Weight.HIGH to stringResource(R.string.weight_high))
  SettingsScaffold(stringResource(R.string.group_content), onBack) {
    section(null) {
      SwitchRow(
        stringResource(R.string.stories), stringResource(if (s.content.stories) R.string.stories_on else R.string.stories_off),
        stringResource(R.string.stories_info), s.content.stories, { on -> edit { it.copy(content = it.content.copy(stories = on)) } },
      )
    }
    if (s.content.stories) section(R.string.content_categories) {
      Category.entries.filter { it.kind == CategoryKind.STORY }.forEachIndexed { i, cat ->
        if (i > 0) HorizontalDivider(color = Palette.Outline)
        val cfg = s.content.config(cat)
        SwitchRow(categoryName(cat), null, categoryInfo(cat), cfg.enabled, { on -> edit { it.withCategory(cat) { c -> c.copy(enabled = on) } } }) {
          ChoiceRow(stringResource(R.string.weight), null, stringResource(R.string.weight_info), weights, cfg.weight) { w -> edit { it.withCategory(cat) { c -> c.copy(weight = w) } } }
        }
      }
    }
    if (s.content.stories) section(R.string.content_sources) {
      SwitchRow(stringResource(R.string.src_wikipedia_sv), null, stringResource(R.string.src_wikipedia_info), s.content.wikipediaSv, { on -> edit { it.copy(content = it.content.copy(wikipediaSv = on)) } })
      SwitchRow(stringResource(R.string.src_wikipedia_en), null, null, s.content.wikipediaEn, { on -> edit { it.copy(content = it.content.copy(wikipediaEn = on)) } })
      SwitchRow(stringResource(R.string.src_osm), null, stringResource(R.string.src_osm_info), s.content.osm, { on -> edit { it.copy(content = it.content.copy(osm = on)) } })
      SwitchRow(stringResource(R.string.src_raa), null, stringResource(R.string.src_raa_info), s.content.heritageBoard, { on -> edit { it.copy(content = it.content.copy(heritageBoard = on)) } })
    }
    section(null) {
      StepSliderRow(
        stringResource(R.string.repeat_after), stringResource(R.string.repeat_after_info), listOf(1, 3, 7, 14, 30, 60, 90, 180, 365),
        s.content.repeatAfterDays, { res.getString(R.string.days_n, it) },
      ) { d -> edit { it.copy(content = it.content.copy(repeatAfterDays = d)) } }
      TextFieldRow(stringResource(R.string.overpass_url), stringResource(R.string.overpass_url_info), s.content.overpassUrl, stringResource(R.string.overpass_url_placeholder)) { v ->
        edit { it.copy(content = it.content.copy(overpassUrl = v)) }
      }
    }
  }
}

private val LEAD_STEPS = listOf(100, 200, 300, 500, 800, 1_000, 1_500, 2_000, 3_000, 5_000, 8_000, 10_000, 15_000, 20_000, 30_000)

@Composable
private fun AlertSettingsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val c = container()
  val res = LocalResources.current
  val keys by c.secrets.present.collectAsStateWithLifecycle()
  val hasTv = SecretId.TRAFIKVERKET in keys
  val hasAi = remember(s.ai, keys) { c.llm() != null }
  SettingsScaffold(stringResource(R.string.group_alerts), onBack) {
    if (!hasTv) item { NoteText(stringResource(R.string.alerts_need_tv_key), Palette.Warning) }
    section(null) {
      ChoiceRow(
        stringResource(R.string.alert_wording), if (hasAi) null else stringResource(R.string.needs_ai_key), stringResource(R.string.alert_wording_info),
        listOf(AlertWording.TEMPLATE to stringResource(R.string.alert_wording_template), AlertWording.AI to stringResource(R.string.alert_wording_ai)),
        if (hasAi) s.alerts.wording else AlertWording.TEMPLATE, enabled = hasAi,
      ) { w -> edit { it.copy(alerts = it.alerts.copy(wording = w)) } }
      SwitchRow(stringResource(R.string.alert_interrupt), stringResource(R.string.alert_interrupt_summary), stringResource(R.string.alert_interrupt_info), s.alerts.mayInterrupt, { on ->
        edit { it.copy(alerts = it.alerts.copy(mayInterrupt = on)) }
      })
      SwitchRow(
        stringResource(R.string.alert_interrupt_minor), stringResource(R.string.alert_interrupt_minor_summary), stringResource(R.string.alert_interrupt_minor_info),
        s.alerts.minorMayInterrupt, { on -> edit { it.copy(alerts = it.alerts.copy(minorMayInterrupt = on)) } }, enabled = s.alerts.mayInterrupt,
      )
    }
    section(R.string.status_section) {
      val st = s.alerts.status
      fun editStatus(block: (StatusSettings) -> StatusSettings) = edit { it.copy(alerts = it.alerts.copy(status = block(it.alerts.status))) }
      SwitchRow(
        stringResource(R.string.status_enabled),
        if (st.enabled) stringResource(R.string.status_summary_on, st.everyMinutes) else stringResource(R.string.status_summary_off),
        stringResource(R.string.status_info), st.enabled, { on -> editStatus { x -> x.copy(enabled = on) } },
      ) {
        StepSliderRow(stringResource(R.string.status_every), null, Defaults.STATUS_MINUTE_STEPS, st.everyMinutes, { res.getString(R.string.status_minutes, it) }) { m ->
          editStatus { x -> x.copy(everyMinutes = m) }
        }
        MultiChoiceRow(
          stringResource(R.string.status_items), null, null,
          listOf(
            StatusItem.SPEED to stringResource(R.string.status_item_speed), StatusItem.LIMIT to stringResource(R.string.status_item_limit),
            StatusItem.ROAD to stringResource(R.string.status_item_road), StatusItem.DIRECTION to stringResource(R.string.status_item_direction),
            StatusItem.DISTANCE to stringResource(R.string.status_item_distance), StatusItem.DURATION to stringResource(R.string.status_item_duration),
            StatusItem.AVERAGE to stringResource(R.string.status_item_average), StatusItem.CLOCK to stringResource(R.string.status_item_clock),
          ),
          st.items,
        ) { set -> editStatus { x -> x.copy(items = set) } }
        if (StatusItem.LIMIT in st.items) NoteText(stringResource(R.string.status_limit_note))
        TestStatusRow()
      }
    }
    section(R.string.content_categories) {
      Category.entries.filter { it.kind == CategoryKind.ALERT }.forEachIndexed { i, cat ->
        if (i > 0) HorizontalDivider(color = Palette.Outline)
        val cfg = s.content.config(cat)
        val usable = hasTv || cat !in TrafikverketProvider.CATEGORIES
        SwitchRow(
          categoryName(cat), if (usable) null else stringResource(R.string.needs_tv_key), categoryInfo(cat), cfg.enabled && usable,
          { on -> edit { it.withCategory(cat) { x -> x.copy(enabled = on) } } }, enabled = usable,
        ) {
          StepSliderRow(stringResource(R.string.lead_distance), null, LEAD_STEPS, cfg.leadMeters, { formatDistance(it.toDouble()) }) { m ->
            edit { it.withCategory(cat) { x -> x.copy(leadMeters = m) } }
          }
        }
      }
    }
  }
}

@Composable
private fun StyleSettingsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val n = s.narration
  val c = container()
  val keys by c.secrets.present.collectAsStateWithLifecycle()
  val hasAi = remember(s.ai, keys) { c.llm() != null }
  val aiNote = if (hasAi) null else stringResource(R.string.needs_ai_key)
  SettingsScaffold(stringResource(R.string.group_style), onBack) {
    if (!hasAi) item { NoteText(stringResource(R.string.style_needs_ai), Palette.Warning) }
    section(null) {
      ChoiceRow(
        stringResource(R.string.style), aiNote, stringResource(R.string.style_info),
        listOf(StoryStyle.STORY to stringResource(R.string.style_story), StoryStyle.SHORT to stringResource(R.string.style_short), StoryStyle.MIXED to stringResource(R.string.style_mixed)),
        n.style, enabled = hasAi,
      ) { v -> edit { it.copy(narration = it.narration.copy(style = v)) } }
      ChoiceRow(
        stringResource(R.string.tone), aiNote, stringResource(R.string.tone_info),
        listOf(Tone.FACTUAL to stringResource(R.string.tone_factual), Tone.LIGHT to stringResource(R.string.tone_light), Tone.HUMOR to stringResource(R.string.tone_humor)),
        n.tone, enabled = hasAi,
      ) { v -> edit { it.copy(narration = it.narration.copy(tone = v)) } }
      ChoiceRow(
        stringResource(R.string.fact_mode), aiNote, stringResource(R.string.fact_mode_info),
        listOf(FactMode.STRICT to stringResource(R.string.fact_mode_strict), FactMode.CONTEXT to stringResource(R.string.fact_mode_context)),
        n.factMode, enabled = hasAi,
      ) { v -> edit { it.copy(narration = it.narration.copy(factMode = v)) } }
      ChoiceRow(
        stringResource(R.string.narration_language), null, stringResource(R.string.narration_language_info),
        listOf(NarrationLanguage.AUTO to stringResource(R.string.lang_auto), NarrationLanguage.SV to "Svenska", NarrationLanguage.EN to "English"),
        n.language,
      ) { v -> edit { it.copy(narration = it.narration.copy(language = v)) } }
    }
    section(null) {
      MultiChoiceRow(
        stringResource(R.string.interests), stringResource(R.string.interests_summary), stringResource(R.string.interests_info),
        Interest.entries.map { it to interestName(it) }, n.interests,
      ) { v -> edit { it.copy(narration = it.narration.copy(interests = v)) } }
    }
  }
}

@Composable
private fun interestName(i: Interest) = stringResource(
  when (i) {
    Interest.HISTORY -> R.string.interest_history
    Interest.ARCHITECTURE -> R.string.interest_architecture
    Interest.NATURE -> R.string.interest_nature
    Interest.GEOLOGY -> R.string.interest_geology
    Interest.CULTURE -> R.string.interest_culture
    Interest.FOOD -> R.string.interest_food
    Interest.TECHNOLOGY -> R.string.interest_technology
    Interest.CURIOSITIES -> R.string.interest_curiosities
    Interest.PEOPLE -> R.string.interest_people
  },
)

@Composable
private fun VoiceSettingsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val c = container()
  val keys by c.secrets.present.collectAsStateWithLifecycle()
  val v = s.voice
  SettingsScaffold(stringResource(R.string.group_voice), onBack) {
    section(null) {
      VoiceInUse(v, SecretId.TTS in keys)
      ChoiceRow(
        stringResource(R.string.voice_provider), null, stringResource(R.string.voice_provider_info),
        listOf(TtsProvider.ANDROID to stringResource(R.string.voice_phone), TtsProvider.AZURE to "Azure", TtsProvider.ELEVENLABS to "ElevenLabs"),
        v.provider,
      ) { p ->
        edit {
          val price = when (p) {
            TtsProvider.AZURE -> Defaults.AZURE_PRICE_PER_M_CHARS
            TtsProvider.ELEVENLABS -> Defaults.ELEVENLABS_PRICE_PER_M_CHARS
            TtsProvider.ANDROID -> 0.0
          }
          it.copy(voice = it.voice.copy(provider = p, voice = "", model = "", pricePerMChars = price))
        }
      }
      StepSliderRow(stringResource(R.string.speech_rate), null, listOf(0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f, 1.5f), v.speechRate, { "${(it * 100).toInt()} %" }) { r ->
        edit { it.copy(voice = it.voice.copy(speechRate = r)) }
      }
    }
    section(R.string.phone_voice_section) {
      if (v.provider != TtsProvider.ANDROID) NoteText(stringResource(R.string.phone_voice_fallback))
      for (lang in listOf("sv", "en")) {
        PhoneVoiceRow(lang, v) { name ->
          edit { it.copy(voice = it.voice.copy(phoneVoices = if (name.isBlank()) it.voice.phoneVoices - lang else it.voice.phoneVoices + (lang to name))) }
        }
      }
      DownloadVoicesRow()
    }
    if (v.provider != TtsProvider.ANDROID) {
      section(R.string.voice_cloud_settings) {
        SecretRow(
          stringResource(R.string.voice_key), stringResource(if (v.provider == TtsProvider.AZURE) R.string.voice_key_info_azure else R.string.voice_key_info_elevenlabs),
          SecretId.TTS in keys, { c.secrets.set(SecretId.TTS, it) }, { c.secrets.set(SecretId.TTS, null) },
        )
        if (v.provider == TtsProvider.AZURE) {
          TextFieldRow(stringResource(R.string.azure_region), stringResource(R.string.azure_region_info), v.region, Defaults.AZURE_REGION) { r ->
            edit { it.copy(voice = it.voice.copy(region = r.trim().ifBlank { Defaults.AZURE_REGION })) }
          }
          AzureVoiceBlock(v, SecretId.TTS in keys) { lang, name ->
            edit { it.copy(voice = it.voice.copy(azureVoices = if (name.isBlank()) it.voice.azureVoices - lang else it.voice.azureVoices + (lang to name))) }
          }
        } else {
          TextFieldRow(stringResource(R.string.voice_id), stringResource(R.string.voice_id_info_elevenlabs), v.voice) { x -> edit { it.copy(voice = it.voice.copy(voice = x)) } }
          TextFieldRow(stringResource(R.string.voice_model), null, v.model, Defaults.ELEVENLABS_MODEL) { x -> edit { it.copy(voice = it.voice.copy(model = x)) } }
        }
        TextFieldRow(stringResource(R.string.voice_price), stringResource(R.string.voice_price_info), v.pricePerMChars.toString(), number = true) { x ->
          x.replace(',', '.').toDoubleOrNull()?.let { p -> edit { it.copy(voice = it.voice.copy(pricePerMChars = p)) } }
        }
        NoteText(stringResource(R.string.voice_ai_disclosure))
      }
    }
    section(null) { TestVoiceRow() }
  }
}

@Composable
private fun ConnectionsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val c = container()
  val keys by c.secrets.present.collectAsStateWithLifecycle()
  val ai = s.ai
  SettingsScaffold(stringResource(R.string.group_connections), onBack) {
    section(R.string.connections_tv) {
      SecretRow(stringResource(R.string.trafikverket_key), stringResource(R.string.trafikverket_key_info), SecretId.TRAFIKVERKET in keys,
        { c.secrets.set(SecretId.TRAFIKVERKET, it) }, { c.secrets.set(SecretId.TRAFIKVERKET, null) })
      if (SecretId.TRAFIKVERKET in keys) TestTrafikverketRow()
    }
    section(R.string.group_ai) {
      ChoiceRow(
        stringResource(R.string.ai_provider), null, stringResource(R.string.ai_provider_info),
        listOf(LlmProvider.NONE to stringResource(R.string.ai_none), LlmProvider.ANTHROPIC to "Claude", LlmProvider.OPENAI_COMPATIBLE to stringResource(R.string.ai_openai_compatible)),
        ai.provider,
      ) { p ->
        edit {
          if (p == LlmProvider.ANTHROPIC && it.ai.provider != p) {
            val m = Defaults.CLAUDE_MODELS.first { c -> c.id == Defaults.ANTHROPIC_MODEL }
            it.copy(ai = it.ai.copy(provider = p, model = m.id, priceInPerMTok = m.priceIn, priceOutPerMTok = m.priceOut))
          } else {
            it.copy(ai = it.ai.copy(provider = p, model = if (it.ai.provider == p) it.ai.model else ""))
          }
        }
      }
    }
    if (ai.provider != LlmProvider.NONE) {
      section(null) {
        SecretRow(
          stringResource(R.string.ai_key), stringResource(if (ai.provider == LlmProvider.ANTHROPIC) R.string.ai_key_info_claude else R.string.ai_key_info_openai),
          SecretId.LLM in keys, { c.secrets.set(SecretId.LLM, it) }, { c.secrets.set(SecretId.LLM, null) },
        )
        val claude = ai.provider == LlmProvider.ANTHROPIC
        val listed = Defaults.CLAUDE_MODELS.firstOrNull { it.id == ai.model }
        var custom by remember(ai.provider) { mutableStateOf(listed == null) }
        if (claude) {
          DropdownRow(
            stringResource(R.string.ai_model),
            listed?.takeIf { !custom }?.let { stringResource(R.string.ai_model_price, price(it.priceIn), price(it.priceOut)) },
            stringResource(R.string.ai_model_info_claude),
            Defaults.CLAUDE_MODELS.map { it.id to "${it.name} – ${modelTag(it.id)}" } + (OTHER_MODEL to stringResource(R.string.ai_model_other)),
            if (custom) OTHER_MODEL else ai.model,
          ) { id ->
            val m = Defaults.CLAUDE_MODELS.firstOrNull { it.id == id }
            custom = m == null
            if (m != null) edit { it.copy(ai = it.ai.copy(model = m.id, priceInPerMTok = m.priceIn, priceOutPerMTok = m.priceOut)) }
          }
        }
        if (!claude || custom) {
          TextFieldRow(stringResource(R.string.ai_model_id), stringResource(R.string.ai_model_info), ai.model, if (claude) Defaults.ANTHROPIC_MODEL else null) { m ->
            edit { it.copy(ai = it.ai.copy(model = m.ifBlank { if (it.ai.provider == LlmProvider.ANTHROPIC) Defaults.ANTHROPIC_MODEL else "" })) }
          }
        }
        TextFieldRow(
          stringResource(R.string.ai_base_url), stringResource(R.string.ai_base_url_info), ai.baseUrl,
          if (claude) Defaults.ANTHROPIC_BASE_URL else "https://api.openai.com/v1",
        ) { u -> edit { it.copy(ai = it.ai.copy(baseUrl = u)) } }
        if (!claude || custom) {
          TextFieldRow(stringResource(R.string.ai_price_in), stringResource(R.string.ai_price_info), ai.priceInPerMTok.toString(), number = true) { x ->
            x.replace(',', '.').toDoubleOrNull()?.let { p -> edit { it.copy(ai = it.ai.copy(priceInPerMTok = p)) } }
          }
          TextFieldRow(stringResource(R.string.ai_price_out), null, ai.priceOutPerMTok.toString(), number = true) { x ->
            x.replace(',', '.').toDoubleOrNull()?.let { p -> edit { it.copy(ai = it.ai.copy(priceOutPerMTok = p)) } }
          }
        }
      }
      section(null) { TestAiRow() }
    }
  }
}

private const val OTHER_MODEL = "other"

private fun price(v: Double) = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2; minimumFractionDigits = if (v < 1) 2 else 0 }.format(v)

@Composable
private fun modelTag(id: String) = stringResource(
  when {
    id.contains("haiku") -> R.string.model_tag_haiku
    id.contains("sonnet") -> R.string.model_tag_sonnet
    id.contains("fable") -> R.string.model_tag_fable
    else -> R.string.model_tag_opus
  },
)

@Composable
private fun CostSettingsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val c = container()
  var month by remember { mutableDoubleStateOf(0.0) }
  LaunchedEffect(Unit) { month = c.settings.monthCost() }
  val limits = listOf(0.0, 0.1, 0.25, 0.5, 1.0, 2.0, 3.0, 5.0, 10.0)
  val monthLimits = listOf(0.0, 1.0, 2.0, 5.0, 10.0, 20.0, 30.0, 50.0, 100.0)
  fun usd(v: Double) = formatUsd(v)
  SettingsScaffold(stringResource(R.string.group_cost), onBack) {
    section(null) {
      SettingRow(stringResource(R.string.cost_this_month), "${usd(month)} · ${stringResource(R.string.cost_estimate)}", stringResource(R.string.cost_info))
    }
    section(null) {
      val none = stringResource(R.string.no_limit)
      StepSliderRow(stringResource(R.string.cost_limit_ride), stringResource(R.string.cost_limit_info), limits, s.cost.limitPerRide, { if (it == 0.0) none else usd(it) }) { v ->
        edit { it.copy(cost = it.cost.copy(limitPerRide = v)) }
      }
      StepSliderRow(stringResource(R.string.cost_limit_month), null, monthLimits, s.cost.limitPerMonth, { if (it == 0.0) none else usd(it) }) { v ->
        edit { it.copy(cost = it.cost.copy(limitPerMonth = v)) }
      }
      StepSliderRow(stringResource(R.string.cost_calls_per_hour), stringResource(R.string.cost_calls_info), listOf(0, 5, 10, 20, 30, 60, 120), s.cost.maxLlmCallsPerHour, { if (it == 0) none else it.toString() }) { v ->
        edit { it.copy(cost = it.cost.copy(maxLlmCallsPerHour = v)) }
      }
    }
  }
}

@Composable
private fun RideSettingsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val c = container()
  val ctx = LocalContext.current
  val res = LocalResources.current
  val scope = rememberCoroutineScope()
  var routesVersion by remember { mutableIntStateOf(0) }
  val routes = remember(routesVersion) { c.routes.list() }
  val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) scope.launch {
      val msg = importGpx(c, ctx, uri, select = true)
      routesVersion++
      Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
    }
  }
  val r = s.ride
  SettingsScaffold(stringResource(R.string.group_ride), onBack) {
    section(null) {
      LookaheadPreview(r)
      ChoiceRow(
        stringResource(R.string.lookahead_mode), null, stringResource(R.string.lookahead_mode_info),
        listOf(LookaheadMode.COMBINED to stringResource(R.string.lookahead_combined), LookaheadMode.ROAD to stringResource(R.string.lookahead_road), LookaheadMode.SECTOR to stringResource(R.string.lookahead_sector)),
        r.lookahead,
      ) { m -> edit { it.copy(ride = it.ride.copy(lookahead = m)) } }
      StepSliderRow(stringResource(R.string.lookahead_distance), stringResource(R.string.lookahead_distance_info), listOf(2_000, 3_000, 4_000, 5_000, 6_000, 8_000, 10_000), r.lookaheadMeters, { formatDistance(it.toDouble()) }) { m ->
        edit { it.copy(ride = it.ride.copy(lookaheadMeters = m)) }
      }
      StepSliderRow(stringResource(R.string.corridor_width), stringResource(R.string.corridor_width_info), listOf(100, 200, 300, 500, 750, 1_000, 1_500), r.corridorWidthMeters, { formatDistance(it.toDouble()) }) { m ->
        edit { it.copy(ride = it.ride.copy(corridorWidthMeters = m)) }
      }
    }
    section(null) {
      StepSliderRow(stringResource(R.string.pause_below), stringResource(R.string.pause_below_info), listOf(0, 5, 10, 15, 20, 30), r.pauseBelowKmh, { if (it == 0) res.getString(R.string.never) else "$it km/h" }) { v ->
        edit { it.copy(ride = it.ride.copy(pauseBelowKmh = v)) }
      }
      StepSliderRow(stringResource(R.string.pause_after), null, listOf(5, 10, 20, 30, 60, 120), r.pauseAfterSeconds, { "$it s" }) { v ->
        edit { it.copy(ride = it.ride.copy(pauseAfterSeconds = v)) }
      }
      SwitchRow(stringResource(R.string.include_paths), stringResource(R.string.include_paths_summary), stringResource(R.string.include_paths_info), r.includePaths, { on ->
        edit { it.copy(ride = it.ride.copy(includePaths = on)) }
      })
    }
    section(R.string.battery_section) { BatteryRow() }
    section(R.string.gpx_title) {
      val none = stringResource(R.string.gpx_none)
      ChoiceRow(
        stringResource(R.string.gpx_route), null, stringResource(R.string.gpx_info),
        listOf<Pair<String?, String>>(null to none) + routes.map { it.id to "${it.name} (${formatDistance(it.lengthM)})" },
        r.gpxRouteId.takeIf { id -> routes.any { it.id == id } },
      ) { id -> edit { it.copy(ride = it.ride.copy(gpxRouteId = id)) } }
      Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*")) }) {
          Text(stringResource(R.string.gpx_import))
        }
        Spacer(Modifier.width(8.dp))
        val selected = r.gpxRouteId
        if (selected != null && routes.any { it.id == selected }) {
          TextButton(onClick = {
            c.routes.delete(selected)
            edit { it.copy(ride = it.ride.copy(gpxRouteId = null)) }
            routesVersion++
          }) { Text(stringResource(R.string.gpx_delete), color = Palette.Error) }
        }
      }
    }
  }
}

/** Copies a GPX file into the route library; returns a message for the user. */
suspend fun importGpx(c: AppContainer, ctx: android.content.Context, uri: Uri, select: Boolean): String = withContext(Dispatchers.IO) {
  try {
    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
      if (cur.moveToFirst()) cur.getString(0) else null
    }
    val route = ctx.contentResolver.openInputStream(uri)?.use { c.routes.import(it, name) } ?: throw GpxParseException("Cannot open file")
    if (select) c.settings.update { it.copy(ride = it.ride.copy(gpxRouteId = route.id)) }
    ctx.getString(R.string.gpx_imported, route.name, formatDistance(route.lengthM))
  } catch (e: Exception) {
    io.github.behedwin.navigationbuddy.util.Log.w("GpxImport", "Import failed", e)
    ctx.getString(R.string.gpx_import_failed)
  }
}

@Composable
private fun DensitySettingsScreen(onBack: () -> Unit) {
  val (s, edit) = rememberSettings()
  val d = s.density
  SettingsScaffold(stringResource(R.string.group_density), onBack) {
    section(null) {
      ChoiceRow(
        stringResource(R.string.density_preset), null, stringResource(R.string.density_preset_info),
        listOf(Density.CALM to stringResource(R.string.density_calm), Density.NORMAL to stringResource(R.string.density_normal), Density.CHATTY to stringResource(R.string.density_chatty)),
        d.preset,
      ) { p -> edit { it.copy(density = it.density.copy(preset = p, minGapMinutes = null, maxPerHour = null, triggerMeters = null)) } }
    }
    section(R.string.density_fine_tune) {
      StepSliderRow(stringResource(R.string.min_gap), stringResource(R.string.min_gap_info), listOf(0, 1, 2, 3, 5, 8, 10, 15, 20), d.effectiveMinGapMinutes, { "$it min" }) { v ->
        edit { it.copy(density = it.density.copy(minGapMinutes = v)) }
      }
      StepSliderRow(stringResource(R.string.max_per_hour), null, listOf(1, 2, 4, 6, 8, 10, 15, 20, 30), d.effectiveMaxPerHour, { it.toString() }) { v ->
        edit { it.copy(density = it.density.copy(maxPerHour = v)) }
      }
      StepSliderRow(stringResource(R.string.trigger_distance), stringResource(R.string.trigger_distance_info), listOf(300, 500, 700, 800, 1_000, 1_500, 2_000), d.effectiveTriggerMeters, { formatDistance(it.toDouble()) }) { v ->
        edit { it.copy(density = it.density.copy(triggerMeters = v)) }
      }
    }
  }
}
