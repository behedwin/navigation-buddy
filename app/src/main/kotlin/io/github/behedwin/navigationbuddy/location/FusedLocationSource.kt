package io.github.behedwin.navigationbuddy.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import io.github.behedwin.navigationbuddy.geo.GeoPoint
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Real GPS through Play Services, about 1 Hz. Requires location permission. [preview] is the
 * gentler mode the map uses when no ride runs: balanced accuracy, every few seconds, starting
 * with the last known position so the map shows something at once.
 */
class FusedLocationSource(private val context: Context, private val preview: Boolean = false) : LocationSource {
  override val type = LocationSourceType.GPS

  @SuppressLint("MissingPermission") // Checked by the caller before the service starts.
  override fun fixes(): Flow<LocationFix> = callbackFlow {
    val client = LocationServices.getFusedLocationProviderClient(context)
    val request = (
      if (preview) LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 3000L).setMinUpdateIntervalMillis(1000L)
      else LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).setMinUpdateIntervalMillis(500L)
      )
      .setWaitForAccurateLocation(false)
      .build()
    fun send(l: Location) {
      trySend(
        LocationFix(
          point = GeoPoint(l.latitude, l.longitude),
          timeMs = l.time,
          speedMps = if (l.hasSpeed()) l.speed.toDouble() else Double.NaN,
          bearingDeg = if (l.hasBearing()) l.bearing.toDouble() else Double.NaN,
          accuracyM = if (l.hasAccuracy()) l.accuracy.toDouble() else 50.0,
        ),
      )
    }
    val callback = object : LocationCallback() {
      override fun onLocationResult(result: LocationResult) = result.locations.forEach(::send)
    }
    if (preview) client.lastLocation.addOnSuccessListener { it?.let(::send) }
    client.requestLocationUpdates(request, callback, Looper.getMainLooper())
    awaitClose { client.removeLocationUpdates(callback) }
  }
}
