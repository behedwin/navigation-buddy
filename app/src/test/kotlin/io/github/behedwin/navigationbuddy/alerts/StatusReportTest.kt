package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.settings.StatusItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusReportTest {
  private val texts = XmlAlertTexts()
  private val facts = StatusFacts(
    speedKmh = 86.6, roadRef = "E 4;E 20", roadName = "Kungsgatan", headingDeg = 350.0, maxSpeedKmh = 90,
    distanceM = 42_300.0, elapsedMs = 98 * 60_000L, averageKmh = 66.8, clock = "14.32",
  )

  @Test fun `all items in Swedish`() {
    assertEquals(
      "Lägesrapport. Du kör i 87 kilometer i timmen på E4. Hastighetsgränsen är 90. Du kör norrut. " +
        "Hittills har du kört 42 kilometer på en timme och 38 minuter. Snittfarten är 67 kilometer i timmen. Klockan är 14.32.",
      StatusReport.compose(facts, StatusItem.entries.toSet(), texts, "sv"),
    )
  }

  @Test fun `a few items in English, road numbers and names`() {
    assertEquals(
      "Status update. You are on road 70. So far you have driven 4.2 kilometres.",
      StatusReport.compose(facts.copy(roadRef = "70", distanceM = 4_200.0), setOf(StatusItem.ROAD, StatusItem.DISTANCE), texts, "en"),
    )
    assertEquals(
      "Status update. You are doing 30 kilometres an hour on Kungsgatan.",
      StatusReport.compose(facts.copy(speedKmh = 30.0, roadRef = null), setOf(StatusItem.SPEED, StatusItem.ROAD), texts, "en"),
    )
  }

  @Test fun `unknown facts are left out, and nothing to say is empty`() {
    val unknown = facts.copy(roadRef = null, roadName = null, maxSpeedKmh = null, headingDeg = Double.NaN)
    assertEquals("Lägesrapport. Du kör i 87 kilometer i timmen.", StatusReport.compose(unknown, setOf(StatusItem.SPEED, StatusItem.ROAD, StatusItem.LIMIT, StatusItem.DIRECTION), texts, "sv"))
    assertEquals("", StatusReport.compose(unknown, setOf(StatusItem.LIMIT), texts, "sv"))
  }

  @Test fun `compass and durations`() {
    assertEquals(AlertString.DIR_N, StatusReport.compass(359.0))
    assertEquals(AlertString.DIR_E, StatusReport.compass(95.0))
    assertEquals(AlertString.DIR_SW, StatusReport.compass(-130.0))
    assertEquals("one minute", StatusReport.duration(80_000, texts, "en"))
    assertEquals("2 hours", StatusReport.duration(120 * 60_000L, texts, "en"))
    assertEquals("en timme och 5 minuter", StatusReport.duration(65 * 60_000L, texts, "sv"))
  }

  @Test fun `ride stats count moving distance and time, not standing or poor fixes`() {
    val o = GeoPoint(60.0, 15.0)
    val st = RideStats()
    var t = 0L
    for (i in 0..60) { st.update(Geo.fromLocal(o, 0.0, i * 25.0), t, 90.0, 5.0); t += 1_000 } // 1.5 km in a minute
    st.update(Geo.fromLocal(o, 0.0, 1_600.0), t, 90.0, 200.0) // inaccurate: no distance
    t += 1_000
    for (i in 0..30) { st.update(Geo.fromLocal(o, 3.0, 1_500.0), t, 0.0, 5.0); t += 1_000 } // standing still
    assertEquals(1_500.0, st.distanceM, 1.0)
    assertEquals(61_000L, st.movingMs)
    assertEquals(t - 1_000, st.elapsedMs(t - 1_000) + 0)
    assertEquals(88.5, st.averageKmh()!!, 1.0)
    assertNull(RideStats().averageKmh())
  }
}
