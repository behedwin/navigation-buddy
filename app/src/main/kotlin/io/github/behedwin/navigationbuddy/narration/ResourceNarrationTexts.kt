package io.github.behedwin.navigationbuddy.narration

import android.content.Context
import android.content.res.Configuration
import io.github.behedwin.navigationbuddy.R
import io.github.behedwin.navigationbuddy.poi.PoiKind
import java.util.Locale

/** [NarrationTexts] from string resources in the narration language (not the UI language). */
class ResourceNarrationTexts(private val context: Context) : NarrationTexts {
  private val byLang = HashMap<String, Context>()

  private fun ctx(lang: String): Context = synchronized(byLang) {
    byLang.getOrPut(lang) {
      val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
      context.createConfigurationContext(config)
    }
  }

  override fun kindLabel(kind: PoiKind, lang: String): String = ctx(lang).getString(res(kind))

  override fun place(title: String, kindLabel: String, lang: String): String = ctx(lang).getString(R.string.narration_place, title, kindLabel)

  override fun direction(side: Side, distanceM: Int?, lang: String): String {
    val c = ctx(lang)
    val dir = c.getString(when (side) { Side.LEFT -> R.string.dir_left; Side.RIGHT -> R.string.dir_right; Side.AHEAD -> R.string.dir_ahead })
    val dist = when {
      distanceM == null -> return c.getString(R.string.dir_only, dir)
      distanceM < 1_000 -> c.getString(R.string.dist_m, distanceM)
      distanceM == 1_000 -> c.getString(R.string.dist_one_km)
      else -> c.getString(R.string.dist_km, java.text.NumberFormat.getNumberInstance(Locale.forLanguageTag(lang)).format(distanceM / 1000.0))
    }
    return c.getString(R.string.dir_with_dist, dir, dist)
  }

  private fun res(kind: PoiKind): Int = when (kind) {
    PoiKind.CASTLE -> R.string.poi_kind_castle
    PoiKind.MANOR -> R.string.poi_kind_manor
    PoiKind.RUIN -> R.string.poi_kind_ruin
    PoiKind.FORT -> R.string.poi_kind_fort
    PoiKind.HILLFORT -> R.string.poi_kind_hillfort
    PoiKind.RUNESTONE -> R.string.poi_kind_runestone
    PoiKind.ROCK_CARVING -> R.string.poi_kind_rock_carving
    PoiKind.BURIAL_GROUND -> R.string.poi_kind_burial_ground
    PoiKind.ARCHAEOLOGICAL_SITE -> R.string.poi_kind_archaeological_site
    PoiKind.BATTLEFIELD -> R.string.poi_kind_battlefield
    PoiKind.MONUMENT -> R.string.poi_kind_monument
    PoiKind.MEMORIAL -> R.string.poi_kind_memorial
    PoiKind.TRADITION_SITE -> R.string.poi_kind_tradition_site
    PoiKind.HISTORIC_OTHER -> R.string.poi_kind_historic_other
    PoiKind.LANDMARK -> R.string.poi_kind_landmark
    PoiKind.ATTRACTION -> R.string.poi_kind_attraction
    PoiKind.ARTWORK -> R.string.poi_kind_artwork
    PoiKind.CHURCH -> R.string.poi_kind_church
    PoiKind.CHAPEL -> R.string.poi_kind_chapel
    PoiKind.MONASTERY -> R.string.poi_kind_monastery
    PoiKind.MUSEUM -> R.string.poi_kind_museum
    PoiKind.VIEWPOINT -> R.string.poi_kind_viewpoint
    PoiKind.PEAK -> R.string.poi_kind_peak
    PoiKind.WATERFALL -> R.string.poi_kind_waterfall
    PoiKind.LAKE -> R.string.poi_kind_lake
    PoiKind.RIVER -> R.string.poi_kind_river
    PoiKind.ISLAND -> R.string.poi_kind_island
    PoiKind.NATURE_RESERVE -> R.string.poi_kind_nature_reserve
    PoiKind.NATURE_OTHER -> R.string.poi_kind_nature_other
    PoiKind.CITY -> R.string.poi_kind_city
    PoiKind.TOWN -> R.string.poi_kind_town
    PoiKind.VILLAGE -> R.string.poi_kind_village
    PoiKind.HAMLET -> R.string.poi_kind_hamlet
    PoiKind.PARISH -> R.string.poi_kind_parish
    PoiKind.MUNICIPALITY -> R.string.poi_kind_municipality
  }
}
