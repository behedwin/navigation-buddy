package io.github.behedwin.navigationbuddy.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Which secret. Stored separately from profiles so that exports never contain keys. */
enum class SecretId { LLM, TTS, TRAFIKVERKET }

interface SecretStore {
  fun get(id: SecretId): String?
  fun set(id: SecretId, value: String?)
  /** Which secrets are present; observable so the UI can update. */
  val present: StateFlow<Set<SecretId>>
}

/**
 * API keys encrypted with an AES-GCM key that lives in the Android Keystore (never leaves the
 * secure hardware on devices that have it). Ciphertext is kept in private SharedPreferences,
 * which are excluded from backups.
 */
class KeyVault(context: Context) : SecretStore {
  private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
  private val alias = "navbuddy_vault_v1"

  override val present = MutableStateFlow(SecretId.entries.filter { prefs.contains(it.name) }.toSet())

  private fun key(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    gen.init(
      KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build(),
    )
    return gen.generateKey()
  }

  override fun get(id: SecretId): String? {
    val stored = prefs.getString(id.name, null) ?: return null
    return runCatching {
      val bytes = Base64.decode(stored, Base64.NO_WRAP)
      val iv = bytes.copyOfRange(0, 12)
      val c = Cipher.getInstance("AES/GCM/NoPadding")
      c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
      String(c.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }.onFailure { Log.w("Vault", "Could not decrypt ${id.name}", it) }.getOrNull()
  }

  override fun set(id: SecretId, value: String?) {
    val v = value?.trim()
    if (v.isNullOrEmpty()) {
      prefs.edit().remove(id.name).apply()
    } else {
      val c = Cipher.getInstance("AES/GCM/NoPadding")
      c.init(Cipher.ENCRYPT_MODE, key())
      val out = c.iv + c.doFinal(v.toByteArray(Charsets.UTF_8))
      prefs.edit().putString(id.name, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }
    present.value = SecretId.entries.filter { prefs.contains(it.name) }.toSet()
  }
}

/** In-memory store for tests. */
class MemorySecretStore(initial: Map<SecretId, String> = emptyMap()) : SecretStore {
  private val map = initial.toMutableMap()
  override val present = MutableStateFlow(map.keys.toSet())
  override fun get(id: SecretId) = map[id]
  override fun set(id: SecretId, value: String?) {
    if (value.isNullOrBlank()) map.remove(id) else map[id] = value.trim()
    present.value = map.keys.toSet()
  }
}
