package io.github.behedwin.navigationbuddy.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import io.github.behedwin.navigationbuddy.service.CandidateSnapshot
import io.github.behedwin.navigationbuddy.service.ItemCommand
import io.github.behedwin.navigationbuddy.ui.map.ItemCard
import io.github.behedwin.navigationbuddy.ui.map.MapLegend
import io.github.behedwin.navigationbuddy.ui.map.RideMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.behedwin.navigationbuddy.ui.settings.isBatteryUnrestricted
import androidx.navigation3.runtime.NavKey
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.service.Problem
import io.github.behedwin.navigationbuddy.service.RideState
import io.github.behedwin.navigationbuddy.ui.DebugKey
import io.github.behedwin.navigationbuddy.ui.theme.Palette
import io.github.behedwin.navigationbuddy.ui.formatDistance

@Composable
fun HomeScreen(navigate: (NavKey) -> Unit, onOpenSettings: (() -> Unit)? = null, onOpenProfiles: (() -> Unit)? = null, onProblem: ((Problem) -> Unit)? = null) {
  val ctx = LocalContext.current
  val container = remember { ctx.app.container }
  var selected by remember { mutableStateOf<CandidateSnapshot?>(null) }
  val state by container.ride.state.collectAsStateWithLifecycle()
  val profiles by container.settings.profiles.collectAsStateWithLifecycle()
  val dev by container.settings.dev.collectAsStateWithLifecycle()
  val settings by container.settings.settings.collectAsStateWithLifecycle()

  var showRationale by remember { mutableStateOf(false) }
  var showDenied by remember { mutableStateOf(false) }

  val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
    val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
      ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (fine) container.ride.start() else showDenied = true
  }

  fun requestAndStart() {
    val perms = buildList {
      add(Manifest.permission.ACCESS_FINE_LOCATION)
      add(Manifest.permission.ACCESS_COARSE_LOCATION)
      if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }
    permissionLauncher.launch(perms.toTypedArray())
  }

  fun onStartStop() {
    if (state.running) {
      container.ride.stop(); return
    }
    val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (hasFine) {
      if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) requestAndStart() else container.ride.start()
    } else {
      showRationale = true
    }
  }

  Column(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(horizontal = 20.dp),
  ) {
    // Top bar: profile chip, debug and settings.
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      val profileName = profiles.active.name.ifBlank { stringResource(R.string.profile_default_name) }
      Box(
        Modifier.clip(RoundedCornerShape(50)).background(Palette.Surface)
          .border(1.dp, Palette.Outline, RoundedCornerShape(50))
          .clickable(enabled = onOpenProfiles != null, role = Role.Button) { onOpenProfiles?.invoke() }
          .padding(horizontal = 14.dp, vertical = 8.dp),
      ) {
        Text("${stringResource(R.string.home_profile)}: $profileName", style = MaterialTheme.typography.labelLarge, color = Palette.TextPrimary)
      }
      Spacer(Modifier.weight(1f))
      if (dev.simulate) {
        IconButton(onClick = { navigate(DebugKey) }) {
          Icon(Icons.Outlined.BugReport, contentDescription = stringResource(R.string.debug_title), tint = Palette.Warning)
        }
      }
      IconButton(onClick = { onOpenSettings?.invoke() ?: navigate(DebugKey) }) {
        Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.home_settings), tint = Palette.TextSecondary)
      }
    }

    var mapOpen by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.weight(if (mapOpen) 0.15f else 1f))

    // Big start/stop button; smaller while the map is open.
    val buttonSize by animateDpAsState(if (mapOpen) 120.dp else 220.dp, label = "button")
    val bg by animateColorAsState(if (state.running) Palette.ErrorDim else Palette.AccentDim, label = "bg")
    val ring by animateColorAsState(if (state.running) Palette.Error else Palette.Accent, label = "ring")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
      Box(
        Modifier.size(buttonSize).clip(CircleShape).background(bg).border(3.dp, ring, CircleShape)
          .clickable(role = Role.Button, onClickLabel = stringResource(if (state.running) R.string.home_stop else R.string.home_start)) { onStartStop() },
        contentAlignment = Alignment.Center,
      ) {
        Text(
          stringResource(if (state.running) R.string.home_stop else R.string.home_start),
          fontSize = if (mapOpen) 24.sp else 34.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary,
        )
      }
    }

    Spacer(Modifier.height(if (mapOpen) 12.dp else 32.dp))
    StatusText(state, dev.simulate)
    if (!settings.content.stories) {
      Spacer(Modifier.height(6.dp))
      Text(
        stringResource(R.string.home_stories_off), Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.labelLarge, color = Palette.Warning, textAlign = TextAlign.Center,
      )
    }
    if (!mapOpen) Spacer(Modifier.weight(1f)) else Spacer(Modifier.height(8.dp))

    // Fold-out map: what the app sees ahead.
    MapHandle(mapOpen) { mapOpen = it }
    if (mapOpen) {
      Column(Modifier.weight(1f).padding(bottom = 8.dp)) {
        RideMap(state, Modifier.fillMaxWidth().weight(1f)) { selected = it }
        MapLegend()
      }
    }

    // Problems the user can act on.
    var batteryFree by remember { mutableStateOf(isBatteryUnrestricted(ctx)) }
    LifecycleResumeEffect(Unit) {
      batteryFree = isBatteryUnrestricted(ctx)
      onPauseOrDispose { }
    }
    val problems = if (batteryFree) state.problems else state.problems + Problem.BATTERY_RESTRICTED
    problems.sortedBy { it.ordinal }.forEach { p ->
      ProblemRow(p) { onProblem?.invoke(p) }
      Spacer(Modifier.height(8.dp))
    }
    Spacer(Modifier.height(16.dp))
  }

  selected?.let { item ->
    ItemCard(
      item, onDismiss = { selected = null },
      onPlay = { container.ride.act(item.key, ItemCommand.Action.PLAY_NOW) },
      onSkip = { container.ride.act(item.key, ItemCommand.Action.SKIP_PLACE) },
    )
  }

  if (showRationale) {
    AlertDialog(
      onDismissRequest = { showRationale = false },
      title = { Text(stringResource(R.string.perm_location_title)) },
      text = { Text(stringResource(R.string.perm_location_text)) },
      confirmButton = { TextButton(onClick = { showRationale = false; requestAndStart() }) { Text(stringResource(R.string.perm_continue)) } },
      dismissButton = { TextButton(onClick = { showRationale = false }) { Text(stringResource(R.string.cancel)) } },
      containerColor = Palette.SurfaceRaised,
    )
  }
  if (showDenied) {
    AlertDialog(
      onDismissRequest = { showDenied = false },
      title = { Text(stringResource(R.string.perm_location_title)) },
      text = { Text(stringResource(R.string.perm_location_denied)) },
      confirmButton = {
        TextButton(onClick = {
          showDenied = false
          ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
        }) { Text(stringResource(R.string.perm_open_settings)) }
      },
      dismissButton = { TextButton(onClick = { showDenied = false }) { Text(stringResource(R.string.cancel)) } },
      containerColor = Palette.SurfaceRaised,
    )
  }
}

