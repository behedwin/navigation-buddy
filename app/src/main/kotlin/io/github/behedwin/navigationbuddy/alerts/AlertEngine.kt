package io.github.behedwin.navigationbuddy.alerts

import io.github.behedwin.navigationbuddy.geo.Geo
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.settings.Defaults
import io.github.behedwin.navigationbuddy.settings.Settings
import kotlin.math.abs

/**
 * Decides whether an alert lies ahead of us and how far (PLAN 4.4). Within the corridor the
 * predicted road decides. Beyond it, an alert counts when it is on the same road number and
 * roughly straight ahead, or on the planned GPX route. Pure logic, no Android.
 */
object AlertMatcher {
  fun match(a: Alert, ctx: AlertContext, leadM: Double): AlertHit? {
    if (a.points.isEmpty()) return null
    if (a.area) return area(a, ctx, leadM)
    ctx.corridor?.let { c -> inCorridor(a, c)?.let { return it } }
    ctx.routeAhead?.let { r -> onRoute(a, r)?.let { return it } }
    return byRoadRef(a, ctx, leadM)
  }

  private fun inCorridor(a: Alert, c: Corridor): AlertHit? {
    var best: AlertHit? = null
    for (p in a.points) {
      val h = c.locate(p) ?: continue
      if (best == null || h.aheadM < best.aheadM) best = AlertHit(h.aheadM, h.relativeBearing, h.onPath, h.sideM)
    }
    // A long stretch whose vertices lie outside the corridor can still cross our road.
    if (best == null && a.points.size >= 2 && c.path.size >= 2) {
      val path = Geo.resample(c.path, LINE_TOLERANCE_M)
      var along = 0.0
      for (i in path.indices) {
        if (i > 0) along += Geo.distance(path[i - 1], path[i])
        val pr = Geo.project(path[i], a.points) ?: continue
        if (pr.crossMeters <= LINE_TOLERANCE_M) return AlertHit(along, 0.0, true)
      }
    }
    return best
  }

  private fun onRoute(a: Alert, route: List<GeoPoint>): AlertHit? {
    var best: AlertHit? = null
    for (p in a.points) {
      val pr = Geo.project(p, route) ?: continue
      if (pr.crossMeters <= ROUTE_TOLERANCE_M && (best == null || pr.alongMeters < best.aheadM)) best = AlertHit(pr.alongMeters, 0.0, true)
    }
    return best
  }

  private fun byRoadRef(a: Alert, ctx: AlertContext, leadM: Double): AlertHit? {
    val ref = a.roadRef ?: return null
    if (ctx.headingDeg.isNaN()) return null
    if (ref !in RoadRef.all(ctx.corridor?.roadRef)) return null
    var best: AlertHit? = null
    for (p in a.points) {
      val d = Geo.distance(ctx.position, p)
      if (d > leadM) continue
      val rel = Geo.angleDiff(ctx.headingDeg, Geo.bearing(ctx.position, p))
      if (abs(rel) > Defaults.ALERT_ROAD_REF_ANGLE) continue
      if (best == null || d < best.aheadM) best = AlertHit(d, rel, false)
    }
    return best
  }

  private fun area(a: Alert, ctx: AlertContext, leadM: Double): AlertHit? {
    val p = a.points.first()
    val d = Geo.distance(ctx.position, p)
    if (d > leadM) return null
    val rel = if (d < 1 || ctx.headingDeg.isNaN()) 0.0 else Geo.angleDiff(ctx.headingDeg, Geo.bearing(ctx.position, p))
    if (ctx.headingDeg.isNaN() && d >= Defaults.ALERT_AREA_HERE_M) return null
    return if (d < Defaults.ALERT_AREA_HERE_M || abs(rel) <= Defaults.ALERT_AREA_ANGLE) AlertHit(d, rel, false) else null
  }

  private const val LINE_TOLERANCE_M = 60.0
  private const val ROUTE_TOLERANCE_M = 150.0
}

/**
 * Collects alerts from every enabled source and returns those due now: in an enabled category,
 * within its lead distance, and not yet told during this ride (unless changed). Things that come
 * in clusters (traffic lights at one junction, fuel stations in a town) are told once per
 * [Defaults.alertSpacing]. Not thread-safe: call from one coroutine.
 */
class AlertEngine(private val providers: List<AlertProvider>) {
  private val told = HashMap<String, String>()
  private val toldSpots = ArrayList<Pair<AlertType, GeoPoint>>()

  /** Alerts ahead within twice their lead distance, for the debug screen. */
  var nearby: List<DueAlert> = emptyList()
    private set

  fun update(ctx: AlertContext): List<DueAlert> {
    val settings = ctx.settings
    val active = providers.filter { it.enabled(settings) }
    active.forEach { it.update(ctx) }
    val near = ArrayList<DueAlert>()
    val due = ArrayList<DueAlert>()
    for (a in active.flatMap { it.current() }) {
      val cfg = settings.content.config(a.type.category)
      if (!cfg.enabled) continue
      if (a.validUntilMs != null && a.validUntilMs < ctx.nowMs) continue
      val lead = cfg.leadMeters.toDouble().coerceAtLeast(Defaults.ALERT_MIN_LEAD_M)
      val hit = AlertMatcher.match(a, ctx, lead * 2) ?: continue
      if (a.type.onRoadOnly && (!hit.onPath || hit.sideM > Defaults.ALERT_ON_ROAD_M)) continue
      val d = DueAlert(a, hit)
      near += d
      if (hit.aheadM <= lead && told[a.id] != a.version && !nearTold(a)) due += d
    }
    nearby = near.sortedBy { it.hit.aheadM }
    return due.sortedWith(compareByDescending<DueAlert> { it.alert.type.priority }.thenBy { it.hit.aheadM })
  }

  private fun nearTold(a: Alert): Boolean {
    val spacing = Defaults.alertSpacing(a.type)
    if (spacing <= 0) return false
    val p = a.points.first()
    return toldSpots.any { (t, q) -> t == a.type && Geo.distance(p, q) < spacing }
  }

  fun markTold(a: Alert) {
    told[a.id] = a.version
    toldSpots += a.type to a.points.first()
  }

  fun isTold(a: Alert) = told[a.id] == a.version
}
