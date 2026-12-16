package ro.vigor.app.data

import kotlin.math.ln
import kotlin.math.sqrt

/** Efortul pe scara 1–13 (cerută de utilizator) din scorul intern 0–21. */
fun effort13(strain21: Double): Double = 1.0 + (strain21 / 21.0).coerceIn(0.0, 1.0) * 12.0

/** Ținta de efort pe scara 1–13, după recuperare. */
fun effortTarget13(recovery: Int?): Pair<Double, Double>? = when {
    recovery == null -> null
    recovery >= 67 -> effort13(14.0) to effort13(18.0)
    recovery >= 34 -> effort13(10.0) to effort13(14.0)
    else -> 1.0 to effort13(10.0)
}

data class BodyAgeFactor(val name: String, val detail: String, val years: Double)
data class BodyAge(val age: Double, val realAge: Int, val pace: Double, val factors: List<BodyAgeFactor>, val days: Int)

data class Today(
    val day: DaySummary,
    val history: List<DaySummary>,          // ultimele 30 de zile, ultima = azi
    val stressHours: List<Pair<Long, Double>>, // (începutul orei, 0–3)
    val stress: Double?,
    val energyNow: Int?,
    val energyStart: Int?,
    val energySeries: List<Pair<Long, Int>>,
    val activeMin: Int?,
    val activeWeek: List<Int?>,             // ultimele 7 zile
    val resp: Double?,
    val respBase: Double?,
    val restless: Int?,
    val bodyAge: BodyAge?,
    /** Scorul somnului de azi-noapte, 0–100 */
    val sleepScore: Int? = null,
    /** Încărcarea cardio: media efortului (0–21) pe ultimele 7 zile față de ultimele 28 (ca „Cardio Load” la Bevel) */
    val loadAcute: Double? = null,
    val loadChronic: Double? = null,
)

/** Calcule pentru pagina „Azi”: stres, energie, minute active, vârsta corpului. Toate estimate, orientative. */
object Insights {

    fun today(repo: Repository): Today {
        val hist = repo.history(30)
        val d = hist.last()
        val now = System.currentTimeMillis()
        val wake = d.sleep?.session?.end ?: (d.dayStart + 7 * 3600_000L)
        val rhr = d.hrv?.restingHr ?: repo.restHr()
        val baseHrv = d.baselineHrv ?: d.hrv?.rmssd
        val workouts = repo.db.sessionsOverlapping(SessionType.WORKOUT, d.dayStart, now)

        // ---- stres, oră cu oră ----
        val stressHours = ArrayList<Pair<Long, Double>>()
        var h = wake / 3600_000L * 3600_000L
        while (h < now) {
            val to = minOf(h + 3600_000L, now)
            val inWorkout = workouts.any { it.start < to && (it.end ?: now) > h }
            val env = repo.db.envBetween(h, to)
            val moving = env.isNotEmpty() && env.map { it.move }.average() > Repository.MOVE_ACTIVE
            if (!inWorkout && !moving && baseHrv != null) {
                val hr = repo.db.hrBetween(maxOf(h, wake), to)
                val rr = Metrics.cleanRr(repo.db.rrBetween(maxOf(h, wake), to).map { it.ms })
                if (hr.size >= 20 && rr.size >= 60) {
                    val bpm = hr.map { it.bpm }.average()
                    val rm = Metrics.rmssd(rr)
                    val hrPart = ((bpm - (rhr + 12)) / 20.0).coerceIn(0.0, 1.5)
                    val hrvPart = ((1 - rm / (0.7 * baseHrv)) / 0.5).coerceIn(0.0, 1.5)
                    stressHours += h to (hrPart + hrvPart).coerceIn(0.0, 3.0)
                }
            }
            h += 3600_000L
        }
        val stress = if (stressHours.isEmpty()) null else stressHours.map { it.second }.average()

        // ---- energie: pornește de la recuperare, scade cu efortul și stresul ----
        val energyStart = d.recovery ?: if (d.sleep != null) 60 else null
        val series = ArrayList<Pair<Long, Int>>()
        var energyNow: Int? = null
        if (energyStart != null && now > wake) {
            val hrDay = repo.db.hrBetween(wake, now)
            var e = energyStart.toDouble()
            var prevEff = 1.0
            series += wake to energyStart
            var t = wake
            while (t < now) {
                val to = minOf(t + 3600_000L, now)
                val eff = effort13(Metrics.strain(hrDay.filter { it.ts < to }, rhr, repo.prefs.maxHr))
                val st = stressHours.firstOrNull { it.first == t / 3600_000L * 3600_000L }?.second ?: 0.0
                val frac = (to - t) / 3600_000.0
                e -= (1.5 * frac + 3.0 * (eff - prevEff) + 1.2 * st * frac)
                prevEff = eff
                e = e.coerceIn(0.0, 100.0)
                series += to to e.toInt()
                t = to
            }
            energyNow = e.toInt()
        }

        // ---- minute active ----
        fun activeFor(ds: DaySummary): Int? {
            val end = minOf(ds.dayStart + Repository.DAY, now)
            val sl = ds.sleep?.session
            val env = repo.db.envBetween(ds.dayStart, end)
            if (env.isNotEmpty()) return env.count { it.move > Repository.MOVE_ACTIVE && (sl == null || it.minute !in sl.start..(sl.end ?: now)) }
            // fără senzor de mișcare: minute în care pulsul mediu trece de 40% din rezerva cardiacă (începutul efortului
            // moderat), numărate doar în reprize de cel puțin 3 minute la rând, ca stresul sau o cafea la birou să nu conteze
            val hr = repo.db.hrBetween(ds.dayStart, end)
            if (hr.isEmpty()) return null
            val rest = (ds.hrv?.restingHr ?: repo.restHr()).takeIf { it in 30..100 } ?: 60
            val thr = rest + 0.4 * (repo.prefs.maxHr - rest)
            val perMin = hr.filter { sl == null || it.ts !in sl.start..(sl.end ?: now) }
                .groupBy { it.ts / 60_000 }.mapValues { (_, v) -> v.map { it.bpm }.average() }
            var total = 0; var run = 0; var prev = Long.MIN_VALUE
            for (m in perMin.keys.sorted()) {
                val hot = perMin[m]!! >= thr
                run = if (hot && m == prev + 1 && run > 0) run + 1 else if (hot) 1 else 0
                if (run == 3) total += 3 else if (run > 3) total += 1
                prev = m
            }
            return total
        }
        val week = hist.takeLast(7).map { activeFor(it) }

        // ---- respirație și agitație (din extrasele existente) ----
        val ex = repo.extras(d)

        // ---- scorul somnului: regularitatea orei de culcare din ultimele 14 nopți ----
        val starts = hist.mapNotNull { it.sleep?.session?.start }.takeLast(14)
        val bedSd = if (starts.size >= 5) {
            val mins = starts.map { val c = java.util.Calendar.getInstance().apply { timeInMillis = it + 12 * 3600_000L }; c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE) }
            val m = mins.average(); sqrt(mins.map { (it - m) * (it - m) }.average())
        } else null
        val sleepScore = d.sleep?.let { Metrics.sleepScore(it, bedSd) }

