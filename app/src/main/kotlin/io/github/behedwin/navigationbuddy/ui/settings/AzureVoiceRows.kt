package io.github.behedwin.navigationbuddy.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.audio.AndroidAudioPlayer
import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.TtsProvider
import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import io.github.behedwin.navigationbuddy.speech.AzureEndpoint
import io.github.behedwin.navigationbuddy.speech.AzureSpeech
import io.github.behedwin.navigationbuddy.speech.AzureVoice
import io.github.behedwin.navigationbuddy.ui.components.DropdownRow
import io.github.behedwin.navigationbuddy.ui.components.NoteText
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** "Sofie" from "sv-SE-SofieNeural". */
fun azureShortLabel(shortName: String): String =
  shortName.split('-').drop(2).joinToString("-").removeSuffix("Neural").ifBlank { shortName }

private fun localized(ctx: Context, lang: String): Context =
  ctx.createConfigurationContext(android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })

/** Plain words for what went wrong with Azure, naming the address that was tried. */
private fun azureError(ctx: Context, e: Exception, where: String): String = when {
  e is NetError.Unauthorized -> ctx.getString(R.string.azure_err_key, where)
  e is NetError.Offline -> ctx.getString(R.string.azure_err_unreachable, where)
  e is NetError.Server && e.code == 404 -> ctx.getString(R.string.azure_err_not_found, where)
  else -> errorText(ctx, e)
}

/**
 * Azure voices: a test that checks the key and the address, says plainly what works, and fills a
 * drop-down per language with the voices the key offers, each with a Listen button.
 */
@Composable
fun AzureVoiceBlock(v: VoiceSettings, hasKey: Boolean, onVoice: (lang: String, shortName: String) -> Unit) {
  val ctx = LocalContext.current
  val c = remember { ctx.app.container }
  val scope = rememberCoroutineScope()
  val res = LocalResources.current
  var voices by remember { mutableStateOf<List<AzureVoice>?>(null) }
  var busy by remember { mutableStateOf(false) }
  var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
  val where = AzureEndpoint.of(v.region).label

  suspend fun check(withSample: Boolean) {
    val azure = c.cloudVoice() as? AzureSpeech ?: run { result = false to res.getString(R.string.azure_no_key); return }
    busy = true
    try {
      val list = azure.voices(v.region)
      voices = list
      val sv = list.count { it.locale == "sv-SE" }
      val en = list.size - sv
      var msg = res.getString(R.string.azure_ok, where, sv, en)
      if (withSample) {
        val start = System.currentTimeMillis()
        val out = File(ctx.cacheDir, "azure-test.mp3")
        azure.synthesize(localized(ctx, "sv").getString(R.string.test_voice_sample), "sv", v, out)
        msg += " " + res.getString(R.string.azure_ok_sample, AzureSpeech.voiceFor("sv", v).let(::azureShortLabel), String.format(Locale.getDefault(), "%.1f s", (System.currentTimeMillis() - start) / 1000.0))
        AndroidAudioPlayer(c.context).play(listOf(out))
      }
      result = true to msg
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w("AzureVoices", "Check failed", e)
      result = false to azureError(ctx, e, where)
    } finally {
      busy = false
    }
  }

  // Fill the lists quietly when the screen opens or the address changes.
  LaunchedEffect(hasKey, v.region) {
    voices = null
    result = null
    if (hasKey) check(withSample = false)
  }

  Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    OutlinedButton(enabled = !busy && hasKey, onClick = { scope.launch { check(withSample = true) } }) {
      Text(stringResource(R.string.azure_test))
    }
    if (busy) {
      Spacer(Modifier.width(12.dp))
      CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Accent, strokeWidth = 2.dp)
    }
  }
  if (!hasKey) NoteText(stringResource(R.string.azure_no_key), Palette.Warning)
  result?.let { (ok, text) -> NoteText(text, if (ok) Palette.Accent else Palette.Error) }

  val list = voices ?: return
  for (lang in listOf("sv", "en")) {
    val mine = list.filter { it.locale.startsWith(lang) }
    if (mine.isEmpty()) continue
    val default = if (lang == "sv") Defaults.AZURE_VOICE_SV else Defaults.AZURE_VOICE_EN
    val chosen = v.azureVoices[lang]?.takeIf { s -> mine.any { it.shortName == s } } ?: ""
    val female = stringResource(R.string.phone_voice_female)
    val male = stringResource(R.string.phone_voice_male)
    fun label(a: AzureVoice) = listOfNotNull(
      a.name,
      when (a.gender.lowercase()) { "female" -> female; "male" -> male; else -> null },
      a.locale.takeIf { lang == "en" },
    ).joinToString(" · ")
    DropdownRow(
      stringResource(if (lang == "sv") R.string.phone_voice_sv else R.string.phone_voice_en), null, null,
      listOf("" to stringResource(R.string.azure_voice_default, azureShortLabel(default))) + mine.map { it.shortName to label(it) },
      chosen,
    ) { onVoice(lang, it) }
    AzureListenButton(lang, v)
  }
}

@Composable
private fun AzureListenButton(lang: String, v: VoiceSettings) {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    OutlinedButton(enabled = !busy, onClick = {
      busy = true
      error = null
      scope.launch {
        try {
          val c = ctx.app.container
          val azure = c.cloudVoice() as? AzureSpeech ?: return@launch
          val out = File(ctx.cacheDir, "azure-sample-$lang.mp3")
          azure.synthesize(localized(ctx, lang).getString(R.string.test_voice_sample), lang, v, out)
          AndroidAudioPlayer(c.context).play(listOf(out))
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w("AzureVoices", "Sample failed", e)
          error = azureError(ctx, e, AzureEndpoint.of(v.region).label)
        } finally {
          busy = false
        }
      }
    }) {
      Icon(Icons.Outlined.PlayArrow, null)
      Spacer(Modifier.width(6.dp))
      Text(stringResource(R.string.phone_voice_listen))
    }
    if (busy) {
      Spacer(Modifier.width(12.dp))
      CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Accent, strokeWidth = 2.dp)
    }
  }
  error?.let { NoteText(it, Palette.Error) }
}

/** One line at the top of the voice settings: which voice is actually used now. */
@Composable
fun VoiceInUse(v: VoiceSettings, hasKey: Boolean) {
  val (text, warn) = when {
    v.provider == TtsProvider.ANDROID -> stringResource(R.string.voice_in_use_phone) to false
    !hasKey -> stringResource(R.string.voice_in_use_no_key, if (v.provider == TtsProvider.AZURE) "Azure" else "ElevenLabs") to true
    v.provider == TtsProvider.AZURE -> stringResource(
      R.string.voice_in_use_azure, azureShortLabel(AzureSpeech.voiceFor("sv", v)), azureShortLabel(AzureSpeech.voiceFor("en", v)),
    ) to false
    else -> stringResource(R.string.voice_in_use_elevenlabs) to false
  }
  NoteText(text, if (warn) Palette.Warning else Palette.TextPrimary)
}
