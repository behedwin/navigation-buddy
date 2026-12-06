package io.github.behedwin.navigationbuddy.ui.map

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.service.CandidateSnapshot
import io.github.behedwin.navigationbuddy.service.CandidateSnapshot.Stage
import io.github.behedwin.navigationbuddy.ui.formatDistance
import io.github.behedwin.navigationbuddy.ui.theme.Palette

/** Readable names of where a place or alert comes from. */
fun sourceNames(source: String): String = source.split('+').map {
  when {
    it.startsWith("wiki") -> "Wikipedia"
    it.startsWith("osm") -> "OpenStreetMap"
    it.startsWith("raa") -> "K-samsök"
    it.startsWith("trafikverket") || it.startsWith("trv") -> "Trafikverket"
    it.startsWith("smhi") -> "SMHI"
    else -> it
  }
}.distinct().joinToString(", ")

/** The card for a point tapped on the map: what it is, and play now, skip or read more. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemCard(item: CandidateSnapshot, onDismiss: () -> Unit, onPlay: () -> Unit, onSkip: () -> Unit) {
  val ctx = LocalContext.current
  ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Palette.SurfaceRaised) {
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(12.dp).clip(CircleShape).background(pointColor(item)))
        Spacer(Modifier.width(10.dp))
        Text(item.title, style = MaterialTheme.typography.titleLarge, color = Palette.TextPrimary)
      }
      Spacer(Modifier.height(6.dp))
      val where = item.distanceAheadM?.let { stringResource(R.string.map_ahead, formatDistance(it)) } ?: stringResource(R.string.map_beside)
      Text(
        listOf(item.label.replaceFirstChar { it.uppercase() }, where).filter { it.isNotBlank() }.joinToString(" · "),
        style = MaterialTheme.typography.bodyLarge, color = Palette.TextPrimary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        stringResource(
          when (item.stage) {
            Stage.TOLD -> R.string.map_stage_told
            Stage.READY -> if (item.alert) R.string.map_stage_alert else R.string.map_stage_ready
            Stage.WRITING -> R.string.map_stage_writing
            Stage.WAITING -> R.string.map_stage_waiting
          },
        ),
        style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary,
      )
      Text(stringResource(R.string.map_source, sourceNames(item.source)), style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary)
      Spacer(Modifier.height(20.dp))
      Button(
        onClick = { onPlay(); onDismiss() }, modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = Palette.Accent, contentColor = Palette.OnAccent),
      ) {
        Icon(Icons.Outlined.PlayArrow, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.map_play_now))
      }
      if (!item.alert && item.stage != Stage.READY) {
        Text(stringResource(R.string.map_play_note), style = MaterialTheme.typography.bodySmall, color = Palette.TextSecondary, modifier = Modifier.padding(top = 4.dp))
      }
      Spacer(Modifier.height(8.dp))
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onSkip(); onDismiss() }, modifier = Modifier.weight(1f)) {
          Icon(Icons.Outlined.Block, null)
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.map_skip))
        }
        val url = item.url
        if (url != null) {
          OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } }, modifier = Modifier.weight(1f)) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.map_open_source))
          }
        }
      }
    }
  }
}
