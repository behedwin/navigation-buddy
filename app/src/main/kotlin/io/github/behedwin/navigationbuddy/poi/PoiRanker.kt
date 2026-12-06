package io.github.behedwin.navigationbuddy.poi

import io.github.behedwin.navigationbuddy.lookahead.Corridor
import io.github.behedwin.navigationbuddy.lookahead.CorridorHit
import io.github.behedwin.navigationbuddy.settings.CategoryKind
import io.github.behedwin.navigationbuddy.settings.ContentSettings
import io.github.behedwin.navigationbuddy.settings.Interest
import kotlin.math.ln
import kotlin.math.min

/** A place in the corridor with its score. */
data class RankedPoi(val poi: Poi, val hit: CorridorHit, val score: Double)

/**
 * Scores places in the corridor (PLAN 4.2):
 * category weight × type weight × text factor × interest boost
 * − distance from the centre line − sector-only penalty − same kind recently.
 * Places told within the repeat window and disabled categories are left out.
 */
object PoiRanker {
  const val SIDE_PENALTY = 0.3
  const val SECTOR_ONLY_PENALTY = 0.3
  const val RECENT_KIND_PENALTY = 0.3
  const val INTEREST_BOOST = 1.25
  const val MULTI_SOURCE_BONUS = 0.1

  private val interestKinds: Map<Interest, Set<PoiKind>> = mapOf(
    Interest.HISTORY to setOf(
      PoiKind.CASTLE, PoiKind.MANOR, PoiKind.RUIN, PoiKind.FORT, PoiKind.HILLFORT, PoiKind.RUNESTONE,
      PoiKind.ROCK_CARVING, PoiKind.BURIAL_GROUND, PoiKind.ARCHAEOLOGICAL_SITE, PoiKind.BATTLEFIELD,
    ),
    Interest.ARCHITECTURE to setOf(PoiKind.CHURCH, PoiKind.CHAPEL, PoiKind.MONASTERY, PoiKind.CASTLE, PoiKind.MANOR),
    Interest.NATURE to setOf(PoiKind.VIEWPOINT, PoiKind.PEAK, PoiKind.WATERFALL, PoiKind.LAKE, PoiKind.NATURE_RESERVE, PoiKind.ISLAND),
    Interest.GEOLOGY to setOf(PoiKind.PEAK, PoiKind.NATURE_OTHER, PoiKind.WATERFALL),
    Interest.CULTURE to setOf(PoiKind.MUSEUM, PoiKind.ARTWORK, PoiKind.TRADITION_SITE, PoiKind.MONUMENT),
    Interest.CURIOSITIES to setOf(PoiKind.TRADITION_SITE, PoiKind.ATTRACTION, PoiKind.LANDMARK),
  )

  fun textFactor(p: Poi): Double {
    if (p.textLength <= 0) return 0.5
    // 300 chars → ~0.6, 3 000 → ~0.85, 30 000 → 1.1
    val f = 0.6 + 0.11 * ln(p.textLength / 300.0).coerceAtLeast(0.0)
    return min(f, 1.2) + if (p.sources.size > 1) MULTI_SOURCE_BONUS else 0.0
  }

  fun rank(
    pois: List<Poi>,
    corridor: Corridor,
    content: ContentSettings,
    interests: Set<Interest>,
    /** Keys (and Wikidata ids) told within the repeat window. */
    told: Set<String> = emptySet(),
    /** Kinds told most recently (newest last). */
    recentKinds: List<PoiKind> = emptyList(),
  ): List<RankedPoi> {
    val boosted = interests.flatMap { interestKinds[it] ?: emptySet() }.toSet()
    val recent = recentKinds.takeLast(2).toSet()
    val box = corridor.bbox()
    val out = ArrayList<RankedPoi>()
    for (p in pois) {
      if (p.category.kind != CategoryKind.STORY) continue
      val cfg = content.config(p.category)
      if (!cfg.enabled) continue
      if (p.key in told || (p.wikidata != null && p.wikidata in told)) continue
      if (!box.contains(p.point)) continue
      val hit = corridor.locate(p.point) ?: continue
      var s = cfg.weight.factor * p.kind.typeWeight * textFactor(p)
      if (p.kind in boosted) s *= INTEREST_BOOST
      s -= SIDE_PENALTY * (hit.sideM / corridor.bufferM.coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
      if (!hit.onPath && corridor.path.size >= 2) s -= SECTOR_ONLY_PENALTY
      if (p.kind in recent) s -= RECENT_KIND_PENALTY
      out.add(RankedPoi(p, hit, s))
    }
    return out.sortedByDescending { it.score }
  }
}
