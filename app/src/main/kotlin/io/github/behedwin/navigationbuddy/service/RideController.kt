package io.github.behedwin.navigationbuddy.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

enum class RideCommand { SKIP, REPEAT, TOGGLE_PAUSE }

/** Something done to one place or alert from the map. */
data class ItemCommand(val key: String, val action: Action) {
  enum class Action { PLAY_NOW, SKIP_PLACE }
}

/**
 * App-wide handle to the ride. The UI, the notification and the Quick Settings tile all go
 * through here; [RideService] does the work and publishes [state].
 */
class RideController(private val app: Context) {
  internal val mutableState = MutableStateFlow(RideState())
  val state: StateFlow<RideState> = mutableState

  private val mutableCommands = MutableSharedFlow<RideCommand>(extraBufferCapacity = 8)
  val commands: SharedFlow<RideCommand> = mutableCommands

  fun start() {
    ContextCompat.startForegroundService(app, Intent(app, RideService::class.java).setAction(RideService.ACTION_START))
  }

  fun stop() {
    app.startService(Intent(app, RideService::class.java).setAction(RideService.ACTION_STOP))
  }

  fun toggle() = if (state.value.running) stop() else start()

  fun send(cmd: RideCommand) {
    mutableCommands.tryEmit(cmd)
  }

  private val mutableItemCommands = MutableSharedFlow<ItemCommand>(extraBufferCapacity = 8)
  val itemCommands: SharedFlow<ItemCommand> = mutableItemCommands

  fun act(key: String, action: ItemCommand.Action) {
    mutableItemCommands.tryEmit(ItemCommand(key, action))
  }
}
