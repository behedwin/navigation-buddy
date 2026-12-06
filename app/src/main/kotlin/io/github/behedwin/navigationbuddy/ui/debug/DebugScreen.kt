package io.github.behedwin.navigationbuddy.ui.debug

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun DebugScreen(onBack: () -> Unit) {
  val ctx = LocalContext.current
  val c = remember { ctx.app.container }
  val state by c.ride.state.collectAsStateWithLifecycle()
  val dev by c.settings.dev.collectAsStateWithLifecycle()
  val sim by c.simulation.running.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var logs by remember { mutableStateOf(Log.entries().takeLast(200)) }
  LaunchedEffect(Unit) {
    while (true) { logs = Log.entries().takeLast(200); delay(1000) }
  }

  LazyColumn(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
        Text(stringResource(R.string.debug_title), style = MaterialTheme.typography.titleLarge)
      }
    }
    item {
      Card {
        val f = state.lastFix
        KV(stringResource(R.string.debug_state), when {
          !state.running -> stringResource(R.string.debug_not_running)
          state.paused -> stringResource(R.string.debug_paused)
          else -> stringResource(R.string.debug_running)
        })
        KV(stringResource(R.string.debug_source), state.source?.name ?: "–")
        KV(stringResource(R.string.debug_position), f?.let { String.format(Locale.ROOT, "%.5f, %.5f ±%.0f m", it.point.lat, it.point.lon, it.accuracyM) } ?: "–")
        KV(stringResource(R.string.debug_heading), if (state.headingDeg.isNaN()) "–" else String.format(Locale.ROOT, "%.0f°", state.headingDeg))
        KV(stringResource(R.string.debug_speed), String.format(Locale.ROOT, "%.0f km/h", state.speedKmh))
        state.roadName?.let { KV("Road", it) }
        state.lookahead?.let { KV("Lookahead", "${it.mode} · ${it.path.size} pts") }
        KV("Cost", String.format(Locale.ROOT, "ride %.3f / month %.3f USD", state.costRideUsd, state.costMonthUsd))
      }
    }
    item { DebugExtras(state) }
    item {
      Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.debug_simulate), Modifier.weight(1f))
          Switch(checked = dev.simulate, onCheckedChange = { v -> scope.launch { c.settings.updateDev { it.copy(simulate = v) } } })
        }
        if (dev.simulate) {
          Spacer(Modifier.height(8.dp))
          Text(stringResource(R.string.debug_route), color = Palette.TextSecondary)
          val routes = remember { c.simulation.demoRoutes().map { "asset:$it" } + (c.simulation.routesDir().listFiles()?.map { it.nameWithoutExtension } ?: emptyList()) }
          routes.forEach { r ->
            Text(
              (if (r == dev.simRoute) "● " else "○ ") + r.removePrefix("asset:"),
              Modifier.fillMaxWidth().clickable { scope.launch { c.settings.updateDev { it.copy(simRoute = r) } } }.padding(vertical = 6.dp),
            )
          }
          Spacer(Modifier.height(8.dp))
          Text(stringResource(R.string.debug_speed_factor, String.format(Locale.ROOT, "%.0f", dev.simSpeedFactor)))
          Slider(
            value = dev.simSpeedFactor.toFloat(), valueRange = 1f..20f, steps = 18,
            onValueChange = { v -> sim?.speedFactor?.value = v.toDouble(); scope.launch { c.settings.updateDev { it.copy(simSpeedFactor = v.toDouble()) } } },
          )
          if (sim != null && state.running) {
            val paused by sim!!.paused.collectAsStateWithLifecycle()
            LinearProgressIndicator(
              progress = { if (state.simTotalM > 0) (state.simProgressM / state.simTotalM).toFloat() else 0f },
              modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { sim!!.paused.value = !paused }) {
              Text(stringResource(if (paused) R.string.debug_sim_resume else R.string.debug_sim_pause))
            }
          }
        }
      }
    }
    item {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.debug_log), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = {
          val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Log.export())
          ctx.startActivity(Intent.createChooser(send, null))
        }) { Text(stringResource(R.string.debug_export_log)) }
      }
    }
    items(logs.asReversed()) { e ->
      Text("${e.level} ${e.tag}: ${e.message}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = if (e.level == 'E' || e.level == 'W') Palette.Warning else Palette.TextSecondary)
    }
  }
}

@Composable
internal fun Card(content: @Composable () -> Unit) {
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.Surface).padding(14.dp)) { content() }
}

@Composable
internal fun KV(k: String, v: String) {
  Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(k, color = Palette.TextSecondary, modifier = Modifier.weight(0.4f))
    Text(v, modifier = Modifier.weight(0.6f))
  }
}

@Composable
internal fun DebugExtras(state: io.github.behedwin.navigationbuddy.service.RideState) {
  Card {
    Text(stringResource(R.string.debug_map), style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(8.dp))
    DebugMap(state)
    if (state.candidates.isNotEmpty() || state.alerts.isNotEmpty()) {
      Spacer(Modifier.height(8.dp))
      Text(stringResource(R.string.debug_candidates), style = MaterialTheme.typography.titleMedium)
      CandidateList((state.alerts + state.candidates).sortedBy { it.distanceAheadM ?: Double.MAX_VALUE })
    }
  }
}
