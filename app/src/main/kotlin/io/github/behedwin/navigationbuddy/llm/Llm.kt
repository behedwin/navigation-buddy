package io.github.behedwin.navigationbuddy.llm

/** One text completion: a system prompt and a single user message. */
data class LlmRequest(
  val system: String,
  val user: String,
  val maxTokens: Int = 2_000,
)

data class LlmResult(
  val text: String,
  val model: String,
  /** Tokens billed for the request (thinking included in [outputTokens]). */
  val inputTokens: Long,
  val outputTokens: Long,
)

/**
 * A language model provider. Implementations map their failures to
 * [io.github.behedwin.navigationbuddy.net.NetError] and never retry on their own (PLAN 4.3).
 */
interface LlmClient {
  /** Model id used for requests (part of the narration cache key). */
  val model: String

  suspend fun complete(request: LlmRequest): LlmResult

  /** Model ids the provider offers, for the model picker. */
  suspend fun listModels(): List<String>
}
