package io.github.behedwin.navigationbuddy.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/** Plays clips one after another. Cancelling the call stops playback. */
interface AudioPlayer {
  /**
   * Plays [clips] from index [from] and returns the index reached: `clips.size` when everything
   * was played, less when playback was interrupted (focus lost) or never started (focus denied).
   */
  suspend fun play(clips: List<File>, from: Int = 0, onClipDone: (Int) -> Unit = {}): Int
}

/**
 * Plays speech with transient audio focus that lets other audio duck (PLAN 4.5): navigation
 * voices and music get quieter while the guide talks. If another app takes focus for a moment
 * (e.g. the navigation app speaks) the clip pauses and continues afterwards.
 */
class AndroidAudioPlayer(context: Context) : AudioPlayer {
  private val am = context.getSystemService(AudioManager::class.java)
  private val attributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

  @Volatile private var current: MediaPlayer? = null
  @Volatile private var lostFocus = false
  @Volatile private var waiting: CancellableContinuation<Boolean>? = null

  private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
    if (change != AudioManager.AUDIOFOCUS_GAIN) Log.i(TAG, "Audio focus change $change")
    when (change) {
      AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> runCatching { current?.pause() }
      AudioManager.AUDIOFOCUS_GAIN -> runCatching { current?.start() }
      AudioManager.AUDIOFOCUS_LOSS -> {
        lostFocus = true
        runCatching { current?.stop() }
        waiting?.let { if (it.isActive) it.resume(false) }
      }
    }
  }

  private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
    .setAudioAttributes(attributes)
    // Speech should pause rather than be ducked under someone else's voice.
    .setWillPauseWhenDucked(true)
    .setOnAudioFocusChangeListener(focusListener)
    .build()

  override suspend fun play(clips: List<File>, from: Int, onClipDone: (Int) -> Unit): Int {
    if (from >= clips.size) return clips.size
    if (am.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
      Log.i(TAG, "Audio focus denied")
      return from
    }
    lostFocus = false
    var i = from
    try {
      while (i < clips.size && !lostFocus) {
        if (!playOne(clips[i])) break
        i++
        onClipDone(i)
      }
    } finally {
      am.abandonAudioFocusRequest(focusRequest)
    }
    return i
  }

  /** True when the clip played to the end. */
  private suspend fun playOne(file: File): Boolean {
    val mp = withContext(Dispatchers.IO) {
      MediaPlayer().apply {
        setAudioAttributes(attributes)
        setDataSource(file.path)
        prepare()
      }
    }
    current = mp
    return try {
      suspendCancellableCoroutine { cont ->
        waiting = cont
        mp.setOnCompletionListener { if (cont.isActive) cont.resume(true) }
        mp.setOnErrorListener { _, what, extra ->
          Log.w(TAG, "Playback error $what/$extra")
          if (cont.isActive) cont.resume(false)
          true
        }
        cont.invokeOnCancellation { runCatching { mp.stop() } }
        mp.start()
      }
    } finally {
      waiting = null
      current = null
      mp.release()
    }
  }

  companion object {
    private const val TAG = "Audio"
  }
}
