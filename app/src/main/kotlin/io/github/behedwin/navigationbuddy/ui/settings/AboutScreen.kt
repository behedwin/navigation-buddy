package io.github.behedwin.navigationbuddy.ui.settings

import android.content.Intent
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import io.github.behedwin.navigationbuddy.BuildConfig
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.net.Http
import io.github.behedwin.navigationbuddy.ui.components.NavRow
import io.github.behedwin.navigationbuddy.ui.components.NoteText
import io.github.behedwin.navigationbuddy.ui.components.SettingRow
import io.github.behedwin.navigationbuddy.ui.components.SettingsScaffold
import io.github.behedwin.navigationbuddy.ui.components.section
import io.github.behedwin.navigationbuddy.ui.theme.Palette

private data class Source(val name: Int, val license: Int, val url: String)

private val SOURCES = listOf(
  Source(R.string.source_osm, R.string.source_osm_license, "https://www.openstreetmap.org/copyright"),
  Source(R.string.source_wikipedia, R.string.source_wikipedia_license, "https://creativecommons.org/licenses/by-sa/4.0/"),
  Source(R.string.source_raa, R.string.source_raa_license, "https://www.raa.se/hitta-information/k-samsok/"),
  Source(R.string.source_trafikverket, R.string.source_trafikverket_license, "https://data.trafikverket.se/"),
  Source(R.string.source_smhi, R.string.source_smhi_license, "https://www.smhi.se/data/oppna-data/villkor-for-anvandning"),
)

/** About and sources (PLAN 4.8): data licences, AI notices, the project link and the debug entry. */
@Composable
fun AboutScreen(onBack: () -> Unit, openDebug: () -> Unit) {
  val ctx = LocalContext.current
  fun open(url: String) = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
  SettingsScaffold(stringResource(R.string.about_title), onBack) {
    section(null) {
      SettingRow(stringResource(R.string.app_name), stringResource(R.string.about_version, BuildConfig.VERSION_NAME))
      NoteText(stringResource(R.string.about_text))
    }
    section(R.string.about_sources) {
      SOURCES.forEachIndexed { i, s ->
        if (i > 0) HorizontalDivider(color = Palette.Outline)
        NavRow(stringResource(s.name), stringResource(s.license)) { open(s.url) }
      }
    }
    section(R.string.about_ai) {
      NoteText(stringResource(R.string.about_ai_text))
      NoteText(stringResource(R.string.about_ai_voice))
      NoteText(stringResource(R.string.about_warnings))
    }
    section(null) {
      NavRow(stringResource(R.string.about_source_code), stringResource(R.string.about_license)) { open(Http.PROJECT_URL) }
      HorizontalDivider(color = Palette.Outline)
      val anchor = stringResource(R.string.about_privacy_anchor)
      NavRow(stringResource(R.string.about_privacy), stringResource(R.string.about_privacy_summary)) { open(Http.PROJECT_URL + "#" + anchor) }
      HorizontalDivider(color = Palette.Outline)
      NavRow(stringResource(R.string.debug_title), stringResource(R.string.about_debug_summary), openDebug)
    }
  }
}
