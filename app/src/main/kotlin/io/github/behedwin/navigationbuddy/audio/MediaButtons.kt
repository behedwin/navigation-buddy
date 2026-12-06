package io.github.behedwin.navigationbuddy.audio

import android.content.Context
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import io.github.behedwin.navigationbuddy.service.RideCommand

/**
 * Media buttons (headset, steering wheel, Bluetooth helmet) via a media session (PLAN 4.5):
 * play/pause pauses or resumes the guide, next skips, previous repeats. Another app playing
 * music may own the buttons instead; the notification buttons always work.
 */
class MediaButtons(context: Context, private val onCommand: (RideCommand) -> Unit) {
  private val session = MediaSessionCompat(context, "NavigationBuddy").apply {
    setCallback(object : MediaSessionCompat.Callback() {
      override fun onPlay() = onCommand(RideCommand.TOGGLE_PAUSE)
      override fun onPause() = onCommand(RideCommand.TOGGLE_PAUSE)
      override fun onSkipToNext() = onCommand(RideCommand.SKIP)
      override fun onSkipToPrevious() = onCommand(RideCommand.REPEAT)
      override fun onStop() = onCommand(RideCommand.TOGGLE_PAUSE)
    })
    isActive = true
  }

  /** Reflects the guide's state so the system shows the right play/pause button. */
  fun update(paused: Boolean) {
    session.setPlaybackState(
      PlaybackStateCompat.Builder()
        .setActions(
          PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS,
        )
        .setState(if (paused) PlaybackStateCompat.STATE_PAUSED else PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1f)
        .build(),
    )
  }

  val token: MediaSessionCompat.Token get() = session.sessionToken

  fun release() {
    session.isActive = false
    session.release()
  }
}
