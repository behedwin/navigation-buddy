package io.github.behedwin.navigationbuddy.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.behedwin.navigationbuddy.MainActivity
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.app
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service that owns a ride: location, lookahead, content, narration and audio all
 * run inside [RideSession] in this service's scope, so they survive the screen being off.
 */
class RideService : LifecycleService() {
  private var session: Job? = null
  private var wakeLock: PowerManager.WakeLock? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    val controller = app.container.ride
    when (intent?.action) {
      ACTION_START -> startRide()
      ACTION_STOP -> stopRide()
      ACTION_SKIP -> controller.send(RideCommand.SKIP)
      ACTION_REPEAT -> controller.send(RideCommand.REPEAT)
      ACTION_PAUSE -> controller.send(RideCommand.TOGGLE_PAUSE)
      // Restarted by the system after being killed: we have no session to resume.
      null -> if (session == null) stopSelf()
    }
    return START_NOT_STICKY
  }

  private fun startRide() {
    if (session?.isActive == true) return
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
      Log.w(TAG, "Start refused: no location permission")
      stopSelf()
      return
    }
    createChannel(this)
    try {
      ServiceCompat.startForeground(
        this,
        NOTIFICATION_ID,
        buildNotification(this, RideState(running = true)),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
      )
    } catch (e: Exception) {
      // E.g. ForegroundServiceStartNotAllowedException when started from the background.
      Log.e(TAG, "Could not start foreground", e)
      stopSelf()
      return
    }
    wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NavigationBuddy:ride")
      .apply { acquire(12 * 60 * 60 * 1000L) }

    val container = app.container
    session = lifecycleScope.launch {
      try {
        RideSession(container, container.ride.mutableState, container.ride.commands).run()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Ride session crashed", e)
      } finally {
        // Ended by itself (route finished or crash) rather than by stopRide().
        if (session != null) stopRide()
      }
    }
    // Keep the notification in step with the state.
    lifecycleScope.launch {
      container.ride.state
        .map { NotificationKey(it.running, it.userPaused, it.paused, it.speaking != null, it.nextTitle, it.roadName) }
        .distinctUntilChanged()
        .collect {
          val st = container.ride.state.value
          if (st.running) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(this@RideService, st))
          }
        }
    }
    Log.i(TAG, "Ride started")
  }

  private data class NotificationKey(val r: Boolean, val up: Boolean, val p: Boolean, val s: Boolean, val n: String?, val road: String?)

  private fun stopRide() {
    val job = session
    session = null
    job?.cancel()
    wakeLock?.let { if (it.isHeld) it.release() }
    wakeLock = null
    app.container.ride.mutableState.value = RideState()
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
    Log.i(TAG, "Ride stopped")
  }

  override fun onDestroy() {
    wakeLock?.let { if (it.isHeld) it.release() }
    super.onDestroy()
  }

  companion object {
    private const val TAG = "RideService"
    const val ACTION_START = "io.github.behedwin.navigationbuddy.START"
    const val ACTION_STOP = "io.github.behedwin.navigationbuddy.STOP"
    const val ACTION_SKIP = "io.github.behedwin.navigationbuddy.SKIP"
    const val ACTION_REPEAT = "io.github.behedwin.navigationbuddy.REPEAT"
    const val ACTION_PAUSE = "io.github.behedwin.navigationbuddy.PAUSE"
    const val CHANNEL_ID = "ride"
    const val NOTIFICATION_ID = 42

    fun createChannel(ctx: Context) {
      val nm = ctx.getSystemService(NotificationManager::class.java)
      if (nm.getNotificationChannel(CHANNEL_ID) == null) {
        nm.createNotificationChannel(
          NotificationChannel(CHANNEL_ID, ctx.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
          },
        )
      }
    }

    private fun action(ctx: Context, action: String, req: Int): PendingIntent =
      PendingIntent.getService(ctx, req, Intent(ctx, RideService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    fun buildNotification(ctx: Context, st: RideState): Notification {
      val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
      val text = when {
        st.userPaused -> ctx.getString(R.string.status_user_paused)
        st.speaking != null -> ctx.getString(R.string.status_speaking)
        st.paused -> ctx.getString(R.string.status_paused_slow)
        st.nextTitle != null -> ctx.getString(R.string.status_next, st.nextTitle)
        st.roadName != null -> ctx.getString(R.string.status_listening_on, st.roadName)
        else -> ctx.getString(R.string.status_listening)
      }
      return NotificationCompat.Builder(ctx, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_buddy)
        .setContentTitle(ctx.getString(R.string.app_name))
        .setContentText(text)
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0, ctx.getString(if (st.userPaused) R.string.action_resume else R.string.action_pause), action(ctx, ACTION_PAUSE, 1))
        .addAction(0, ctx.getString(R.string.action_skip), action(ctx, ACTION_SKIP, 2))
        .addAction(0, ctx.getString(R.string.action_repeat), action(ctx, ACTION_REPEAT, 3))
        .addAction(0, ctx.getString(R.string.action_stop), action(ctx, ACTION_STOP, 4))
        .build()
    }
  }
}
