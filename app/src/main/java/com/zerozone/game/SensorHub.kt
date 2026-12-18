package com.zerozone.game

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlin.math.abs

/** GPS fix plus compass heading of the direction the back camera points (phone held upright). */
class SensorHub(context: Context) : SensorEventListener {
    var location by mutableStateOf<Location?>(null)
    var heading by mutableFloatStateOf(0f)
    var pitch by mutableFloatStateOf(0f)
    var speed by mutableFloatStateOf(0f)

    private val fused = LocationServices.getFusedLocationProviderClient(context)
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var declination = 0f
    private var started = false
    private var smoothed = Float.NaN

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val l = result.lastLocation ?: return
            location = l
            speed = if (l.hasSpeed()) l.speed else 0f
            declination = GeomagneticField(
                l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis(),
            ).declination
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (started) return
        started = true
        try {
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(500L)
                .build()
            fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            started = false
            return
        }
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        fused.removeLocationUpdates(callback)
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rot = FloatArray(9)
        val remapped = FloatArray(9)
        val orient = FloatArray(3)
        SensorManager.getRotationMatrixFromVector(rot, event.values)
        SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
        SensorManager.getOrientation(remapped, orient)
        val az = ((Math.toDegrees(orient[0].toDouble()).toFloat() + declination) + 360f) % 360f
        smoothed = if (smoothed.isNaN()) az else {
            val d = ((az - smoothed) % 360f + 540f) % 360f - 180f
            (smoothed + 0.25f * d + 360f) % 360f
        }
        if (abs(smoothed - heading) > 0.3f) heading = smoothed
        pitch = Math.toDegrees(orient[1].toDouble()).toFloat()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
