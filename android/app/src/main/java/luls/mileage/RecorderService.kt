package luls.mileage

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.*
import android.provider.Settings
import com.google.android.gms.location.*
import com.google.android.gms.location.LocationRequest
import luls.mileage.core.*
import java.util.concurrent.Executors

/** Enabled by a visible activity. Activity broadcasts NEVER start a new location service. */
class RecorderService : Service(), LocationListener {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var destroyed = false
    private fun background(block: () -> Unit) {
        if (destroyed) return
        try { executor.execute { if (!destroyed) block() } } catch (_: java.util.concurrent.RejectedExecutionException) { }
    }
    private lateinit var store: Store
    private val engine = TrackingEngine()
    private val handler = Handler(Looper.getMainLooper())
    private var fused: FusedLocationProviderClient? = null
    private var manager: LocationManager? = null
    private var interval = 0L
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { for (location in result.locations) onLocationChanged(location) }
        override fun onLocationAvailability(a: LocationAvailability) {
            if (!a.isLocationAvailable) background { if (store.state().phase != Phase.PAUSED) store.putMeta("health", "Waiting for GPS; missing coverage will not be estimated.") }
        }
    }
    private val timer = object : Runnable {
        override fun run() {
            background {
                val before = store.state()
                val motion = store.meta("motion")?.let { org.json.JSONObject(it) }
                val s = if (motion != null && motion.optInt("boot", -1) == before.boot) engine.motion(before, Motion.valueOf(motion.getString("type")), motion.getLong("elapsed")) else before
                store.transition(engine.tick(s, SystemClock.elapsedRealtime()))
                val phase = store.state().phase
                val next = if (phase in setOf(Phase.IDLE, Phase.PAUSED)) 30_000L else 5_000L
                handler.post { if (next != interval) requestLocations(next); showStatus() }
            }
            handler.postDelayed(this, 15_000)
        }
    }
    override fun onCreate() {
        super.onCreate(); store = Store(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("tracking", "Mileage recording", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            store.putMeta("health", "Precise location permission missing. Open the app to repair tracking."); stopSelf(); return START_NOT_STICKY
        }
        try { startForeground(40, notification("Starting recorder")) } catch (e: SecurityException) {
            store.putMeta("health", "Android prevented location service activation. Open the app to resume."); stopSelf(); return START_NOT_STICKY
        }
        background {
            val action = intent?.action
            val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)
            var state = store.state()
            state = when (action) {
                "MANUAL" -> if (state.sessionId == null) engine.start(state, System.currentTimeMillis(), boot) else state
                "PAUSE" -> engine.pause(state)
                "RESUME" -> engine.resume(state)
                "FINISH" -> { store.transition(engine.finish(state)); store.state() }
                "ENABLE" -> if (state.phase == Phase.PAUSED) engine.resume(state) else engine.recover(state, boot)
                "DISABLE" -> engine.pause(state)
                else -> engine.recover(state, boot)
            }
            store.saveState(state); store.putMeta("enabled", if (action == "DISABLE") "false" else "true")
            store.putMeta("health", if (action == "DISABLE") "Recorder disabled. Location requests stopped." else if (state.phase == Phase.PAUSED) "Recorder paused. Location requests stopped." else "Recorder enabled; verify recent GPS readings in diagnostics.")
            handler.post {
                if (action == "DISABLE") { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
                else { requestLocations(if (state.sessionId == null) 30_000 else 5_000); showStatus(); if (state.phase == Phase.PAUSED) removeMotion() else registerMotion() }
            }
        }
        handler.removeCallbacks(timer); handler.post(timer)
        return START_STICKY
    }
    @SuppressLint("MissingPermission")
    private fun requestLocations(ms: Long) {
        if (destroyed) return
        interval = ms
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { stopSelf(); return }
        fused?.removeLocationUpdates(callback); manager?.removeUpdates(this)
        if (store.state().phase == Phase.PAUSED) return
        try {
            fused = LocationServices.getFusedLocationProviderClient(this)
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, ms)
                .setMinUpdateIntervalMillis(ms).setMaxUpdateDelayMillis(ms * 2).build()
            fused!!.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener { fallback(ms) }
        } catch (e: Exception) { fallback(ms) }
    }
    @SuppressLint("MissingPermission")
    private fun fallback(ms: Long) {
        if (destroyed || store.state().phase == Phase.PAUSED) return
        try {
            manager = getSystemService(LocationManager::class.java)
            val provider = if (manager!!.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
            manager!!.requestLocationUpdates(provider, ms, 0f, this, Looper.getMainLooper())
            background { store.putMeta("health", "Using Android location fallback; activity recognition may be unavailable.") }
        } catch (e: SecurityException) {
            background { store.saveState(store.state().copy(phase = Phase.DEGRADED)); store.putMeta("health", "Location permission revoked. Open app to repair tracking.") }
            stopSelf()
        } catch (e: Exception) { background { store.putMeta("health", "Location providers unavailable. Check device settings.") } }
    }
    @SuppressLint("MissingPermission")
    private fun registerMotion() {
        if (destroyed) return
        if (checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) return
        val pending = PendingIntent.getBroadcast(this, 41, Intent(this, MotionReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val transitions = listOf(DetectedActivity.IN_VEHICLE, DetectedActivity.WALKING, DetectedActivity.ON_BICYCLE, DetectedActivity.STILL)
            .flatMap { activity -> listOf(ActivityTransition.ACTIVITY_TRANSITION_ENTER).map { transition -> ActivityTransition.Builder().setActivityType(activity).setActivityTransition(transition).build() } }
        try { ActivityRecognition.getClient(this).requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), pending) } catch (_: Exception) { }
    }
    override fun onLocationChanged(location: Location) {
        background {
            if (store.state().phase == Phase.PAUSED) return@background
            val fix = Fix(utcMs = location.time, elapsedMs = location.elapsedRealtimeNanos / 1_000_000,
                lat = location.latitude, lon = location.longitude, accuracy = location.accuracy.toDouble(),
                speed = if (location.hasSpeed()) location.speed.toDouble() else null,
                bearing = if (location.hasBearing()) location.bearing.toDouble() else null,
                altitude = if (location.hasAltitude()) location.altitude else null)
            store.record(fix, engine); store.putMeta("lastFixUtc", fix.utcMs.toString())
            if (fix.valid()) store.putMeta("mapFix", Codec.point(fix).toString())
            handler.post { showStatus() }
        }
    }
    private fun notification(status: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(this, 1, Intent(this, RecorderService::class.java).setAction("PAUSE"), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "tracking").setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.app_name)).setContentText(status).setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Pause", pause).build()).build()
    }
    private fun showStatus() {
        if (destroyed) return
        val s = store.state()
        getSystemService(NotificationManager::class.java).notify(40, notification("${s.phase.name.replace('_', ' ')} · %.2f mi".format(s.distanceM / 1609.344)))
    }
    private fun removeMotion() {
        try {
            val pending = PendingIntent.getBroadcast(this, 41, Intent(this, MotionReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            if (checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED)
                ActivityRecognition.getClient(this).removeActivityTransitionUpdates(pending)
        } catch (_: SecurityException) { } catch (_: Exception) { }
    }
    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        try { fused?.removeLocationUpdates(callback); manager?.removeUpdates(this) } catch (_: SecurityException) { }
        removeMotion()
        executor.execute { store.close() }; executor.shutdown(); super.onDestroy()
    }
    override fun onBind(intent: Intent?) = null
}

class MotionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityTransitionResult.hasResult(intent)) return
        val event = ActivityTransitionResult.extractResult(intent)?.transitionEvents?.lastOrNull() ?: return
        val type = when (event.activityType) {
            DetectedActivity.IN_VEHICLE -> Motion.VEHICLE; DetectedActivity.WALKING -> Motion.WALKING
            DetectedActivity.ON_BICYCLE -> Motion.CYCLING; else -> Motion.STILL
        }
        Store(context).use {
            if (it.meta("enabled") == "true" && it.state().phase != Phase.PAUSED)
                it.putMeta("motion", org.json.JSONObject().put("type", type.name).put("elapsed", event.elapsedRealTimeNanos / 1_000_000)
                    .put("boot", Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)).toString())
        }
    }
}
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Store(context).use {
            if (it.meta("enabled") == "true") {
                it.saveState(TrackingEngine().recover(it.state(), Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)))
                it.putMeta("health", "Phone restarted. Open LULS Mileage and enable recording to restore coverage.")
            }
        }
        // No speculative background service launch. The user re-enables from a visible activity.
    }
}
