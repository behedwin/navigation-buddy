package io.github.behedwin.navigationbuddy.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.YearMonth
import java.util.UUID

@Serializable
data class ProfilesState(val profiles: List<Profile>, val activeId: String) {
  val active: Profile get() = profiles.firstOrNull { it.id == activeId } ?: profiles.first()
}

/** Debug-only settings that are not part of a profile. */
@Serializable
data class DevSettings(
  val simulate: Boolean = false,
  /** Asset name ("asset:xyz.gpx") or saved route id. */
  val simRoute: String = "asset:rattvik_mora.gpx",
  val simSpeedFactor: Double = 1.0,
  val simSpeedKmh: Double = 70.0,
)

/** Export format for profiles. Never contains keys. */
@Serializable
data class ProfileExport(val format: String = "navigation-buddy-profiles", val version: Int = 1, val profiles: List<Profile>)

class SettingsRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
  private val profilesKey = stringPreferencesKey("profiles_v1")
  private val devKey = stringPreferencesKey("dev_v1")

  val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

  private fun defaultState(): ProfilesState {
    val p = Profile(id = "default", name = "")
    return ProfilesState(listOf(p), p.id)
  }

  private fun decode(prefs: Preferences): ProfilesState =
    prefs[profilesKey]?.let {
      runCatching { json.decodeFromString(ProfilesState.serializer(), it) }
        .onFailure { e -> Log.w("Settings", "Could not read profiles, using defaults", e) }
        .getOrNull()
    }?.takeIf { it.profiles.isNotEmpty() } ?: defaultState()

  val profiles: StateFlow<ProfilesState> =
    store.data.map(::decode).stateIn(scope, SharingStarted.Eagerly, defaultState())

  val settings: StateFlow<Settings> =
    store.data.map { decode(it).active.settings }.stateIn(scope, SharingStarted.Eagerly, Settings())

  val dev: StateFlow<DevSettings> =
    store.data.map { p -> p[devKey]?.let { runCatching { json.decodeFromString(DevSettings.serializer(), it) }.getOrNull() } ?: DevSettings() }
      .stateIn(scope, SharingStarted.Eagerly, DevSettings())

  suspend fun current(): Settings = decode(store.data.first()).active.settings

  private suspend fun editProfiles(block: (ProfilesState) -> ProfilesState) {
    store.edit { prefs ->
      val next = block(decode(prefs))
      prefs[profilesKey] = json.encodeToString(ProfilesState.serializer(), next)
    }
  }

  /** Updates the active profile's settings. Takes effect immediately, also during a ride. */
  suspend fun update(block: (Settings) -> Settings) = editProfiles { st ->
    st.copy(profiles = st.profiles.map { if (it.id == st.active.id) it.copy(settings = block(it.settings)) else it })
  }

  suspend fun updateDev(block: (DevSettings) -> DevSettings) {
    store.edit { prefs ->
      val cur = prefs[devKey]?.let { runCatching { json.decodeFromString(DevSettings.serializer(), it) }.getOrNull() } ?: DevSettings()
      prefs[devKey] = json.encodeToString(DevSettings.serializer(), block(cur))
    }
  }

  suspend fun selectProfile(id: String) = editProfiles { st -> if (st.profiles.any { it.id == id }) st.copy(activeId = id) else st }

  suspend fun createProfile(name: String, copyFrom: String? = null): String {
    val id = UUID.randomUUID().toString()
    editProfiles { st ->
      val base = st.profiles.firstOrNull { it.id == copyFrom }?.settings ?: Settings()
      st.copy(profiles = st.profiles + Profile(id, name.trim(), base), activeId = id)
    }
    return id
  }

  suspend fun renameProfile(id: String, name: String) = editProfiles { st ->
    st.copy(profiles = st.profiles.map { if (it.id == id) it.copy(name = name.trim()) else it })
  }

  suspend fun deleteProfile(id: String) = editProfiles { st ->
    if (st.profiles.size <= 1) st else {
      val rest = st.profiles.filterNot { it.id == id }
      st.copy(profiles = rest, activeId = if (st.activeId == id) rest.first().id else st.activeId)
    }
  }

  suspend fun resetActiveToDefaults() = update { Settings() }

  fun exportJson(ids: Collection<String>? = null): String {
    val st = profiles.value
    val list = if (ids == null) st.profiles else st.profiles.filter { it.id in ids }
    return Json { prettyPrint = true; encodeDefaults = true }.encodeToString(ProfileExport.serializer(), ProfileExport(profiles = list))
  }

  /** Imports profiles as new copies (new ids). Returns how many were imported. */
  suspend fun importJson(text: String): Int {
    val export = json.decodeFromString(ProfileExport.serializer(), text)
    require(export.format == "navigation-buddy-profiles") { "Unknown file format" }
    editProfiles { st ->
      st.copy(profiles = st.profiles + export.profiles.map { it.copy(id = UUID.randomUUID().toString()) })
    }
    return export.profiles.size
  }

  // --- Monthly cost tracking (estimated, USD) ---

  private fun monthKey(ym: YearMonth = YearMonth.now()) = doublePreferencesKey("cost_${ym}")

  suspend fun monthCost(): Double = store.data.first()[monthKey()] ?: 0.0

  suspend fun addCost(usd: Double) {
    if (usd <= 0) return
    store.edit { it[monthKey()] = (it[monthKey()] ?: 0.0) + usd }
  }
}
