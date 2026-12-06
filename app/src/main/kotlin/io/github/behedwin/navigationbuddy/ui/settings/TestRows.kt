package io.github.behedwin.navigationbuddy.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.audio.AndroidAudioPlayer
import io.github.behedwin.navigationbuddy.alerts.StatusFacts
import io.github.behedwin.navigationbuddy.alerts.StatusReport
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import io.github.behedwin.navigationbuddy.llm.LlmRequest
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.settings.SecretId
import io.github.behedwin.navigationbuddy.settings.spokenLanguage
import io.github.behedwin.navigationbuddy.speech.SpeechEngine
import io.github.behedwin.navigationbuddy.ui.components.NoteText
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private data class TestResult(val ok: Boolean, val text: String)

/** A button that runs [run] and shows its result or error below it. */
@Composable
private fun TestRow(label: String, run: suspend (Context) -> String) {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var result by remember { mutableStateOf<TestResult?>(null) }
  Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    OutlinedButton(enabled = !busy, onClick = {
      busy = true
      result = null
      scope.launch {
        result = try {
          TestResult(true, run(ctx))
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w("SettingsTest", "Test failed", e)
          TestResult(false, errorText(ctx, e))
        } finally {
          busy = false
        }
      }
    }) { Text(label) }
    if (busy) {
      Spacer(Modifier.width(12.dp))
      CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Accent, strokeWidth = 2.dp)
    }
  }
  result?.let { NoteText(it.text, if (it.ok) Palette.Accent else Palette.Error) }
}

private fun localized(ctx: Context, lang: String): Context =
  ctx.createConfigurationContext(android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })

private fun seconds(ms: Long) = String.format(Locale.getDefault(), "%.1f s", ms / 1000.0)

fun errorText(ctx: Context, e: Exception): String = when (e) {
  is NetError.Unauthorized -> ctx.getString(R.string.test_err_key)
  is NetError.Offline -> ctx.getString(R.string.test_err_offline)
  is NetError.Timeout -> ctx.getString(R.string.test_err_timeout)
  is NetError.RateLimited -> ctx.getString(R.string.test_err_rate)
  is NetError.Server -> ctx.getString(R.string.test_err_other, listOfNotNull("HTTP ${e.code}", e.serviceMessage?.take(160)).joinToString(": "))
  else -> ctx.getString(R.string.test_err_other, e.message?.take(120) ?: e.javaClass.simpleName)
}

/** Speaks a sample sentence with the chosen voice and reports how long it took to get the audio. */
@Composable
fun TestVoiceRow() = TestRow(stringResource(R.string.test_voice)) { ctx ->
  val c = ctx.app.container
  val s = c.settings.settings.value
  val lang = s.spokenLanguage()
  val engine = SpeechEngine(c.speechCacheDir, c.phoneVoice, c::cloudVoice, null)
  val sample = localized(ctx, lang).getString(R.string.test_voice_sample)
  val start = System.currentTimeMillis()
  val clip = engine.clip(sample, lang, s.voice, s.cost)
  val ms = System.currentTimeMillis() - start
  AndroidAudioPlayer(c.context).play(listOf(clip))
  val err = engine.lastError.value
  when {
    err != null -> ctx.getString(R.string.test_voice_fallback, errorText(ctx, err))
    c.cloudVoice() != null -> ctx.getString(R.string.test_voice_cloud, seconds(ms))
    else -> ctx.getString(R.string.test_voice_phone, seconds(ms))
  }
}

/** Says an example status report with the chosen items and voice. */
@Composable
fun TestStatusRow() = TestRow(stringResource(R.string.status_listen)) { ctx ->
  val c = ctx.app.container
  val s = c.settings.settings.value
  val lang = s.spokenLanguage()
  val example = StatusFacts(
    speedKmh = 87.0, roadRef = "E4", roadName = null, headingDeg = 10.0, maxSpeedKmh = 90,
    distanceM = 42_300.0, elapsedMs = 38 * 60_000L, averageKmh = 67.0,
    clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.forLanguageTag(lang)).format(LocalTime.now()),
  )
  val text = StatusReport.compose(example, s.alerts.status.items, c.alertTexts, lang)
  if (text.isBlank()) return@TestRow ""
  val engine = SpeechEngine(c.speechCacheDir, c.phoneVoice, c::cloudVoice, null)
  val clips = SpeechEngine.sentences(text).map { engine.clip(it, lang, s.voice, s.cost) }
  AndroidAudioPlayer(c.context).play(clips)
  text
}

/** Sends one tiny request to Trafikverket with the saved key and reports how long it took. */
@Composable
fun TestTrafikverketRow() = TestRow(stringResource(R.string.test_trafikverket)) { ctx ->
  val c = ctx.app.container
  if (c.secrets.get(SecretId.TRAFIKVERKET).isNullOrBlank()) return@TestRow ctx.getString(R.string.test_trafikverket_no_key)
  val start = System.currentTimeMillis()
  c.trafikverket.test()
  ctx.getString(R.string.test_trafikverket_ok, seconds(System.currentTimeMillis() - start))
}

/** Sends a tiny request to the AI service and reports the answer time and model. */
@Composable
fun TestAiRow() = TestRow(stringResource(R.string.test_ai)) { ctx ->
  val c = ctx.app.container
  val llm = c.llm() ?: return@TestRow ctx.getString(R.string.test_ai_no_key)
  val lang = c.settings.settings.value.spokenLanguage()
  val start = System.currentTimeMillis()
  val r = llm.complete(
    LlmRequest(
      system = "You are a connection test. Answer with one short, friendly sentence.",
      user = if (lang == "sv") "Säg hej på svenska." else "Say hello.",
      maxTokens = 200,
    ),
  )
  val ms = System.currentTimeMillis() - start
  ctx.getString(R.string.test_ai_ok, seconds(ms), r.model, r.text.trim().take(160))
}
