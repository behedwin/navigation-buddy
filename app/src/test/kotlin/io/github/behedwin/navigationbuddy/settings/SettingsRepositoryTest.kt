package io.github.behedwin.navigationbuddy.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @After fun tearDown() = scope.cancel()

  /** In memory: file-backed DataStore cannot replace its file on Windows test machines. */
  private class MemoryPrefs : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    private val lock = Mutex()
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
      lock.withLock { transform(state.value).also { state.value = it } }
  }

  private fun repo() = SettingsRepository(MemoryPrefs(), scope)

  /** The repository publishes through a shared flow; wait until it has caught up. */
  private suspend fun SettingsRepository.await(check: (ProfilesState) -> Boolean) = withTimeout(5_000) { profiles.first(check) }

  @Test fun `export holds every profile but never a key`() = runBlocking {
    val r = repo()
    val secrets = MemorySecretStore(mapOf(SecretId.LLM to "sk-ant-secret-123", SecretId.TRAFIKVERKET to "tv-secret-456"))
    r.update { it.copy(voice = it.voice.copy(provider = TtsProvider.AZURE, region = "westeurope")) }
    r.createProfile("Bil", copyFrom = "default")
    r.await { st -> st.profiles.size == 2 && st.profiles.all { it.settings.voice.region == "westeurope" } }
    val json = r.exportJson()
    assertTrue(json.contains("\"Bil\""))
    assertTrue(json.contains("westeurope"))
    SecretId.entries.forEach { id -> secrets.get(id)?.let { assertFalse("key in export", json.contains(it)) } }
    // No field that could hold a key exists in the format at all.
    assertFalse(Regex(""""\w*([Kk]ey|[Ss]ecret|[Tt]oken)"\s*:""").containsMatchIn(json))
  }

  @Test fun `import adds copies with new ids`() = runBlocking {
    val a = repo()
    a.createProfile("Cykel")
    a.update { it.copy(ride = it.ride.copy(includePaths = true)) }
    a.await { st -> st.active.settings.ride.includePaths }
    val json = a.exportJson()

    val b = repo()
    assertEquals(2, b.importJson(json))
    val profiles = b.await { it.profiles.size == 3 }.profiles
    assertEquals(3, profiles.size)
    val cykel = profiles.single { it.name == "Cykel" }
    assertTrue(cykel.settings.ride.includePaths)
    assertNotEquals(a.profiles.value.profiles.single { it.name == "Cykel" }.id, cykel.id)
  }

  @Test(expected = IllegalArgumentException::class)
  fun `a file that is not an export is refused`() {
    runBlocking { repo().importJson("""{"format":"something-else","profiles":[]}""") }
  }
}
