package org.byosreal.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun Context.currentLocality(): String? = withTimeoutOrNull(6_000) {
    if (!Geocoder.isPresent()) return@withTimeoutOrNull null
    val manager = getSystemService(LocationManager::class.java) ?: return@withTimeoutOrNull null
    val position = suspendCancellableCoroutine<Location?> { result ->
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            result.resume(null)
            return@suspendCancellableCoroutine
        }
        val signal = CancellationSignal()
        result.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(
            manager, LocationManager.NETWORK_PROVIDER, signal, ContextCompat.getMainExecutor(this@currentLocality),
        ) { result.resume(it) }
    } ?: return@withTimeoutOrNull null
    val geocoder = Geocoder(applicationContext)
    suspendCancellableCoroutine { result ->
        Dispatchers.IO.asExecutor().execute {
            if (!result.isActive) return@execute
            @Suppress("DEPRECATION")
            val name = runCatching {
                geocoder.getFromLocation(position.latitude, position.longitude, 1)?.firstOrNull()?.locality
            }.getOrNull()
            result.resume(name)
        }
    }
}
