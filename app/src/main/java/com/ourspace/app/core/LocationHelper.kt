package com.ourspace.app.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object LocationHelper {
    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun currentLocation(ctx: Context, timeoutMs: Long = 8000): Location? = withContext(Dispatchers.IO) {
        if (!hasPermission(ctx)) return@withContext null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).filter { p ->
            try { lm.isProviderEnabled(p) || p == LocationManager.PASSIVE_PROVIDER } catch (e: Exception) { false }
        }
        var best: Location? = providers.mapNotNull { p ->
            try { lm.getLastKnownLocation(p) } catch (e: Exception) { null }
        }.maxByOrNull { it.time }

        val fresh: Location? = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                var done = false
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (!done) {
                            done = true
                            try { lm.removeUpdates(this) } catch (e: Exception) {}
                            if (cont.isActive) cont.resume(location)
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                try {
                    val provider = when {
                        providers.contains(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                        providers.contains(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                        else -> providers.firstOrNull() ?: LocationManager.PASSIVE_PROVIDER
                    }
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                    cont.invokeOnCancellation {
                        try { lm.removeUpdates(listener) } catch (e: Exception) {}
                    }
                } catch (e: Exception) {
                    if (!done) {
                        done = true
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
        if (fresh != null && (best == null || fresh.time >= best!!.time)) best = fresh
        // 最后再取一次最新的 last known
        providers.mapNotNull { p ->
            try { lm.getLastKnownLocation(p) } catch (e: Exception) { null }
        }.maxByOrNull { it.time }?.let { if (best == null || it.time > best!!.time) best = it }
        best
    }
}
