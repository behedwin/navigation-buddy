package io.github.behedwin.navigationbuddy.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.ui.components.NoteText
import io.github.behedwin.navigationbuddy.ui.components.SettingRow
import io.github.behedwin.navigationbuddy.ui.theme.Palette

fun isBatteryUnrestricted(ctx: Context): Boolean =
  ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true

/**
 * Battery optimisation can stop a long ride when the screen is off. Shows the status and asks
 * Android to let the app run freely; falls back to the app's system settings page.
 */
@SuppressLint("BatteryLife") // Sideloaded app whose core job is to keep running during a ride.
@Composable
fun BatteryRow() {
  val ctx = LocalContext.current
  var free by remember { mutableStateOf(isBatteryUnrestricted(ctx)) }
  LifecycleResumeEffect(Unit) {
    free = isBatteryUnrestricted(ctx)
    onPauseOrDispose { }
  }
  SettingRow(
    stringResource(R.string.battery_title),
    stringResource(if (free) R.string.battery_free else R.string.battery_restricted),
    stringResource(R.string.battery_info),
  )
  if (!free) {
    NoteText(stringResource(R.string.battery_guide), Palette.Warning)
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
      OutlinedButton(onClick = {
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${ctx.packageName}".toUri())
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${ctx.packageName}".toUri())
        runCatching { ctx.startActivity(ask) }.recoverCatching { ctx.startActivity(details) }
      }) { Text(stringResource(R.string.battery_allow)) }
    }
  }
}
