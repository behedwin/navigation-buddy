package io.github.behedwin.navigationbuddy.speech

import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AzureEndpointTest {
  @Test fun `a region gives the regional speech host`() {
    val e = AzureEndpoint.of(" SwedenCentral ")
    assertEquals("https://swedencentral.tts.speech.microsoft.com/cognitiveservices/v1", e.synthesize)
    assertEquals("https://swedencentral.tts.speech.microsoft.com/cognitiveservices/voices/list", e.voices)
    assertFalse(AzureEndpoint.isAddress("swedencentral"))
    assertEquals("swedencentral", AzureEndpoint.of("").label)
  }

  @Test fun `any address of the resource gives its own speech address`() {
    for (input in listOf(
      "https://my-resource.services.ai.azure.com/api/projects/my-project",
      "https://my-resource.openai.azure.com/openai/v1/",
      "my-resource.cognitiveservices.azure.com",
    )) {
      val e = AzureEndpoint.of(input)
      assertEquals(input, "https://my-resource.cognitiveservices.azure.com/tts/cognitiveservices/v1", e.synthesize)
      assertEquals("https://my-resource.cognitiveservices.azure.com/tts/cognitiveservices/voices/list", e.voices)
      assertTrue(AzureEndpoint.isAddress(input))
    }
    assertEquals("northeurope", AzureEndpoint.of("https://northeurope.tts.speech.microsoft.com/cognitiveservices/v1").label)
  }

  @Test fun `voices are filtered and a chosen voice is used per language`() {
    val all = listOf(
      AzureVoice("en-US-AvaNeural", "Ava", gender = "Female", locale = "en-US", voiceType = "Neural"),
      AzureVoice("sv-SE-MattiasNeural", "Mattias", gender = "Male", locale = "sv-SE", voiceType = "Neural"),
      AzureVoice("de-DE-KatjaNeural", "Katja", locale = "de-DE", voiceType = "Neural"),
      AzureVoice("en-GB-SoniaNeural", "Sonia", locale = "en-GB", voiceType = "Neural"),
      AzureVoice("sv-SE-Old", "Old", locale = "sv-SE", voiceType = "Standard"),
    )
    assertEquals(listOf("sv-SE-MattiasNeural", "en-GB-SoniaNeural", "en-US-AvaNeural"), AzureSpeech.usable(all).map { it.shortName })
    val v = VoiceSettings(azureVoices = mapOf("sv" to "sv-SE-MattiasNeural", "en" to "en-US-AvaNeural"))
    assertEquals("sv-SE-MattiasNeural", AzureSpeech.voiceFor("sv", v))
    assertTrue(AzureSpeech.ssml("Hi", "en", v).contains("xml:lang='en-US'"))
  }
}
