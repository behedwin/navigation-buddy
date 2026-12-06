package io.github.behedwin.navigationbuddy.speech

import io.github.behedwin.navigationbuddy.settings.Defaults
import java.net.URI

/**
 * Where to reach Azure's text to speech, from what the user pasted: a region ("swedencentral") or
 * any address of their resource from the Azure portal or AI Foundry ("https://my-res.services.ai.azure.com/api/projects/x",
 * "https://my-res.cognitiveservices.azure.com/", "https://my-res.openai.azure.com/..."). A resource
 * address is turned into the resource's own Speech address, so the region need not be known. Pure.
 */
data class AzureEndpoint(
  /** POST SSML here for audio. */
  val synthesize: String,
  /** GET the voices the key can use. */
  val voices: String,
  /** What to show: the region or the resource host. */
  val label: String,
) {
  companion object {
    private val REGIONAL = Regex("^([a-z0-9]+)\\.(?:tts\\.speech\\.microsoft\\.com|api\\.cognitive\\.microsoft\\.com|stt\\.speech\\.microsoft\\.com)$")
    private val RESOURCE = Regex("^([a-z0-9][a-z0-9-]*)\\.(?:services\\.ai\\.azure\\.com|cognitiveservices\\.azure\\.com|openai\\.azure\\.com)$")

    fun of(input: String): AzureEndpoint {
      val t = input.trim()
      if (t.contains('.') || t.contains("://")) {
        val host = runCatching { URI(if (t.contains("://")) t else "https://$t").host }.getOrNull()?.lowercase()
        if (host != null) {
          REGIONAL.find(host)?.let { return regional(it.groupValues[1]) }
          RESOURCE.find(host)?.let { return resource(it.groupValues[1]) }
        }
      }
      return regional(t.lowercase().filter { it.isLetterOrDigit() }.ifBlank { Defaults.AZURE_REGION })
    }

    /** True when [input] is a resource address rather than a region. */
    fun isAddress(input: String) = of(input).label.contains('.')

    private fun regional(region: String) = AzureEndpoint(
      "https://$region.tts.speech.microsoft.com/cognitiveservices/v1",
      "https://$region.tts.speech.microsoft.com/cognitiveservices/voices/list",
      region,
    )

    private fun resource(name: String) = AzureEndpoint(
      "https://$name.cognitiveservices.azure.com/tts/cognitiveservices/v1",
      "https://$name.cognitiveservices.azure.com/tts/cognitiveservices/voices/list",
      "$name.cognitiveservices.azure.com",
    )
  }
}