        // ---- încărcarea cardio: 7 zile față de 28 (zilele de azi nu se pun, încă nu s-au terminat) ----
        val past = hist.dropLast(1).map { it.strain }
        val acute = past.takeLast(7).takeIf { it.size >= 4 }?.average()
        val chronic = past.takeLast(28).takeIf { it.size >= 14 }?.average()

        return Today(d, hist, stressHours, stress, energyNow, energyStart, series, week.last(), week,
            ex.resp, ex.respBase, ex.restless, bodyAge(repo, hist, week), sleepScore, acute, chronic)
    }

    /**
     * Vârsta corpului: vârsta reală ajustată după condiția aerobă (VO2max estimat din puls maxim / puls în repaus,
     * formula Uth), pulsul în repaus, HRV față de media vârstei, minutele active și regularitatea somnului.
     */
    fun bodyAge(repo: Repository, hist: List<DaySummary>, activeWeek: List<Int?>): BodyAge? {
        val age = repo.prefs.age
        val withHrv = hist.mapNotNull { it.hrv }
        if (withHrv.size < 7) return null
        val rhr = withHrv.map { it.restingHr }.average()
        val rmssd = withHrv.map { it.rmssd }.average()
        val f = ArrayList<BodyAgeFactor>()

        val vo2 = 15.3 * repo.prefs.maxHr / rhr
        val avgVo2 = 47.0 - 0.33 * (age - 20)          // medie aproximativă pe vârste
        val fitAge = 20 + (47.0 - vo2) / 0.33
        f += BodyAgeFactor("Condiție aerobă (VO₂max estimat)", "%.0f ml/kg/min · %s media vârstei".format(vo2, if (vo2 >= avgVo2) "peste" else "sub"),
            ((fitAge - age) * 0.35).coerceIn(-4.0, 4.0))

        f += BodyAgeFactor("Puls în repaus", "%.0f bpm".format(rhr), ((rhr - 62) * 0.15).coerceIn(-3.0, 3.0))

        val normHrv = (55.0 - 0.6 * (age - 20)).coerceAtLeast(18.0)
        f += BodyAgeFactor("HRV", "%.0f ms · %s media vârstei (~%.0f)".format(rmssd, if (rmssd >= normHrv) "peste" else "sub", normHrv),
            (-ln(rmssd / normHrv) * 3).coerceIn(-3.0, 3.0))

        val act = activeWeek.filterNotNull()
        if (act.isNotEmpty()) {
            val perWeek = act.average() * 7
            val y = if (perWeek >= 150) -((perWeek - 150) / 60 * 0.4).coerceAtMost(1.5) else ((150 - perWeek) / 150 * 2)
            f += BodyAgeFactor("Minute active pe săptămână", "%.0f min · țintă 150+".format(perWeek), y)
        }

        val starts = hist.mapNotNull { it.sleep?.session?.start }.takeLast(14)
        if (starts.size >= 5) {
            // minutul culcării, mutat cu 12 h ca să nu sară peste miezul nopții
            val mins = starts.map { val c = java.util.Calendar.getInstance().apply { timeInMillis = it + 12 * 3600_000L }; c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE) }
            val m = mins.average()
            val sd = sqrt(mins.map { (it - m) * (it - m) }.average())
            val avgSleep = hist.mapNotNull { it.sleep?.asleepMin }.takeLast(14).average()
            val y = ((sd - 30) / 40).coerceIn(-0.5, 1.5) + if (avgSleep < 420) 0.5 else 0.0
            f += BodyAgeFactor("Regularitatea somnului", "ora de culcare variază ±%.0f min · media %s".format(sd, hmStr(avgSleep.toInt())), y)
        }
        val total = f.sumOf { it.years }
        val body = age + total
        return BodyAge(body, age, (body / age).coerceIn(0.5, 1.5), f, withHrv.size)
    }

    private fun hmStr(min: Int) = "%d:%02d".format(min / 60, min % 60)
}
