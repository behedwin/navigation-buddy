package io.github.behedwin.navigationbuddy.llm

import io.github.behedwin.navigationbuddy.net.Http
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.settings.Defaults
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.Duration
import java.util.concurrent.TimeUnit

class AnthropicLlmClientTest {
  private lateinit var server: MockWebServer

  @Before fun setUp() { server = MockWebServer().apply { start() } }
  @After fun tearDown() { server.close() }

  private fun client(timeout: Duration = Duration.ofSeconds(5), model: String = "claude-opus-5-5") =
    AnthropicLlmClient("test-key", model, "NavigationBuddy/test", baseUrl = server.url("/").toString().trimEnd('/'), timeout = timeout)

  private fun ok(text: String) = MockResponse.Builder().code(200).addHeader("content-type", "application/json").body(
    """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
       "content":[{"type":"text","text":${Json.encodeToString(text)}}],
       "stop_reason":"end_turn","stop_sequence":null,"usage":{"input_tokens":1200,"output_tokens":300}}""",
  ).build()

  private fun error(code: Int, type: String) = MockResponse.Builder().code(code).addHeader("content-type", "application/json")
    .body("""{"type":"error","error":{"type":"$type","message":"nope"}}""").build()

  @Test fun `successful answer with usage`() = runBlocking {
    server.enqueue(ok("Rättviks kyrka står vid Siljan."))
    val r = client().complete(LlmRequest("system text", "user text", maxTokens = 500))
    assertEquals("Rättviks kyrka står vid Siljan.", r.text)
    assertEquals(1200, r.inputTokens)
    assertEquals(300, r.outputTokens)
    val req = server.takeRequest()
    assertEquals("/v1/messages", req.url.encodedPath)
    assertEquals("Bearer test-key", req.headers["Authorization"])
    val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
    assertEquals("claude-opus-5-5", body["model"]!!.jsonPrimitive.content)
    assertEquals("500", body["max_tokens"]!!.jsonPrimitive.content)
    assertEquals("low", body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
    assertTrue(body["system"].toString().contains("system text"))
    assertEquals("user text", body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content)
  }

  @Test fun `older models get no effort parameter`() = runBlocking {
    server.enqueue(ok("x"))
    client(model = "claude-3-haiku-20240307").complete(LlmRequest("s", "u"))
    val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
    assertTrue(body["output_config"] == null)
  }

  @Test fun `401 is unauthorized`() = runBlocking {
    server.enqueue(error(401, "authentication_error"))
    expect<NetError.Unauthorized> { client().complete(LlmRequest("s", "u")) }
  }

  @Test fun `429 is rate limited, without retry`() = runBlocking {
    server.enqueue(error(429, "rate_limit_error"))
    server.enqueue(ok("should not be fetched"))
    expect<NetError.RateLimited> { client().complete(LlmRequest("s", "u")) }
    assertEquals(1, server.requestCount)
  }

  @Test fun `529 overloaded is a server error`() = runBlocking {
    server.enqueue(error(529, "overloaded_error"))
    expect<NetError.Server> { client().complete(LlmRequest("s", "u")) }
  }

  @Test fun `slow answer times out`() = runBlocking {
    server.enqueue(ok("late").newBuilder().headersDelay(3, TimeUnit.SECONDS).build())
    expect<NetError.Timeout> { client(timeout = Duration.ofMillis(500)).complete(LlmRequest("s", "u")) }
  }

  @Test fun `refusal is not spoken`() = runBlocking {
    server.enqueue(
      MockResponse.Builder().code(200).addHeader("content-type", "application/json").body(
        """{"id":"m","type":"message","role":"assistant","model":"claude-opus-5-5","content":[],
           "stop_reason":"refusal","stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":0}}""",
      ).build(),
    )
    expect<NetError.BadResponse> { client().complete(LlmRequest("s", "u")) }
  }
}

class OpenAiCompatibleClientTest {
  private lateinit var server: MockWebServer

  @Before fun setUp() { server = MockWebServer().apply { start() } }
  @After fun tearDown() { server.close() }

  private fun client() = OpenAiCompatibleClient(Http.client("test", timeoutS = 2), "k", "gpt-test", server.url("/v1").toString())

