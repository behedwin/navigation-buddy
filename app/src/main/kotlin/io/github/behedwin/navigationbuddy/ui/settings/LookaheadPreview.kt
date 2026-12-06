package io.github.behedwin.navigationbuddy.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.LookaheadMode
import io.github.behedwin.navigationbuddy.settings.RideSettings
import io.github.behedwin.navigationbuddy.ui.map.MapColors
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A made-up road (meters: x to the right, y ahead) used to illustrate the ride settings. */
private fun road(t: Double) = Offset((sin(t / 2_200.0) * 1_800.0).toFloat(), t.toFloat())

/** Example places: (x, y) in meters. Lit when the current settings would consider them. */
private val PLACES = listOf(
  Offset(350f, 900f), Offset(-900f, 700f), Offset(1_700f, 2_100f), Offset(2_900f, 3_300f), Offset(800f, 3_900f),
  Offset(-600f, 5_200f), Offset(-1_700f, 6_400f), Offset(-3_000f, 7_200f), Offset(-2_100f, 8_400f), Offset(1_200f, 9_300f),
)

/**
 * A live drawing of what "Looking ahead", "How far ahead" and "Width" mean: a car on a winding
 * road, the corridor along it and the cone ahead. Example places light up when they are inside.
 */
@Composable
fun LookaheadPreview(r: RideSettings) {
  val length by animateFloatAsState(r.lookaheadMeters.toFloat(), label = "length")
  val width by animateFloatAsState(r.corridorWidthMeters.toFloat(), label = "width")
  Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
    Canvas(Modifier.fillMaxWidth().height(330.dp).clip(RoundedCornerShape(16.dp)).background(MapColors.Ground)) {
      val viewM = 10_500f
      val scale = size.height * 0.88f / viewM
      val origin = Offset(size.width / 2, size.height * 0.94f)
      fun at(m: Offset) = Offset(origin.x + m.x * scale, origin.y - m.y * scale)

      // The whole road, then the corridor along the part that is looked at.
      drawRoad(0.0, viewM.toDouble(), ::at, MapColors.Road, 4f)
      val roadMode = r.lookahead != LookaheadMode.SECTOR
      if (roadMode) {
        drawRoad(0.0, length.toDouble(), ::at, Palette.Accent.copy(alpha = 0.14f), width * 2 * scale)
        drawRoad(0.0, length.toDouble(), ::at, Palette.Accent, 6f)
      }
      // The cone: wide and short in Combined, narrow and long in Sector.
      val cone = when (r.lookahead) {
        LookaheadMode.SECTOR -> Defaults.SECTOR_HALF_ANGLE to maxOf(length.toDouble(), Defaults.SECTOR_DEPTH_M)
        LookaheadMode.COMBINED -> Defaults.NEAR_SECTOR_HALF_ANGLE to Defaults.NEAR_SECTOR_DEPTH_M
        LookaheadMode.ROAD -> null
      }
      cone?.let { (half, depth) ->
        val path = Path().apply {
          moveTo(origin.x, origin.y)
          for (a in -half.toInt()..half.toInt() step 3) {
            val rad = Math.toRadians(a.toDouble())
            lineTo(at(Offset((sin(rad) * depth).toFloat(), (cos(rad) * depth).toFloat())).x, at(Offset((sin(rad) * depth).toFloat(), (cos(rad) * depth).toFloat())).y)
          }
          close()
        }
        drawPath(path, Palette.Accent.copy(alpha = 0.07f))
        drawPath(path, Palette.Accent.copy(alpha = 0.4f), style = Stroke(2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
      }
      // Example places.
      PLACES.forEach { p ->
        val inCorridor = roadMode && p.y <= length + width && distanceToRoad(p, length.toDouble()) <= width
        val inCone = cone?.let { (half, depth) ->
          hypot(p.x, p.y) <= depth && abs(Math.toDegrees(atan2(p.x.toDouble(), p.y.toDouble()))) <= half
        } ?: false
        val lit = inCorridor || inCone
        drawCircle(if (lit) MapColors.Story else MapColors.Told, radius = if (lit) 13f else 8f, center = at(p))
      }
      // The car.
      val arrow = Path().apply {
        moveTo(origin.x, origin.y - 20f)
        lineTo(origin.x + 13f, origin.y + 10f)
        lineTo(origin.x, origin.y + 4f)
        lineTo(origin.x - 13f, origin.y + 10f)
        close()
      }
      drawPath(arrow, Color.White)
    }
    Text(stringResource(R.string.preview_caption), style = MaterialTheme.typography.bodySmall, color = Palette.TextSecondary, modifier = Modifier.padding(top = 6.dp))
  }
}

private fun DrawScope.drawRoad(from: Double, to: Double, at: (Offset) -> Offset, color: Color, strokeWidth: Float) {
  if (to <= from) return
  val path = Path()
  var t = from
  path.moveTo(at(road(t)).x, at(road(t)).y)
  while (t < to) {
    t = minOf(t + 100.0, to)
    path.lineTo(at(road(t)).x, at(road(t)).y)
  }
  drawPath(path, color, style = Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun distanceToRoad(p: Offset, length: Double): Double {
  var best = Double.MAX_VALUE
  var t = 0.0
  while (t <= length) {
    val q = road(t)
    best = minOf(best, hypot((p.x - q.x).toDouble(), (p.y - q.y).toDouble()))
    t += 50.0
  }
  return best
}
