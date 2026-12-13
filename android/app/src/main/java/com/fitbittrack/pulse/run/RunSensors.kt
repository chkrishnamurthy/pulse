package com.fitbittrack.pulse.run

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/** What the user has allowed, asked fresh each time: it can change in the phone's settings at any moment. */
object RunPermissions {
    private fun has(context: Context, name: String) = ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED

    fun preciseLocation(context: Context) = has(context, Manifest.permission.ACCESS_FINE_LOCATION)
    fun anyLocation(context: Context) = preciseLocation(context) || has(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    fun steps(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || has(context, Manifest.permission.ACTIVITY_RECOGNITION)
    fun bluetooth(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || has(context, Manifest.permission.BLUETOOTH_CONNECT)

    /** The phone's location switch, apart from the app's permission. */
    fun locationOn(context: Context): Boolean {
        val m = context.getSystemService(LocationManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) m.isLocationEnabled
        else m.isProviderEnabled(LocationManager.GPS_PROVIDER)
    }
}

/** One GPS point every second while started. Main thread. */
class GpsSource(private val context: Context) {
    private val client by lazy { LocationServices.getFusedLocationProviderClient(context) }
    private var callback: LocationCallback? = null

    @SuppressLint("MissingPermission") // Checked right here.
    fun start(onPoint: (Location) -> Unit): Boolean {
        stop()
        if (!RunPermissions.anyLocation(context)) return false
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, INTERVAL_MS).setMinUpdateIntervalMillis(INTERVAL_MS).build()
        val c = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) = result.locations.forEach(onPoint)
        }
        return try {
            client.requestLocationUpdates(request, c, Looper.getMainLooper())
            callback = c
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun stop() {
        callback?.let { client.removeLocationUpdates(it) }
        callback = null
    }

    private companion object {
        const val INTERVAL_MS = 1_000L
    }
}

/** Height from the air-pressure sensor, once a second. Good for climb; the absolute height does not matter. */
class Barometer(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_PRESSURE)
    private var listener: ((Double) -> Unit)? = null
    private var last = 0L

    fun start(onHeight: (Double) -> Unit) {
        stop()
        val s = sensor ?: return
        listener = onHeight
        sensors?.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        sensors?.unregisterListener(this)
        listener = null
        last = 0
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.timestamp - last < 1_000_000_000L) return
        last = e.timestamp
        listener?.invoke(SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, e.values[0]).toDouble())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
