package io.github.behedwin.navigationbuddy.llm

import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.net.fetch
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Any provider with an OpenAI-style `/chat/completions` endpoint (OpenAI, Azure OpenAI / Foundry,
 * Mistral, local servers...). Newer OpenAI and Azure models want `max_completion_tokens` and may
 * think before answering; older or other servers want `max_tokens`. The first guess comes from the
 * host, and a 400 that names one of these parameters switches to the other form once (a fix of the
 * request's shape, not a retry of a failure).
 */
class OpenAiCompatibleClient(
  private val http: OkHttpClient,
  private val apiKey: String,
  override val model: String,
  baseUrl: String,
  /** Treat as OpenAI/Azure (new parameters); null decides from the address. */
  modern: Boolean? = null,
) : LlmClient {
  private val base = normalizeBase(baseUrl)
  private val azure = isAzure(base)
  @Volatile private var completionTokens = modern ?: isModern(base)
  @Volatile private var effort = modern ?: isModern(base)

  override suspend fun complete(request: LlmRequest): LlmResult {
    repeat(2) {
      try {
        return send(request)
      } catch (e: NetError.Server) {
        if (e.code != 400 || !adapt(e.body)) throw e
        Log.i(TAG, "Adjusted request parameters after HTTP 400")
      }
    }
    return send(request)
  }

  /** Changes the request's shape to what the server asked for. False when the error is about something else. */
  private fun adapt(body: String): Boolean {
    val b = body.lowercase()
    return when {
      "reasoning_effort" in b && effort -> { effort = false; true }
      "max_completion_tokens" in b && completionTokens -> { completionTokens = false; true }
      "max_tokens" in b && !completionTokens -> { completionTokens = true; true }
      else -> false
    }
  }

  private suspend fun send(request: LlmRequest): LlmResult {
    val body = buildJsonObject {
      put("model", model)
      // Thinking models count their thinking here too, so leave room for it on top of the answer.
      if (completionTokens) put("max_completion_tokens", request.maxTokens + Defaults.OPENAI_THINKING_HEADROOM_TOKENS)
      else put("max_tokens", request.maxTokens)
      if (effort) put("reasoning_effort", Defaults.OPENAI_REASONING_EFFORT)
      put(
        "messages",
        buildJsonArray {
          add(buildJsonObject { put("role", "system"); put("content", request.system) })
          add(buildJsonObject { put("role", "user"); put("content", request.user) })
        },
      )
    }
    val req = authorized(Request.Builder().url("$base/chat/completions"))
      .post(body.toString().toRequestBody(JSON_TYPE))
      .build()
    val root = parse(http.fetch(req, TAG))
    val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: throw NetError.BadResponse("No choices")
    val text = (choice["message"] as? JsonObject)?.get("content")?.jsonPrimitive?.contentOrNull?.trim()
    if (text.isNullOrEmpty()) {
      val reason = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
      throw NetError.BadResponse(if (reason == "length") "Empty answer: the length limit was used up" else "Empty answer")
    }
    val usage = root["usage"] as? JsonObject
    return LlmResult(
      text = text,
      model = model,
      inputTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.longOrNull ?: 0,
      outputTokens = usage?.get("completion_tokens")?.jsonPrimitive?.longOrNull ?: 0,
    )
  }

  override suspend fun listModels(): List<String> {
    val req = authorized(Request.Builder().url("$base/models")).build()
    return parse(http.fetch(req, TAG))["data"]?.jsonArray?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }?.sorted() ?: emptyList()
  }

  /** Azure documents its own key header; everyone else takes a bearer token. */
  private fun authorized(b: Request.Builder) =
    if (azure) b.header("api-key", apiKey) else b.header("Authorization", "Bearer $apiKey")

  private fun parse(text: String): JsonObject =
    runCatching { JSON.parseToJsonElement(text).jsonObject }.getOrElse { throw NetError.BadResponse("Not JSON", it) }

  companion object {
    private const val TAG = "OpenAI-compatible"
    private val JSON = Json { ignoreUnknownKeys = true }
    private val JSON_TYPE = "application/json".toMediaType()
    private val ENDINGS = listOf("/chat/completions", "/responses", "/completions", "/models")

    /**
     * The API's base address from what the user pasted: Azure and others show the address of one
     * operation ("…/openai/v1/responses"), the client needs the part before it. Pure.
     */
    fun normalizeBase(url: String): String {
      var u = url.trim().substringBefore('?').trimEnd('/')
      for (e in ENDINGS) if (u.endsWith(e, ignoreCase = true)) u = u.dropLast(e.length).trimEnd('/')
      return u
    }

    private fun host(base: String) = base.toHttpUrlOrNull()?.host?.lowercase().orEmpty()

    fun isAzure(base: String) = host(base).endsWith(".azure.com")

    /** OpenAI and Azure: new parameter names, thinking models. */
    fun isModern(base: String) = isAzure(base) || host(base) == "api.openai.com"
  }
}
