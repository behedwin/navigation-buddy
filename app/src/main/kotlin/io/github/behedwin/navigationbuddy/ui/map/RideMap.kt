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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.geo.BBox
import io.github.behedwin.navigationbuddy.geo.BaseMap
import io.github.behedwin.navigationbuddy.geo.MapProjection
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
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object MapColors {
  val Ground = Color(0xFF0A0D11)
  val Sea = Color(0xFF0D1B2A)
  val Coast = Color(0xFF243040)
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

/** The roads of one tile, ready to draw. Coordinates are map meters around the map's origin. */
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

/** The overview map's land and lakes, ready to draw around one origin. */
private class BasePaths(val land: Path, val lakes: Path)

private fun BaseMap.toPaths(origin: GeoPoint): BasePaths {
  val proj = MapProjection.Projector(origin)
  fun path(rings: List<DoubleArray>) = Path().apply {
    for (r in rings) {
      if (r.size < 6) continue
      moveTo(proj.x(r[0]).toFloat(), proj.y(r[1]).toFloat())
      var i = 2
      while (i + 1 < r.size) { lineTo(proj.x(r[i]).toFloat(), proj.y(r[i + 1]).toFloat()); i += 2 }
      close()
    }
  }
  return BasePaths(path(land), path(lakes))
}

/** Where the map looks: [center] in map meters around [origin], [scale] in pixels per meter. */
private class MapView(val origin: GeoPoint, val center: Offset, val scale: Float, val w: Float, val h: Float) {
  fun screen(x: Float, y: Float) = Offset(w / 2 + (x - center.x) * scale, h / 2 - (y - center.y) * scale)
  fun screen(p: GeoPoint): Offset {
    val l = MapProjection.toLocal(origin, p)
    return screen(l[0].toFloat(), l[1].toFloat())
  }
  /** The map meters under a point on the screen. */
  fun world(s: Offset) = Offset(center.x + (s.x - w / 2) / scale, center.y - (s.y - h / 2) / scale)
  /** The road tiles this view shows, nearest the centre first. */
  fun tiles(): List<TileId> {
    val corners = listOf(Offset(0f, 0f), Offset(w, 0f), Offset(0f, h), Offset(w, h))
      .map { world(it).let { m -> MapProjection.fromLocal(origin, m.x.toDouble(), m.y.toDouble()) } }
    val mid = MapProjection.fromLocal(origin, center.x.toDouble(), center.y.toDouble())
    return TileId.covering(BBox.of(corners)).sortedBy { Geo.distance(mid, it.bbox.center) }
  }
}

private fun scaleFor(w: Float, h: Float, radiusM: Float) = min(w, h) / 2f / radiusM

/**
 * What the app sees, north up: the roads around you, the way ahead with its corridor and cone,
 * and the places and alerts it is considering. Works without a ride too: then it shows where you
 * are and the roads around. Pinch or double-tap to zoom, drag to look around, tap a point to
 * select it. Zoomed far out it shows the built-in overview map (coasts, lakes, towns); zoomed in,
 * it loads the roads of whatever it shows. [colorOf] colours the points (the debug screen colours
 * them by source).
 */
@OptIn(FlowPreview::class)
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
  val mePoint = rememberUpdatedState(me?.point)

  // The view. Until there is a position it shows all of Sweden, ready to look around; the first
  // position zooms in on you unless you have started looking around by then.
  // Read only while drawing and in gestures, so moving the map just redraws it.
  val start = me?.point
  var origin by remember { mutableStateOf<GeoPoint?>(start ?: GeoPoint(Defaults.MAP_OVERVIEW_LAT, Defaults.MAP_OVERVIEW_LON)) }
  var radius by remember { mutableFloatStateOf(if (start != null) Defaults.MAP_START_RADIUS_M else Defaults.MAP_OVERVIEW_RADIUS_M) }
  var follow by remember { mutableStateOf(hasLocation) }
  var foundMe by remember { mutableStateOf(start != null) }
  var lookAt by remember { mutableStateOf(Offset.Zero) }
  var viewSize by remember { mutableStateOf(IntSize.Zero) }
  fun center(): Offset? {
    if (!follow) return lookAt
    val o = origin ?: return null
    val p = mePoint.value ?: return lookAt // No position yet: stay on the overview.
    return MapProjection.toLocal(o, p).let { Offset(it[0].toFloat(), it[1].toFloat()) }
  }
  fun view(w: Float, h: Float): MapView? {
    val o = origin ?: return null
    val c = center() ?: return null
    return MapView(o, c, scaleFor(w, h, radius), w, h)
  }

  // A fixed origin for map meters, moved only when the view gets far from it (you travel, or
  // you look at another part of the country and zoom in), so cached roads stay valid.
  LaunchedEffect(me != null) {
    if (me != null && !foundMe) {
      foundMe = true
      if (follow) radius = Defaults.MAP_START_RADIUS_M
    }
  }
  LaunchedEffect(Unit) {
    snapshotFlow { Triple(origin, center(), radius) }.collect { (o, c, r) ->
      if (o == null || c == null) return@collect
      if (hypot(c.x.toDouble(), c.y.toDouble()) > max(Defaults.MAP_REORIGIN_M, r * 4.0)) {
        val to = MapProjection.fromLocal(o, c.x.toDouble(), c.y.toDouble())
        if (!follow) lookAt = Offset.Zero // The new origin is exactly where the map looks.
        origin = to
      }
    }
  }

  // The overview map, projected once per origin.
  val base by produceState<BasePaths?>(null, origin) {
    val o = origin ?: return@produceState
    value = withContext(Dispatchers.Default) { container.baseMap.toPaths(o) }
  }

  // Roads: built once per tile in the background, redrawn with a single transform. The map's
  // own tiles, plus any the ride has loaded.
  var roads by remember { mutableStateOf<Map<TileId, RoadPaths>>(emptyMap()) }
  LaunchedEffect(origin, includePaths) {
    val o = origin ?: return@LaunchedEffect
    roads = emptyMap()
    combine(container.mapTiles.version, container.osmTiles.version) { a, b -> a to b }.collect {
      val have = roads
      roads = withContext(Dispatchers.Default) {
        val out = HashMap<TileId, RoadPaths>()
        for (l in container.mapTiles.loaded()) out[l.tile] = have[l.tile] ?: MapLines.of(l, o, includePaths).toPaths()
        for (t in container.osmTiles.loaded()) {
          if (t.tile !in out) out[t.tile] = have[t.tile] ?: MapLines.of(t, o, includePaths).toPaths()
        }
        out
      }
    }
  }
  // Load the roads of whatever the map shows once it stops moving, also without a ride (cached
  // on disk after once), nearest the centre first. Tiles the map has moved away from are no
  // longer fetched, and tiles that failed (busy servers) are tried again while still in view.
  // Zoomed far out it would be too many: the overview map stands in.
  var missing by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    snapshotFlow {
      val sz = viewSize
      if (sz.width == 0 || sz.height == 0 || radius > Defaults.MAP_LOAD_MAX_RADIUS_M) null
      else view(sz.width.toFloat(), sz.height.toFloat())?.tiles()?.take(Defaults.MAP_LOAD_MAX_TILES)
    }
      .distinctUntilChanged()
      .debounce(Defaults.MAP_LOAD_DELAY_MS)
      .collectLatest { tiles ->
        while (true) {
          container.mapTiles.focus(tiles ?: emptyList())
          missing = tiles != null && tiles.any { !container.mapTiles.has(it) }
          if (!missing) break
          delay(Defaults.MAP_LOAD_RETRY_MS)
        }
      }
  }
  val loading by container.mapTiles.busy.collectAsStateWithLifecycle()
  val overviewMode = radius > Defaults.MAP_LOAD_MAX_RADIUS_M

  val tapRadiusPx = with(LocalDensity.current) { 28.dp.toPx() }
  val labelGapPx = with(LocalDensity.current) { 6.dp.toPx() }
  val current by rememberUpdatedState(state)
  val color by rememberUpdatedState(colorOf)
  val select by rememberUpdatedState(onSelect)
  val measurer = rememberTextMeasurer()
  val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Palette.TextSecondary)
  val labels = remember(labelStyle) {
    container.baseMap.places.map { it to measurer.measure(it.name, labelStyle) }
  }

  /** Zooms to [newRadius] while keeping the spot under [from] under [to] (the fingers). */
  fun lookAtKeeping(w: Float, h: Float, from: Offset, to: Offset, newRadius: Float) {
    val v = view(w, h) ?: return
    val under = v.world(from)
    val s1 = scaleFor(w, h, newRadius)
    lookAt = Offset(under.x - (to.x - w / 2) / s1, under.y + (to.y - h / 2) / s1)
    radius = newRadius
    follow = false
  }

  Box(
    modifier.clip(RoundedCornerShape(20.dp)).background(MapColors.Ground)
      .onSizeChanged { viewSize = it }
      .pointerInput(Unit) {
        detectTransformGestures { centroid, pan, zoom, _ ->
          val newRadius = (radius / zoom).coerceIn(Defaults.MAP_MIN_RADIUS_M, Defaults.MAP_MAX_RADIUS_M)
          if (follow && (zoom != 1f || pan == Offset.Zero)) {
            radius = newRadius // Pinching while following zooms around you.
            return@detectTransformGestures
          }
          lookAtKeeping(size.width.toFloat(), size.height.toFloat(), centroid, centroid + pan, newRadius)
        }
      }
      .pointerInput(Unit) {
        detectTapGestures(
          onDoubleTap = { at ->
            val newRadius = (radius / 2).coerceAtLeast(Defaults.MAP_MIN_RADIUS_M)
            // Following: zoom in around you. Looking around: zoom in on the spot tapped.
            if (follow) radius = newRadius else lookAtKeeping(size.width.toFloat(), size.height.toFloat(), at, at, newRadius)
          },
          onTap = { tap ->
            val v = view(size.width.toFloat(), size.height.toFloat()) ?: return@detectTapGestures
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
      val v = view(size.width, size.height) ?: return@Canvas
      val c = v.center
      val s = v.scale

      withTransform({
        translate(size.width / 2 - c.x * s, size.height / 2 + c.y * s)
        scale(s, -s, Offset.Zero)
      }) {
        // Roads, or the overview map's coasts and lakes, never both: those coasts are too coarse
        // to lie under real roads. Between the two zoom levels one fades into the other.
        val coast = ((radius - Defaults.MAP_COAST_FADE_START_M) / (Defaults.MAP_COAST_FADE_END_M - Defaults.MAP_COAST_FADE_START_M)).coerceIn(0f, 1f)
        if (coast > 0f) base?.let {
          drawRect(MapColors.Sea, topLeft = Offset(c.x - size.width / s, c.y - size.height / s), size = Size(2 * size.width / s, 2 * size.height / s), alpha = coast)
          drawPath(it.land, MapColors.Ground, alpha = coast)
          drawPath(it.lakes, MapColors.Sea, alpha = coast)
          drawPath(it.land, MapColors.Coast, alpha = coast, style = Stroke(width = 1.5f / s, join = StrokeJoin.Round))
          drawPath(it.lakes, MapColors.Coast, alpha = coast, style = Stroke(width = 1f / s, join = StrokeJoin.Round))
        }
        if (coast < 1f) {
          val minor = Stroke(width = 2.5f / s, cap = StrokeCap.Round, join = StrokeJoin.Round)
          val major = Stroke(width = 4.5f / s, cap = StrokeCap.Round, join = StrokeJoin.Round)
          roads.values.forEach { drawPath(it.minor, MapColors.Road, alpha = 1f - coast, style = minor) }
          roads.values.forEach { drawPath(it.major, MapColors.MajorRoad, alpha = 1f - coast, style = major) }
        }
      }

      // Towns, largest first, skipping any that would cover one already drawn.
      val taken = ArrayList<Rect>()
      if (overviewMode) for ((place, text) in labels) {
        val at = v.screen(place.point)
        if (at.x < -200 || at.y < -50 || at.x > size.width + 200 || at.y > size.height + 50) continue
        val box = Rect(
          at.x - text.size.width / 2f, at.y - text.size.height - 4f,
          at.x + text.size.width / 2f, at.y + 4f,
        )
        if (taken.any { it.inflate(labelGapPx).overlaps(box) }) continue
        taken.add(box)
        drawCircle(Palette.TextSecondary, radius = 3.5f, center = at)
        drawText(text, topLeft = Offset(box.left, box.top))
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

    // North marker, what the map is doing, and the zoom and back-to-me buttons.
    Text(
      "N ↑", Modifier.align(Alignment.TopStart).padding(12.dp),
      style = MaterialTheme.typography.labelMedium, color = Palette.TextSecondary,
    )
    val note = when {
      overviewMode -> R.string.map_zoom_to_load
      loading -> R.string.map_loading
      missing -> R.string.map_load_retry
      else -> null
    }
    if (note != null) {
      Text(
        stringResource(note),
        Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
          .clip(RoundedCornerShape(12.dp)).background(Palette.SurfaceRaised.copy(alpha = 0.85f))
          .padding(horizontal = 10.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium, color = Palette.TextSecondary,
      )
    }
    Column(Modifier.align(Alignment.BottomEnd).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (!follow && me != null) {
        MapButton(Icons.Outlined.MyLocation, stringResource(R.string.map_recenter)) {
          follow = true
          radius = min(radius, Defaults.MAP_START_RADIUS_M)
        }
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
        Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 64.dp, bottom = 16.dp),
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
