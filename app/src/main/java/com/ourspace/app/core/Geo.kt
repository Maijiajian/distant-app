package com.ourspace.app.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_R = 6371.0088

    /** 经纬度大圆距离（公里） */
    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_R * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun formatDistance(km: Double, useMeters: Boolean = km < 1.0): String {
        return if (useMeters) {
            val m = km * 1000
            if (m < 1000) "${"%.0f".format(m)} m" else "${"%.1f".format(km)} km"
        } else {
            val s = if (km >= 100) "%.1f" else "%.2f"
            "${s.format(km)} km"
        }
    }
}
