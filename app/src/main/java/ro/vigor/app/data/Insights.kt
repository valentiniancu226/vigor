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

data class BodyAgeFactor(val name: String, val detail: String, val years: Double) : java.io.Serializable
data class BodyAge(val age: Double, val realAge: Int, val pace: Double, val factors: List<BodyAgeFactor>, val days: Int) : java.io.Serializable

data class Today(
    val day: DaySummary,
    val history: List<DaySummary>,          // ultimele 30 de zile, ultima = azi
    val stressHours: List<Pair<Long, Double>>, // (începutul orei, media 0–100)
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
    /** Stresul la fiecare 3 minute (început, 0–100) */
    val stressWin: List<Pair<Long, Int>> = emptyList(),
    val loadSeries: List<Pair<Long, Double?>> = emptyList(),
    /** Media pe 28 de zile din aceleași zile ca [loadSeries] (gol = prea puține zile bune) */
    val chronicSeries: List<Double?> = emptyList(),
    /** Zile cu date bune pentru încărcare din ultimele 28 */
    val loadDays: Int = 0,
    /** Pentru verificare (exportul „Trimite datele de azi”): referința HRV de zi și ferestrele brute (început, RMSSD strict, %HRR) */
    val stressRef: Double? = null,
    val stressRaw: List<Triple<Long, Double?, Double>> = emptyList(),
    /** Oxigenul din sânge, azi-noapte (estimare); null = brățara n-a trimis semnalul */
    val spo2: Spo2Night? = null,
) : java.io.Serializable

/** Calcule pentru pagina „Azi”: stres, energie, minute active, vârsta corpului. Toate estimate, orientative. */
object Insights {
    /** O zi intră în încărcarea cardio doar dacă brățara a fost purtată cel puțin 6 ore cât erai treaz */
    const val LOAD_MIN_WORN = 360
    const val LOAD_MIN_WEEK = 4
    const val LOAD_MIN_MONTH = 14

    /** Sfârșitul ultimei perioade de ≥30 min (6 × 5 min) cu puls de somn și fără mișcare între [from] și [to], sau null. */
    private fun lastSleepLikeEnd(repo: Repository, from: Long, to: Long, rhr: Int): Long? {
        if (to - from < 30 * 60_000L || rhr <= 0) return null
        val ep = 5 * 60_000L
        val n = ((to - from) / ep).toInt()
        val sum = DoubleArray(n); val cnt = IntArray(n); val mv = DoubleArray(n); val mc = IntArray(n)
        for (x in repo.db.hrBetween(from, to)) { val i = ((x.ts - from) / ep).toInt(); if (i in 0 until n) { sum[i] += x.bpm.toDouble(); cnt[i]++ } }
        for (e in repo.db.envBetween(from, to)) { val i = ((e.minute - from) / ep).toInt(); if (i in 0 until n) { mv[i] += e.move; mc[i]++ } }
        val limit = rhr + maxOf(7.0, rhr * 0.15)
        var run = 0; var end: Long? = null
        for (i in 0 until n) {
            val still = mc[i] == 0 || mv[i] / mc[i] <= Repository.MOVE_ACTIVE / 2
            if (cnt[i] >= 10 && sum[i] / cnt[i] <= limit && still) { run++; if (run >= 6) end = from + (i + 1) * ep } else run = 0
        }
        return end
    }

    fun today(repo: Repository): Today = of(repo, Repository.startOfDay(System.currentTimeMillis()))

