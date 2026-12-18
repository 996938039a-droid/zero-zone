package com.zerozone.game

import kotlin.math.*

object Geo {
    private const val R = 6371000.0

    fun distance(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * R * asin(min(1.0, sqrt(a)))
    }

    /** Compass bearing from point 1 to point 2, 0..360. */
    fun bearing(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val y = sin(Math.toRadians(lng2 - lng1)) * cos(Math.toRadians(lat2))
        val x = cos(Math.toRadians(lat1)) * sin(Math.toRadians(lat2)) -
            sin(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * cos(Math.toRadians(lng2 - lng1))
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** a - b wrapped to -180..180. */
    fun signedDiff(a: Double, b: Double): Double = ((a - b) % 360 + 540) % 360 - 180

    /** East and north offsets in metres of (lat, lng) from the origin. */
    fun toMeters(lat0: Double, lng0: Double, lat: Double, lng: Double): Pair<Double, Double> {
        val north = (lat - lat0) * 111320.0
        val east = (lng - lng0) * 111320.0 * cos(Math.toRadians(lat0))
        return Pair(east, north)
    }
}
