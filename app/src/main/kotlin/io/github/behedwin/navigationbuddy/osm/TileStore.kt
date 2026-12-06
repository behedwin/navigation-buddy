package io.github.behedwin.navigationbuddy.osm

import io.github.behedwin.navigationbuddy.net.NetError
import io.github.behedwin.navigationbuddy.util.Clock
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Source of raw tile text (cached as-is on disk). Separate so tests can feed recorded responses. */
fun interface TileFetcher {
  suspend fun fetch(tile: TileId): String
}

/**
 * Keeps tiles in memory (LRU) and on disk (gzip, 30-day TTL), and fetches missing ones in the
 * background, at most two at a time, with backoff after failures (fair use of public services).
 * The disk holds the fetcher's raw text; [decode] turns it into [T].
 */
class TileStore<T : Any>(
  private val name: String,
  private val fetcher: TileFetcher,
  private val decode: (TileId, String) -> T,
  private val cacheDir: File?,
  private val scope: CoroutineScope,
  private val clock: Clock = Clock.System,
  private val maxInMemory: Int = 40,
  private val ttlMs: Long = 30L * 24 * 3600 * 1000,
) {
  private val memory = object : LinkedHashMap<TileId, T>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TileId, T>?) = size > maxInMemory
  }
  private val inFlight = HashMap<TileId, Job>()
  private val failedUntil = HashMap<TileId, Long>()
  private val failures = HashMap<TileId, Int>()
  private val permits = Semaphore(2)

  /** Increments every time a tile is added, so dependents can rebuild. */
  private val mutableVersion = MutableStateFlow(0)
  val version: StateFlow<Int> = mutableVersion

  private val mutableBusy = MutableStateFlow(false)
  /** True while tiles asked for with [request] are still on their way. */
  val busy: StateFlow<Boolean> = mutableBusy

  /** Last network problem, cleared on success. */
  val lastError = MutableStateFlow<NetError?>(null)

  @Synchronized fun loaded(): List<T> = memory.values.toList()

  @Synchronized fun get(t: TileId): T? = memory[t]

  @Synchronized fun has(t: TileId) = memory.containsKey(t)

  /** Requests the given tiles; returns immediately. Already loaded or failing tiles are skipped. */
  fun request(tiles: Collection<TileId>) {
    for (t in tiles) {
      synchronized(this) {
        // Reading the tile also marks it as recently used, so tiles still wanted stay in memory.
        if (memory[t] != null || inFlight.containsKey(t)) return@synchronized
        val until = failedUntil[t]
        if (until != null && clock.nowMs() < until) return@synchronized
        // Registered before it starts, so a job that finishes at once still clears its entry.
        val job = scope.launch(start = CoroutineStart.LAZY) { load(t) }
        inFlight[t] = job
        mutableBusy.value = true
        job.start()
      }
    }
  }

  /**
   * Like [request], but also stops fetching tiles asked for earlier that are not in [tiles]
   * (the map has moved on), so what is on screen now comes first.
   */
  fun focus(tiles: Collection<TileId>) {
    val keep = tiles.toSet()
    synchronized(this) { inFlight.filterKeys { it !in keep }.values.forEach { it.cancel() } }
    request(tiles)
  }

  /** Loads a tile and waits for it (used by GPX prefetch and tests). */
  suspend fun load(t: TileId): T? {
    get(t)?.let { return it }
    try {
      val data = readDisk(t) ?: permits.withPermit {
        val text = fetcher.fetch(t)
        val parsed = withContext(Dispatchers.Default) { decode(t, text) }
        writeDisk(t, text)
        parsed
      }
      synchronized(this) {
        memory[t] = data
        failures.remove(t); failedUntil.remove(t)
      }
      lastError.value = null
      mutableVersion.value++
      return data
    } catch (e: NetError) {
      synchronized(this) {
        val n = (failures[t] ?: 0) + 1
        failures[t] = n
        failedUntil[t] = clock.nowMs() + (15_000L shl (n - 1).coerceAtMost(5))
      }
      lastError.value = e
      Log.w(name, "Tile $t failed", e)
      return null
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(name, "Tile $t parse error", e)
      synchronized(this) { failedUntil[t] = clock.nowMs() + 60_000 }
      return null
    } finally {
      synchronized(this) {
        inFlight.remove(t)
        mutableBusy.value = inFlight.isNotEmpty()
      }
    }
  }

  private fun file(t: TileId) = cacheDir?.let { File(it, "$t.json.gz") }

  private suspend fun readDisk(t: TileId): T? = withContext(Dispatchers.IO) {
    val f = file(t) ?: return@withContext null
    if (!f.exists() || clock.nowMs() - f.lastModified() > ttlMs) return@withContext null
    runCatching {
      val text = GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() }
      decode(t, text)
    }.getOrNull()
  }

  private suspend fun writeDisk(t: TileId, text: String) = withContext(Dispatchers.IO) {
    val f = file(t) ?: return@withContext
    runCatching {
      f.parentFile?.mkdirs()
      // Two stores share the road cache, so each write gets its own temporary file.
      val tmp = File.createTempFile(f.name, ".tmp", f.parentFile)
      GZIPOutputStream(tmp.outputStream()).bufferedWriter().use { it.write(text) }
      if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }.onFailure { Log.w(name, "Could not cache tile $t", it) }
  }

  /** Waits until no fetch is running (tests). */
  suspend fun awaitIdle() {
    while (true) {
      val jobs = synchronized(this) { inFlight.values.toList() }
      if (jobs.isEmpty()) return
      jobs.joinAll()
    }
  }

  fun clearDisk() {
    cacheDir?.listFiles()?.forEach { it.delete() }
  }
}
