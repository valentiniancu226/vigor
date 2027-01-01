package ro.vigor.app.data

import android.content.Context
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class Repository(context: Context) {
    val db = Db(context)
    val prefs = Prefs(context)
    private val disk = DiskCache(context)

    /** Sesiunile încheiate nu se mai schimbă, deci le putem păstra analizate în memorie. */
    private val sleepCache = ConcurrentHashMap<Long, SleepResult>()
    private val hrvCache = ConcurrentHashMap<Long, java.util.Optional<HrvReading>>()
    private val tempCache = ConcurrentHashMap<Long, Double>()
    /** NaN = noaptea nu are destule date pentru respirație */
    private val respCache = ConcurrentHashMap<Long, Double>()
    private val dayCache = ConcurrentHashMap<Long, DayStats>()
    private val activeCache = ConcurrentHashMap<Long, ActiveDay>()
    /** S-a calculat ceva ce nu e încă pe disc. */
    @Volatile private var unsaved = false

    /** Aduce de pe disc ce era deja calculat. Se cheamă o dată la pornire, pe firul de fundal. */
    fun loadCalc() {
        (disk.read(CALC) as? SavedCalc)?.let {
            sleepCache.putAll(it.sleeps); tempCache.putAll(it.temps); respCache.putAll(it.resps)
            dayCache.putAll(it.days); activeCache.putAll(it.active)
        }
    }

    /** Pagina „Azi” calculată acum și pusă pe disc, ca următoarea pornire s-o arate imediat. */
    fun today(): Today = Insights.today(this).also { saveCalc(); disk.write(TODAY, it) }

    /** Ultima pagină „Azi” salvată, doar dacă e chiar din ziua asta. */
    fun savedToday(): Today? = (disk.read(TODAY) as? Today)?.takeIf { it.day.dayStart == startOfDay(System.currentTimeMillis()) }

    /** Păstrează pe disc ultimele [KEEP_DAYS] zile (pagina principală folosește 30 de zile, fiecare cu baza ei de 28). */
    private fun saveCalc() {
        if (!unsaved) return
        unsaved = false
        val from = System.currentTimeMillis() - KEEP_DAYS * DAY
        val sleeps = sleepCache.filterValues { it.session.start >= from }
        disk.write(CALC, SavedCalc(HashMap(sleeps), HashMap(tempCache.filterKeys { it in sleeps }), HashMap(respCache.filterKeys { it in sleeps }),
            HashMap(dayCache.filterKeys { it >= from }), HashMap(activeCache.filterKeys { it >= from })))
    }

    @Volatile private var importedCache: Map<Long, ImportedDay>? = null
    fun imported(): Map<Long, ImportedDay> = importedCache ?: db.allImported().also { importedCache = it }
    val importedCount get() = imported().size

    fun importDays(days: List<ImportedDay>) { db.saveImported(days); importedCache = null; invalidate() }

    /** Somn reconstruit din minutele pe faze ale exportului (fără puls pe minut). */
    private fun importedSleep(d: ImportedDay, needMin: Int): SleepResult? {
        val onset = d.onset; val wake = d.wake
        val deep = d.deep ?: 0; val rem = d.rem ?: 0; val light = d.light ?: 0; val awake = d.awake ?: 0
        val staged = deep + rem + light + awake
        val inBed = d.inBed ?: if (onset != null && wake != null) ((wake - onset) / 60_000).toInt() else maxOf(staged, d.asleep ?: 0)
        if (inBed < 60) return null
        val start = onset ?: (wake?.let { it - inBed * 60_000L } ?: (d.day + 7 * 3600_000L - inBed * 60_000L))
        val end = wake ?: (start + inBed * 60_000L)
        val epochs = inBed / 5
        val hyp = ArrayList<Stage>(epochs)
        if (staged > 0) {
            val cyclesN = maxOf(1, Math.round(inBed / 90.0).toInt())
            val per = listOf(Stage.LIGHT to light / 2.0, Stage.DEEP to deep.toDouble(), Stage.LIGHT to light / 2.0, Stage.REM to rem.toDouble(), Stage.AWAKE to awake.toDouble())
            for (c in 0 until cyclesN) for ((st, m) in per) repeat(Math.round(m / cyclesN / 5).toInt()) { hyp.add(st) }
            while (hyp.size < epochs) hyp.add(Stage.LIGHT)
            while (hyp.size > epochs) hyp.removeAt(hyp.size - 1)
        } else repeat(epochs) { hyp.add(Stage.LIGHT) }
        val asleep = d.asleep ?: (inBed - awake)
        return SleepResult(
            session = Session(-d.day, SessionType.SLEEP, start, end),
            durationMin = epochs * 5, needMin = needMin,
            performance = if (needMin > 0) (asleep * 100 / needMin).coerceIn(0, 100) else 0,
            restingHr = d.rhr ?: 0, avgHr = d.rhr ?: 0, rmssd = d.hrv ?: 0.0, sdnn = 0.0,
            hypnogram = hyp, hrPerMinute = emptyList(), hrvPerEpoch = emptyList(),
        )
    }

    /** Uită tot ce s-a calculat. */
    fun invalidate() {
        sleepCache.clear(); hrvCache.clear(); tempCache.clear(); respCache.clear(); pastHrvCache.clear(); spo2Cache.clear(); dayCache.clear(); activeCache.clear()
        unsaved = false
        disk.delete(CALC); disk.delete(TODAY)
    }

    /**
     * Uită doar nopțile și zilele atinse de date noi (sau de o noapte schimbată) dintre [from] și [to]; restul rămân calculate.
     * Fișierul de pe disc se rescrie pe loc, ca o închidere imediat după să nu lase rezultate vechi.
     */
    fun invalidateRange(from: Long, to: Long) {
        pastHrvCache.clear()
        var changed = false
        for (type in listOf(SessionType.SLEEP, SessionType.MORNING)) for (s in db.sessionsOverlapping(type, from, to + 1)) {
            hrvCache.remove(s.id); spo2Cache.remove(s.id)
            for (c in listOf(sleepCache, tempCache, respCache)) if (c.remove(s.id) != null) changed = true
        }
        for (c in listOf(dayCache, activeCache)) for (d in c.keys.toList()) if (d <= to && d + 25 * 3600_000L > from) { c.remove(d); changed = true }
        if (changed) { unsaved = true; saveCalc() }
    }

    fun sleepNeedFor(prevStrain: Double): Int = prefs.sleepNeedMin + (prevStrain * 3).roundToInt()

    fun analyzeSleep(s: Session, needMin: Int): SleepResult {
        if (s.end != null) sleepCache[s.id]?.let {
            return if (it.needMin == needMin) it
            else it.copy(needMin = needMin, performance = if (needMin > 0) (it.asleepMin * 100 / needMin).coerceIn(0, 100) else 0)
        }
        val end = s.end ?: System.currentTimeMillis()
        val r = Metrics.analyzeSleep(s, db.hrBetween(s.start, end), db.rrBetween(s.start, end), needMin, db.envBetween(s.start, end), db.awakeBetween(s.start, end))
        if (s.end != null) { sleepCache[s.id] = r; unsaved = true }
        return r
    }

    private fun morningHrv(s: Session): HrvReading? {
        val end = s.end ?: return null
        hrvCache[s.id]?.let { return it.orElse(null) }
        val r = Metrics.hrvFromRr(db.rrBetween(s.start, end), db.hrBetween(s.start, end), SessionType.MORNING)
        hrvCache[s.id] = java.util.Optional.ofNullable(r)
        return r
    }

    /** Ziua D: somnul încheiat în ziua D dă recuperarea; efortul se adună din pulsul zilei, fără perioadele de somn. */
    fun daySummary(dayStart: Long, withBaseline: Boolean = true): DaySummary {
        val dayEnd = dayStart + DAY
        val now = System.currentTimeMillis()

        val need = if (withBaseline) sleepNeedFor(dayStrain(dayStart - DAY)) else prefs.sleepNeedMin
        val sleepSession = db.sessionsEndingBetween(SessionType.SLEEP, dayStart, dayEnd)
            .maxByOrNull { (it.end ?: 0) - it.start }
        val imp = imported()[dayStart]
        val sleep = sleepSession?.let { analyzeSleep(it, need) } ?: imp?.let { importedSleep(it, need) }
        val morning = db.sessionsEndingBetween(SessionType.MORNING, dayStart, dayEnd).lastOrNull()?.let { morningHrv(it) }

        val hrv: HrvReading? = when {
            sleep != null && sleep.rmssd > 0 -> HrvReading(sleep.rmssd, if (sleep.restingHr > 0) sleep.restingHr else imp?.rhr ?: 0, sleep.sdnn, SessionType.SLEEP)
            morning != null -> morning
            imp?.hrv != null -> HrvReading(imp.hrv, imp.rhr ?: 0, 0.0, SessionType.SLEEP)
            else -> null
        }

        var baseHrv: Double? = null
        var baseRhr: Double? = null
        var base: Baseline? = null
        if (withBaseline) {
            // baza personală: ultimele 28 de nopți (WHOOP/Bevel folosesc ~30 de zile)
            val prev = (1..28).mapNotNull { pastHrv(daysBefore(dayStart, it)) }
            if (prev.size >= 3) {
                baseHrv = prev.take(14).ifEmpty { prev }.map { it.rmssd }.average()
                baseRhr = prev.take(14).ifEmpty { prev }.map { it.restingHr.toDouble() }.average()
                val ln = prev.map { kotlin.math.ln(it.rmssd) }
                val lm = ln.average()
                val rh = prev.filter { it.restingHr > 0 }.map { it.restingHr.toDouble() }
                val rm = if (rh.isEmpty()) 0.0 else rh.average()
                base = Baseline(lm, kotlin.math.sqrt(ln.map { (it - lm) * (it - lm) }.average()), rm,
                    if (rh.isEmpty()) 3.0 else kotlin.math.sqrt(rh.map { (it - rm) * (it - rm) }.average()), prev.size)
            }
        }
        val nativeDay = sleepSession != null || morning != null

        val tempRaw = sleepSession?.let { nightTemp(it) }
        var tempDev: Double? = null
        if (withBaseline && tempRaw != null) {
            val prevT = (1..14).mapNotNull { k ->
                db.sessionsEndingBetween(SessionType.SLEEP, dayStart - k * DAY, dayStart - (k - 1) * DAY)
                    .maxByOrNull { (it.end ?: 0) - it.start }?.let { nightTemp(it) }
            }
            if (prevT.size >= 3) tempDev = (tempRaw - prevT.average()) * TEMP_C_PER_RAW
        }

        var parts: List<RecoveryPart> = emptyList()
        val recovery = if (!nativeDay && imp?.recovery != null) imp.recovery else hrv?.let {
            var resp: Double? = null; var respBase: Double? = null
            if (withBaseline && sleepSession != null) {
                resp = respFor(sleepSession)
                val pr = (1..14).mapNotNull { k ->
                    db.sessionsEndingBetween(SessionType.SLEEP, dayStart - k * DAY, dayStart - (k - 1) * DAY).maxByOrNull { (it.end ?: 0) - it.start }?.let { respFor(it) }
                }
                if (pr.size >= 3) respBase = pr.average()
            }
            val (r, p) = Metrics.recoveryDetailed(it, sleep, base, resp, respBase, tempDev ?: imp?.tempDev)
            parts = p; r
        }

        val stats = if (withBaseline) dayStats(dayStart) else null
        val ownStrain = stats?.let { strainOf(it) } ?: 0.0
        val useImp = ownStrain < 0.1 && imp?.strain != null
        val strainVal = if (useImp) imp!!.strain!! else ownStrain
        return DaySummary(
            dayStart = dayStart,
            sleep = sleep,
            hrv = hrv,
            baselineHrv = baseHrv,
            baselineRhr = baseRhr,
            recovery = recovery,
            strain = strainVal,
            avgHr = stats?.avgHr,
            maxHr = stats?.maxHr,
            tempRaw = tempRaw,
            tempDev = tempDev ?: imp?.tempDev,
            recoveryParts = parts,
            wornMin = stats?.wornMin ?: 0,
            importedStrain = useImp,
        )
    }

    private val pastHrvCache = ConcurrentHashMap<Long, java.util.Optional<HrvReading>>()

    /** O noapte cu semnal slab nu intră în media ta. */
    private fun baseHrvOf(dayStart: Long): HrvReading? = daySummary(dayStart, withBaseline = false).let { d -> d.hrv?.takeIf { d.sleep?.weak != true || it.source != SessionType.SLEEP } }

    /** HRV-ul unei zile trecute (fără bază), ținut minte ca baza pe 28 de zile să nu refacă toate calculele. */
    private fun pastHrv(dayStart: Long): HrvReading? {
        val today = System.currentTimeMillis() - DAY
        if (dayStart + DAY > today) return baseHrvOf(dayStart)
        pastHrvCache[dayStart]?.let { return it.orElse(null) }
        val h = baseHrvOf(dayStart)
        pastHrvCache[dayStart] = java.util.Optional.ofNullable(h)
        return h
    }

    /** Mediana temperaturii pielii (ADC brut) în timpul somnului; doar valori „purtat pe încheietură”. */
    fun nightTemp(s: Session): Double? {
        val end = s.end ?: return null
        tempCache[s.id]?.let { return it }
        val v = asleepParts(s.start, end).flatMap { db.tempBetween(it.first, it.last + 1) }.filter { it in 550..2040 }.sorted()
        if (v.size < 30) return null
        val m = v[v.size / 2].toDouble()
        tempCache[s.id] = m; unsaved = true
        return m
    }

    private val spo2Cache = ConcurrentHashMap<Long, java.util.Optional<Spo2Night>>()

    /** Oxigenul unei nopți; null dacă brățara n-a măsurat. */
    fun nightSpo2(s: Session): Spo2Night? {
        val end = s.end ?: return null
        return spo2Cache.getOrPut(s.id) { java.util.Optional.ofNullable(Spo2.night(asleepParts(s.start, end).flatMap { db.spo2Between(it.first, it.last + 1) })) }.orElse(null)
    }

    /** SpO2-ul ultimelor [days] nopți: (ziua, noaptea). */
    fun spo2History(days: Int, last: Long = startOfDay(System.currentTimeMillis())): List<Pair<Long, Spo2Night?>> {
        return (days - 1 downTo 0).map { k ->
            val d = daysBefore(last, k)
            d to db.sessionsEndingBetween(SessionType.SLEEP, d, d + DAY).maxByOrNull { (it.end ?: 0) - it.start }?.let { nightSpo2(it) }
        }
    }

    private fun dayStats(dayStart: Long): DayStats {
        val end = dayStart + DAY
        val now = System.currentTimeMillis()
        dayCache[dayStart]?.let { return it }
        val hr = awakeHr(dayStart, minOf(end, now))
        val st = DayStats(dayStart, Metrics.loadSeconds(hr).first,
            if (hr.isEmpty()) null else hr.map { it.bpm }.average().toInt(), hr.maxOfOrNull { it.bpm }, hr.mapTo(HashSet()) { it.ts / 60_000L }.size)
        if (end < now) { dayCache[dayStart] = st; unsaved = true }
        return st
    }

    private fun strainOf(st: DayStats) = Metrics.strainOf(st.load, restHr(), prefs.maxHr)

    fun dayStrain(dayStart: Long): Double = strainOf(dayStats(dayStart))

    /** Minutele active ale zilei: [compute] doar dacă ziua nu e încheiată sau pragurile s-au schimbat. */
    fun activeMinutes(dayStart: Long, rest: Int, compute: () -> Int?): Int? {
        activeCache[dayStart]?.let { if (it.rest == rest && it.maxHr == prefs.maxHr) return it.minutes }
        val v = compute()
        if (dayStart + DAY < System.currentTimeMillis()) { activeCache[dayStart] = ActiveDay(rest, prefs.maxHr, v); unsaved = true }
        return v
    }

    /** (TRIMP, minute peste 110) pentru ziua dată, ca să se vadă de unde vine efortul. */
    fun dayTrimp(dayStart: Long): Pair<Double, Int> =
        Metrics.trimp(awakeHr(dayStart, minOf(dayStart + DAY, System.currentTimeMillis())), restHr(), prefs.maxHr)

    /** Antrenamentele detectate singure azi: (început, sfârșit, efort 0–21 al antrenamentului, puls mediu). */
    fun detectedWorkouts(dayStart: Long): List<DetectedWorkout> {
        val hr = awakeHr(dayStart, minOf(dayStart + DAY, System.currentTimeMillis()))
        return Metrics.detectWorkouts(hr).map { (a, b) ->
            val part = hr.filter { it.ts in a..b }
            DetectedWorkout(a, b, Metrics.strain(part, restHr(), prefs.maxHr), part.map { it.bpm }.average().toInt(), part.maxOf { it.bpm })
        }
    }

    /** Bucățile de somn dintre [from] și [to], fără pauzele de veghe spuse de om. */
    private fun asleepParts(from: Long, to: Long): List<LongRange> {
        val out = ArrayList<LongRange>(); var a = from
        for (w in db.awakeBetween(from, to)) { if (w.first > a) out += a until w.first; a = maxOf(a, w.last + 1) }
        if (a < to) out += a until to
        return out
    }

    fun awakeHr(from: Long, to: Long): List<HrSample> {
        val sleeps = db.sessionsOverlapping(SessionType.SLEEP, from, to)
        val breaks = db.awakeBetween(from, to)
        return db.hrBetween(from, to).filter { s -> sleeps.none { s.ts >= it.start && s.ts < (it.end ?: Long.MAX_VALUE) } || breaks.any { s.ts in it } }
    }

    fun restHr(): Int {
        val s = db.sessionsEndingBetween(SessionType.SLEEP, System.currentTimeMillis() - 7 * DAY, Long.MAX_VALUE).lastOrNull()
        return s?.let { analyzeSleep(it, prefs.sleepNeedMin).restingHr }?.takeIf { it in 30..100 } ?: 60
    }

    // ---------- senzori suplimentari ----------
    fun respFor(s: Session): Double? {
        if (s.id < 0) return imported()[-s.id]?.resp
        val end = s.end ?: return null
        respCache[s.id]?.let { return if (it.isNaN()) null else it }
        val r = Metrics.respRate(asleepParts(s.start, end).flatMap { db.rrBetween(it.first, it.last + 1) })
        respCache[s.id] = r ?: Double.NaN; unsaved = true
        return r
    }

    data class Extras(
        val resp: Double?, val respBase: Double?,
        val restless: Int?, val restlessPerH: Double?,
        val nightLightPct: Double?,
        val wornMin: Int?, val activeMin: Int?, val hasEnv: Boolean,
    )

    fun extras(d: DaySummary): Extras {
        val now = System.currentTimeMillis()
        val s = d.sleep?.session
        val resp = s?.let { respFor(it) }
        val prevResp = (1..14).mapNotNull { k ->
            db.sessionsEndingBetween(SessionType.SLEEP, d.dayStart - k * DAY, d.dayStart - (k - 1) * DAY).maxByOrNull { (it.end ?: 0) - it.start }?.let { respFor(it) }
        }
        val respBase = if (prevResp.size >= 3) prevResp.average() else null

        val dayEnv = db.envBetween(d.dayStart, minOf(now, d.dayStart + DAY))
        var restless: Int? = null; var perH: Double? = null; var lightPct: Double? = null
        if (s?.end != null) {
            val night = asleepParts(s.start, s.end).flatMap { db.envBetween(it.first, it.last + 1) }
            if (night.size >= 60) {
                // episoade de mișcare: minute consecutive peste prag = un episod
                var ep = 0; var prevMoving = false
                for (m in night) { val mv = m.move > MOVE_SLEEP; if (mv && !prevMoving) ep++; prevMoving = mv }
                restless = ep; perH = ep / (night.size / 60.0)
                val dayLight = db.envBetween(s.end, s.end + 14 * 3600_000L).filter { it.contact > 0 }.map { it.light }
                    .ifEmpty { db.envBetween(s.start - 14 * 3600_000L, s.start).map { it.light } }
                val nightLight = night.map { it.light }.average()
                val dayMed = dayLight.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
                if (dayMed > 0.5) lightPct = 100.0 * nightLight / dayMed
            }
        }
        val sleepRange = s?.let { it.start..(it.end ?: now) }
        val worn = if (dayEnv.isEmpty()) null else dayEnv.count { it.n > 0 && it.contact * 2 >= it.n }
        val active = if (dayEnv.isEmpty()) null else dayEnv.count { it.move > MOVE_ACTIVE && (sleepRange == null || it.minute !in sleepRange) }
        return Extras(resp, respBase, restless, perH, lightPct, worn, active, dayEnv.isNotEmpty() || restless != null)
    }

    data class LongPt(val start: Long, val end: Long, val hrv: Double?, val rhr: Double?, val sleepMin: Double?)

    /** Istoric lung, mediat pe săptămâni (până la un an) sau pe luni (tot istoricul). [days] = 0 înseamnă tot. */
    fun longHistory(days: Int): List<LongPt> {
        val today = startOfDay(System.currentTimeMillis())
        val first = if (days > 0) today - (days - 1) * DAY else {
            val a = imported().keys.minOrNull() ?: today
            val b = db.firstSessionStart() ?: today
            startOfDay(minOf(a, b))
        }
        val monthly = (today - first) / DAY > 400
        val buckets = LinkedHashMap<Long, MutableList<DaySummary>>()
        val cal = java.util.Calendar.getInstance()
        var d = first
        while (d <= today) {
            val key = if (monthly) { cal.timeInMillis = d; cal.set(java.util.Calendar.DAY_OF_MONTH, 1); startOfDay(cal.timeInMillis) } else first + ((d - first) / (7 * DAY)) * 7 * DAY
            buckets.getOrPut(key) { ArrayList() }.add(daySummary(d, withBaseline = false))
            d += DAY
        }
        return buckets.map { (k, l) ->
            fun avg(xs: List<Double>) = if (xs.isEmpty()) null else xs.average()
            LongPt(k, l.last().dayStart, avg(l.mapNotNull { it.hrv?.rmssd?.takeIf { v -> v > 0 } }), avg(l.mapNotNull { it.hrv?.restingHr?.takeIf { v -> v > 0 }?.toDouble() }),
                avg(l.mapNotNull { it.sleep?.asleepMin?.toDouble() }))
        }
    }

    /** Ultimele [days] zile, până la [last] inclusiv (implicit azi). */
    fun history(days: Int, last: Long = startOfDay(System.currentTimeMillis())): List<DaySummary> =
        (days - 1 downTo 0).map { daySummary(daysBefore(last, it)) }

    /** Prima zi cu date, proprii sau importate; mai în spate nu are ce să se vadă. */
    fun firstDay(): Long = startOfDay(listOfNotNull(imported().keys.minOrNull(), db.firstHrTs(), db.firstSessionStart()).minOrNull() ?: System.currentTimeMillis())

    /** Creează automat sesiunea de somn a ultimei nopți dacă nu a fost pornită manual. */
    fun autoDetectSleep(now: Long = System.currentTimeMillis()): Boolean {
        val from = now - 20 * 3600_000L
        if (db.openSession(SessionType.SLEEP) != null) return false
        if (followNight(now)) return true
        // după ce ai apăsat de câteva ori „M-am trezit”, folosesc tiparul tău: pragul de veghe = 60% din creșterea ta
        // obișnuită de puls la trezire, iar trezirea se confirmă după 10 minute în loc de 20
        val margin = wakeMargin()
        val found = Metrics.detectSleep(db.hrBetween(from, now), from, now, margin = margin, confirm = if (margin != null) 2 else 4) ?: return false
        if (db.sessionsOverlapping(SessionType.SLEEP, found.first - 3600_000L, found.second + 3600_000L).isNotEmpty()) return false
        val (onset, end) = trimmed(onsetOf(found), found.second)
        if (db.sessionsOverlapping(SessionType.SLEEP, onset, found.first).isNotEmpty()) return false
        db.addSession(SessionType.SLEEP, onset, end)
        invalidateRange(onset, end)
        return true
    }

    /** Pragul de veghe învățat din „M-am trezit”; null = încă neînvățat. */
    private fun wakeMargin(): Double? = prefs.wakeRise.takeIf { it > 0 && prefs.wakeSamples >= 2 }?.let { (it * 0.6).coerceIn(5.0, 15.0) }

    enum class Found { NEW, CHANGED, SAME, HAND, NONE }
    /** Rezultatul trasului în jos; [night] e null doar la NONE. */
    class SleepCheck(val found: Found, val night: Session?, val asleepMin: Int)

    /**
     * Trasul în jos pe prima pagină: calculează acum ultima noapte din datele brățării. Fiindcă omul e deja treaz, nu mai așteaptă
     * 10-20 de minute de veghe ca [autoDetectSleep]; ora trezirii e sfârșitul somnului din puls, nu ora la care a tras.
     * O noapte pusă de om rămâne cum e.
     */
    fun checkSleep(now: Long = System.currentTimeMillis()): SleepCheck {
        fun out(f: Found, s: Session) = SleepCheck(f, s, analyzeSleep(s, prefs.sleepNeedMin).asleepMin)
        db.openSession(SessionType.SLEEP)?.let { return out(Found.SAME, it) }
        val from = now - 20 * 3600_000L
        val last = db.sessionsOverlapping(SessionType.SLEEP, from, now).maxByOrNull { it.end ?: now }
        val lastEnd = last?.end
        // întâi o noapte nouă, după cea deja salvată
        val f = Metrics.detectSleep(db.hrBetween(from, now), from, now, margin = wakeMargin(), confirm = 0, after = lastEnd ?: 0L)
            ?.takeIf { nightPulse(it) }
        if (f != null && (lastEnd == null || f.first - lastEnd >= NEW_NIGHT)) {
            val (onset, end) = trimmed(maxOf(onsetOf(f), lastEnd ?: 0L), f.second)
            var s = Session(db.addSession(SessionType.SLEEP, onset, end), SessionType.SLEEP, onset, end)
            // fereastra de 20 de ore poate tăia începutul nopții, când tragi seara
            remeasure(s, now)?.let { (a, b) -> db.setSession(s.id, a, b); s = s.copy(start = a, end = b) }
            invalidateRange(s.start - DAY, now)
            prefs.followNight = s.id
            return out(Found.NEW, s)
        }
        if (last == null || lastEnd == null) return SleepCheck(Found.NONE, null, 0)
        if (byHand(last)) return out(Found.HAND, last)
        prefs.followNight = last.id
        val (a, b) = remeasure(last, now)?.takeIf { differs(last, it) } ?: return out(Found.SAME, last)
        return out(Found.CHANGED, move(last, a, b))
    }

    /** Pulsul perioadei e ca în nopțile tale. Când noaptea lipsește (brățara fără legătură), o după-amiază liniștită ar trece altfel drept somn. */
    private fun nightPulse(f: Pair<Long, Long>): Boolean {
        val usual = db.sessionsOverlapping(SessionType.SLEEP, f.first - 30 * DAY, f.first).takeLast(7)
            .map { analyzeSleep(it, prefs.sleepNeedMin).avgHr }.filter { it > 0 }.sorted()
        if (usual.isEmpty()) return true
        return db.hrBetween(f.first, f.second).map { it.bpm }.average() <= usual[usual.size / 2] * 1.2
    }

    /** Noaptea calculată la trasul în jos se ține după date încă 20 de ore; după ce omul îi pune orele, nu mai e atinsă. */
    private fun followNight(now: Long): Boolean {
        val s = prefs.followNight.takeIf { it > 0 }?.let { db.session(it) } ?: return false
        if (s.end == null || now - s.start > 20 * 3600_000L || byHand(s)) { prefs.followNight = 0L; return false }
        val n = remeasure(s, now) ?: return false
        // capătul de acum poate fi încă somn: aștept 20 de minute, ca la detectarea obișnuită
        if (!differs(s, n) || n.second > s.end && now - n.second < 20 * 60_000L) return false
        move(s, n.first, n.second)
        return true
    }

    private fun move(s: Session, start: Long, end: Long): Session {
        db.setSession(s.id, start, end)
        invalidateRange(minOf(s.start, start) - DAY, maxOf(s.end ?: end, end) + DAY)
        return s.copy(start = start, end = end)
    }

    private fun differs(s: Session, n: Pair<Long, Long>) =
        kotlin.math.abs(n.first - s.start) > 5 * 60_000L || kotlin.math.abs(n.second - (s.end ?: 0L)) > 5 * 60_000L

    private fun trimmed(start: Long, end: Long) = Metrics.trimRestless(db.envBetween(start, end), start, end)

    private fun onsetOf(f: Pair<Long, Long>) = Metrics.refineOnset(db.hrBetween(f.first - 3 * 3600_000L, f.first + 3600_000L), f.first)

    /**
     * Orele nopții [s], luate din nou din puls. Fereastra se termină la o oră după noapte, ca pulsul de peste zi să nu schimbe
     * rezultatul; dacă somnul continuă până la marginea ei, se mută mai departe. Null = nu se mai vede aceeași noapte.
     */
    private fun remeasure(s: Session, now: Long): Pair<Long, Long>? {
        var end = s.end ?: return null
        var found: Pair<Long, Long>
        while (true) {
            val to = minOf(now, end + 3600_000L); val from = to - 20 * 3600_000L
            found = Metrics.detectSleep(db.hrBetween(from, to), from, to, margin = wakeMargin(), confirm = 0) ?: return null
            if (found.first >= end || found.second <= s.start) return null
            if (found.second <= end || to == now) break
            end = found.second
        }
        val r = trimmed(onsetOf(found), found.second)
        if (db.sessionsOverlapping(SessionType.SLEEP, r.first, r.second).any { it.id != s.id }) return null
        return r
    }

    /** Orele nopții au fost puse de om (și înainte de 3.39, când se ținea minte doar ultima alegere). */
    private fun byHand(s: Session): Boolean = s.id in prefs.handNights || s.end == prefs.lastWakePicked || s.start == prefs.lastOnsetPicked ||
        db.awakeBetween(s.start, s.end ?: s.start).isNotEmpty()

    /**
     * Butonul „M-am trezit”: închide somnul acum. Dacă detectarea automată a găsit deja noaptea dar a închis-o
     * mai devreme (sau încă n-a închis-o), o prelungește până acum; altfel caută din puls când ai adormit
     * (cea mai recentă perioadă de cel puțin 3 ore cu puls jos) și salvează noaptea până acum.
     * Întoarce ora adormirii sau null dacă n-am găsit somn în ultimele 16 ore.
     */
    fun endSleepNow(): Long? = endSleepAt(System.currentTimeMillis())

    /** Închide somnul la ora aleasă (ora la care te-ai trezit) și învață din pulsul de la acel moment. */
    fun endSleepAt(end: Long): Long? {
        val st = endSleepNowInner(end) ?: return null
        prefs.lastWakePicked = end
        db.sessionsOverlapping(SessionType.SLEEP, st, end).filter { it.end == end }.forEach { prefs.handNights += it.id }
        learnWake(st, end)
        return st
    }

    /** Ora probabilă a adormirii pentru o noapte deja salvată (poziția inițială a mânerului din stânga). */
    fun suggestOnset(start: Long): Long = trimmed(Metrics.refineOnset(db.hrBetween(start - 3 * 3600_000L, start + 3600_000L), start), start + 4 * 3600_000L).first

    /** Salvează ora adormirii și a trezirii alese pe grafic. Ora trezirii se învață ca la „M-am trezit”. */
    fun setSleepTimes(id: Long, start: Long, end: Long) {
        db.setSession(id, start, end)
        prefs.lastWakePicked = end
        prefs.lastOnsetPicked = start
        prefs.handNights += id
        invalidateRange(start - DAY, end + DAY)
        learnWake(start, end)
    }

    /**
     * Orele nopții scrise de mână, cu pauzele de veghe din mijloc. Nu învață din trezire (learnWake): ora vine din
     * spusele omului, iar pulsul de la acel minut poate fi încă de somn.
     */
    fun saveNight(id: Long, start: Long, end: Long, awake: List<LongRange>) {
        db.saveNight(id, start, end, awake)
        prefs.lastWakePicked = end
        prefs.lastOnsetPicked = start
        prefs.handNights += id
        invalidateRange(start - DAY, end + DAY)
    }

    /**
     * Ora probabilă a trezirii, pentru poziția inițială a mânerului: primul minut după care pulsul stă
     * peste repausul nopții + pragul tău (învățat) aproape tot timpul până acum.
     */
    fun suggestWake(from: Long, to: Long): Long {
        val hr = db.hrBetween(from, to)
        if (hr.size < 60) return to
        val per = hr.groupBy { it.ts / 60_000L }.mapValues { (_, v) -> v.map { it.bpm }.average() }
        val sorted = per.values.sorted()
        val rest = sorted[sorted.size / 10]
        val thr = rest + (prefs.wakeRise.takeIf { it > 0 }?.times(0.6)?.toDouble() ?: 8.0)
        val keys = per.keys.sorted()
        var best = to; var hot = 0; var total = 0
        for (k in keys.reversed()) {
            total++; if (per[k]!! > thr) hot++
            if (total >= 10 && hot.toDouble() / total < 0.7) break
            if (per[k]!! > thr) best = k * 60_000L
        }
        return best
    }

    /** Învață din alegere: pulsul din primele 10 minute după trezire față de repausul nopții, plus ora trezirii. */
    private fun learnWake(sleepStart: Long, now: Long) {
        val night = db.hrBetween(sleepStart, now - 15 * 60_000L).map { it.bpm }.sorted()
        val last = db.hrBetween(now, now + 10 * 60_000L).map { it.bpm }.ifEmpty { db.hrBetween(now - 10 * 60_000L, now).map { it.bpm } }
        if (night.size < 100 || last.size < 20) return
        val rest = night[night.size / 10].toFloat()
        val rise = (last.average().toFloat() - rest).coerceIn(2f, 40f)
        val n = prefs.wakeSamples
        prefs.wakeRise = if (prefs.wakeRise < 0) rise else (prefs.wakeRise * minOf(n, 9) + rise) / (minOf(n, 9) + 1)
        val c = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        prefs.wakeMinute = if (prefs.wakeMinute < 0) m else (prefs.wakeMinute * minOf(n, 9) + m) / (minOf(n, 9) + 1)
        prefs.wakeSamples = n + 1
    }

    private fun endSleepNowInner(now: Long): Long? {
        db.openSession(SessionType.SLEEP)?.let { db.endSession(it.id, now); invalidateRange(it.start - DAY, now + DAY); return it.start }
        val recent = db.sessionsOverlapping(SessionType.SLEEP, now - 16 * 3600_000L, now).maxByOrNull { it.end ?: now }
        if (recent != null && now - (recent.end ?: now) < 3 * 3600_000L) { db.endSession(recent.id, now); invalidateRange(recent.start - DAY, now + DAY); return recent.start }
        val from = now - 16 * 3600_000L
        val hr = db.hrBetween(from, now)
        if (hr.size < 100) return null
        val ep = 5 * 60_000L
        val n = ((now - from) / ep).toInt()
        val sum = DoubleArray(n); val cnt = IntArray(n)
        for (x in hr) { val i = ((x.ts - from) / ep).toInt().coerceIn(0, n - 1); sum[i] += x.bpm.toDouble(); cnt[i]++ }
        val means = (0 until n).map { if (cnt[it] >= 5) sum[it] / cnt[it] else Double.NaN }
        val valid = means.filter { !it.isNaN() }.sorted()
        if (valid.isEmpty()) return null
        val thr = valid[valid.size / 5] + 8
        // de la acum înapoi: sar peste ultimele minute de veghe, apoi merg cât timp pulsul e jos (tolerez 20 min treaz/fără semnal)
        var i = n - 1
        while (i >= 0 && (means[i].isNaN() || means[i] > thr) && n - 1 - i < 18) i--
        val endIdx = i
        var gap = 0; var start = i
        while (i >= 0) {
            if (!means[i].isNaN() && means[i] <= thr) { start = i; gap = 0 } else if (++gap > 4) break
            i--
        }
        if (endIdx < 0 || (endIdx - start + 1) * 5 < 180) return null
        val st = from + start * ep
        db.addSession(SessionType.SLEEP, st, now)
        invalidateRange(st - DAY, now + DAY)
        return st
    }

    fun clearAll() { db.clearAll(); importedCache = null; invalidate() }

    /** Generează 14 zile de date demonstrative (somn, RR, puls zilnic, un antrenament la două zile). */
    fun generateDemo() {
        clearAll()
        val rnd = Random(42)
        val today = startOfDay(System.currentTimeMillis())
        for (d in 14 downTo 0) {
            val day = today - d * DAY
            val hr = ArrayList<HrSample>()
            val rr = ArrayList<RrSample>()
            // somn: de la ~23:00 seara precedentă până la ~7:00
            val sleepStart = day - DAY + (22 * 60 + 45 + rnd.nextInt(90)) * 60_000L
            val sleepMin = 380 + rnd.nextInt(130)
            val sleepEnd = sleepStart + sleepMin * 60_000L
            val nightQuality = 0.7 + rnd.nextDouble() * 0.6   // influențează HRV
            val baseRest = 52 + rnd.nextInt(6) - (nightQuality * 3).toInt()
            var t = sleepStart
            var lastHrTs = 0L
            val temps = ArrayList<Pair<Long, Int>>()
            val tempShift = (rnd.nextDouble() * 10 - 5) + (if (d == 3) 14.0 else 0.0)   // o noapte cu temperatură crescută
            while (t < sleepEnd) {
                val m = (t - sleepStart) / 60000.0
                val cycle = (m % 95) / 95.0
                // profund la începutul ciclului (mai ales în prima jumătate a nopții), REM spre final
                val deep = if (cycle < 0.35 && m < sleepMin * 0.6) 1.0 else 0.0
                val rem = if (cycle > 0.7 && m > 60) 1.0 else 0.0
                val awake = if (rnd.nextDouble() < 0.0004) 1.0 else 0.0
                val hrNow = baseRest + 6 * (1 - m / sleepMin) - 4 * deep + 5 * rem + 25 * awake + rnd.nextDouble() * 2
                val amp = (55.0 * nightQuality) * (1 + 0.5 * deep - 0.4 * rem)
                val meanRr = 60000.0 / hrNow
                val resp = sin(2 * PI * (t / 1000.0) / 4.2)
                val beat = (meanRr + amp * resp + rnd.nextDouble() * 25 - 12.5).toInt().coerceIn(350, 1900)
                rr.add(RrSample(t, beat))
                if (t - lastHrTs >= 5000) {
                    hr.add(HrSample(t, (60000.0 / beat).roundToInt())); lastHrTs = t
                    if ((t / 5000) % 12 == 0L) temps.add(t to (826 + tempShift + rnd.nextDouble() * 4 - 2).toInt())
                }
                t += beat
            }
            if (d > 0 || System.currentTimeMillis() > sleepEnd) db.addSession(SessionType.SLEEP, sleepStart, sleepEnd)
            // zi: puls la fiecare 10 s; antrenament la două zile
            val dayEnd = minOf(day + 22 * 3600_000L, System.currentTimeMillis())
            val workoutStart = day + (17 * 60 + rnd.nextInt(60)) * 60_000L
            val workoutLen = (35 + rnd.nextInt(50)) * 60_000L
            val hasWorkout = d % 2 == 0
            t = sleepEnd + 60_000
            var walk = 0.0
            while (t < dayEnd) {
                walk = (walk + rnd.nextDouble() * 6 - 3).coerceIn(-10.0, 25.0)
                var b = 72 + walk
                if (hasWorkout && t in workoutStart until workoutStart + workoutLen) {
                    val p = (t - workoutStart).toDouble() / workoutLen
                    b = 125 + 45 * sin(PI * p) + rnd.nextDouble() * 8
                }
                hr.add(HrSample(t, max(45, b.toInt())))
                t += 10_000
            }
            if (hasWorkout && workoutStart + workoutLen < System.currentTimeMillis())
                db.addSession(SessionType.WORKOUT, workoutStart, workoutStart + workoutLen)
            db.bulkInsert(hr, rr)
            db.importHistory(emptyList(), temps)
            // oxigenul: la 19 minute, o fereastră de 29 de secunde, cu 5 secunde de pornire
            val spo2 = ArrayList<Spo2Sample>()
            for (w in 15 until sleepMin step 19) {
                val pct = 94 + rnd.nextInt(5)
                for (k in 0 until 29) spo2.add(Spo2Sample(sleepStart / 1000 * 1000 + (w * 60 + k) * 1000L, if (k < 5) 16 else pct))
            }
            db.importSpo2(spo2)
            // senzori de mediu: mișcare, contact, lumină, la fiecare minut
            val env = ArrayList<EnvMin>()
            var mt = sleepStart / 60_000 * 60_000
            while (mt < dayEnd) {
                val asleep = mt in sleepStart until sleepEnd
                val inWorkout = hasWorkout && mt in workoutStart until workoutStart + workoutLen
                val move = when {
                    asleep -> if (rnd.nextDouble() < 0.03) 0.08 + rnd.nextDouble() * 0.1 else 0.004 + rnd.nextDouble() * 0.006
                    inWorkout -> 0.35 + rnd.nextDouble() * 0.2
                    else -> if (rnd.nextDouble() < 0.25) 0.1 + rnd.nextDouble() * 0.2 else 0.01 + rnd.nextDouble() * 0.04
                }
                val light = if (asleep) 1.0 + rnd.nextDouble() * 3 else 150.0 + rnd.nextDouble() * 500
                env += EnvMin(mt, move, 60, light, 60)
                mt += 60_000
            }
            db.insertEnvMin(env)
        }
        invalidate()
    }

    companion object {
        const val DAY = 24 * 3600_000L
        private const val CALC = "calcule.bin"
        private const val TODAY = "azi.bin"
        private const val KEEP_DAYS = 70
        /**
         * De la atâta pauză, somnul următor se salvează separat. Până aici [Metrics.detectSleep] leagă singur bucățile. Cu 3 ore (până la 3.41)
         * un pui de somn de seară, 19:25-23:00, ținea pe loc noaptea începută la două ore după el (1 ianuarie).
         */
        private const val NEW_NIGHT = 30 * 60_000L
        /** Praguri provizorii de mișcare (variația gravitației, g pe secundă) */
        const val MOVE_SLEEP = 0.05
        const val MOVE_ACTIVE = 0.08
        /** Pantă provizorie pentru senzorul WHOOP 4.0 (°C pe unitate ADC); valoarea absolută nu e calibrată. */
        const val TEMP_C_PER_RAW = 0.05
        /** Începutul zilei de acum [n] zile față de [day] (negativ = mai târziu), corect și când se schimbă ora. */
        fun daysBefore(day: Long, n: Int): Long = startOfDay(day - n * DAY + DAY / 2)
        fun startOfDay(ts: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ts
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}

data class DetectedWorkout(val start: Long, val end: Long, val strain: Double, val avgHr: Int, val maxHr: Int)
