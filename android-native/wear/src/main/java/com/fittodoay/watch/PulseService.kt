package com.fittodoay.watch

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.*
import android.os.SystemClock

internal fun Context.canMeasure() = checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED

/** Started only from a resumed activity, never from a Data Layer background callback. */
class PulseService : Service(), SensorEventListener {
    private val app get() = application as WatchApp
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private var last = 0L
    private var registered = false
    private var owner: Triple<String, Int, String>? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val current = app.state.value
        if (!canMeasure() || !current.active) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("session", "Тренировка", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, WatchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "session").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("FitTODOay · Тренировка").setContentText("Вернуться к тренировке")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
        try {
            startForeground(1, notification)
            owner = current.scope
            val sensor = sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE)
            if (!registered && sensor != null) registered = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            app.sensor.value = if (registered) "Измерение…" else "Датчик недоступен"
        } catch (_: SecurityException) { app.sensor.value = "Нет доступа к пульсу" }
        if (!registered) stopSelf()
        return START_NOT_STICKY
    }

    override fun onSensorChanged(event: SensorEvent) {
        val s = app.state.value
        if (!s.active || s.scope != owner || !canMeasure()) { stopSelf(); return }
        if (event.sensor.type != Sensor.TYPE_HEART_RATE) return
        val value = event.values.firstOrNull() ?: return
        val age = (SystemClock.elapsedRealtimeNanos() - event.timestamp) / 1_000_000L
        val bpm = reading(value, event.accuracy, age)
        if (bpm == null) {
            if (s.fresh(now()) != null) app.change(s) { clearReading() }
            return
        }
        if (event.timestamp - last < 2_000_000_000L) return
        last = event.timestamp
        val ts = now() - age
        app.change(s) { pulse(bpm, ts) }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (accuracy <= SensorManager.SENSOR_STATUS_UNRELIABLE) app.change(app.state.value) { clearReading() }
    }
    override fun onDestroy() {
        sensors.unregisterListener(this)
        super.onDestroy()
    }
}