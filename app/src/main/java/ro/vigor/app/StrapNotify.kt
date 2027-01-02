package ro.vigor.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Brățara vibrează când telefonul primește o notificare (Setări > „Vibrează la notificări”).
 * Din notificare se folosesc doar aplicația și felul ei; textul nu se citește, nu se păstrează și nu pleacă nicăieri.
 */
class StrapNotify : NotificationListenerService() {
    private val gate = Gate()

    override fun onNotificationPosted(sbn: StatusBarNotification, map: RankingMap) {
        val app = VigorApp.instance
        try {
            if (!app.repo.prefs.notifyBuzz || sbn.packageName == packageName) return
            val r = Ranking()
            val ranked = map.getRanking(sbn.key, r)
            // notificările mute și cele oprite de „Nu deranja” nu ajung nici la mână
            val loud = !ranked || (r.importance >= android.app.NotificationManager.IMPORTANCE_DEFAULT && r.matchesInterruptionFilter())
            if (!gate.pass(sbn.key, sbn.notification, loud, SystemClock.elapsedRealtime())) return
            val name = try { packageManager.let { it.getApplicationLabel(it.getApplicationInfo(sbn.packageName, 0)) } } catch (_: Exception) { sbn.packageName }
            if (app.hr.canBuzz) app.hr.buzz("notificare $name") else app.hr.log("notificare $name: brățara nu e legată, n-a vibrat")
        } catch (e: Exception) { app.hr.log("vibrația la notificare: eroare $e") }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) = gate.gone(sbn.key)

    override fun onListenerConnected() = VigorApp.instance.hr.log("notificări: Android a pornit ascultarea")
    override fun onListenerDisconnected() = VigorApp.instance.hr.log("notificări: Android a oprit ascultarea")

    /** Hotărăște dacă o notificare merită o vibrație. */
    class Gate {
        private val seen = HashSet<String>()
        private var last = -GAP

        @Synchronized fun pass(key: String, n: Notification, loud: Boolean, now: Long): Boolean {
            // rezumatul de grup vine odată cu mesajele din el
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
            // cele permanente (muzică, navigație, descărcări) nu contează; un apel care sună, da
            val ringing = n.category == Notification.CATEGORY_CALL && n.fullScreenIntent != null
            val lasting = n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0
            if (lasting && !ringing) return false
            if (n.category == Notification.CATEGORY_PROGRESS || n.category == Notification.CATEGORY_TRANSPORT) return false
            if (!loud) return false
            // aceeași notificare reîmprospătată: la apel o singură dată, la celelalte doar dacă aplicația cere din nou atenție
            if (!seen.add(key) && (ringing || n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)) return false
            if (now - last < GAP) return false
            last = now
            return true
        }

        @Synchronized fun gone(key: String) { seen.remove(key) }
    }

    companion object {
        /** Un șir de mesaje venite deodată înseamnă o singură vibrație. */
        const val GAP = 5_000L

        fun allowed(ctx: Context): Boolean =
            (Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: "").split(":")
                .any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }

        /** Pagina Android unde se dă accesul, direct la Vigor dacă telefonul știe. */
        fun openAccess(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 30) try {
                ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(ctx, StrapNotify::class.java).flattenToString()))
                return
            } catch (_: Exception) {}
            try { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            catch (e: Exception) { VigorApp.instance.hr.log("accesul la notificări nu se deschide: $e") }
        }
    }
}
