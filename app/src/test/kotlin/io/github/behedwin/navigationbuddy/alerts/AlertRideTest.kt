package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.lookahead.CorridorKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/**
 * A simulated drive north along road 70 through the recorded/schema Trafikverket answer: each
 * alert must become due once, at its lead distance (or when it enters the corridor if it is on
 * another road number), and never after it has been passed.
 */
class AlertRideTest {
  @Test fun `alerts come at the right distance along a drive`() {
    val now = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()
    val text = SourcesTest::class.java.getResource("/trafikverket/situations_schema.json")!!.readText()
    val alerts = TrafikverketApi.parse(text, now).alerts
    val engine = AlertEngine(listOf(FixedProvider(alerts)))
    val settings = allOn()
    val start = GeoPoint(59.88, 15.0)
    val firstDue = LinkedHashMap<String, Double>()

    var m = 0.0
    while (m <= 25_000) {
      val pos = Geo.destination(start, 0.0, m)
      val corridor = Corridor(pos, 0.0, CorridorKind.ROAD, listOf(pos, Geo.destination(pos, 0.0, 5_000.0)), 500.0, emptyList(), roadRef = "70")
      val due = engine.update(AlertContext(pos, 0.0, 25.0, corridor, null, now, settings, "sv"))
      due.firstOrNull()?.let { d ->
        firstDue[d.alert.id] = d.hit.aheadM
        engine.markTold(d.alert)
      }
      m += 100
    }
    // Road works on 70: 3 km lead. Animals and the closure on 70: 10 km by road number.
    assertEquals(3_000.0, firstDue.getValue("tv:SE_STA_TRISSID_1_100"), 100.0)
    assertEquals(10_000.0, firstDue.getValue("tv:SE_STA_TRISSID_1_300"), 100.0)
    assertEquals(10_000.0, firstDue.getValue("tv:SE_STA_TRISSID_1_400"), 100.0)
    // The accident is on E45, not our road number: told when it enters the 5 km corridor.
    assertEquals(5_000.0, firstDue.getValue("tv:SE_STA_TRISSID_1_200"), 100.0)
    // The slippery stretch on 293 lies 6 km to the east: never on our way.
    assertEquals(setOf("tv:SE_STA_TRISSID_1_100", "tv:SE_STA_TRISSID_1_200", "tv:SE_STA_TRISSID_1_300", "tv:SE_STA_TRISSID_1_400"), firstDue.keys)
  }
}
