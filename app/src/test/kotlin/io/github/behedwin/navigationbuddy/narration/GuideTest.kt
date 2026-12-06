package io.github.behedwin.navigationbuddy.narration

import io.github.behedwin.navigationbuddy.alerts.Alert
import io.github.behedwin.navigationbuddy.alerts.AlertHit
import io.github.behedwin.navigationbuddy.alerts.AlertType
import io.github.behedwin.navigationbuddy.alerts.DueAlert
import io.github.behedwin.navigationbuddy.audio.AudioPlayer
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.llm.CostTracker
import io.github.behedwin.navigationbuddy.lookahead.CorridorHit
import io.github.behedwin.navigationbuddy.poi.Poi
import io.github.behedwin.navigationbuddy.poi.PoiKind
import io.github.behedwin.navigationbuddy.poi.RankedPoi
import io.github.behedwin.navigationbuddy.settings.Density
import io.github.behedwin.navigationbuddy.settings.DensitySettings
import io.github.behedwin.navigationbuddy.settings.Settings
import io.github.behedwin.navigationbuddy.speech.SpeechEngine
import io.github.behedwin.navigationbuddy.util.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private fun poi(key: String, kind: PoiKind = PoiKind.CHURCH) = Poi(key, "wiki-sv", key, 60.0, 15.0, kind)
private fun ranked(key: String, ahead: Double, score: Double = 1.0, kind: PoiKind = PoiKind.CHURCH, bearing: Double = -40.0) =
  RankedPoi(poi(key, kind), CorridorHit(ahead, 10.0, true, GeoPoint(60.0, 15.0), bearing), score)

class NarrationSchedulerTest {
  private val normal = DensitySettings(Density.NORMAL) // 3 min gap, 10 per hour, 800 m

  @Test fun `triggers within the distance, further for far-visible places`() {
    val s = NarrationScheduler()
    assertNull(s.pick(listOf(ranked("a", 900.0)), normal, 0) { true })
    assertEquals("a", s.pick(listOf(ranked("a", 700.0)), normal, 0) { true }!!.poi.key)
    assertEquals("v", s.pick(listOf(ranked("v", 1500.0, kind = PoiKind.VIEWPOINT)), normal, 0) { true }!!.poi.key)
  }

  @Test fun `best triggered place wins, and is waited for while its text is written`() {
    val s = NarrationScheduler()
    val list = listOf(ranked("weak", 300.0, 0.3), ranked("strong", 600.0, 0.9))
    assertEquals("strong", s.pick(list, normal, 0) { true }!!.poi.key)
    // Strong not ready yet and still 600 m away: wait.
    assertNull(s.pick(list, normal, 0) { it == "weak" })
    // Strong about to pass: take what is ready.
    val close = listOf(ranked("weak", 100.0, 0.3), ranked("strong", 200.0, 0.9))
    assertEquals("weak", s.pick(close, normal, 0) { it == "weak" }!!.poi.key)
  }

  @Test fun `gap between stories and hourly cap`() {
    val s = NarrationScheduler()
    val d = DensitySettings(Density.NORMAL, minGapMinutes = 3, maxPerHour = 2)
    val list = listOf(ranked("a", 100.0))
    s.storyStarted(0); s.storyEnded(60_000)
    assertEquals("gap", s.blocked(d, 60_000 + 2 * 60_000))
    assertNull(s.blocked(d, 60_000 + 3 * 60_000))
    s.storyStarted(5 * 60_000); s.storyEnded(6 * 60_000)
    assertEquals("hourly cap", s.blocked(d, 20 * 60_000))
    assertNull(s.pick(list, d, 20 * 60_000) { true })
    // The first start is over an hour old.
    assertNull(s.blocked(d, 61 * 60_000))
  }
}

class GuideTest {
  private object Texts : NarrationTexts {
    override fun kindLabel(kind: PoiKind, lang: String) = kind.name.lowercase()
    override fun place(title: String, kindLabel: String, lang: String) = "$title, $kindLabel."
    override fun direction(side: Side, distanceM: Int?, lang: String) = "$side $distanceM."
  }

