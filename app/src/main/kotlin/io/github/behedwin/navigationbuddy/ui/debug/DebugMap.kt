package io.github.behedwin.navigationbuddy.ui.debug

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.service.CandidateSnapshot
import io.github.behedwin.navigationbuddy.service.RideState
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import java.util.Locale
import kotlin.math.min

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
 * Vector debug map: road network around us, predicted path, sector, candidates and alerts.
 * North is up; the view is centred on the current position.
 */
@Composable
fun DebugMap(state: RideState) {
  val ctx = LocalContext.current
  DisposableEffect(Unit) {
    ctx.app.container.debugMapVisible = true
    onDispose { ctx.app.container.debugMapVisible = false }
  }
  var radius by remember { mutableFloatStateOf(3000f) }
  val center = state.lastFix?.point
  val look = state.lookahead
  Column {
    Canvas(
      Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(Color(0xFF0A0D11)),
    ) {
      if (center == null) return@Canvas
      val scale = min(size.width, size.height) / 2 / radius
      fun off(p: GeoPoint): Offset {
        val xy = Geo.toLocal(center, p)
        return Offset(size.width / 2 + (xy[0] * scale).toFloat(), size.height / 2 - (xy[1] * scale).toFloat())
      }
      // Road network
      look?.roadSegments?.forEach { seg ->
        drawLine(Color(0xFF3A4350), off(seg[0]), off(seg[1]), strokeWidth = 2f)
      }
      // Sector
      if (look != null && look.sector.size > 2) {
        val path = Path().apply {
          moveTo(off(look.sector[0]).x, off(look.sector[0]).y)
          look.sector.drop(1).forEach { lineTo(off(it).x, off(it).y) }
          close()
        }
        drawPath(path, Palette.Accent.copy(alpha = 0.08f))
        drawPath(path, Palette.Accent.copy(alpha = 0.35f), style = Stroke(width = 2f))
      }
      // Corridor buffer and path
      if (look != null && look.path.size >= 2) {
        val path = Path().apply {
          moveTo(off(look.path[0]).x, off(look.path[0]).y)
          look.path.drop(1).forEach { lineTo(off(it).x, off(it).y) }
        }
        drawPath(path, Palette.Accent.copy(alpha = 0.12f), style = Stroke(width = (look.widthM * 2 * scale).toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, Palette.Accent, style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
      }
      // Candidates and alerts
      (state.candidates + state.alerts).forEach { cand ->
        val o = off(cand.point)
        drawCircle(sourceColor(cand.source), radius = if (cand.status == "spoken") 5f else 9f, center = o)
        if (cand.status == "queued" || cand.status == "ready") drawCircle(Color.White, radius = 12f, center = o, style = Stroke(2f))
      }
      // Us
      drawCircle(Color.White, radius = 10f, center = Offset(size.width / 2, size.height / 2))
      if (!state.headingDeg.isNaN()) {
        val tip = Geo.destination(center, state.headingDeg, (40 / scale).toDouble())
        drawLine(Color.White, Offset(size.width / 2, size.height / 2), off(tip), strokeWidth = 4f)
      }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(String.format(Locale.ROOT, "%.1f km", radius / 1000), fontSize = 12.sp, color = Palette.TextSecondary)
      Spacer(Modifier.width(8.dp))
      Slider(value = radius, onValueChange = { radius = it }, valueRange = 500f..10_000f, modifier = Modifier.weight(1f))
    }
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
