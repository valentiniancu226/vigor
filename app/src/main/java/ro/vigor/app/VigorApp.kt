package ro.vigor.app

import android.app.Application
import android.os.Handler
import android.os.Looper
import ro.vigor.app.ble.HeartRateManager
import ro.vigor.app.data.Repository
import ro.vigor.app.data.SessionType
import java.util.concurrent.Executors

class VigorApp : Application() {
    lateinit var repo: Repository
    lateinit var hr: HeartRateManager
    lateinit var alarm: SmartAlarm

    val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Crește la fiecare schimbare de date (somn pornit/oprit, măsurare încheiată etc.) ca ecranele să se reîncarce. */
    val dataVersion = Obs(0)
    /** Recuperarea de azi (pentru nuanța fundalului). */
    val todayRecovery = Obs<Int?>(null)

    /** Sesiuni în curs (id, start) */
    val openSleep = Obs<Pair<Long, Long>?>(null)
    val openWorkout = Obs<Pair<Long, Long>?>(null)
    val openMeasurement = Obs<Pair<Long, Long>?>(null)

    override fun onCreate() {
        super.onCreate()
        // dacă aplicația crapă, păstrăm eroarea ca s-o arătăm la următoarea pornire
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            try { java.io.File(filesDir, "crash.txt").writeText("Vigor ${Updater.currentName(this)}\n" + android.util.Log.getStackTraceString(e).take(6000)) } catch (_: Throwable) {}
            prev?.uncaughtException(th, e)
        }
        instance = this
        ro.vigor.app.ui.Fonts.init(this)
        repo = Repository(this)
        io.execute { repo.loadCalc() }
        hr = HeartRateManager(this, repo)
        var first = true
        hr.imported.observe { if (first) first = false else { io.execute { repo.autoDetectSleep() }; main.postDelayed({ bump() }, 500) } }
        io.execute {
            if (!repo.prefs.spo2FromRaw) try {
                repo.db.importSpo2(ro.vigor.app.ble.RawLog.spo2(this)); repo.prefs.spo2FromRaw = true
                repo.invalidate(); main.post { bump() }
            } catch (e: Exception) { e.printStackTrace() }
            repo.db.openSession(SessionType.SLEEP)?.let { openSleep.value = it.id to it.start }
            repo.db.openSession(SessionType.WORKOUT)?.let { openWorkout.value = it.id to it.start }
            // o măsurare HRV întreruptă (aplicația închisă) se închide acum
            repo.db.openSession(SessionType.MORNING)?.let { repo.db.endSession(it.id, minOf(System.currentTimeMillis(), it.start + MEASURE_MS)) }
        }
        main.postDelayed(autoSleep, 5_000)
        if (repo.prefs.pcSyncOn) PcSync.start(this)
        // legătura cu Claude (3.18) e oprită: Valentin n-a fost de acord ca datele să treacă prin releu. Codul rămâne în ClaudeLink.kt.
        alarm = SmartAlarm(this).also { repo.prefs.alarmOn = false; it.start() }
    }

    private val autoSleep = object : Runnable {
        override fun run() {
            io.execute { if (repo.autoDetectSleep()) main.post { bump() } }
            main.postDelayed(this, 15 * 60_000L)
        }
    }

    // ---- trasul în jos pe prima pagină ----
    private var checking = false
    private val waiting = ArrayList<(Repository.SleepCheck, Boolean) -> Unit>()

    /**
     * Cere datele din brățară, apoi calculează ultima noapte din ele. [done] primește noaptea și dacă datele sunt la zi
     * (false = brățara nu e legată sau s-a oprit pe drum, deci e calculată din ce era deja în telefon).
     */
    fun checkSleep(done: (Repository.SleepCheck, Boolean) -> Unit) {
        waiting += done
        if (checking) return
        checking = true
        hr.autoReconnect()
        val before = hr.imported.value
        when (hr.requestHistory()) {
            HeartRateManager.Pull.NO_LINK -> calcSleep(false)
            HeartRateManager.Pull.FRESH -> calcSleep(true)
            HeartRateManager.Pull.RUNNING -> main.postDelayed(object : Runnable {
                var still = 0
                override fun run() {
                    if (hr.imported.value != before) { calcSleep(true); return }
                    still = if (hr.historyFlowing()) 0 else still + 1
                    if (still > 2) calcSleep(false) else main.postDelayed(this, 300)
                }
            }, 300)
        }
    }

    private fun calcSleep(fresh: Boolean) {
        io.execute {
            val r = try { repo.checkSleep() } catch (e: Exception) {
                main.post { hr.log("tras în jos: eroare la calculul somnului: $e la ${e.stackTrace.firstOrNull()}") }
                Repository.SleepCheck(Repository.Found.NONE, null, 0)
            }
            main.post {
                hr.log("tras în jos: ${if (fresh) "date la zi" else "fără date noi din brățară"}, somn ${r.found}" + (r.night?.let { n -> " ${ro.vigor.app.ui.clock(n.start)}–${n.end?.let { ro.vigor.app.ui.clock(it) } ?: "în curs"}" } ?: ""))
                checking = false
                bump()
                val l = ArrayList(waiting); waiting.clear(); l.forEach { it(r, fresh) }
            }
        }
    }

    /** Ecranul există (chiar dacă nu se vede) și se reîncarcă singur la [bump]. */
    @Volatile var screenAlive = false

    fun bump() { if (!screenAlive) io.execute { try { repo.today() } catch (e: Exception) { e.printStackTrace() } }; dataVersion.value = dataVersion.value + 1; VigorWidget.updateAll(this) }

    fun <T> bg(work: () -> T, done: (T) -> Unit) {
        io.execute {
            val r = try { work() } catch (e: Exception) { e.printStackTrace(); null }
            @Suppress("UNCHECKED_CAST")
            if (r != null) main.post { done(r as T) }
        }
    }

    fun toggleSleep() {
        val open = openSleep.value
        val now = System.currentTimeMillis()
        io.execute {
            if (open == null) {
                val id = repo.db.startSession(SessionType.SLEEP, now)
                openSleep.value = id to now
            } else {
                if (now - open.second < 15 * 60_000) repo.db.deleteSession(open.first)  // prea scurt: anulăm
                else repo.db.endSession(open.first, now)
                openSleep.value = null
                repo.invalidate()
            }
            main.post { bump() }
        }
    }

    fun toggleWorkout() {
        val open = openWorkout.value
        val now = System.currentTimeMillis()
        io.execute {
            if (open == null) {
                val id = repo.db.startSession(SessionType.WORKOUT, now)
                openWorkout.value = id to now
            } else {
                repo.db.endSession(open.first, now)
                openWorkout.value = null
            }
            main.post { bump() }
        }
    }

    private val endMeasurement = Runnable { finishMeasurement() }

    fun startMeasurement() {
        if (openMeasurement.value != null) return
        val now = System.currentTimeMillis()
        io.execute {
            val id = repo.db.startSession(SessionType.MORNING, now)
            openMeasurement.value = id to now
        }
        main.postDelayed(endMeasurement, MEASURE_MS)
    }

    fun cancelMeasurement() {
        val m = openMeasurement.value ?: return
        main.removeCallbacks(endMeasurement)
        io.execute { repo.db.deleteSession(m.first); openMeasurement.value = null }
    }

    private fun finishMeasurement() {
        val m = openMeasurement.value ?: return
        io.execute {
            repo.db.endSession(m.first, m.second + MEASURE_MS)
            openMeasurement.value = null
            repo.invalidate()
            main.post { bump() }
        }
    }

    companion object {
        lateinit var instance: VigorApp
        const val MEASURE_MS = 3 * 60_000L
    }
}