  @Test fun `chat completion`() = runBlocking {
    server.enqueue(
      MockResponse.Builder().code(200).body(
        """{"choices":[{"message":{"role":"assistant","content":" Hej då. "}}],"usage":{"prompt_tokens":50,"completion_tokens":7}}""",
      ).build(),
    )
    val r = client().complete(LlmRequest("sys", "usr", 300))
    assertEquals("Hej då.", r.text)
    assertEquals(50, r.inputTokens)
    val req = server.takeRequest()
    assertEquals("/v1/chat/completions", req.url.encodedPath)
    assertEquals("Bearer k", req.headers["Authorization"])
    val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
    assertEquals("system", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
  }

  @Test fun `401 and 429`() = runBlocking {
    server.enqueue(MockResponse.Builder().code(401).body("{}").build())
    expect<NetError.Unauthorized> { client().complete(LlmRequest("s", "u")) }
    server.enqueue(MockResponse.Builder().code(429).body("{}").build())
    expect<NetError.RateLimited> { client().complete(LlmRequest("s", "u")) }
  }

  @Test fun `model list`() = runBlocking {
    server.enqueue(MockResponse.Builder().code(200).body("""{"data":[{"id":"b"},{"id":"a"}]}""").build())
    assertEquals(listOf("a", "b"), client().listModels())
  }

  private fun modern() = OpenAiCompatibleClient(Http.client("test", timeoutS = 2), "k", "gpt-test", server.url("/openai/v1/responses").toString(), modern = true)
  private fun answer(text: String = "Hej.") = MockResponse.Builder().code(200).body(
    """{"choices":[{"message":{"role":"assistant","content":"$text"},"finish_reason":"stop"}],"usage":{"prompt_tokens":5,"completion_tokens":2}}""",
  ).build()
  private fun bad(message: String) = MockResponse.Builder().code(400).body("""{"error":{"message":"$message","type":"invalid_request_error"}}""").build()
  private fun body(req: mockwebserver3.RecordedRequest) = Json.parseToJsonElement(req.body!!.utf8()).jsonObject

  @Test fun `pasted operation address is cut back to the base`() {
    assertEquals("https://res.services.ai.azure.com/openai/v1", OpenAiCompatibleClient.normalizeBase("https://res.services.ai.azure.com/openai/v1/responses"))
    assertEquals("https://res.openai.azure.com/openai/v1", OpenAiCompatibleClient.normalizeBase(" https://res.openai.azure.com/openai/v1/chat/completions?api-version=preview "))
    assertEquals("https://api.openai.com/v1", OpenAiCompatibleClient.normalizeBase("https://api.openai.com/v1/"))
    assertEquals("http://localhost:8080/v1", OpenAiCompatibleClient.normalizeBase("http://localhost:8080/v1"))
  }

  @Test fun `azure and openai use the new parameters`() {
    assertTrue(OpenAiCompatibleClient.isAzure("https://res.services.ai.azure.com/openai/v1"))
    assertTrue(OpenAiCompatibleClient.isModern("https://api.openai.com/v1"))
    assertTrue(!OpenAiCompatibleClient.isModern("https://api.mistral.ai/v1"))
  }

  @Test fun `modern request asks for little thinking and leaves room for it`() = runBlocking {
    server.enqueue(answer())
    modern().complete(LlmRequest("s", "u", 300))
    val req = server.takeRequest()
    assertEquals("/openai/v1/chat/completions", req.url.encodedPath)
    val b = body(req)
    assertTrue(b["max_tokens"] == null)
    assertEquals(300 + Defaults.OPENAI_THINKING_HEADROOM_TOKENS, b["max_completion_tokens"]!!.jsonPrimitive.content.toInt())
    assertEquals(Defaults.OPENAI_REASONING_EFFORT, b["reasoning_effort"]!!.jsonPrimitive.content)
  }

  @Test fun `400 about max_tokens switches to the new name`() = runBlocking {
    server.enqueue(bad("Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."))
    server.enqueue(answer())
    val c = client()
    assertEquals("Hej.", c.complete(LlmRequest("s", "u", 300)).text)
    assertTrue(body(server.takeRequest())["max_tokens"] != null)
    assertTrue(body(server.takeRequest())["max_completion_tokens"] != null)
    // Remembered for the next request.
    server.enqueue(answer())
    c.complete(LlmRequest("s", "u", 300))
    assertTrue(body(server.takeRequest())["max_completion_tokens"] != null)
  }

  @Test fun `400 about reasoning_effort drops it`() = runBlocking {
    server.enqueue(bad("Unrecognized request argument supplied: reasoning_effort"))
    server.enqueue(answer())
    modern().complete(LlmRequest("s", "u"))
    assertTrue(body(server.takeRequest())["reasoning_effort"] != null)
    assertTrue(body(server.takeRequest())["reasoning_effort"] == null)
  }

  @Test fun `other 400 is reported with the service's words, without retry`() = runBlocking {
    server.enqueue(bad("The API deployment for this resource does not exist."))
    server.enqueue(answer())
    try {
      modern().complete(LlmRequest("s", "u"))
      fail("expected an error")
    } catch (e: NetError.Server) {
      assertEquals(400, e.code)
      assertEquals("The API deployment for this resource does not exist.", e.serviceMessage)
    }
    assertEquals(1, server.requestCount)
  }

  @Test fun `answer cut off while thinking is an error, not silence`() = runBlocking {
    server.enqueue(
      MockResponse.Builder().code(200).body(
        """{"choices":[{"message":{"role":"assistant","content":""},"finish_reason":"length"}],"usage":{"prompt_tokens":5,"completion_tokens":2300}}""",
      ).build(),
    )
    expect<NetError.BadResponse> { modern().complete(LlmRequest("s", "u")) }
  }
}

internal suspend inline fun <reified T : Throwable> expect(block: suspend () -> Unit) {
  try {
    block()
    fail("expected ${T::class.simpleName}")
  } catch (e: Throwable) {
    if (e !is T) throw AssertionError("expected ${T::class.simpleName}, got $e", e)
  }
}
