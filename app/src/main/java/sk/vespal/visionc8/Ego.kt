package sk.vespal.visionc8

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.Surface

/** Vlastný pohyb: rýchlosť z GPS a otáčanie telefónu z gyroskopu. */
class Ego(private val ctx: Context) : LocationListener, SensorEventListener {
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    @Volatile private var gps = 0f
    @Volatile private var gpsAt = 0L
    private var gyroAt = 0L

    /** natočenie doprava v radiánoch */
    @Volatile var heading = 0f; private set
    @Volatile var rotation = Surface.ROTATION_0

    /** rýchlosť v m/s, null = bez signálu GPS */
    val speed: Float?
        get() = if (gpsAt == 0L || SystemClock.elapsedRealtime() - gpsAt > 4000) null else if (gps < 0.8f) 0f else gps

    @SuppressLint("MissingPermission")
    fun start() {
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this, Looper.getMainLooper())
            } catch (e: Exception) { /* telefón bez GPS */ }
        }
    }

    fun stop() {
        sm.unregisterListener(this)
        lm.removeUpdates(this)
        gyroAt = 0L
    }

    override fun onLocationChanged(l: Location) {
        if (l.hasSpeed()) { gps = l.speed; gpsAt = SystemClock.elapsedRealtime() }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val last = gyroAt
        gyroAt = e.timestamp
        if (last == 0L) return
        val dt = ((e.timestamp - last) / 1e9f).coerceIn(0f, 0.1f)
        val up = when (rotation) {              // otáčanie okolo zvislej osi displeja
            Surface.ROTATION_90 -> e.values[0]
            Surface.ROTATION_180 -> -e.values[1]
            Surface.ROTATION_270 -> -e.values[0]
            else -> e.values[1]
        }
        heading -= up * dt
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}
    @Deprecated("Staršie verzie Androidu")
    override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
}
