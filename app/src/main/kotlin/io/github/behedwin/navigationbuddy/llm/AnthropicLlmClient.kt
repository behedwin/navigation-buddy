package io.github.behedwin.navigationbuddy.llm

import com.anthropic.client.AnthropicClientAsync
import com.anthropic.client.okhttp.AnthropicOkHttpClientAsync
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.RequestTimeoutException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.settings.Defaults
import kotlinx.coroutines.future.await
import java.io.InterruptedIOException
import java.time.Duration
import java.util.concurrent.CompletionException

/** Claude through the official Anthropic Java SDK. */
class AnthropicLlmClient(
  apiKey: String,
  override val model: String,
  userAgent: String,
  baseUrl: String = Defaults.ANTHROPIC_BASE_URL,
  timeout: Duration = Duration.ofSeconds(Defaults.LLM_TIMEOUT_S),
) : LlmClient {
  private val client: AnthropicClientAsync = AnthropicOkHttpClientAsync.builder()
    .apiKey(apiKey)
    .baseUrl(baseUrl)
    .timeout(timeout)
    // One attempt only: a late story is worthless, the next place comes soon anyway.
    .maxRetries(0)
    .putHeader("User-Agent", userAgent)
    .build()

  override suspend fun complete(request: LlmRequest): LlmResult = mapErrors {
    val params = MessageCreateParams.builder()
      .model(model)
      .maxTokens(request.maxTokens.toLong())
      .system(request.system)
      .addUserMessage(request.user)
      .apply {
        // Short spoken texts need little thinking; keeps them fast and cheap.
        if (supportsEffort(model)) outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
      }
      .build()
    val msg = client.messages().create(params).await()
    if (msg.stopReason().orElse(null) == StopReason.REFUSAL) throw NetError.BadResponse("Model declined")
    val text = msg.content().flatMap { b -> b.text().map { listOf(it.text()) }.orElse(emptyList()) }.joinToString("").trim()
    if (text.isEmpty()) throw NetError.BadResponse("Empty answer")
    LlmResult(text, model, msg.usage().inputTokens(), msg.usage().outputTokens())
  }

  override suspend fun listModels(): List<String> = mapErrors {
    client.models().list().await().data().map { it.id() }
  }

  private suspend fun <T> mapErrors(block: suspend () -> T): T = try {
    block()
  } catch (e: CompletionException) {
    throw map(e.cause ?: e)
  } catch (e: NetError) {
    throw e
  } catch (e: kotlinx.coroutines.CancellationException) {
    throw e
  } catch (e: Exception) {
    throw map(e)
  }

  companion object {
    /** Models that take the effort parameter (Claude 4.5 and later). */
    fun supportsEffort(model: String) = Regex("^claude-(opus|sonnet|haiku|fable|mythos)-(5|4-[5-9])").containsMatchIn(model)

    fun map(e: Throwable): NetError = when (e) {
      is NetError -> e
      is UnauthorizedException, is PermissionDeniedException -> NetError.Unauthorized((e as AnthropicServiceException).statusCode(), e.apiMessage().orElse(""))
      is RateLimitException -> NetError.RateLimited(e.headers().values("retry-after").firstOrNull()?.toLongOrNull())
      is RequestTimeoutException -> NetError.Timeout(e)
      is AnthropicServiceException -> NetError.Server(e.statusCode(), e.apiMessage().orElse(""))
      is AnthropicIoException -> if (generateSequence(e as Throwable) { it.cause }.any { it is InterruptedIOException }) NetError.Timeout(e) else NetError.Offline(e)
      is InterruptedIOException -> NetError.Timeout(e)
      is java.io.IOException -> NetError.Offline(e)
      else -> NetError.BadResponse(e.message ?: e.javaClass.simpleName, e)
    }
  }
}
