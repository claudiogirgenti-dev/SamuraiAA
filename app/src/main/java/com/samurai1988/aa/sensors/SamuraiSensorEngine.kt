package com.samurai1988.aa.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.samurai1988.aa.data.ExternalNavInfo
import com.samurai1988.aa.data.TelemetrySnapshot
import com.samurai1988.aa.data.TrailPoint
import com.samurai1988.aa.data.TrailStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.max

/** I sensori sono quelli del telefono che esegue l'app, non quelli dell'unità Android Auto. */
object SamuraiSensorEngine : SensorEventListener, LocationListener {
    private const val PREFS_NAME = "samurai_aa_prefs"
    private const val KEY_ODO = "odometer_km"
    private const val KEY_ROLL_OFF = "roll_offset"
    private const val KEY_PITCH_OFF = "pitch_offset"
    private const val FIX_TIMEOUT_MS = 12_000L
    private val _state = MutableStateFlow(TelemetrySnapshot())
    val state: StateFlow<TelemetrySnapshot> = _state.asStateFlow()
    private val handler = Handler(Looper.getMainLooper())
    private val owners = mutableSetOf<Any>()
    private var appContext: Context? = null
    private var sensorManager: SensorManager? = null
    private var locationManager: LocationManager? = null
    private var store: TrailStore? = null
    private var listening = false
    private var gpsRegistered = false
    private var lastLocation: Location? = null
    private var lastFixElapsed = 0L
    private var lastReceivedNanos = 0L
    private var newSegment = true
    private var gravityInitialized = false
    private val gravity = FloatArray(3)
    private var rawRoll = 0f
    private var rawPitch = 0f

    private val watchdog = object : Runnable {
        override fun run() {
            if (!listening) return
            if (_state.value.hasGpsFix && SystemClock.elapsedRealtime() - lastFixElapsed > FIX_TIMEOUT_MS) {
                lastLocation = null
                newSegment = true
                _state.update { it.copy(hasGpsFix = false, hasHeading = false, speedKmh = 0f, gpsStatus = "GPS: segnale perso") }
            }
            if (!gpsRegistered) registerLocation()
            handler.postDelayed(this, 2000L)
        }
    }

    private fun initialize(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        sensorManager = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _state.update { it.copy(odometerKm = prefs.getString(KEY_ODO, null)?.toDoubleOrNull() ?: 0.0,
            rollOffset = prefs.getFloat(KEY_ROLL_OFF, 0f), pitchOffset = prefs.getFloat(KEY_PITCH_OFF, 0f)) }
        store = TrailStore(app).also { it.load(::onStoreResult) }
    }

