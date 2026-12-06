package io.github.behedwin.navigationbuddy.tile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import io.github.behedwin.navigationbuddy.MainActivity
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Quick Settings tile: start or stop the ride without opening the app. */
class RideTileService : TileService() {
  private var job: Job? = null

  override fun onStartListening() {
    super.onStartListening()
    job?.cancel()
    job = CoroutineScope(Dispatchers.Main.immediate).launch {
      app.container.ride.state.map { it.running }.distinctUntilChanged().collect(::render)
    }
  }

  override fun onStopListening() {
    job?.cancel()
    job = null
    super.onStopListening()
  }

  private fun render(running: Boolean) {
    val tile = qsTile ?: return
    tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.label = getString(R.string.app_name)
    tile.subtitle = getString(if (running) R.string.tile_running else R.string.tile_stopped)
    tile.updateTile()
  }

  @SuppressLint("StartActivityAndCollapseDeprecated")
  override fun onClick() {
    super.onClick()
    val ride = app.container.ride
    if (ride.state.value.running) {
      ride.stop()
      return
    }
    // A location service may only be started while the app is in front, so a see-through
    // activity starts it and closes again.
    val intent = Intent(this, TileStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
      @Suppress("DEPRECATION")
      startActivityAndCollapse(intent)
    }
  }
}

/** Invisible activity that starts the ride, or opens the app when location permission is missing. */
class TileStartActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
      app.container.ride.start()
    } else {
      startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    finish()
  }
}
