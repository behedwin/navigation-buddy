package io.github.behedwin.navigationbuddy.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RouteLibraryTest {
  @get:Rule val tmp = TemporaryFolder()

  private fun gpx(name: String?) = """<?xml version="1.0"?>
    <gpx version="1.1" creator="test" xmlns="http://www.topografix.com/GPX/1/1">
      <trk>${name?.let { "<name>$it</name>" } ?: ""}<trkseg>
        <trkpt lat="60.88" lon="15.10"/><trkpt lat="60.89" lon="15.10"/><trkpt lat="60.90" lon="15.11"/>
      </trkseg></trk>
    </gpx>""".byteInputStream()

  @Test fun `slug is a safe file name`() {
    assertEquals("rattvik-mora", RouteLibrary.slug("Rättvik – Mora"))
    assertEquals("a-o-a", RouteLibrary.slug("Å Ö ä!"))
    assertEquals("route", RouteLibrary.slug("…"))
    assertEquals("route", RouteLibrary.slug("../.."))
  }

  @Test fun `import keeps a route and lists it`() {
    val lib = RouteLibrary(tmp.root)
    val r = lib.import(gpx("Siljan runt"), "file.gpx")
    assertEquals("siljan-runt", r.id)
    assertEquals("Siljan runt", r.name)
    assertTrue(r.lengthM in 2_000.0..2_500.0)
    assertEquals(listOf(r), lib.list())
  }

  @Test fun `same name gets a new id and file name is the fallback`() {
    val lib = RouteLibrary(tmp.root)
    val a = lib.import(gpx(null), "Min tur.gpx")
    val b = lib.import(gpx(null), "Min tur.gpx")
    assertEquals("min-tur", a.id)
    assertEquals("min-tur-2", b.id)
    lib.delete(a.id)
    assertEquals(listOf("min-tur-2"), lib.list().map { it.id })
  }

  @Test(expected = GpxParseException::class)
  fun `a file without a track is refused`() {
    RouteLibrary(tmp.root).import("<gpx></gpx>".byteInputStream(), "x.gpx")
  }

  @Test(expected = GpxParseException::class)
  fun `a file that is not GPX is refused`() {
    RouteLibrary(tmp.root).import("hello".byteInputStream(), "x.gpx")
  }
}