    fun acquire(context: Context, owner: Any) {
        initialize(context)
        if (!owners.add(owner)) return
        if (!listening) {
            listening = true
            val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            gravityInitialized = false
            val registered = sensor != null && sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI) == true
            _state.update { it.copy(sensorAvailable = registered) }
            registerLocation()
            handler.post(watchdog)
        }
    }

    fun release(owner: Any) {
        owners.remove(owner)
        if (owners.isNotEmpty() || !listening) return
        listening = false
        handler.removeCallbacks(watchdog)
        sensorManager?.unregisterListener(this)
        try { locationManager?.removeUpdates(this) } catch (_: SecurityException) { }
        gpsRegistered = false
        lastLocation = null
        lastReceivedNanos = 0L
        newSegment = true
        _state.update { it.copy(hasGpsFix = false, hasHeading = false, speedKmh = 0f, sensorAvailable = false, gpsStatus = "GPS in pausa") }
    }

    @SuppressLint("MissingPermission")
    fun registerLocation() {
        val context = appContext ?: return
        if (!listening) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            try { locationManager?.removeUpdates(this) } catch (_: SecurityException) { }
            gpsRegistered = false
            lastLocation = null
            lastReceivedNanos = 0L
            newSegment = true
            _state.update { it.copy(hasGpsFix = false, hasHeading = false, speedKmh = 0f, gpsStatus = "Consenti posizione precisa") }
            return
        }
        val lm = locationManager ?: return
        try {
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                gpsRegistered = false
                lastLocation = null
                newSegment = true
                _state.update { it.copy(hasGpsFix = false, hasHeading = false, speedKmh = 0f, gpsStatus = "GPS disattivato") }
            } else if (!gpsRegistered) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
                gpsRegistered = true
                _state.update { it.copy(gpsStatus = "GPS in ricerca") }
            }
        } catch (_: SecurityException) {
            gpsRegistered = false
            _state.update { it.copy(hasGpsFix = false, hasHeading = false, speedKmh = 0f, gpsStatus = "Permesso GPS non disponibile") }
        } catch (_: IllegalArgumentException) {
            gpsRegistered = false
            _state.update { it.copy(hasGpsFix = false, hasHeading = false, speedKmh = 0f, gpsStatus = "GPS non disponibile") }
        }
    }

    override fun onProviderEnabled(provider: String) { if (provider == LocationManager.GPS_PROVIDER) registerLocation() }
    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            try { locationManager?.removeUpdates(this) } catch (_: SecurityException) { }
            gpsRegistered = false; lastLocation = null; lastReceivedNanos = 0L; newSegment = true
            _state.update { it.copy(hasGpsFix = false, hasHeading = false, speedKmh = 0f, gpsStatus = "GPS disattivato") }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GRAVITY && event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val alpha = if (event.sensor.type == Sensor.TYPE_GRAVITY) 0.16f else 0.08f
        for (i in 0..2) gravity[i] = if (!gravityInitialized) event.values[i] else gravity[i] + alpha * (event.values[i] - gravity[i])
        gravityInitialized = true
        // Schermo verso l'alto, parte superiore del telefono verso la marcia.
        val (rollAngle, pitchAngle) = TelemetryMath.angles(gravity[0], gravity[1], gravity[2])
        rawRoll = rollAngle
        rawPitch = pitchAngle
        _state.update { s ->
            val roll = (rawRoll - s.rollOffset).coerceIn(-60f, 60f)
            val pitch = (rawPitch - s.pitchOffset).coerceIn(-60f, 60f)
            s.copy(rollDeg = roll, pitchDeg = pitch,
                maxLeftRoll = if (roll < 0) max(s.maxLeftRoll, abs(roll)) else s.maxLeftRoll,
                maxRightRoll = if (roll > 0) max(s.maxRightRoll, roll) else s.maxRightRoll,
                maxClimbPitch = if (pitch > 0) max(s.maxClimbPitch, pitch) else s.maxClimbPitch,
                maxDescentPitch = if (pitch < 0) max(s.maxDescentPitch, abs(pitch)) else s.maxDescentPitch)
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onLocationChanged(loc: Location) {
        val age = SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos
        if (age < 0 || age > FIX_TIMEOUT_MS * 1_000_000L || !loc.hasAccuracy() || loc.accuracy > 50f) {
            if (!_state.value.hasGpsFix) _state.update { it.copy(gpsStatus = "GPS: precisione insufficiente") }
            return
        }
        if (loc.elapsedRealtimeNanos <= lastReceivedNanos) return
        val now = SystemClock.elapsedRealtime()
        if (lastFixElapsed != 0L && now - lastFixElapsed > FIX_TIMEOUT_MS) {
            lastLocation = null
            newSegment = true
        }
        lastFixElapsed = now
        lastReceivedNanos = loc.elapsedRealtimeNanos
        val prev = lastLocation
        var deltaKm = 0.0
        var acceptPoint = prev == null
        if (prev != null) {
            val dt = (loc.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) / 1_000_000_000.0
            val distance = prev.distanceTo(loc)
            if (dt <= 0) return
            when (TelemetryMath.movement(distance, dt, max(prev.accuracy, loc.accuracy))) {
                TelemetryMath.Movement.JUMP -> { newSegment = true; acceptPoint = true }
                TelemetryMath.Movement.MOVED -> { deltaKm = distance / 1000.0; acceptPoint = true }
                TelemetryMath.Movement.STATIONARY -> Unit
            }
        }
        if (acceptPoint) lastLocation = Location(loc)
        val speed = if (loc.hasSpeed() && loc.speed in 0f..65f) loc.speed * 3.6f else 0f
        val old = _state.value
        val altitude = if (loc.hasAltitude()) loc.altitude.toFloat() else old.altitudeM
        val odo = old.odometerKm + deltaKm
        if (deltaKm > 0) appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()?.putString(KEY_ODO, odo.toString())?.apply()
        _state.update { it.copy(speedKmh = speed, altitudeM = altitude, headingDeg = if (loc.hasBearing()) loc.bearing else it.headingDeg,
            lat = loc.latitude, lng = loc.longitude, accuracyM = loc.accuracy, odometerKm = odo, tripAKm = it.tripAKm + deltaKm,
            hasGpsFix = true, hasHeading = loc.hasBearing(), gpsStatus = "GPS ±${loc.accuracy.toInt()} m") }
        if (old.recording && (acceptPoint || newSegment)) {
            store?.append(TrailPoint(loc.latitude, loc.longitude, altitude, speed, loc.time, newSegment), ::onStoreResult)
            newSegment = false
        }
    }

    fun calibrateZero() {
        if (!gravityInitialized) return
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()?.putFloat(KEY_ROLL_OFF, rawRoll)?.putFloat(KEY_PITCH_OFF, rawPitch)?.apply()
        _state.update { it.copy(rollOffset = rawRoll, pitchOffset = rawPitch, rollDeg = 0f, pitchDeg = 0f) }
    }
    fun resetCalibration() {
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()?.putFloat(KEY_ROLL_OFF, 0f)?.putFloat(KEY_PITCH_OFF, 0f)?.apply()
        _state.update { it.copy(rollOffset = 0f, pitchOffset = 0f) }
    }
    fun toggleRecording() {
        val context = appContext ?: return
        if (_state.value.recording) {
            _state.update { it.copy(recording = false, recordingStatus = "Registrazione in pausa") }
            newSegment = true
            context.stopService(Intent(context, RecordingService::class.java))
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                _state.update { it.copy(recordingStatus = "Consenti prima la posizione precisa") }
                return
            }
            newSegment = true
            _state.update { it.copy(recording = true, recordingStatus = "Registrazione attiva") }
            try {
                ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
            } catch (e: Exception) {
                recordingServiceFailed("Registrazione in background non disponibile: ${e.message.orEmpty()}")
            }
        }
    }
    fun recordingServiceFailed(message: String) {
        newSegment = true
        _state.update { it.copy(recording = false, recordingStatus = message) }
    }
    fun clearTrail() {
        newSegment = true
        store?.clear(::onStoreResult)
    }
    fun resetMaxInclination() { _state.update { it.copy(maxLeftRoll = 0f, maxRightRoll = 0f, maxClimbPitch = 0f, maxDescentPitch = 0f) } }
    fun updateExternalNav(info: ExternalNavInfo) { _state.update { it.copy(externalNav = info) } }
    fun exportGpx(uri: Uri, callback: (Result<Long>) -> Unit) {
        val repository = store
        if (repository == null) callback(Result.failure(IllegalStateException("Archivio non disponibile"))) else repository.export(uri, callback)
    }
    private fun onStoreResult(result: Result<TrailStore.Snapshot>) {
        result.onSuccess { snapshot ->
            _state.update { it.copy(trail = snapshot.preview, trailCount = snapshot.count, stats = snapshot.stats) }
        }.onFailure { error ->
            recordingServiceFailed("Errore salvataggio traccia: ${error.message.orEmpty()}")
            appContext?.stopService(Intent(appContext, RecordingService::class.java))
        }
    }
}
