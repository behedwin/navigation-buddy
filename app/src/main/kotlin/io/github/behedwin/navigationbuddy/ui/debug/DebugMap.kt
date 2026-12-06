package io.github.behedwin.navigationbuddy.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.behedwin.navigationbuddy.service.CandidateSnapshot
import io.github.behedwin.navigationbuddy.service.RideState
import io.github.behedwin.navigationbuddy.ui.map.RideMap
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import java.util.Locale

/** Colours per content source on the debug map. */
fun sourceColor(source: String): Color = when {
  source.startsWith("wiki") -> Color(0xFF7AA2F7)
  source.startsWith("osm") -> Color(0xFF9ECE6A)
  source.startsWith("raa") -> Color(0xFFBB9AF7)
  source.startsWith("trv") -> Palette.Warning
  source.startsWith("smhi") -> Color(0xFF7DCFFF)
  else -> Palette.TextSecondary
}

/**
 * The debug map: the same map as on the home screen (roads, your position, pan and zoom, works
 * without a ride), with the places and alerts coloured by the source they came from.
 */
@Composable
fun DebugMap(state: RideState) {
  Column {
    RideMap(state, Modifier.fillMaxWidth().aspectRatio(1f), colorOf = { sourceColor(it.source) })
    Legend()
  }
}

@Composable
private fun Legend() {
  Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    listOf("wiki" to "Wikipedia", "osm" to "OSM", "raa" to "RAÄ", "trv" to "Trafikverket", "smhi" to "SMHI").forEach { (k, label) ->
      Spacer(Modifier.size(8.dp).clip(CircleShape).background(sourceColor(k)))
      Text(" $label  ", fontSize = 11.sp, color = Palette.TextSecondary)
    }
  }
}

@Composable
fun CandidateList(items: List<CandidateSnapshot>) {
  Column {
    items.take(30).forEach { c ->
      Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(8.dp).clip(CircleShape).background(sourceColor(c.source)))
        Spacer(Modifier.width(8.dp))
        Text(c.title, modifier = Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
        Text(
          String.format(Locale.ROOT, "%s %.1f %s", c.distanceAheadM?.let { "%.1fkm".format(Locale.ROOT, it / 1000) } ?: "–", c.score, c.status),
          fontSize = 11.sp, color = Palette.TextSecondary,
        )
      }
    }
    Spacer(Modifier.height(4.dp))
  }
}