  /** Every clip takes one second; records what was played. */
  private class FakePlayer(val scope: TestScope) : AudioPlayer {
    val played = ArrayList<String>()
    var deny = 0
    override suspend fun play(clips: List<File>, from: Int, onClipDone: (Int) -> Unit): Int {
      if (deny > 0) { deny--; return from }
      for (i in from until clips.size) {
        delay(1_000)
        played += clips[i].name
        onClipDone(i + 1)
      }
      return clips.size
    }
  }

  private class Rig(val scope: TestScope) {
    val clock = Clock { scope.testScheduler.currentTime }
    val player = FakePlayer(scope)
    val told = ArrayList<String>()
    val gen = NarrationGenerator({ null }, null, { _, _, _ -> "" }, CostTracker(clock, 0.0) {}, Texts, clock)
    val prep = StoryPrep(gen, scope)
    val alerted = ArrayList<String>()
    /** Whether places count as still ahead (false: we have turned away). */
    var ahead = true
    val guide = Guide(
      scope, prep, NarrationScheduler(), { s, _ -> File(s) }, player, Texts, { told += it.key }, clock,
      alertText = { d, _ -> "Warning ${d.alert.id}." }, onAlert = { alerted += it.alert.id }, stillAhead = { ahead },
    )

    /** Starts a three-sentence story about [r]. */
    fun startLong(r: RankedPoi) {
      ready(r)
      val long = prep.get(r.poi.key)!!.copy(text = "Ett. Två. Tre.")
      val field = StoryPrep::class.java.getDeclaredField("ready").apply { isAccessible = true }
      @Suppress("UNCHECKED_CAST") (field.get(prep) as MutableMap<String, Narration>)[r.poi.key] = long
      guide.tick(listOf(r), settings, "sv", false, false)
    }
    val settings = Settings()

    /** Puts a text ready for [r] (template, since there is no AI). */
    fun ready(vararg r: RankedPoi) {
      prep.update(r.toList(), settings, "sv")
      scope.runCurrent()
    }
  }

  @Test fun `tells a triggered place with direction first`() = runTest {
    val g = Rig(this)
    val r = ranked("Mora kyrka", 700.0)
    g.ready(r)
    g.guide.tick(listOf(r), g.settings, "sv", paused = false, userPaused = false)
    runCurrent()
    assertEquals("Mora kyrka", g.guide.speaking.value?.title)
    advanceTimeBy(10_000)
    assertEquals(listOf("LEFT 700.", "Mora kyrka, church."), g.player.played)
    assertEquals(listOf("Mora kyrka"), g.told)
    assertNull(g.guide.speaking.value)
  }

  @Test fun `respects the gap and does not start while slow`() = runTest {
    val g = Rig(this)
    val a = ranked("A", 500.0)
    val b = ranked("B", 500.0)
    g.ready(a)
    g.guide.tick(listOf(a), g.settings, "sv", false, false)
    advanceTimeBy(5_000)
    g.ready(b)
    g.guide.tick(listOf(b), g.settings, "sv", paused = true, userPaused = false)
    g.guide.tick(listOf(b), g.settings, "sv", false, false)
    runCurrent()
    assertEquals(listOf("A"), g.told) // within the 3 minute gap
    advanceTimeBy(3 * 60_000)
    g.guide.tick(listOf(b), g.settings, "sv", paused = true, userPaused = false)
    runCurrent()
    assertEquals(listOf("A"), g.told) // slow: no new story
    g.guide.tick(listOf(b), g.settings, "sv", false, false)
    runCurrent()
    assertEquals(listOf("A", "B"), g.told)
  }

