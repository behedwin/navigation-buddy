package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.net.NetError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedTileFetcherTest {
  private val tile = TileId(1186, 180)

  @Test fun `a tile asked for twice at once is fetched once`() = runBlocking {
    val gate = CompletableDeferred<Unit>()
    var calls = 0
    val shared = SharedTileFetcher({ t -> calls++; gate.await(); "roads of $t" })
    val a = async { shared.fetch(tile) }
    val b = async { shared.fetch(tile) }
    yield(); yield()
    gate.complete(Unit)
    assertEquals("roads of 1186_180", a.await())
    assertEquals("roads of 1186_180", b.await())
    assertEquals(1, calls)
    // Later asks fetch again (the stores cache, not the fetcher).
    shared.fetch(tile)
    assertEquals(2, calls)
  }

  @Test fun `errors reach everyone waiting`(): Unit = runBlocking {
    val gate = CompletableDeferred<Unit>()
    val shared = SharedTileFetcher({ gate.await(); throw NetError.Server(504, "busy") })
    val a = async { runCatching { shared.fetch(tile) } }
    val b = async { runCatching { shared.fetch(tile) } }
    yield(); yield()
    gate.complete(Unit)
    assertTrue(a.await().exceptionOrNull() is NetError.Server)
    assertTrue(b.await().exceptionOrNull() is NetError.Server)
  }

  @Test fun `two stores share the disk cache`() = runBlocking {
    val dir = kotlin.io.path.createTempDirectory().toFile()
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
    var calls = 0
    val shared = SharedTileFetcher({ t -> calls++; "data for $t" })
    val ride = TileStore("ride", shared, { _, s -> s.uppercase() }, dir, scope)
    val map = TileStore("map", shared, { _, s -> s.length }, dir, scope, maxInMemory = 2)
    assertEquals("DATA FOR 1186_180", ride.load(tile))
    assertEquals("data for 1186_180".length, map.load(tile))
    assertEquals(1, calls)
    assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    dir.deleteRecursively()
    Unit
  }
}
