package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.alerts.DueAlert
import io.github.behedwin.navigationbuddy.audio.AudioPlayer
import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.speech.SpeechEngine
import io.github.behedwin.navigationbuddy.util.Clock
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Tells the stories and alerts during a ride (PLAN 4.4, 4.5): asks the scheduler whether a place is
 * due, puts the direction and distance first, plays sentence by sentence, and handles pause, skip
 * and repeat. Alerts go before stories and may interrupt one; the story then resumes at the
 * sentence where it stopped. Call from one coroutine.
 */
class Guide(
  private val scope: CoroutineScope,
  private val prep: StoryPrep,
  private val scheduler: NarrationScheduler,
  /** Audio file for one sentence (cached, cloud or phone voice). */
  private val clip: suspend (String, String) -> File,
  private val player: AudioPlayer,
  private val texts: NarrationTexts,
  /** Called when a story starts, so the place is not told again. */
  private val onTold: suspend (Poi) -> Unit,
  private val clock: Clock = Clock.System,
  /** Words an alert for speech. */
  private val alertText: suspend (DueAlert, String) -> String = { _, _ -> "" },
  /** Called when an alert starts, so it is not told again. */
  private val onAlert: (DueAlert) -> Unit = {},
  /** Whether a place is still ahead of us, so an interrupted story about it is worth resuming. */
  private val stillAhead: (Poi) -> Boolean = { true },
) {
  private class Playback(
    val key: String,
    val title: String,
    val poi: Poi?,
    val lang: String,
    val alert: DueAlert? = null,
    /** A status report: said in full, and not counted as a story. */
    val info: Boolean = false,
  ) {
    var sentences: List<String> = emptyList()
    val clips = ArrayList<File>()
    @Volatile var next = 0
    @Volatile var skipped = false
    /** When it was cut short (by an alert or a pause). */
    var interruptedAtMs = 0L
    val isAlert get() = alert != null
  }

  /** What is being said right now: title, full text, and whether it is an alert. */
  data class Speaking(val title: String, val text: String, val alert: Boolean = false)

  private val mutableSpeaking = MutableStateFlow<Speaking?>(null)
  val speaking: StateFlow<Speaking?> = mutableSpeaking

  private var job: Job? = null
  private var current: Playback? = null
  private var interrupted: Playback? = null
  private var last: Playback? = null
  /** Bumped on every start, so a cancelled job's cleanup doesn't clear its successor. */
  private var generation = 0

  val busy get() = job?.isActive == true

  /** Called on every location fix. [paused] (moving slowly) holds back stories, not alerts. */
  fun tick(
    ranked: List<RankedPoi>,
    settings: Settings,
    lang: String,
    paused: Boolean,
    userPaused: Boolean,
    alerts: List<DueAlert> = emptyList(),
  ) {
    if (userPaused) return
    val alert = alerts.firstOrNull()
    if (alert != null) {
      val cur = current
      if (busy && cur != null) {
        if (cur.isAlert || !settings.alerts.mayInterrupt) return
        // Minor alerts (a traffic light, a fuel station) wait for the story instead of cutting it.
        if (alert.alert.type.priority < Defaults.ALERT_INTERRUPT_MIN_PRIORITY && !settings.alerts.minorMayInterrupt) return
        // The story is cut short and continues after the alert (a status report is just dropped).
        if (!cur.info) interrupt(cur)
        Log.i(TAG, "Interrupted by alert ${alert.alert.type}")
      }
      onAlert(alert)
      start(Playback("alert:" + alert.alert.id, alert.alert.name ?: alert.alert.type.name, null, lang, alert), newStory = false)
      return
    }
    if (busy) return
    // A story cut short by a pause or an alert continues first.
    interrupted?.let { pb ->
      interrupted = null
      // Finished if cut short a moment ago (even if we turned away since), or if the place is still ahead.
      val recent = clock.nowMs() - pb.interruptedAtMs <= Defaults.RESUME_INTERRUPTED_WITHIN_MS
      if (pb.poi != null && (recent || ranked.any { it.poi.key == pb.key } || stillAhead(pb.poi))) {
        // The spoken direction is out of date by now: continue with the story itself.
        if (pb.next == 0) pb.next = 1
        start(pb, newStory = false)
        return
      }
      Log.i(TAG, "Interrupted story dropped: no longer ahead")
      scheduler.storyEnded(clock.nowMs())
    }
    if (paused) return
    val r = scheduler.pick(ranked, settings.density, clock.nowMs()) { prep.get(it) != null } ?: return
    val n = prep.get(r.poi.key) ?: return
    val prefix = texts.direction(Side.of(r.hit.relativeBearing), Side.spokenDistance(r.hit.aheadM), lang)
    val pb = Playback(r.poi.key, r.poi.title, r.poi, lang)
    pb.sentences = listOf(prefix) + SpeechEngine.sentences(n.text)
    start(pb, newStory = true)
  }

  private fun start(pb: Playback, newStory: Boolean) {
    val gen = ++generation
    val previous = job
    current = pb
    if (!pb.isAlert) mutableSpeaking.value = Speaking(pb.title, pb.sentences.drop(if (pb.info) 0 else 1).joinToString(" "))
    job = scope.launch {
      // Let the previous playback release audio focus before taking it again.
      previous?.cancelAndJoin()
      var finished = false
      try {
        pb.alert?.let { a ->
          if (pb.sentences.isEmpty()) {
            pb.sentences = SpeechEngine.sentences(alertText(a, pb.lang)).ifEmpty { throw IllegalStateException("Empty alert text") }
          }
          mutableSpeaking.value = Speaking(pb.title, pb.sentences.joinToString(" "), alert = true)
        }
        Log.i(
          TAG,
          "${if (pb.isAlert) "Alert" else if (pb.info) "Status" else "Story"} ${if (newStory || (pb.isAlert && pb.next == 0)) "start" else "resume"}: " +
            "${pb.poi?.kind ?: pb.alert?.alert?.type}, sentence ${pb.next + 1}/${pb.sentences.size}",
        )
        if (newStory) {
          scheduler.storyStarted(clock.nowMs())
          pb.poi?.let { onTold(it) }
          prep.remove(pb.key)
        }
        // Synthesis is quick for cached sentences; the first one is usually ready ahead of time.
        while (pb.clips.size < pb.sentences.size) pb.clips += clip(pb.sentences[pb.clips.size], pb.lang)
        var attempts = 0
        while (pb.next < pb.clips.size) {
          val reached = player.play(pb.clips, pb.next) { pb.next = it }
          pb.next = reached
          if (reached < pb.clips.size) {
            // Focus denied or taken: try again shortly, a few times, then give up.
            if (++attempts > FOCUS_RETRIES) break
            delay(FOCUS_RETRY_MS)
          }
        }
        finished = true
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not tell ${if (pb.isAlert) "alert" else "story"}", e)
        finished = true
      } finally {
        if (finished || pb.skipped) {
          Log.i(TAG, if (pb.skipped) "Skipped" else "Done")
          if (!pb.isAlert && !pb.info) scheduler.storyEnded(clock.nowMs())
          last = pb
        }
        if (gen == generation) {
          current = null
          mutableSpeaking.value = null
        }
      }
    }
  }

  /** Key of the place or alert being told, if any ("alert:" + id for alerts). */
  val currentKey: String? get() = current?.key

  /** Tells a place right away (asked for from the map), with its prepared [text]. */
  fun playNow(r: RankedPoi, text: String, lang: String) {
    interrupted = null
    val prefix = texts.direction(Side.of(r.hit.relativeBearing), Side.spokenDistance(r.hit.aheadM), lang)
    val pb = Playback(r.poi.key, r.poi.title, r.poi, lang)
    pb.sentences = listOf(prefix) + SpeechEngine.sentences(text)
    start(pb, newStory = true)
  }

  /** Tells an alert right away (asked for from the map). A story under it continues afterwards. */
  fun playAlert(d: DueAlert, lang: String) {
    val cur = current
    if (busy && cur != null && !cur.isAlert && !cur.info) interrupt(cur)
    onAlert(d)
    start(Playback("alert:" + d.alert.id, d.alert.name ?: d.alert.type.name, null, lang, d), newStory = false)
  }

  /** Says a status report if nothing else is being said; returns false when busy. */
  fun playInfo(title: String, text: String, lang: String): Boolean {
    if (busy || text.isBlank()) return false
    val pb = Playback("status", title, null, lang, info = true)
    pb.sentences = SpeechEngine.sentences(text)
    start(pb, newStory = false)
    return true
  }

  /** Stops talking; the next tick continues at the interrupted sentence. */
  fun pause() {
    val pb = current ?: return
    // A paused alert is not resumed (it may be out of date by then); the story under it is.
    if (!pb.isAlert && !pb.info) interrupt(pb)
    job?.cancel()
  }

  private fun interrupt(pb: Playback) {
    pb.interruptedAtMs = clock.nowMs()
    interrupted = pb
  }

  /** Drops what is being said. Skipping an alert returns to the story it interrupted. */
  fun skip() {
    val pb = current ?: return
    if (!pb.isAlert) interrupted = null
    pb.skipped = true
    job?.cancel()
  }

  /** Says the current or the last story or alert again from the start. */
  fun repeat() {
    val pb = current ?: last ?: return
    job?.cancel()
    interrupted = null
    pb.next = 0
    pb.skipped = false
    start(pb, newStory = false)
  }

  fun stop() {
    job?.cancel()
  }

  companion object {
    private const val TAG = "Guide"
    private const val FOCUS_RETRIES = 3
    private const val FOCUS_RETRY_MS = 3_000L
  }
}
