package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.util.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TileStoreTest {
  @get:Rule val tmp = TemporaryFolder()

  private var now = 1_000_000L
  private val clock = Clock { now }
  private val scope = CoroutineScope(Dispatchers.Unconfined)
  private val tile = TileId(1218, 150)

  private class CountingFetcher(var fail: Boolean = false) : TileFetcher {
    var calls = 0
    override suspend fun fetch(tile: TileId): String {
      calls++
      if (fail) throw NetError.Server(503, "busy")
      return "data for $tile"
    }
  }

  private fun store(f: TileFetcher, ttl: Long = 1_000_000) =
    TileStore("test", f, { _, s -> s.uppercase() }, tmp.root, scope, clock, ttlMs = ttl)

  @Test fun `memory then disk then network`() = runBlocking {
    val f = CountingFetcher()
    val a = store(f)
    assertEquals("DATA FOR 1218_150", a.load(tile))
    assertEquals("DATA FOR 1218_150", a.load(tile))
    assertEquals(1, f.calls)
    assertEquals(1, a.version.value)
    // A fresh store (new process) reads the disk instead of the network.
    val b = store(f)
    assertEquals("DATA FOR 1218_150", b.load(tile))
    assertEquals(1, f.calls)
  }

  @Test fun `expired disk copies are fetched again`() = runBlocking {
    val f = CountingFetcher()
    store(f, ttl = 10).load(tile)
    now = System.currentTimeMillis() + 60_000
    store(f, ttl = 10).load(tile)
    assertEquals(2, f.calls)
  }

  @Test fun `failures back off`() = runBlocking {
    val f = CountingFetcher(fail = true)
    val s = store(f)
    assertNull(s.load(tile))
    assertTrue(s.lastError.value is NetError.Server)
    s.request(listOf(tile)); s.awaitIdle()
    assertEquals(1, f.calls) // Still backing off.
    now += 16_000
    s.request(listOf(tile)); s.awaitIdle()
    assertEquals(2, f.calls)
    // The second failure doubles the wait.
    now += 16_000
    s.request(listOf(tile)); s.awaitIdle()
    assertEquals(2, f.calls)
    f.fail = false
    now += 16_000
    s.request(listOf(tile)); s.awaitIdle()
    assertEquals(3, f.calls)
    assertEquals("DATA FOR 1218_150", s.get(tile))
    assertNull(s.lastError.value)
  }

  @Test fun `focus stops fetching tiles the map moved away from`() = runBlocking {
    val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
    val asked = ArrayList<TileId>()
    val f = TileFetcher { t -> asked.add(t); gate.await(); "data for $t" }
    val a = store(f)
    val other = TileId(1218, 151)
    a.request(listOf(tile))
    assertTrue(a.busy.value)
    a.focus(listOf(other))
    gate.complete(Unit)
    a.awaitIdle()
    assertTrue(a.has(other))
    assertTrue(!a.has(tile))
    assertTrue(!a.busy.value)
    assertTrue(other in asked)
  }
}
