package io.github.behedwin.navigationbuddy.speech

import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.net.await
import io.github.behedwin.navigationbuddy.net.fetch
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.Locale

/** Sends a request and writes the audio body to [out], mapping failures to [NetError]. */
internal suspend fun OkHttpClient.download(request: Request, out: File, tag: String) {
  val response = try {
    newCall(request).await()
  } catch (e: java.io.InterruptedIOException) {
    throw NetError.Timeout(e)
  } catch (e: IOException) {
    throw NetError.Offline(e)
  }
  response.use { r ->
    if (!r.isSuccessful) {
      val body = r.body.string()
      Log.w(tag, "HTTP ${r.code} from ${request.url.host}")
      throw when (r.code) {
        401, 403 -> NetError.Unauthorized(r.code, body)
        429 -> NetError.RateLimited(r.header("retry-after")?.toLongOrNull())
        else -> NetError.Server(r.code, body)
      }
    }
    val type = r.body.contentType()?.toString().orEmpty()
    if (!type.startsWith("audio") && !type.startsWith("application/octet-stream")) throw NetError.BadResponse("Not audio: $type")
    try {
      withContext(Dispatchers.IO) { out.outputStream().use { r.body.byteStream().copyTo(it) } }
    } catch (e: IOException) {
      throw NetError.Offline(e)
    }
  }
}

/** One voice the Azure key can use, from the voices list. */
@Serializable
data class AzureVoice(
  @SerialName("ShortName") val shortName: String,
  @SerialName("LocalName") val localName: String = "",
  @SerialName("DisplayName") val displayName: String = "",
  @SerialName("Gender") val gender: String = "",
  @SerialName("Locale") val locale: String = "",
  @SerialName("VoiceType") val voiceType: String = "",
) {
  val name get() = localName.ifBlank { displayName }.ifBlank { shortName }
}

/**
 * Azure AI Speech: native Swedish neural voices, a plain key and a region or the resource's own
 * address (PLAN 4.6, chosen in phase 5). Text goes in SSML.
 */
class AzureSpeech(
  private val http: OkHttpClient,
  private val key: String,
  /** Voices list URL from the region-or-address setting. */
  private val voicesUrl: (String) -> String = { AzureEndpoint.of(it).voices },
  /** Synthesis URL from the region-or-address setting. */
  private val endpoint: (String) -> String = { AzureEndpoint.of(it).synthesize },
) : SpeechSynthesizer {
  override val id = "azure"
  override val extension = "mp3"
  override val cloud = true

  override suspend fun synthesize(text: String, lang: String, voice: VoiceSettings, out: File) {
    val req = Request.Builder().url(endpoint(voice.region.ifBlank { Defaults.AZURE_REGION }))
      .header("Ocp-Apim-Subscription-Key", key)
      .header("X-Microsoft-OutputFormat", "audio-24khz-48kbitrate-mono-mp3")
      .post(ssml(text, lang, voice).toRequestBody("application/ssml+xml".toMediaType()))
      .build()
    http.download(req, out, TAG)
  }

  /** The voices this key can use, Swedish and English (GB, US) neural voices only. Checks the key too. */
  suspend fun voices(regionOrAddress: String): List<AzureVoice> {
    val req = Request.Builder().url(voicesUrl(regionOrAddress.ifBlank { Defaults.AZURE_REGION }))
      .header("Ocp-Apim-Subscription-Key", key).get().build()
    val text = http.fetch(req, TAG)
    val all = try {
      json.decodeFromString<List<AzureVoice>>(text)
    } catch (e: Exception) {
      throw NetError.BadResponse("Voices list: ${e.javaClass.simpleName}")
    }
    return usable(all)
  }

  companion object {
    private const val TAG = "Azure TTS"
    private val json = Json { ignoreUnknownKeys = true }

    /** Swedish and British/American English neural voices, sorted by locale and name. */
    fun usable(all: List<AzureVoice>): List<AzureVoice> = all
      .filter { v -> v.voiceType.equals("Neural", ignoreCase = true) && v.locale in setOf("sv-SE", "en-GB", "en-US") }
      .sortedWith(compareBy({ it.locale != "sv-SE" }, { it.locale != "en-GB" }, { it.name }))

    fun voiceFor(lang: String, voice: VoiceSettings): String {
      voice.azureVoices[lang]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
      val wanted = voice.voice.trim()
      // A chosen voice is used for its own language only; the other language gets the default.
      if (wanted.isNotEmpty() && wanted.startsWith(if (lang == "sv") "sv-" else "en-", ignoreCase = true)) return wanted
      return if (lang == "sv") Defaults.AZURE_VOICE_SV else Defaults.AZURE_VOICE_EN
    }

    fun ssml(text: String, lang: String, voice: VoiceSettings): String {
      val name = voiceFor(lang, voice)
      val xmlLang = Regex("^[a-z]{2}-[A-Z]{2}").find(name)?.value ?: if (lang == "sv") "sv-SE" else "en-GB"
      val rate = String.format(Locale.ROOT, "%+d%%", Math.round((voice.speechRate - 1f) * 100))
      return "<speak version='1.0' xml:lang='$xmlLang'><voice name='${escape(name)}'>" +
        "<prosody rate='$rate'>${escape(text)}</prosody></voice></speak>"
    }

    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
  }
}

/**
 * ElevenLabs: expressive multilingual voices (not native Swedish), a plain key. The voice id comes
 * from the user's ElevenLabs voice library.
 */
class ElevenLabsSpeech(
  private val http: OkHttpClient,
  private val key: String,
  private val baseUrl: String = "https://api.elevenlabs.io",
) : SpeechSynthesizer {
  override val id = "elevenlabs"
  override val extension = "mp3"
  override val cloud = true

  override suspend fun synthesize(text: String, lang: String, voice: VoiceSettings, out: File) {
    val voiceId = voice.voice.trim().ifEmpty { throw SpeechError("No ElevenLabs voice id set") }
    val body = buildJsonObject {
      put("text", text)
      put("model_id", voice.model.ifBlank { Defaults.ELEVENLABS_MODEL })
      put("language_code", lang)
      put("voice_settings", buildJsonObject { put("speed", voice.speechRate.coerceIn(0.7f, 1.2f)) })
    }
    val req = Request.Builder().url("$baseUrl/v1/text-to-speech/$voiceId?output_format=mp3_44100_128")
      .header("xi-api-key", key)
      .header("Accept", "audio/mpeg")
      .post(body.toString().toRequestBody("application/json".toMediaType()))
      .build()
    http.download(req, out, TAG)
  }

  companion object {
    private const val TAG = "ElevenLabs"
  }
}