@Composable
private fun StatusText(state: RideState, simulate: Boolean) {
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val main = when {
      !state.running -> stringResource(R.string.home_idle_hint)
      state.lastFix == null -> stringResource(R.string.home_starting)
      state.userPaused -> stringResource(R.string.status_user_paused)
      state.speaking != null -> stringResource(R.string.home_speaking)
      state.paused -> stringResource(R.string.status_paused_slow)
      state.roadName != null -> stringResource(R.string.status_listening_on, state.roadName)
      else -> stringResource(R.string.status_listening)
    }
    Text(main, style = MaterialTheme.typography.titleMedium, color = Palette.TextPrimary, textAlign = TextAlign.Center)
    val next = state.nextTitle
    if (state.running && next != null && state.speaking == null) {
      Spacer(Modifier.height(6.dp))
      val dist = state.nextDistanceM?.let { formatDistance(it) }
      Text(
        if (dist != null) stringResource(R.string.home_next_in, next, dist) else next,
        style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary, textAlign = TextAlign.Center,
      )
    }
    if (state.running && state.speaking != null) {
      Spacer(Modifier.height(8.dp))
      Text(state.speaking, style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary, textAlign = TextAlign.Center, maxLines = 4)
    }
    if (simulate) {
      Spacer(Modifier.height(10.dp))
      Text(stringResource(R.string.home_simulation), style = MaterialTheme.typography.labelLarge, color = Palette.Warning)
    }
  }
}

@Composable
private fun ProblemRow(p: Problem, onClick: () -> Unit) {
  val text = when (p) {
    Problem.NO_LLM_KEY -> R.string.problem_no_llm_key
    Problem.NO_TTS_KEY -> R.string.problem_no_tts_key
    Problem.OFFLINE -> R.string.problem_offline
    Problem.LLM_ERROR -> R.string.problem_llm_error
    Problem.TTS_ERROR -> R.string.problem_tts_error
    Problem.NO_ROAD_DATA -> R.string.problem_no_road_data
    Problem.GPS_WEAK -> R.string.problem_gps_weak
    Problem.COST_LIMIT -> R.string.problem_cost_limit
    Problem.BATTERY_RESTRICTED -> R.string.problem_battery
  }
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.WarningDim)
      .clickable(onClick = onClick).padding(14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Start,
  ) {
    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = Palette.Warning)
    Spacer(Modifier.width(12.dp))
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = Palette.TextPrimary)
  }
}

/** Handle that folds the map out and in: tap it, or drag it up or down. */
@Composable
private fun MapHandle(open: Boolean, onChange: (Boolean) -> Unit) {
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
      .clickable(role = Role.Button) { onChange(!open) }
      .pointerInput(open) {
        detectVerticalDragGestures { _, dy -> if (dy < -8 && !open) onChange(true) else if (dy > 8 && open) onChange(false) }
      }
      .padding(vertical = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(Modifier.size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Outline))
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(if (open) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp, null, tint = Palette.TextSecondary)
      Text(stringResource(if (open) R.string.map_hide else R.string.map_show), style = MaterialTheme.typography.labelLarge, color = Palette.TextSecondary)
    }
  }
}
