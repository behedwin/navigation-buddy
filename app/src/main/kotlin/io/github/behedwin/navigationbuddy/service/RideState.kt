package io.github.behedwin.navigationbuddy.service

import io.github.behedwin.navigationbuddy.geo.GeoPoint
import io.github.behedwin.navigationbuddy.location.LocationFix
import io.github.behedwin.navigationbuddy.location.LocationSourceType

/** Snapshot of a running ride, shown on the home and debug screens. */
data class RideState(
  val running: Boolean = false,
  val source: LocationSourceType? = null,
  val lastFix: LocationFix? = null,
  val headingDeg: Double = Double.NaN,
  val speedKmh: Double = 0.0,
  /** True while paused because of low speed (or the user paused the guide). */
  val paused: Boolean = false,
  val userPaused: Boolean = false,
  val lookahead: LookaheadSnapshot? = null,
  val candidates: List<CandidateSnapshot> = emptyList(),
  val alerts: List<CandidateSnapshot> = emptyList(),
  /** Text currently being spoken, if any. */
  val speaking: String? = null,
  /** Title of the next thing to be read, and how far away it is. */
  val nextTitle: String? = null,
  val nextDistanceM: Double? = null,
  /** Name/ref of the road we believe we're on. */
  val roadName: String? = null,
  val costRideUsd: Double = 0.0,
  val costMonthUsd: Double = 0.0,
  val costLimitReached: Boolean = false,
  /** Short human-readable problems ("No AI key", "Offline"...), as string resource keys. */
  val problems: Set<Problem> = emptySet(),
  val simProgressM: Double = 0.0,
  val simTotalM: Double = 0.0,
  val narrationsThisRide: Int = 0,
)

enum class Problem { NO_LLM_KEY, NO_TTS_KEY, OFFLINE, LLM_ERROR, TTS_ERROR, NO_ROAD_DATA, GPS_WEAK, COST_LIMIT,
  /** Shown by the home screen itself, not the ride: battery optimisation may stop long rides. */
  BATTERY_RESTRICTED,
}

/** What the lookahead currently believes lies ahead, for drawing. */
data class LookaheadSnapshot(
  val mode: String,
  val path: List<GeoPoint>,
  val sector: List<GeoPoint>,
  val widthM: Double,
  val roadSegments: List<List<GeoPoint>> = emptyList(),
)

data class CandidateSnapshot(
  val key: String,
  val title: String,
  val point: GeoPoint,
  val category: String,
  val source: String,
  val score: Double,
  val distanceAheadM: Double?,
  val status: String,
  /** What it is, in the spoken language ("kyrka", "vägarbete på väg 70"). */
  val label: String = "",
  /** A page to read more, if any. */
  val url: String? = null,
  val alert: Boolean = false,
  /** Status for the map: told, ready, writing or waiting. */
  val stage: Stage = Stage.WAITING,
) {
  enum class Stage { WAITING, WRITING, READY, TOLD }
}