  @Test fun `pause resumes at the interrupted sentence`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.ready(r)
    // Replace the template with a three-sentence text.
    val long = g.prep.get("Kyrkan")!!.copy(text = "Ett. Två. Tre.")
    val field = StoryPrep::class.java.getDeclaredField("ready").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST") (field.get(g.prep) as MutableMap<String, Narration>)["Kyrkan"] = long
    g.guide.tick(listOf(r), g.settings, "sv", false, false)
    advanceTimeBy(2_500) // prefix and "Ett." played, "Två." playing
    g.guide.pause()
    runCurrent()
    assertEquals(listOf("LEFT 500.", "Ett."), g.player.played)
    g.guide.tick(listOf(r), g.settings, "sv", false, userPaused = true)
    runCurrent()
    assertEquals(2, g.player.played.size)
    g.guide.tick(listOf(r), g.settings, "sv", false, userPaused = false)
    advanceTimeBy(10_000)
    assertEquals(listOf("LEFT 500.", "Ett.", "Två.", "Tre."), g.player.played)
    assertEquals(1, g.told.size)
  }

  @Test fun `skip stops, repeat plays the last story again`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.ready(r)
    g.guide.tick(listOf(r), g.settings, "sv", false, false)
    advanceTimeBy(500)
    g.guide.skip()
    runCurrent()
    assertTrue(g.player.played.isEmpty())
    assertNull(g.guide.speaking.value)
    g.guide.repeat()
    advanceTimeBy(5_000)
    assertEquals(listOf("LEFT 500.", "Kyrkan, church."), g.player.played)
  }

  @Test fun `denied audio focus is retried`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.ready(r)
    g.player.deny = 2
    g.guide.tick(listOf(r), g.settings, "sv", false, false)
    advanceTimeBy(20_000)
    assertEquals(listOf("LEFT 500.", "Kyrkan, church."), g.player.played)
  }

  private fun alert(id: String) = DueAlert(Alert(id, "t", AlertType.ACCIDENT, listOf(GeoPoint(60.0, 15.0))), AlertHit(3_000.0, 0.0, true))

  @Test fun `an alert interrupts a story, which then resumes`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.ready(r)
    val long = g.prep.get("Kyrkan")!!.copy(text = "Ett. Två. Tre.")
    val field = StoryPrep::class.java.getDeclaredField("ready").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST") (field.get(g.prep) as MutableMap<String, Narration>)["Kyrkan"] = long
    g.guide.tick(listOf(r), g.settings, "sv", false, false)
    advanceTimeBy(2_500) // prefix and "Ett." played
    g.guide.tick(listOf(r), g.settings, "sv", false, false, alerts = listOf(alert("x")))
    runCurrent()
    assertEquals(true, g.guide.speaking.value?.alert)
    advanceTimeBy(1_500)
    assertEquals(listOf("LEFT 500.", "Ett.", "Warning x."), g.player.played)
    assertEquals(listOf("x"), g.alerted)
    g.guide.tick(listOf(r), g.settings, "sv", false, false)
    advanceTimeBy(5_000)
    assertEquals(listOf("LEFT 500.", "Ett.", "Warning x.", "Två.", "Tre."), g.player.played)
    assertEquals(1, g.told.size)
  }

  @Test fun `a status report waits for silence, is said in full and is no story`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.ready(r)
    g.guide.tick(listOf(r), g.settings, "sv", false, false)
    runCurrent()
    assertFalse(g.guide.playInfo("Läge", "Du kör på E4. Klockan är tolv.", "sv")) // a story is playing
    advanceTimeBy(10_000)
    val before = g.player.played.size
    assertTrue(g.guide.playInfo("Läge", "Du kör på E4. Klockan är tolv.", "sv"))
    runCurrent()
    assertEquals("Du kör på E4. Klockan är tolv.", g.guide.speaking.value?.text)
    advanceTimeBy(5_000)
    assertEquals(listOf("Du kör på E4.", "Klockan är tolv."), g.player.played.drop(before))
    // An alert cuts it short, and it is not resumed afterwards.
    g.guide.playInfo("Läge", "Ett. Två. Tre.", "sv")
    advanceTimeBy(1_500)
    g.guide.tick(emptyList(), g.settings, "sv", false, false, alerts = listOf(alert("x")))
    advanceTimeBy(5_000)
    g.guide.tick(emptyList(), g.settings, "sv", false, false)
    advanceTimeBy(5_000)
    assertEquals("Warning x.", g.player.played.last())
  }

  @Test fun `play now tells a far place at once, and an alert on demand`() = runTest {
    val g = Rig(this)
    val far = ranked("Borgen", 6_000.0)
    g.ready(far)
    assertNull(g.prep.get("Borgen")) // too far to be prepared by itself
    g.prep.priority = "Borgen" // asked for on the map
    g.ready(far)
    // Too far to be triggered by itself.
    g.guide.tick(listOf(far), g.settings, "sv", false, false)
    runCurrent()
    assertNull(g.guide.speaking.value)
    g.guide.playNow(far, g.prep.get("Borgen")!!.text, "sv")
    runCurrent()
    assertEquals("Borgen", g.guide.currentKey)
    advanceTimeBy(5_000)
    assertEquals(listOf("LEFT 6000.", "Borgen, church."), g.player.played)
    assertEquals(listOf("Borgen"), g.told)
    g.guide.playAlert(alert("y"), "sv")
    advanceTimeBy(3_000)
    assertEquals("Warning y.", g.player.played.last())
    assertEquals(listOf("y"), g.alerted)
  }

  @Test fun `without interrupting, the alert waits for the story`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.ready(r)
    val s = g.settings.copy(alerts = g.settings.alerts.copy(mayInterrupt = false))
    g.guide.tick(listOf(r), s, "sv", false, false)
    advanceTimeBy(500)
    g.guide.tick(listOf(r), s, "sv", false, false, alerts = listOf(alert("x")))
    advanceTimeBy(5_000)
    assertTrue(g.alerted.isEmpty())
    g.guide.tick(emptyList(), s, "sv", paused = true, userPaused = false, alerts = listOf(alert("x")))
    advanceTimeBy(5_000)
    assertEquals(listOf("LEFT 500.", "Kyrkan, church.", "Warning x."), g.player.played)
  }

  private fun minor(id: String) = DueAlert(Alert(id, "t", AlertType.TRAFFIC_LIGHT, listOf(GeoPoint(60.0, 15.0))), AlertHit(200.0, 0.0, true))

  @Test fun `a minor alert waits for the story instead of cutting it`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.startLong(r)
    advanceTimeBy(1_500)
    g.guide.tick(listOf(r), g.settings, "sv", false, false, alerts = listOf(minor("ljus")))
    advanceTimeBy(5_000)
    assertEquals(listOf("LEFT 500.", "Ett.", "Två.", "Tre."), g.player.played)
    assertTrue(g.alerted.isEmpty())
    g.guide.tick(emptyList(), g.settings, "sv", false, false, alerts = listOf(minor("ljus")))
    advanceTimeBy(3_000)
    assertEquals("Warning ljus.", g.player.played.last())
  }

  @Test fun `minor alerts may interrupt when the user allows it`() = runTest {
    val g = Rig(this)
    val s = g.settings.copy(alerts = g.settings.alerts.copy(minorMayInterrupt = true))
    val r = ranked("Kyrkan", 500.0)
    g.startLong(r)
    advanceTimeBy(1_500)
    g.guide.tick(listOf(r), s, "sv", false, false, alerts = listOf(minor("ljus")))
    advanceTimeBy(1_500)
    assertEquals(listOf("LEFT 500.", "Warning ljus."), g.player.played)
  }

  @Test fun `a story cut by an alert is finished even after turning away`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.startLong(r)
    advanceTimeBy(2_500) // prefix and "Ett." played
    g.guide.tick(listOf(r), g.settings, "sv", false, false, alerts = listOf(alert("x")))
    advanceTimeBy(1_500)
    g.ahead = false // we turned at the junction: the place is no longer ahead
    g.guide.tick(emptyList(), g.settings, "sv", false, false)
    advanceTimeBy(5_000)
    assertEquals(listOf("LEFT 500.", "Ett.", "Warning x.", "Två.", "Tre."), g.player.played)
  }

  @Test fun `a story paused long ago is dropped once the place is behind`() = runTest {
    val g = Rig(this)
    val r = ranked("Kyrkan", 500.0)
    g.startLong(r)
    advanceTimeBy(2_500)
    g.guide.pause()
    advanceTimeBy(10 * 60_000)
    g.ahead = false
    g.guide.tick(emptyList(), g.settings, "sv", false, false)
    advanceTimeBy(5_000)
    assertEquals(listOf("LEFT 500.", "Ett."), g.player.played)
  }

  @Test fun `sentence split`() {
    assertEquals(listOf("Den byggdes 1790.", "Tornet är 60 m högt!", "Visste du det?"), SpeechEngine.sentences("Den byggdes 1790. Tornet är 60 m högt! Visste du det?"))
    assertEquals(listOf("Ca. 3 km bort."), SpeechEngine.sentences("Ca. 3 km bort."))
  }
}
