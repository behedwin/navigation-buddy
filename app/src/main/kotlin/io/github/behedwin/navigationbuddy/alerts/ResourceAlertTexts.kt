package io.github.behedwin.navigationbuddy.alerts

import android.content.Context
import android.content.res.Configuration
import io.github.behedwin.navigationbuddy.R
import java.util.Locale

/** [AlertTexts] from string resources in the narration language. */
class ResourceAlertTexts(private val context: Context) : AlertTexts {
  private val byLang = HashMap<String, Context>()

  private fun ctx(lang: String): Context = synchronized(byLang) {
    byLang.getOrPut(lang) {
      val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
      context.createConfigurationContext(config)
    }
  }

  override fun get(s: AlertString, lang: String, vararg args: Any): String = ctx(lang).getString(res(s), *args)

  override fun distance(meters: Int?, lang: String): String? {
    val c = ctx(lang)
    return when {
      meters == null -> null
      meters < 1_000 -> c.getString(R.string.dist_m, meters)
      meters == 1_000 -> c.getString(R.string.dist_one_km)
      else -> c.getString(R.string.dist_km, java.text.NumberFormat.getNumberInstance(Locale.forLanguageTag(lang)).format(meters / 1000.0))
    }
  }

  private fun res(s: AlertString): Int = when (s) {
    AlertString.IN -> R.string.alert_in
    AlertString.HERE -> R.string.alert_here
    AlertString.ON_ROAD -> R.string.alert_on_road
    AlertString.ROAD_NUMBER -> R.string.alert_road_number
    AlertString.LEFT -> R.string.alert_left
    AlertString.RIGHT -> R.string.alert_right
    AlertString.NAMED -> R.string.alert_named
    AlertString.CLOSURE -> R.string.alert_closure
    AlertString.ACCIDENT -> R.string.alert_accident
    AlertString.ANIMAL_ON_ROAD -> R.string.alert_animal_on_road
    AlertString.OBSTACLE -> R.string.alert_obstacle
    AlertString.SLIPPERY -> R.string.alert_slippery
    AlertString.TRAFFIC_MESSAGE -> R.string.alert_traffic_message
    AlertString.RESTRICTION -> R.string.alert_restriction
    AlertString.ROADWORK -> R.string.alert_roadwork
    AlertString.ROAD_CONDITION -> R.string.alert_road_condition
    AlertString.SPEED_CAMERA -> R.string.alert_speed_camera
    AlertString.SPEED_CAMERA_LIMIT -> R.string.alert_speed_camera_limit
    AlertString.WILDLIFE_ZONE -> R.string.alert_wildlife_zone
    AlertString.FERRY -> R.string.alert_ferry
    AlertString.NEXT_DEPARTURE -> R.string.alert_next_departure
    AlertString.TRAFFIC_LIGHT -> R.string.alert_traffic_light
    AlertString.FUEL -> R.string.alert_fuel
    AlertString.CHARGING -> R.string.alert_charging
    AlertString.WEATHER_WARNING -> R.string.alert_weather_warning
    AlertString.WEATHER_AHEAD -> R.string.alert_weather_ahead
    AlertString.STATUS_INTRO -> R.string.alert_status_intro
    AlertString.STATUS_SPEED_ON -> R.string.alert_status_speed_on
    AlertString.STATUS_SPEED -> R.string.alert_status_speed
    AlertString.STATUS_ON -> R.string.alert_status_on
    AlertString.STATUS_LIMIT -> R.string.alert_status_limit
    AlertString.STATUS_HEADING -> R.string.alert_status_heading
    AlertString.DIR_N -> R.string.alert_dir_n
    AlertString.DIR_NE -> R.string.alert_dir_ne
    AlertString.DIR_E -> R.string.alert_dir_e
    AlertString.DIR_SE -> R.string.alert_dir_se
    AlertString.DIR_S -> R.string.alert_dir_s
    AlertString.DIR_SW -> R.string.alert_dir_sw
    AlertString.DIR_W -> R.string.alert_dir_w
    AlertString.DIR_NW -> R.string.alert_dir_nw
    AlertString.STATUS_SO_FAR -> R.string.alert_status_so_far
    AlertString.STATUS_DISTANCE -> R.string.alert_status_distance
    AlertString.STATUS_DURATION -> R.string.alert_status_duration
    AlertString.STATUS_AVERAGE -> R.string.alert_status_average
    AlertString.STATUS_CLOCK -> R.string.alert_status_clock
    AlertString.KM -> R.string.alert_km
    AlertString.MINUTE_ONE -> R.string.alert_minute_one
    AlertString.MINUTES -> R.string.alert_minutes
    AlertString.HOUR_ONE -> R.string.alert_hour_one
    AlertString.HOURS -> R.string.alert_hours
    AlertString.AND -> R.string.alert_and
    AlertString.LEVEL_YELLOW -> R.string.alert_level_yellow
    AlertString.LEVEL_ORANGE -> R.string.alert_level_orange
    AlertString.LEVEL_RED -> R.string.alert_level_red
    AlertString.WX_RAIN -> R.string.wx_rain
    AlertString.WX_HEAVY_RAIN -> R.string.wx_heavy_rain
    AlertString.WX_SNOW -> R.string.wx_snow
    AlertString.WX_SLEET -> R.string.wx_sleet
    AlertString.WX_THUNDER -> R.string.wx_thunder
    AlertString.WX_FOG -> R.string.wx_fog
    AlertString.WX_WIND -> R.string.wx_wind
    AlertString.WX_FREEZING -> R.string.wx_freezing
    AlertString.ANIMAL_MOOSE -> R.string.animal_moose
    AlertString.ANIMAL_DEER -> R.string.animal_deer
    AlertString.ANIMAL_BOAR -> R.string.animal_boar
    AlertString.ANIMAL_REINDEER -> R.string.animal_reindeer
  }
}
