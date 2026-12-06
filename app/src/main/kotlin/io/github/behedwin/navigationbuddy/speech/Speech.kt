package io.github.behedwin.navigationbuddy.speech

import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.settings.CostSettings
import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Turns text into an audio file. Cloud voices and the phone's own voice implement this. */
interface SpeechSynthesizer {
  /** Short id, part of the cache key ("android", "openai"...). */
  val id: String
  /** File extension of what [synthesize] writes. */
  val extension: String
  val cloud: Boolean

  /** Writes speech for [text] in [lang] ("sv"/"en") to [out]. Throws [NetError] (cloud) or [SpeechError]. */
  suspend fun synthesize(text: String, lang: String, voice: VoiceSettings, out: File)
}

class SpeechError(msg: String) : Exception(msg)

/**
 * Picks a voice per clip (PLAN 4.6): the cloud voice when it is configured and the budget allows,
 * otherwise the phone's voice, which also stands in whenever the cloud fails. Clips are cached as
 * files, so a sentence costs once.
 */
class SpeechEngine(
  private val cacheDir: File,
  private val phone: SpeechSynthesizer,
  private val cloud: () -> SpeechSynthesizer?,
  private val costs: CostTracker?,
) {
  private val mutableLastError = MutableStateFlow<Exception?>(null)
  /** Latest cloud failure, cleared after the next cloud success. */
  val lastError: StateFlow<Exception?> = mutableLastError

  /** True while the last clip came from the phone although a cloud voice is configured. */
  @Volatile var usingFallback = false
    private set

  suspend fun clip(text: String, lang: String, voice: VoiceSettings, cost: CostSettings): File {
    val c = cloud()
    if (c != null && costs?.blockFor(cost, llm = false) == null) {
      try {
        val (file, fresh) = cached(c, text, lang, voice)
        if (fresh) costs?.add(costs.ttsCost(voice, text.length))
        mutableLastError.value = null
        usingFallback = false
        return file
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Cloud voice failed, using the phone's voice", e)
        mutableLastError.value = e
      }
    }
    usingFallback = c != null
    return cached(phone, text, lang, voice).first
  }

  /** Returns the cached file, synthesizing it first if needed (second = newly made). */
  private suspend fun cached(s: SpeechSynthesizer, text: String, lang: String, voice: VoiceSettings): Pair<File, Boolean> {
    val who = if (s.cloud) listOf(voice.voice, voice.model) + listOfNotNull(voice.azureVoices[lang]) else listOf(voice.phoneVoices[lang].orEmpty())
    val name = hash((listOf(s.id) + who + listOf(voice.speechRate, lang, text)).joinToString("|")) + "." + s.extension
    val f = File(cacheDir, name)
    if (f.exists() && f.length() > 0) return f to false
    withContext(Dispatchers.IO) { cacheDir.mkdirs() }
    val tmp = File(cacheDir, "$name.tmp")
    s.synthesize(text, lang, voice, tmp)
    if (!tmp.exists() || tmp.length() == 0L) throw SpeechError("No audio written")
    withContext(Dispatchers.IO) { if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) } }
    return f to true
  }

  /** Keeps the cache under [maxBytes] by deleting the oldest clips. */
  fun trim(maxBytes: Long) {
    val files = cacheDir.listFiles()?.sortedBy { it.lastModified() } ?: return
    var total = files.sumOf { it.length() }
    for (f in files) {
      if (total <= maxBytes) break
      total -= f.length()
      f.delete()
    }
  }

  companion object {
    private const val TAG = "Speech"

    fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    /**
     * Splits a text into sentences, so playback can resume at the sentence that was interrupted.
     * Only before a capital letter, so "ca. 3 km" stays whole.
     */
    fun sentences(text: String): List<String> =
      text.split(Regex("(?<=[.!?])\\s+(?=[\\p{Lu}\"“])")).map { it.trim() }.filter { it.isNotEmpty() }
  }
}
