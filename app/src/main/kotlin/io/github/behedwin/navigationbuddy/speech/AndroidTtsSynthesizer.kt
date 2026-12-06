package io.github.behedwin.navigationbuddy.speech

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The phone's own text-to-speech engine, written to WAV files. Free, offline, always the fallback. */
class AndroidTtsSynthesizer(private val context: Context) : SpeechSynthesizer {
  override val id = "android"
  override val extension = "wav"
  override val cloud = false

  private val mutex = Mutex()
  private var tts: TextToSpeech? = null
  private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
  private val seq = AtomicInteger()

  private suspend fun engine(): TextToSpeech {
    tts?.let { return it }
    val ready = CompletableDeferred<Int>()
    val t = TextToSpeech(context.applicationContext) { status -> ready.complete(status) }
    val status = withTimeoutOrNull(10_000) { ready.await() } ?: throw SpeechError("Text-to-speech engine did not start")
    if (status != TextToSpeech.SUCCESS) {
      t.shutdown()
      throw SpeechError("Text-to-speech engine unavailable")
    }
    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
      override fun onStart(utteranceId: String) = Unit
      override fun onDone(utteranceId: String) { pending.remove(utteranceId)?.complete(Unit) }
      @Deprecated("Deprecated in Java")
      override fun onError(utteranceId: String) { pending.remove(utteranceId)?.completeExceptionally(SpeechError("TTS error")) }
      override fun onError(utteranceId: String, errorCode: Int) { pending.remove(utteranceId)?.completeExceptionally(SpeechError("TTS error $errorCode")) }
    })
    tts = t
    return t
  }

  override suspend fun synthesize(text: String, lang: String, voice: VoiceSettings, out: File) =
    speak(text, lang, voice.speechRate, voice.phoneVoices[lang], out)

  /**
   * Writes [text] with the voice called [voiceName] (or the engine's default for [lang]). A
   * network voice that fails, e.g. offline, is retried with its local twin, then the default.
   */
  suspend fun speak(text: String, lang: String, rate: Float, voiceName: String?, out: File) = mutex.withLock {
    val t = engine()
    val attempts = PhoneVoices.attempts(voiceName, listVoices(t)).map { v -> t.voices?.firstOrNull { it.name == v.name } }
    for (v in attempts.filterNotNull()) {
      try {
        useDefault(t, lang)
        if (t.setVoice(v) != TextToSpeech.SUCCESS) continue
        return@withLock write(t, text, rate, out)
      } catch (e: SpeechError) {
        Log.w(TAG, "Voice ${v.name} failed: ${e.message}")
      }
    }
    useDefault(t, lang)
    write(t, text, rate, out)
  }

  private fun useDefault(t: TextToSpeech, lang: String) {
    val locale = if (lang == "sv") Locale.forLanguageTag("sv-SE") else Locale.UK
    val res = t.setLanguage(locale)
    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
      Log.w(TAG, "No phone voice for $locale (result $res)")
    }
  }

  private suspend fun write(t: TextToSpeech, text: String, rate: Float, out: File) {
    t.setSpeechRate(rate)
    val id = "u${seq.incrementAndGet()}"
    val done = CompletableDeferred<Unit>()
    pending[id] = done
    if (t.synthesizeToFile(text, Bundle(), out, id) != TextToSpeech.SUCCESS) {
      pending.remove(id)
      throw SpeechError("synthesizeToFile refused")
    }
    withTimeoutOrNull(30_000) { done.await() } ?: run { pending.remove(id); throw SpeechError("Text-to-speech timed out") }
  }

  /** The phone's voices for [lang] ("sv"/"en"), best candidates first. */
  suspend fun voices(lang: String): List<PhoneVoice> = mutex.withLock { PhoneVoices.forLanguage(listVoices(engine()), lang) }

  private fun listVoices(t: TextToSpeech): List<PhoneVoice> = runCatching { t.voices.orEmpty() }.getOrDefault(emptySet()).map {
    PhoneVoice(
      name = it.name,
      locale = it.locale.toLanguageTag(),
      quality = it.quality,
      network = it.isNetworkConnectionRequired,
      installed = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty(),
    )
  }

  /** True if the phone has a voice for [lang]. */
  suspend fun hasVoice(lang: String): Boolean = mutex.withLock {
    val r = engine().isLanguageAvailable(if (lang == "sv") Locale.forLanguageTag("sv-SE") else Locale.UK)
    r >= TextToSpeech.LANG_AVAILABLE
  }

  fun shutdown() {
    tts?.shutdown()
    tts = null
  }

  companion object {
    private const val TAG = "AndroidTts"
  }
}
