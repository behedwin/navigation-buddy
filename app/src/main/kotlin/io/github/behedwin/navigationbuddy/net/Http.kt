package io.github.behedwin.navigationbuddy.net

import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Errors from external services, mapped so callers can react without parsing messages. */
sealed class NetError(msg: String, cause: Throwable? = null) : Exception(msg, cause) {
  class Offline(cause: Throwable) : NetError("Network unavailable", cause)
  class Timeout(cause: Throwable) : NetError("Request timed out", cause)
  class Unauthorized(val code: Int, body: String) : NetError("Unauthorized ($code): ${body.take(200)}")
  class RateLimited(val retryAfterS: Long?) : NetError("Rate limited")
  class Server(val code: Int, val body: String) : NetError("HTTP $code: ${body.take(300)}") {
    /** The service's own explanation, when its body has one ("error": {"message": …}). */
    val serviceMessage: String? get() = runCatching {
      val root = Json.parseToJsonElement(body).jsonObject
      val error = root["error"]
      val msg = (error as? JsonObject)?.get("message") ?: error?.takeIf { it is JsonPrimitive } ?: root["message"]
      msg?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
  }
  class BadResponse(msg: String, cause: Throwable? = null) : NetError(msg, cause)
}

object Http {
  const val USER_AGENT_BASE = "NavigationBuddy"
  const val PROJECT_URL = "https://github.com/behedwin/navigation-buddy"

  fun userAgent(version: String) = "$USER_AGENT_BASE/$version (+$PROJECT_URL)"

  fun client(version: String, timeoutS: Long = 20): OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(timeoutS, TimeUnit.SECONDS)
      .writeTimeout(timeoutS, TimeUnit.SECONDS)
      .callTimeout(timeoutS + 5, TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .addInterceptor { chain ->
        val req = chain.request()
        val withUa = if (req.header("User-Agent") == null) req.newBuilder().header("User-Agent", userAgent(version)).build() else req
        chain.proceed(withUa)
      }
      .build()
}

/** Executes a request and returns the body text, mapping failures to [NetError]. */
suspend fun OkHttpClient.fetch(request: Request, tag: String): String {
  val response = try {
    newCall(request).await()
  } catch (e: java.net.SocketTimeoutException) {
    throw NetError.Timeout(e)
  } catch (e: java.io.InterruptedIOException) {
    throw NetError.Timeout(e)
  } catch (e: java.net.UnknownHostException) {
    throw NetError.Offline(e)
  } catch (e: java.net.ConnectException) {
    throw NetError.Offline(e)
  } catch (e: IOException) {
    throw NetError.Offline(e)
  }
  response.use { r ->
    val body = r.body.string()
    if (r.isSuccessful) return body
    Log.w(tag, "HTTP ${r.code} from ${request.url.host}")
    throw when (r.code) {
      401, 403 -> NetError.Unauthorized(r.code, body)
      429 -> NetError.RateLimited(r.header("retry-after")?.toLongOrNull())
      else -> NetError.Server(r.code, body)
    }
  }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
  enqueue(object : Callback {
    override fun onResponse(call: Call, response: Response) = cont.resume(response)
    override fun onFailure(call: Call, e: IOException) {
      if (!cont.isCancelled) cont.resumeWithException(e)
    }
  })
  cont.invokeOnCancellation { runCatching { cancel() } }
}