    /** Tot ce arată pagina „Azi”, pentru ziua care începe la [day]. O zi încheiată se socotește până la ultima ei clipă. */
    fun of(repo: Repository, day: Long): Today {
        val hist = repo.history(30, day)
        val d = hist.last()
        val clock = System.currentTimeMillis()
        val past = Repository.daysBefore(day, -1) <= clock
        val now = if (past) Repository.daysBefore(day, -1) else clock
        val wake = d.sleep?.session?.end ?: (d.dayStart + 7 * 3600_000L)
        val rhr = d.hrv?.restingHr ?: repo.restHr()
        val baseHrv = d.baselineHrv ?: d.hrv?.rmssd
        val workouts = repo.db.sessionsOverlapping(SessionType.WORKOUT, d.dayStart, now)

        // ---- stres, ca la Garmin/Firstbeat: o valoare 0–100 la fiecare 3 minute de stat pe loc ----
        // HRV-ul de zi se compară cu HRV-ul tău de zi „liniștit” (percentila 75 a ferestrelor de zi, mediana pe
        // ultimele 14 zile), măsurat cu același senzor și în aceleași condiții. Până în 3.8 referința era 0.8×HRV-ul
        // de somn, dar ziua eroarea senzorului umflă RMSSD-ul, iese peste referință și partea de HRV era mereu 0
        // (stres blocat pe ~10, doar din puls). Ferestrele prea zgomotoase se sar (Metrics.rmssdStrict).
        // Benzi: 0–25 odihnă, 26–50 scăzut, 51–75 mediu, 76–100 ridicat. Mișcarea și antrenamentele nu se socotesc.
        val stressWin = ArrayList<Pair<Long, Int>>()
        val sleepSess = d.sleep?.session
        var stressRef: Double? = null
        var stressRaw: List<Triple<Long, Double?, Double>> = emptyList()
        // Trezirea: dacă noaptea de azi încă n-a fost închisă (detectarea automată așteaptă 10–20 min de veghe),
        // nu mai pornesc de la 7:00 fix (asta socotea și minutele de somn/trezire ca stres). Caut sesiunea deschisă
        // sau trezirea din puls; cât timp dormi nu există stres.
        val openSleep = if (past) null else repo.db.openSession(SessionType.SLEEP)
        val stressFrom: Long? = when {
            openSleep != null -> null
            sleepSess?.end != null -> sleepSess.end
            else -> repo.db.sessionsOverlapping(SessionType.SLEEP, now - 16 * 3600_000L, now).mapNotNull { it.end?.takeIf { e -> e <= now } }.maxOrNull()
                ?: Metrics.detectSleep(repo.db.hrBetween(now - 20 * 3600_000L, now), now - 20 * 3600_000L, now, confirm = 1)?.second
                ?: wake
        }
        // Dacă te-ai trezit noaptea (detectarea a închis somnul atunci) și ai adormit la loc, trezirea reală e după
        // ultima bucată de somn: caut până la prânz perioade de ≥30 min cu puls de somn și fără mișcare.
        val lastWake = stressFrom?.let { lastSleepLikeEnd(repo, it, minOf(now, d.dayStart + 12 * 3600_000L), rhr) ?: it }
        // primele 20 de minute după trezire nu se socotesc: pulsul urcă firesc când te ridici din pat
        val stressStart: Long = lastWake?.plus(20 * 60_000L) ?: Long.MAX_VALUE
        if (now > stressStart) {
            val maxHr = repo.prefs.maxHr
            val hrAll = repo.db.hrBetween(stressStart, now)
            val rrAll = repo.db.rrBetween(stressStart, now)
            val envAll = repo.db.envBetween(stressStart, now)
            val win = 3 * 60_000L
            var hi = 0; var ri = 0; var ei = 0
            var w0 = stressStart
            val raw = ArrayList<Triple<Long, Double?, Double>>()   // (început, RMSSD strict sau null, % din rezerva de puls)
            while (w0 + win <= now) {
                val w1 = w0 + win
                val hr = ArrayList<Int>(); val rr = ArrayList<Int>(); var mv = 0.0; var mn = 0
                while (hi < hrAll.size && hrAll[hi].ts < w0) hi++
                var k = hi; while (k < hrAll.size && hrAll[k].ts < w1) { hr += hrAll[k].bpm; k++ }
                while (ri < rrAll.size && rrAll[ri].ts < w0) ri++
                k = ri; while (k < rrAll.size && rrAll[k].ts < w1) { rr += rrAll[k].ms; k++ }
                while (ei < envAll.size && envAll[ei].minute < w0) ei++
                k = ei; while (k < envAll.size && envAll[k].minute < w1) { mv += envAll[k].move; mn++; k++ }
                val inWorkout = workouts.any { it.start < w1 && (it.end ?: now) > w0 }
                val asleep = sleepSess != null && w0 < (sleepSess.end ?: now) && w1 > sleepSess.start
                val moving = mn > 0 && mv / mn > Repository.MOVE_ACTIVE
                if (!inWorkout && !asleep && !moving && hr.size >= 15) {
                    val hrr = (hr.average() - rhr) / (maxHr - rhr).coerceAtLeast(20)
                    if (hrr < 0.45) raw += Triple(w0, Metrics.rmssdStrict(rr), hrr)   // peste 45% e efort, nu stres
                }
                w0 = w1
            }
            val dayHrv = raw.mapNotNull { it.second }
            if (!past && dayHrv.size >= 10) repo.prefs.saveDayCalmHrv(d.dayStart, dayHrv.sorted()[(dayHrv.size * 0.75).toInt()])
            // Ca la WHOOP, stresul pornește „de la zero” în fiecare dimineață: referința se ajustează după noaptea de azi
            // (HRV somn azi / baza ta), ca o noapte proastă să scadă recuperarea, nu să ridice stresul toată ziua.
            // Referința de zi se folosește doar după 3 zile strânse; până atunci 0.65 × HRV-ul de somn.
            val today = d.hrv?.rmssd
            val nightRatio = if (today != null && d.baselineHrv != null && d.baselineHrv > 0) (today / d.baselineHrv).coerceIn(0.6, 1.2) else 1.0
            val dayRef = if (repo.prefs.dayCalmHrv().count { it.key <= d.dayStart && it.key > d.dayStart - 14 * 86_400_000L } >= 3)
                repo.prefs.dayCalmHrvRef(d.dayStart) else null
            val ref = dayRef?.let { it * nightRatio } ?: (today ?: baseHrv)?.let { 0.65 * it }
            stressRef = ref; stressRaw = raw
            // Pulsul se compară cu pulsul tău de zi când stai liniștit (percentila 25 a ferestrelor, mediana pe 14 zile),
            // nu cu pulsul de repaus din somn: treaz și calm, pulsul stă firesc cu 8–12 bătăi peste cel din somn, iar până
            // în 3.15 asta singur dădea ~15–20 de stres. Până există o zi întreagă: 7% din rezerva de puls peste repaus.
            if (!past && raw.size >= 40) repo.prefs.saveDayCalmHrr(d.dayStart, raw.map { it.third }.sorted()[(raw.size * 0.25).toInt()])
            val calmHrr = (repo.prefs.dayCalmHrrRef(d.dayStart) ?: 0.07).coerceIn(0.0, 0.2)
            for ((t, rm, hrr) in raw) {
                val sHr = ((hrr - calmHrr) / 0.2).coerceIn(0.0, 1.0)
                val v = if (rm != null && ref != null) {
                    val sHrv = ((1 - rm / ref) / 0.6).coerceIn(0.0, 1.0)
                    100 * (0.55 * sHrv + 0.45 * sHr)
                } else if (ref != null) continue    // bătăi prea zgomotoase: nu ghicim
                else 100 * sHr
                stressWin += t to v.toInt().coerceIn(0, 100)
            }
        }
        val stressHours = stressWin.groupBy { it.first / 3600_000L * 3600_000L }.toSortedMap()
            .map { (h, v) -> h to v.map { it.second }.average() }
        val stress = if (stressWin.isEmpty()) null else stressWin.map { it.second }.average()

        // ---- energie, ca „Body Battery” (Firstbeat/Garmin): la trezire pornește de la cât te-a încărcat somnul
        // (recuperarea), apoi la fiecare 3 minute: se încarcă puțin când stai liniștit (stres 0–25), se descarcă cu
        // stresul (26–100) și cu efortul fizic (după cât din rezerva de puls folosești), și foarte puțin doar fiindcă ești treaz.
        val energyStart = d.recovery ?: if (d.sleep != null) 60 else null
        val series = ArrayList<Pair<Long, Int>>()
        var energyNow: Int? = null
        // o zi încheiată se oprește la culcare, dacă te-ai culcat înainte de miezul nopții
        val until = if (!past) now else repo.db.sessionsOverlapping(SessionType.SLEEP, wake + 1, now).filter { it.start > wake + 6 * 3600_000L && (it.end ?: clock) > now }.minOfOrNull { it.start } ?: now
        val hrDay = if (energyStart != null && until > wake) repo.db.hrBetween(wake, until) else emptyList()
        // fără puls în ziua aceea (de exemplu zilele importate) nu știm cum s-a consumat energia
        if (energyStart != null && until > wake && (!past || hrDay.isNotEmpty())) {
            val maxHr = repo.prefs.maxHr
            val stressAt = stressWin.toMap()
            var e = energyStart.toDouble()
            series += wake to energyStart
            val win = 3 * 60_000L
            var hi = 0
            var w0 = wake
            var lastMark = wake
            while (w0 < until) {
                val w1 = minOf(w0 + win, until)
                var sum = 0; var n = 0
                while (hi < hrDay.size && hrDay[hi].ts < w0) hi++
                var k = hi; while (k < hrDay.size && hrDay[k].ts < w1) { sum += hrDay[k].bpm; n++; k++ }
                val frac = (w1 - w0).toDouble() / win
                val hrr = if (n >= 10) (sum.toDouble() / n - rhr) / (maxHr - rhr).coerceAtLeast(20) else null
                val st = stressAt[w0]
                val delta = when {
                    hrr != null && hrr >= 0.30 -> -(0.25 + 2.2 * (hrr - 0.30)) // efort: mai intens = se golește mai repede
                    st != null && st <= 25 -> 0.05 + 0.15 * (25 - st) / 25.0   // odihnă: se încarcă încet
                    st != null -> -(0.05 + 0.35 * (st - 25) / 75.0)            // stres
                    else -> -0.08                                               // treaz, fără măsurare (~1.6 pe oră)
                }
                e = (e + delta * frac).coerceIn(0.0, 100.0)
                if (w1 - lastMark >= 3600_000L || w1 == until) { series += w1 to e.toInt(); lastMark = w1 }
                w0 = w1
            }
            energyNow = e.toInt()
        }

        // ---- minute active ----
        fun activeFor(ds: DaySummary, rest: Int): Int? {
            // Ca „minutele de intensitate” de la Garmin: contează doar minutele de efort cel puțin moderat, adică puls
            // peste 40% din rezerva cardiacă, în reprize de cel puțin 3 minute la rând; cele intense (peste 60%) contează
            // dublu. Simpla mișcare (te dai jos din pat, mergi prin casă) nu mai e socotită. Dacă brățara are și
            // senzor de mișcare, minutul trebuie să aibă și mișcare, ca un puls crescut de la stres să nu conteze.
            val end = minOf(ds.dayStart + Repository.DAY, now)
            val sl = ds.sleep?.session
            val hr = repo.db.hrBetween(ds.dayStart, end)
            if (hr.isEmpty()) return null
            val moveAt = repo.db.envBetween(ds.dayStart, end).associate { it.minute / 60_000 to it.move }
            val reserve = repo.prefs.maxHr - rest
            val thr = rest + 0.4 * reserve
            val vig = rest + 0.6 * reserve
            val breaks = repo.db.awakeBetween(ds.dayStart, end)
            val perMin = hr.filter { h -> sl == null || h.ts !in sl.start..(sl.end ?: now) || breaks.any { h.ts in it } }
                .groupBy { it.ts / 60_000 }.mapValues { (_, v) -> v.map { it.bpm }.average() }
            var total = 0; var run = 0; var prev = Long.MIN_VALUE; var pending = 0
            for (m in perMin.keys.sorted()) {
                val bpm = perMin[m]!!
                val moved = moveAt[m]?.let { it > Repository.MOVE_SLEEP } ?: true
                val hot = bpm >= thr && moved
                val w = if (bpm >= vig) 2 else 1
                if (hot && m == prev + 1 && run > 0) { run++; if (run < 3) pending += w else if (run == 3) { total += pending + w; pending = 0 } else total += w }
                else if (hot) { run = 1; pending = w } else { run = 0; pending = 0 }
                prev = m
            }
            return total
        }
        val week = hist.takeLast(7).map { ds ->
            val rest = (ds.hrv?.restingHr ?: repo.restHr()).takeIf { it in 30..100 } ?: 60
            repo.activeMinutes(ds.dayStart, rest) { activeFor(ds, rest) }
        }

        // ---- respirație și agitație (din extrasele existente) ----
        val ex = repo.extras(d)

        val sleepScore = sleepScore(hist)

        // ---- încărcarea cardio: 7 zile față de 28 (ziua de azi nu se pune, încă nu s-a terminat) ----
        // medii exponențiale (ca „acute load” / „chronic load” la Firstbeat/Garmin): zilele recente cântăresc mai mult.
        // Se folosesc DOAR zilele în care ai purtat brățara (≥ LOAD_MIN_WORN minute treaz) sau cu efort importat;
        // zilele fără date nu sunt zile de odihnă și nu trag media în jos.
        val pastDays = hist.dropLast(1)
        val valid = pastDays.map { it.importedStrain || it.wornMin >= LOAD_MIN_WORN }
        fun ewma(days: Int, upTo: Int = pastDays.size): Double? {
            val v = pastDays.take(upTo).filterIndexed { i, _ -> valid[i] }.map { it.strain }
            if (v.isEmpty()) return null
            val a = 2.0 / (days + 1); var m = v.take(minOf(7, v.size)).average()
            for (x in v) m = a * x + (1 - a) * m
            return m
        }
        val validWeek = valid.takeLast(7).count { it }
        val validMonth = valid.takeLast(28).count { it }
        val acute = if (validWeek >= LOAD_MIN_WEEK) ewma(7) else null
        val chronic = if (validMonth >= LOAD_MIN_MONTH) ewma(28) else null
        // seria încărcării pe ultimele 28 de zile (pentru cardul „Încărcare cardio”); zilele fără date rămân goale
        val loadSeries = pastDays.mapIndexed { i, ds -> ds.dayStart to (if (valid[i]) ewma(7, i + 1) else null) }

        val chronicSeries = pastDays.indices.map { i -> if (valid[i] && valid.take(i + 1).takeLast(28).count { it } >= LOAD_MIN_MONTH) ewma(28, i + 1) else null }

        return Today(d, hist, stressHours, stress, energyNow, energyStart, series, week.last(), week,
            ex.resp, ex.respBase, ex.restless, bodyAge(repo, hist, week), sleepScore, acute, chronic, stressWin, loadSeries.takeLast(28), chronicSeries.takeLast(28), validMonth, stressRef, stressRaw,
            d.sleep?.session?.let { repo.nightSpo2(it) })
    }

    /** Scorul somnului din ultima zi din [hist], cu regularitatea orei de culcare din ultimele 14 nopți. */
    fun sleepScore(hist: List<DaySummary>): Int? {
        val starts = hist.mapNotNull { it.sleep?.session?.start }.takeLast(14)
        val bedSd = if (starts.size >= 5) {
            val mins = starts.map { val c = java.util.Calendar.getInstance().apply { timeInMillis = it + 12 * 3600_000L }; c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE) }
            val m = mins.average(); sqrt(mins.map { (it - m) * (it - m) }.average())
        } else null
        return hist.last().sleep?.let { Metrics.sleepScore(it, bedSd) }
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
