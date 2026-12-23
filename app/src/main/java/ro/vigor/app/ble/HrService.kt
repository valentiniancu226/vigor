package ro.vigor.app.ble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import ro.vigor.app.MainActivity
import ro.vigor.app.VigorApp

/** Serviciu în prim-plan: ține conexiunea cu brățara activă și peste noapte, cu ecranul stins. */
class HrService : Service() {
    private val unsub = ArrayList<() -> Unit>()
    private var lastUpdate = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(NotificationChannel(CH, "Conexiune brățară", NotificationManager.IMPORTANCE_LOW))
        val notif = build("Se conectează la brățară…")
        startForeground(ID, notif)

        wakeLock = getSystemService(PowerManager::class.java)!!
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vigor:hr").apply { setReferenceCounted(false); acquire() }

        val hr = (application as VigorApp).hr
        val update = {
            val now = System.currentTimeMillis()
            if (now - lastUpdate > 5000) {
                lastUpdate = now
                val l = hr.live.value
                val text = when (hr.state.value) {
                    ConnState.CONNECTED -> if (l.bpm > 0) "${l.bpm} bpm" + (if (l.rmssd60s > 0) " · HRV ${l.rmssd60s.toInt()} ms" else "") else "Conectat"
                    ConnState.RECONNECTING -> "Se reconectează…"
                    ConnState.CONNECTING -> "Se conectează…"
                    else -> "Deconectat"
                }
                nm.notify(ID, build(text))
            }
        }
        unsub += hr.state.observe { lastUpdate = 0; update() }
        unsub += hr.live.observe { update() }
        // Android a oprit aplicația și a repornit doar serviciul: reluăm legătura, altfel noaptea rămâne fără date
        hr.autoReconnect()
    }

    private fun build(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CH)
            .setContentTitle("Vigor")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        unsub.forEach { it() }
        wakeLock?.release()
        super.onDestroy()
    }

    companion object {
        const val CH = "hr"
        const val ID = 7
    }
}
