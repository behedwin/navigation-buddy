package io.github.behedwin.navigationbuddy.util

import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Logging wrapper. Never pass keys or exact positions here: [redact] strips anything that looks
 * like an API key or a coordinate pair as a second line of defence.
 *
 * Messages also go to an in-memory ring buffer that the debug screen shows and can export.
 */
object Log {
  private const val TAG = "NavBuddy"
  private const val MAX = 600
  private const val MAX_CHARS = 400
  private val whitespace = Regex("""\s+""")

  data class Entry(val timeMs: Long, val level: Char, val tag: String, val message: String)

  private val ring = ConcurrentLinkedDeque<Entry>()

  /** Set to false in JVM unit tests where android.util.Log is not available. */
  @Volatile var useAndroid = true

  // Claude/OpenAI ("sk-…") and ElevenLabs ("sk_…") keys, 32-hex keys (Trafikverket, older Azure),
  // long tokens such as Azure's 84-character keys, and key headers or parameters.
  private val keyPattern = Regex(
    """(sk[-_][A-Za-z0-9_\-]{8,}|[A-Fa-f0-9]{32}|\b[A-Za-z0-9]{40,}\b|Bearer\s+\S+|key=[^&\s]+|(?:x-api-key|xi-api-key|api-key|ocp-apim-subscription-key|authorization):\s*(?:Bearer\s+)?\S+)""",
    RegexOption.IGNORE_CASE,
  )
  private val coordPattern = Regex("""(-?\d{1,3}\.\d{3})\d+""")

  fun redact(s: String): String =
    coordPattern.replace(keyPattern.replace(s, "<redacted>")) { it.groupValues[1] }

  fun d(tag: String, msg: String) = write('D', tag, msg, null)
  fun i(tag: String, msg: String) = write('I', tag, msg, null)
  fun w(tag: String, msg: String, t: Throwable? = null) = write('W', tag, msg, t)
  fun e(tag: String, msg: String, t: Throwable? = null) = write('E', tag, msg, t)

  private fun write(level: Char, tag: String, msg: String, t: Throwable?) {
    val raw = if (t != null) "$msg: ${t.javaClass.simpleName}: ${t.message}" else msg
    // One line per entry: server error pages would otherwise fill the log.
    val text = redact(raw).replace(whitespace, " ").take(MAX_CHARS)
    ring.addLast(Entry(System.currentTimeMillis(), level, tag, text))
    while (ring.size > MAX) ring.pollFirst()
    if (!useAndroid) return
    runCatching {
      val full = "[$tag] $text"
      when (level) {
        'D' -> android.util.Log.d(TAG, full)
        'I' -> android.util.Log.i(TAG, full)
        'W' -> android.util.Log.w(TAG, full)
        else -> android.util.Log.e(TAG, full)
      }
    }
  }

  fun entries(): List<Entry> = ring.toList()

  fun export(): String {
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT)
    return entries().joinToString("\n") { "${fmt.format(java.util.Date(it.timeMs))} ${it.level} ${it.tag}: ${it.message}" }
  }
}

/** Time source that tests can replace. */
fun interface Clock {
  fun nowMs(): Long

  companion object {
    val System = Clock { java.lang.System.currentTimeMillis() }
  }
}
