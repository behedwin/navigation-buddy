package io.github.behedwin.navigationbuddy.ui.settings

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.audio.AndroidAudioPlayer
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.VoiceSettings
import io.github.behedwin.navigationbuddy.speech.PhoneVoice
import io.github.behedwin.navigationbuddy.speech.PhoneVoices
import io.github.behedwin.navigationbuddy.ui.components.DropdownRow
import io.github.behedwin.navigationbuddy.ui.components.NoteText
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private const val AUTO = ""

/** A readable name: "Voice lfs · female · on the phone". */
@Composable
private fun voiceLabel(v: PhoneVoice, numbered: Int): String {
  val gender = when (PhoneVoices.gender(v)) {
    Defaults.Gender.FEMALE -> stringResource(R.string.phone_voice_female)
    Defaults.Gender.MALE -> stringResource(R.string.phone_voice_male)
    null -> null
  }
  val where = stringResource(
    when {
      !v.installed -> R.string.phone_voice_not_installed
      v.network -> R.string.phone_voice_network
      else -> R.string.phone_voice_local
    },
  )
  return listOfNotNull(stringResource(R.string.phone_voice_n, numbered, v.code), gender, v.locale.takeIf { !it.startsWith("sv") }, where)
    .joinToString(" · ")
}

/**
 * Picks the phone's voice for [lang] from those the text-to-speech engine has, with a button that
 * plays a sample in the voice shown. [onChange] gets the voice name, or "" for the engine default.
 */
@Composable
fun PhoneVoiceRow(lang: String, voice: VoiceSettings, onChange: (String) -> Unit) {
  val ctx = LocalContext.current
  val c = remember { ctx.app.container }
  var voices by remember { mutableStateOf<List<PhoneVoice>?>(null) }
  var reload by remember { mutableIntStateOf(0) }
  // Voices may have been downloaded in the system settings meanwhile.
  LifecycleResumeEffect(Unit) {
    reload++
    onPauseOrDispose { }
  }
  LaunchedEffect(lang, reload) {
    voices = runCatching { c.phoneVoice.voices(lang) }.onFailure { Log.w("PhoneVoices", "No voice list", it) }.getOrDefault(emptyList())
  }
  val list = voices ?: return
  val chosen = voice.phoneVoices[lang].orEmpty().takeIf { name -> list.any { it.name == name } } ?: AUTO
  // Number the speakers, so the local and network versions of one share a number.
  val numbers = list.map { it.base }.distinct().withIndex().associate { (i, b) -> b to i + 1 }
  val options = listOf(AUTO to stringResource(R.string.phone_voice_auto)) +
    list.map { it.name to voiceLabel(it, numbers.getValue(it.base)) }
  DropdownRow(
    stringResource(if (lang == "sv") R.string.phone_voice_sv else R.string.phone_voice_en), null,
    stringResource(R.string.phone_voice_info), options, chosen,
  ) { onChange(it) }
  if (list.isEmpty()) NoteText(stringResource(R.string.phone_voice_none))
  list.firstOrNull { it.name == chosen }?.let { v ->
    if (!v.installed) NoteText(stringResource(R.string.phone_voice_download_note), Palette.Warning)
  }
  ListenButton(lang, voice.speechRate, chosen.ifBlank { null })
}

@Composable
private fun ListenButton(lang: String, rate: Float, voiceName: String?) {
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
          val sample = localized(ctx, lang).getString(R.string.test_voice_sample)
          val out = File(ctx.cacheDir, "voice-sample-$lang.wav")
          c.phoneVoice.speak(sample, lang, rate, voiceName, out)
          AndroidAudioPlayer(c.context).play(listOf(out))
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w("PhoneVoices", "Sample failed", e)
          error = errorText(ctx, e)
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

/** Opens the engine's screen for downloading voices (or the system text-to-speech settings). */
@Composable
fun DownloadVoicesRow() {
  val ctx = LocalContext.current
  Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.Start) {
    OutlinedButton(onClick = { openVoiceDownloads(ctx) }) {
      Icon(Icons.Outlined.Download, null)
      Spacer(Modifier.width(6.dp))
      Text(stringResource(R.string.phone_voice_get_more))
    }
  }
}

private fun openVoiceDownloads(ctx: Context) {
  val tries = listOf(
    Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
    Intent("com.android.settings.TTS_SETTINGS"),
  )
  for (i in tries) {
    if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
  }
}

private fun localized(ctx: Context, lang: String): Context =
  ctx.createConfigurationContext(android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })
