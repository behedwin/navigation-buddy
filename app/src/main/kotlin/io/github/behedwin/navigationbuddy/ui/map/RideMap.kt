package io.github.behedwin.navigationbuddy.ui.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.location.FusedLocationSource
import io.github.behedwin.navigationbuddy.location.LocationFix
import io.github.behedwin.navigationbuddy.osm.MapLines
import io.github.behedwin.navigationbuddy.osm.TileId
import io.github.behedwin.navigationbuddy.service.CandidateSnapshot
import io.github.behedwin.navigationbuddy.service.CandidateSnapshot.Stage
import io.github.behedwin.navigationbuddy.service.RideState
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

object MapColors {
  val Ground = Color(0xFF0A0D11)
  val Road = Color(0xFF2A313B)
  val MajorRoad = Color(0xFF3F4957)
  val Story = Color(0xFF7AA2F7)
  val Alert = Palette.Warning
  val Told = Color(0xFF55606E)
}

fun pointColor(c: CandidateSnapshot) = when {
  c.stage == Stage.TOLD -> MapColors.Told
  c.alert -> MapColors.Alert
  else -> MapColors.Story
}

/** The roads of one tile, ready to draw. Coordinates are meters around the map's origin. */
private class RoadPaths(val major: Path, val minor: Path)

private fun MapLines.toPaths(): RoadPaths {
  fun path(lines: List<FloatArray>) = Path().apply {
    for (l in lines) {
      moveTo(l[0], l[1])
      var i = 2
      while (i < l.size) { lineTo(l[i], l[i + 1]); i += 2 }
    }
  }
  return RoadPaths(path(major), path(minor))
}

/** Where the map looks: [center] in local meters around [origin], [scale] in pixels per meter. */
private class MapView(val origin: GeoPoint, val center: Offset, val scale: Float, val w: Float, val h: Float) {
  fun screen(x: Float, y: Float) = Offset(w / 2 + (x - center.x) * scale, h / 2 - (y - center.y) * scale)
  fun screen(p: GeoPoint): Offset {
    val l = Geo.toLocal(origin, p)
    return screen(l[0].toFloat(), l[1].toFloat())
  }
  /** The local meters under a point on the screen. */
  fun world(s: Offset) = Offset(center.x + (s.x - w / 2) / scale, center.y - (s.y - h / 2) / scale)
}

private fun scaleFor(w: Float, h: Float, radiusM: Float) = min(w, h) / 2f / radiusM

/**
 * What the app sees, north up: the roads around you, the way ahead with its corridor and cone,
 * and the places and alerts it is considering. Works without a ride too: then it shows where you
 * are and the roads around. Pinch or double-tap to zoom, drag to look around, tap a point to
 * select it. [colorOf] colours the points (the debug screen colours them by source).
 */
@Composable
fun RideMap(
  state: RideState,
  modifier: Modifier = Modifier,
  colorOf: (CandidateSnapshot) -> Color = ::pointColor,
  onSelect: (CandidateSnapshot) -> Unit = {},
) {
  val ctx = LocalContext.current
  val container = remember { ctx.app.container }
  val settings by container.settings.settings.collectAsStateWithLifecycle()
  val includePaths = settings.ride.includePaths
  val hasLocation = remember {
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
      .any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
  }

  // Our own position while no ride runs; the ride's otherwise.
  val ownFix by produceState<LocationFix?>(null, state.running, hasLocation) {
    if (!state.running && hasLocation) FusedLocationSource(ctx, preview = true).fixes().collect { value = it }
  }
  val me = if (state.running) state.lastFix ?: ownFix else ownFix ?: state.lastFix
  val heading = if (state.running) state.headingDeg else me?.bearingDeg ?: Double.NaN

  // A fixed origin for local meters, moved only after a long way so cached roads stay valid.
  var origin by remember { mutableStateOf<GeoPoint?>(null) }
  LaunchedEffect(me?.point) {
    val p = me?.point ?: return@LaunchedEffect
    val o = origin
    if (o == null || Geo.distance(o, p) > 40_000) origin = p
  }
  val meLocal = origin?.let { o -> me?.let { Geo.toLocal(o, it.point) } }?.let { Offset(it[0].toFloat(), it[1].toFloat()) }

  // The view. Read only while drawing and in gestures, so moving the map just redraws it.
  var radius by remember { mutableFloatStateOf(Defaults.MAP_START_RADIUS_M) }
  var follow by remember { mutableStateOf(true) }
  var lookAt by remember { mutableStateOf(Offset.Zero) }
  val meNow = rememberUpdatedState(meLocal)
  fun center(): Offset? = if (follow) meNow.value else lookAt

  // Roads: built once per tile in the background, redrawn with a single transform.
  var roads by remember { mutableStateOf<Map<TileId, RoadPaths>>(emptyMap()) }
  LaunchedEffect(origin, includePaths) {
    val o = origin ?: return@LaunchedEffect
    roads = emptyMap()
    container.osmTiles.version.collect {
      val have = roads
      roads = withContext(Dispatchers.Default) {
        container.osmTiles.loaded().associate { t -> t.tile to (have[t.tile] ?: MapLines.of(t, o, includePaths).toPaths()) }
      }
    }
  }
  // Fetch roads around wherever the map looks, also without a ride (cached on disk after once).
  LaunchedEffect(origin) {
    val o = origin ?: return@LaunchedEffect
    snapshotFlow { center()?.let { floor(it.x / 500f) to floor(it.y / 500f) } }
      .distinctUntilChanged()
      .collect { cell ->
        if (cell == null) return@collect
        val p = Geo.fromLocal(o, cell.first * 500.0 + 250, cell.second * 500.0 + 250)
        container.roadNetwork.request(BBox(p.lat, p.lon, p.lat, p.lon).expand(Defaults.MAP_FETCH_RADIUS_M))
      }
  }

  val tapRadiusPx = with(LocalDensity.current) { 28.dp.toPx() }
  val current by rememberUpdatedState(state)
  val color by rememberUpdatedState(colorOf)
  val select by rememberUpdatedState(onSelect)
  val currentOrigin by rememberUpdatedState(origin)

  Box(
    modifier.clip(RoundedCornerShape(20.dp)).background(MapColors.Ground)
      .pointerInput(Unit) {
        detectTransformGestures { centroid, pan, zoom, _ ->
          val c = center() ?: return@detectTransformGestures
          val w = size.width.toFloat(); val h = size.height.toFloat()
          val newRadius = (radius / zoom).coerceIn(Defaults.MAP_MIN_RADIUS_M, Defaults.MAP_MAX_RADIUS_M)
          if (follow && (zoom != 1f || pan == Offset.Zero)) {
            radius = newRadius // Pinching while following zooms around you.
            return@detectTransformGestures
          }
          // Keep the spot under the fingers under the fingers.
          val o = currentOrigin ?: return@detectTransformGestures
          val under = MapView(o, c, scaleFor(w, h, radius), w, h).world(centroid)
          val s1 = scaleFor(w, h, newRadius)
          val to = centroid + pan
          lookAt = Offset(under.x - (to.x - w / 2) / s1, under.y + (to.y - h / 2) / s1)
          radius = newRadius
          follow = false
        }
      }
      .pointerInput(Unit) {
        detectTapGestures(
          onDoubleTap = { radius = (radius / 2).coerceAtLeast(Defaults.MAP_MIN_RADIUS_M) },
          onTap = { tap ->
            val o = currentOrigin ?: return@detectTapGestures
            val c = center() ?: return@detectTapGestures
            val w = size.width.toFloat(); val h = size.height.toFloat()
            val v = MapView(o, c, scaleFor(w, h, radius), w, h)
            (current.alerts + current.candidates)
              .map { it to v.screen(it.point) }
              .minByOrNull { (_, s) -> hypot(s.x - tap.x, s.y - tap.y) }
              ?.takeIf { (_, s) -> hypot(s.x - tap.x, s.y - tap.y) <= tapRadiusPx }
              ?.let { select(it.first) }
          },
        )
      },
  ) {
    Canvas(Modifier.matchParentSize()) {
      val o = origin ?: return@Canvas
      val c = center() ?: return@Canvas
      val s = scaleFor(size.width, size.height, radius)
      val v = MapView(o, c, s, size.width, size.height)

      withTransform({
        translate(size.width / 2 - c.x * s, size.height / 2 + c.y * s)
        scale(s, -s, Offset.Zero)
      }) {
        val minor = Stroke(width = 2.5f / s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val major = Stroke(width = 4.5f / s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        roads.values.forEach { drawPath(it.minor, MapColors.Road, style = minor) }
        roads.values.forEach { drawPath(it.major, MapColors.MajorRoad, style = major) }
      }

      val look = if (state.running) state.lookahead else null
      if (look != null && look.sector.size > 2) {
        val path = Path().apply {
          v.screen(look.sector[0]).let { moveTo(it.x, it.y) }
          look.sector.drop(1).forEach { p -> v.screen(p).let { lineTo(it.x, it.y) } }
          close()
        }
        drawPath(path, Palette.Accent.copy(alpha = 0.06f))
        drawPath(path, Palette.Accent.copy(alpha = 0.3f), style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))))
      }
      if (look != null && look.path.size >= 2) {
        val path = Path().apply {
          v.screen(look.path[0]).let { moveTo(it.x, it.y) }
          look.path.drop(1).forEach { p -> v.screen(p).let { lineTo(it.x, it.y) } }
        }
        drawPath(path, Palette.Accent.copy(alpha = 0.12f), style = Stroke(width = (look.widthM * 2 * s).toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, Palette.Accent, style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
      }
      if (state.running) {
        (state.candidates + state.alerts).sortedBy { it.alert }.forEach { item ->
          val at = v.screen(item.point)
          val told = item.stage == Stage.TOLD
          drawCircle(color(item), radius = if (told) 7f else 12f, center = at)
          when (item.stage) {
            Stage.READY -> drawCircle(Color.White, radius = 17f, center = at, style = Stroke(3f))
            Stage.WRITING -> drawCircle(Color.White.copy(alpha = 0.6f), radius = 17f, center = at, style = Stroke(3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
            else -> {}
          }
        }
      }

      // You: an arrow the way you travel, or a dot when the direction is unknown.
      val fix = me ?: return@Canvas
      val at = v.screen(fix.point)
      if (!state.running && fix.accuracyM > 0) {
        drawCircle(Color.White.copy(alpha = 0.07f), radius = (fix.accuracyM * s).toFloat().coerceAtLeast(18f), center = at)
      }
      drawCircle(Color.White.copy(alpha = 0.15f), radius = 30f, center = at)
      if (heading.isNaN()) {
        drawCircle(Color.White, radius = 11f, center = at)
        drawCircle(Palette.Accent, radius = 7f, center = at)
      } else {
        rotate(heading.toFloat(), pivot = at) {
          drawPath(
            Path().apply {
              moveTo(at.x, at.y - 22f)
              lineTo(at.x + 15f, at.y + 14f)
              lineTo(at.x, at.y + 6f)
              lineTo(at.x - 15f, at.y + 14f)
              close()
            },
            Color.White,
          )
        }
      }
    }

    // North marker, and the zoom and back-to-me buttons.
    Text(
      "N ↑", Modifier.align(Alignment.TopStart).padding(12.dp),
      style = MaterialTheme.typography.labelMedium, color = Palette.TextSecondary,
    )
    Column(Modifier.align(Alignment.BottomEnd).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (!follow && meLocal != null) {
        MapButton(Icons.Outlined.MyLocation, stringResource(R.string.map_recenter)) { follow = true }
      }
      MapButton(Icons.Outlined.Add, stringResource(R.string.map_zoom_in)) {
        radius = (radius / 2).coerceAtLeast(Defaults.MAP_MIN_RADIUS_M)
      }
      MapButton(Icons.Outlined.Remove, stringResource(R.string.map_zoom_out)) {
        radius = (radius * 2).coerceAtMost(Defaults.MAP_MAX_RADIUS_M)
      }
    }
    if (me == null) {
      Text(
        stringResource(if (hasLocation) R.string.map_waiting else R.string.map_no_permission),
        Modifier.align(Alignment.Center).padding(24.dp),
        style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary,
      )
    }
  }
}

@Composable
private fun MapButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
  IconButton(
    onClick = onClick,
    modifier = Modifier.size(44.dp).clip(CircleShape).background(Palette.SurfaceRaised.copy(alpha = 0.92f))
      .border(1.dp, Palette.Outline, CircleShape),
  ) {
    Icon(icon, contentDescription = label, tint = Palette.TextPrimary)
  }
}

@Composable
fun MapLegend(modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    LegendDot(MapColors.Story, stringResource(R.string.map_legend_story))
    LegendDot(MapColors.Alert, stringResource(R.string.map_legend_alert))
    LegendDot(MapColors.Told, stringResource(R.string.map_legend_told))
    Box(Modifier.size(12.dp).clip(CircleShape).background(Color.Transparent).padding(1.dp)) {
      Canvas(Modifier.matchParentSize()) { drawCircle(Color.White, style = Stroke(3f)) }
    }
    Text(" " + stringResource(R.string.map_legend_ready), style = MaterialTheme.typography.labelMedium, color = Palette.TextSecondary)
  }
}

@Composable
private fun LegendDot(color: Color, label: String) {
  Spacer(Modifier.size(10.dp).clip(CircleShape).background(color))
  Text(" $label   ", style = MaterialTheme.typography.labelMedium, color = Palette.TextSecondary)
}
