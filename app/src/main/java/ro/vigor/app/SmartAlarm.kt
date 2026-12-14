package ro.vigor.app

import android.os.Handler
import android.os.Looper
import java.util.Calendar

/**
 * Alarmă blândă: în fereastra dinaintea orei alese, când pulsul arată somn ușor sau trezire
 * (crește clar peste minimul ultimelor 45 de minute), brățara vibrează ușor.
 * Ca siguranță, la ora aleasă vibrează oricum alarma programată în brățară.
 */
class SmartAlarm(private val app: VigorApp) {
    private val main = Handler(Looper.getMainLooper())
    private var elevated = 0

    fun start() { main.post(tick) }

    /** Următoarea alarmă (ms), sau null dacă e oprită. */
    fun next(now: Long = System.currentTimeMillis()): Long? {
        val p = app.repo.prefs
        if (!p.alarmOn || p.alarmDays == 0) return null
        val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            set(Calendar.HOUR_OF_DAY, p.alarmMin / 60); set(Calendar.MINUTE, p.alarmMin % 60) }
        repeat(8) {
            val dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7   // luni = 0
            if (c.timeInMillis > now && (p.alarmDays shr dow) and 1 == 1) return c.timeInMillis
            c.add(Calendar.DAY_OF_MONTH, 1)
        }
        return null
    }

    /** Recalculează și trimite alarma în brățară (la schimbarea setărilor sau la conectare). */
    fun rearm() {
        val p = app.repo.prefs
        val n = next()
        if (n == null) { if (p.alarmArmedFor != 0L && app.hr.canBuzz) { app.hr.clearStrapAlarm(); p.alarmArmedFor = 0 }; return }
        if (app.hr.canBuzz && p.alarmArmedFor != n) { app.hr.setStrapAlarm(n / 1000); p.alarmArmedFor = n }
    }

    private val tick = object : Runnable {
        override fun run() {
            try { check() } catch (_: Exception) {}
            main.postDelayed(this, 30_000)
        }
    }

    private fun check() {
        val p = app.repo.prefs
        val now = System.currentTimeMillis()
        // brățara reconectată sau setări schimbate: ne asigurăm că alarma e în brățară
        if (p.alarmArmedFor != (next() ?: 0L)) rearm()
        if (!p.alarmOn) return
        // alarma de azi (dacă suntem în fereastra ei)
        val target = next(now - p.alarmWindow * 60_000L) ?: return
        if (now < target - p.alarmWindow * 60_000L || now >= target || p.alarmFiredFor == target) return
        val live = app.hr.live.value
        if (live.bpm <= 0 || now - live.ts > 20_000) return
        app.io.execute {
            val hr = app.repo.db.hrBetween(now - 45 * 60_000L, now).map { it.bpm }
            if (hr.size < 30) return@execute
            val low = hr.sorted()[hr.size / 10]
            main.post {
                elevated = if (live.bpm >= low + 7) elevated + 1 else 0
                if (elevated >= 2 && p.alarmFiredFor != target) {
                    p.alarmFiredFor = target
                    app.hr.buzz()
                    // a doua vibrație, tot blândă, după 2 minute
                    main.postDelayed({ app.hr.buzz() }, 120_000)
                }
            }
        }
    }
}
