package io.github.behedwin.navigationbuddy.location

import android.content.Context
import io.github.behedwin.navigationbuddy.settings.DevSettings
import io.github.behedwin.navigationbuddy.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Creates simulated location sources from bundled demo routes or imported GPX files, and keeps
 * a handle to the running one so the debug screen can change speed or pause it.
 */
class SimulationManager(private val context: Context) {
  private val current = MutableStateFlow<GpxSimLocationSource?>(null)
  val running: StateFlow<GpxSimLocationSource?> = current

  /** Bundled demo routes (assets/routes/). */
  fun demoRoutes(): List<String> = context.assets.list("routes")?.filter { it.endsWith(".gpx") }?.sorted() ?: emptyList()

  fun routesDir(): File = File(context.filesDir, "routes").apply { mkdirs() }

  fun load(ref: String): GpxRoute? = runCatching {
    when {
      ref.startsWith("asset:") -> context.assets.open("routes/" + ref.removePrefix("asset:")).use(GpxParser::parse)
      else -> File(routesDir(), "$ref.gpx").inputStream().use(GpxParser::parse)
    }
  }.onFailure { Log.w("Sim", "Could not load route", it) }.getOrNull()

  fun create(dev: DevSettings): GpxSimLocationSource? {
    val route = load(dev.simRoute) ?: load("asset:" + (demoRoutes().firstOrNull() ?: return null)) ?: return null
    val src = GpxSimLocationSource(route.line, route.points.map { it.timeMs }, defaultSpeedKmh = dev.simSpeedKmh)
    src.speedFactor.value = dev.simSpeedFactor
    current.value = src
    return src
  }
}
