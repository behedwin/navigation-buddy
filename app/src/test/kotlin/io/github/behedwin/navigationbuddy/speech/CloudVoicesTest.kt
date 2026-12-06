package io.github.behedwin.navigationbuddy.speech

import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.net.Http
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.settings.CostSettings
import io.github.behedwin.navigationbuddy.settings.TtsProvider
import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import io.github.behedwin.navigationbuddy.util.Clock
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CloudVoicesTest {
  @get:Rule val tmp = TemporaryFolder()
  private lateinit var server: MockWebServer
  private val http = Http.client("test", timeoutS = 5)
  private val audio = byteArrayOf(0x49, 0x44, 0x33, 1, 2, 3)

  @Before fun setUp() { server = MockWebServer().apply { start() } }
  @After fun tearDown() { server.close() }

  private fun mp3() = MockResponse.Builder().code(200).addHeader("content-type", "audio/mpeg").body(Buffer().write(audio)).build()
  private fun azure() = AzureSpeech(http, "azure-key") { region -> server.url("/$region/tts").toString() }
  private fun eleven() = ElevenLabsSpeech(http, "xi-key", server.url("/").toString().trimEnd('/'))

  @Test fun `azure sends ssml with voice, rate and escaped text`() = runBlocking {
    server.enqueue(mp3())
    val out = tmp.newFile("a.mp3")
    azure().synthesize("Kyrkan & <tornet> är \"gammalt\".", "sv", VoiceSettings(TtsProvider.AZURE, speechRate = 1.1f), out)
    assertArrayEquals(audio, out.readBytes())
    val req = server.takeRequest()
    assertEquals("/swedencentral/tts", req.url.encodedPath)
    assertEquals("azure-key", req.headers["Ocp-Apim-Subscription-Key"])
    assertEquals("audio-24khz-48kbitrate-mono-mp3", req.headers["X-Microsoft-OutputFormat"])
    assertTrue(req.headers["User-Agent"]!!.startsWith("NavigationBuddy"))
    val body = req.body!!.utf8()
    assertTrue(body, body.contains("xml:lang='sv-SE'"))
    assertTrue(body, body.contains("name='sv-SE-SofieNeural'"))
    assertTrue(body, body.contains("rate='+10%'"))
    assertTrue(body, body.contains("Kyrkan &amp; &lt;tornet&gt; är &quot;gammalt&quot;."))
  }

  @Test fun `azure voice follows the language`() {
    val v = VoiceSettings(TtsProvider.AZURE, voice = "sv-SE-MattiasNeural")
    assertEquals("sv-SE-MattiasNeural", AzureSpeech.voiceFor("sv", v))
    assertEquals("en-GB-SoniaNeural", AzureSpeech.voiceFor("en", v))
    assertTrue(AzureSpeech.ssml("x", "en", VoiceSettings(speechRate = 0.8f)).contains("rate='-20%'"))
  }

  @Test fun `azure errors map to net errors`() = runBlocking {
    server.enqueue(MockResponse.Builder().code(401).body("bad key").build())
    server.enqueue(MockResponse.Builder().code(429).addHeader("retry-after", "7").build())
    server.enqueue(MockResponse.Builder().code(200).addHeader("content-type", "text/html").body("<html>").build())
    val out = File(tmp.root, "e.mp3")
    try { azure().synthesize("x", "sv", VoiceSettings(), out); fail() } catch (e: NetError.Unauthorized) { assertEquals(401, e.code) }
    try { azure().synthesize("x", "sv", VoiceSettings(), out); fail() } catch (e: NetError.RateLimited) { assertEquals(7L, e.retryAfterS) }
    try { azure().synthesize("x", "sv", VoiceSettings(), out); fail() } catch (_: NetError.BadResponse) {}
  }

  @Test fun `elevenlabs sends json with voice id, model and language`() = runBlocking {
    server.enqueue(mp3())
    val out = tmp.newFile("e.mp3")
    eleven().synthesize("Hej.", "sv", VoiceSettings(TtsProvider.ELEVENLABS, voice = "voice123", speechRate = 1.5f), out)
    assertArrayEquals(audio, out.readBytes())
    val req = server.takeRequest()
    assertEquals("/v1/text-to-speech/voice123", req.url.encodedPath)
    assertEquals("mp3_44100_128", req.url.queryParameter("output_format"))
    assertEquals("xi-key", req.headers["xi-api-key"])
    val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
    assertEquals("Hej.", body["text"]!!.jsonPrimitive.content)
    assertEquals("eleven_flash_v2_5", body["model_id"]!!.jsonPrimitive.content)
    assertEquals("sv", body["language_code"]!!.jsonPrimitive.content)
    assertEquals("1.2", body["voice_settings"]!!.jsonObject["speed"]!!.jsonPrimitive.content)
  }

  @Test fun `elevenlabs needs a voice id`() = runBlocking {
    try { eleven().synthesize("x", "sv", VoiceSettings(TtsProvider.ELEVENLABS), File(tmp.root, "x.mp3")); fail() } catch (_: SpeechError) {}
  }

  /** Writes the text as bytes; can be told to fail. */
  private class FakeVoice(override val id: String, override val cloud: Boolean) : SpeechSynthesizer {
    override val extension = "mp3"
    var fail = false
    var calls = 0
    override suspend fun synthesize(text: String, lang: String, voice: VoiceSettings, out: File) {
      calls++
      if (fail) throw NetError.Server(500, "down")
      out.writeText("$id:$text")
    }
  }

  @Test fun `engine caches, charges once and falls back to the phone`() = runBlocking {
    val phone = FakeVoice("phone", false)
    val cloud = FakeVoice("cloud", true)
    var spent = 0.0
    val costs = CostTracker(Clock { 0 }, 0.0) { spent = it }
    val engine = SpeechEngine(tmp.newFolder("speech"), phone, { cloud }, costs)
    val voice = VoiceSettings(TtsProvider.AZURE, pricePerMChars = 1_000_000.0)
    val free = CostSettings(limitPerRide = 0.0, limitPerMonth = 0.0)
    assertEquals("cloud:Hej.", engine.clip("Hej.", "sv", voice, free).readText())
    assertEquals("cloud:Hej.", engine.clip("Hej.", "sv", voice, free).readText())
    assertEquals(1, cloud.calls)
    assertEquals(4.0, costs.rideUsd, 1e-9) // 4 characters, once
    cloud.fail = true
    assertEquals("phone:Nej.", engine.clip("Nej.", "sv", voice, free).readText())
    assertTrue(engine.usingFallback)
    assertTrue(engine.lastError.value is NetError.Server)
    // Over the ride limit: straight to the phone.
    cloud.fail = false
    assertEquals("phone:Tre.", engine.clip("Tre.", "sv", voice, CostSettings(limitPerRide = 1.0, limitPerMonth = 0.0)).readText())
    assertEquals(2, cloud.calls)
  }
}
