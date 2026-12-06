package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.net.fetch
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/**
 * Fetches from Overpass. Public instances are often busy, so on server errors, rate limiting or
 * timeouts it moves on to the next instance, and remembers which one worked last.
 */
class OverpassFetcher(
  private val http: OkHttpClient,
  /** User-configured instance, tried first when set. */
  private val customEndpoint: () -> String? = { null },
) : TileFetcher {
  @Volatile private var preferred = 0

  override suspend fun fetch(tile: TileId): String {
    val list = listOfNotNull(customEndpoint()?.takeIf { it.isNotBlank() }) + ENDPOINTS
    var lastError: NetError? = null
    for (i in list.indices) {
      val ep = list[(preferred + i) % list.size]
      val body = FormBody.Builder().add("data", OverpassQuery.forTile(tile.bbox)).build()
      val req = Request.Builder().url(ep).post(body).build()
      try {
        val text = http.fetch(req, "Overpass")
        if (!text.trimStart().startsWith("{")) throw NetError.BadResponse("Overpass returned non-JSON")
        preferred = (preferred + i) % list.size
        return text
      } catch (e: NetError.Offline) {
        throw e // No point trying other servers.
      } catch (e: NetError) {
        lastError = e
      }
    }
    throw lastError ?: NetError.BadResponse("No Overpass endpoint")
  }

  companion object {
    val ENDPOINTS = listOf(
      "https://overpass-api.de/api/interpreter",
      "https://overpass.private.coffee/api/interpreter",
      "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )
  }
}

/**
 * Lets several stores share one fetcher: a tile asked for by two at once is fetched once, and
 * at most two fetches run together in all (public Overpass servers allow about two per user).
 */
class SharedTileFetcher(private val inner: TileFetcher, parallel: Int = 2) : TileFetcher {
  private val running = HashMap<TileId, CompletableDeferred<String>>()
  private val permits = Semaphore(parallel)

  override suspend fun fetch(tile: TileId): String {
    while (true) {
      val (result, mine) = synchronized(this) {
        running[tile]?.let { it to false } ?: CompletableDeferred<String>().also { running[tile] = it }.let { it to true }
      }
      if (!mine) {
        try {
          return result.await()
        } catch (e: CancellationException) {
          currentCoroutineContext().ensureActive()
          continue // The one fetching it was stopped: fetch it ourselves.
        }
      }
      try {
        return permits.withPermit { inner.fetch(tile) }.also { result.complete(it) }
      } catch (e: Throwable) {
        result.completeExceptionally(e)
        throw e
      } finally {
        synchronized(this) { running.remove(tile) }
      }
    }
  }
}

typealias OsmTileStore = TileStore<OsmTileData>

/** The store for OSM road and feature tiles. */
fun osmTileStore(fetcher: TileFetcher, cacheDir: File?, scope: CoroutineScope) =
  TileStore("OsmTiles", fetcher, OverpassParser::parse, cacheDir, scope)
