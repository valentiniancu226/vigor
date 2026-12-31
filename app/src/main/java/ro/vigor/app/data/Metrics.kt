package ro.vigor.app.data

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

enum class Stage { AWAKE, LIGHT, DEEP, REM }

data class SleepResult(
    val session: Session,
    val durationMin: Int,
    val needMin: Int,
    val performance: Int,
    val restingHr: Int,
    val avgHr: Int,
    val rmssd: Double,
    val sdnn: Double,
    /** o etapă pe fiecare interval de 5 minute */
    val hypnogram: List<Stage>,
    /** pulsul mediu pe minut, pentru grafic */
    val hrPerMinute: List<Int>,
    /** RMSSD pe fiecare interval de 5 minute */
    val hrvPerEpoch: List<Double>,
    /** din câte intervale de somn a ieșit HRV-ul și câte intervale de somn au fost; null = noapte importată */
    val hrvGood: Int? = null, val hrvOf: Int = 0,
) : java.io.Serializable {
    /** Brățara a pierdut prea multe bătăi: sub o oră de semnal bun, sau sub 40% din somn. HRV-ul nopții e doar orientativ. */
    val weak get() = hrvGood != null && (hrvGood < Metrics.HRV_MIN_WINDOWS || hrvGood < hrvOf * 0.4)
    fun stageMin(s: Stage) = hypnogram.count { it == s } * 5
    val asleepMin get() = durationMin - stageMin(Stage.AWAKE)
    val efficiency get() = if (durationMin > 0) asleepMin * 100 / durationMin else 0
}

data class HrvReading(val rmssd: Double, val restingHr: Int, val sdnn: Double, val source: SessionType) : java.io.Serializable

data class DaySummary(
    val dayStart: Long,
    val sleep: SleepResult?,
    val hrv: HrvReading?,
    val baselineHrv: Double?,
    val baselineRhr: Double?,
    val recovery: Int?,
    val strain: Double,
    val avgHr: Int?,
    val maxHr: Int?,
    /** Valoarea brută (ADC) mediană a temperaturii pielii în noaptea respectivă */
    val tempRaw: Double? = null,
    /** Abaterea temperaturii pielii față de baza ta (°C, estimare) */
    val tempDev: Double? = null,
    /** Din ce s-a format recuperarea (pentru detaliul de pe pagina Azi) */
    val recoveryParts: List<RecoveryPart> = emptyList(),
    /** Câte minute a fost purtată brățara cât erai treaz (minute cu cel puțin o valoare de puls) */
    val wornMin: Int = 0,
    /** Ziua are efort importat (Noop/WHOOP), deci se poate folosi la încărcare chiar fără puls propriu */
    val importedStrain: Boolean = false,
) : java.io.Serializable

/** O componentă a recuperării: scorul ei 0–100 și cât cântărește. */
data class RecoveryPart(val name: String, val detail: String, val score: Int, val weight: Double) : java.io.Serializable

/** Media și împrăștierea ta din ultimele nopți: HRV pe scară logaritmică, pulsul în repaus în bpm. */
data class Baseline(val lnHrv: Double, val lnHrvSd: Double, val rhr: Double, val rhrSd: Double, val nights: Int)

object Metrics {
    /** Cât din interval trebuie acoperit de bătăi curate ca RMSSD-ul lui să conteze. */
    const val HRV_COVER = 0.8
    /** Intervale de 5 minute cu semnal bun (o oră) fără de care HRV-ul nopții nu e sigur. */
    const val HRV_MIN_WINDOWS = 12
    /** Minute cu mișcare, din 30, de la care nu mai e somn. */
    const val RESTLESS = 10

    const val STRAIN_MIN_BPM = 110

    /** Elimină artefactele: valori în afara 300–2000 ms și salturi >20% față de valoarea anterioară acceptată. */
    fun cleanRr(rr: List<Int>): List<Int> {
        val out = ArrayList<Int>(rr.size)
        var prev = -1
        for (v in rr) {
            if (v < 300 || v > 2000) continue
            if (prev > 0 && abs(v - prev) > prev * 0.2) { prev = v; continue }
            out.add(v); prev = v
        }
        return out
    }

    /**
     * HRV de zi, mai strict (pentru stres): ziua senzorul de la încheietură prinde bătăile cu o eroare mică
     * (10–40 ms) care umflă RMSSD-ul și pe care cleanRr nu o vede. Aici fiecare bătaie e comparată cu mediana
     * celor 9 din jur (abatere > 12% = artefact) și se folosesc doar diferențele dintre două bătăi bune consecutive.
     * Întoarce null dacă fereastra e prea zgomotoasă (sub 75% bătăi bune sau sub 60 de diferențe).
     */
    fun rmssdStrict(rr: List<Int>): Double? {
        val v = rr.filter { it in 300..2000 }
        if (v.size < 60 || v.size < rr.size * 0.9) return null
        val ok = BooleanArray(v.size)
        for (i in v.indices) {
            val a = (i - 4).coerceAtLeast(0); val b = (i + 4).coerceAtMost(v.size - 1)
            val med = v.subList(a, b + 1).sorted()[(b - a) / 2]
            ok[i] = abs(v[i] - med) <= med * 0.12
        }
        if (ok.count { it } < v.size * 0.75) return null
        var s = 0.0; var n = 0
        for (i in 1 until v.size) if (ok[i] && ok[i - 1]) { val d = (v[i] - v[i - 1]).toDouble(); s += d * d; n++ }
        return if (n < 60) null else sqrt(s / n)
    }

    fun rmssd(rr: List<Int>): Double {
        if (rr.size < 10) return 0.0
        var s = 0.0
        for (i in 1 until rr.size) { val d = (rr[i] - rr[i - 1]).toDouble(); s += d * d }
        return sqrt(s / (rr.size - 1))
    }

    fun sdnn(rr: List<Int>): Double {
        if (rr.size < 10) return 0.0
        val m = rr.average()
        return sqrt(rr.sumOf { (it - m) * (it - m) } / rr.size)
    }

    fun percentile(values: List<Int>, p: Double): Int {
        if (values.isEmpty()) return 0
        val s = values.sorted()
        return s[((s.size - 1) * p).toInt().coerceIn(0, s.size - 1)]
    }

    fun analyzeSleep(session: Session, hr: List<HrSample>, rr: List<RrSample>, needMin: Int, env: List<EnvMin> = emptyList(), awake: List<LongRange> = emptyList()): SleepResult {
        val end = session.end ?: System.currentTimeMillis()
        val durationMin = ((end - session.start) / 60000).toInt().coerceAtLeast(0)
        val epochs = (durationMin / 5).coerceAtLeast(1)
        val epochMs = 5 * 60_000L

        val perMin = IntArray(durationMin.coerceAtLeast(1))
        val perMinN = IntArray(perMin.size)
        for (s in hr) {
            val i = ((s.ts - session.start) / 60000).toInt()
            if (i in perMin.indices) { perMin[i] += s.bpm; perMinN[i]++ }
        }
        val hrPerMinute = perMin.indices.map { if (perMinN[it] > 0) perMin[it] / perMinN[it] else 0 }

        val epochHr = DoubleArray(epochs) { Double.NaN }
        val epochHrSd = DoubleArray(epochs) { Double.NaN }
        val epochHrv = DoubleArray(epochs)
        val byEpochHr = Array(epochs) { ArrayList<Int>() }
        val byEpochRr = Array(epochs) { ArrayList<Int>() }
        for (s in hr) { val i = ((s.ts - session.start) / epochMs).toInt(); if (i in 0 until epochs) byEpochHr[i].add(s.bpm) }
        for (s in rr) { val i = ((s.ts - session.start) / epochMs).toInt(); if (i in 0 until epochs) byEpochRr[i].add(s.ms) }
        // cât din fiecare interval e acoperit de bătăi prinse curat, față de cât a fost puls (în bucăți de 15 s)
        val seen = Array(epochs) { BooleanArray(20) }
        for (s in hr) { val d = s.ts - session.start; val i = (d / epochMs).toInt(); if (d >= 0 && i in 0 until epochs) seen[i][(d % epochMs / 15_000).toInt()] = true }
        val cover = DoubleArray(epochs)
        for (i in 0 until epochs) {
            val h = byEpochHr[i]
            if (h.size >= 5) {
                val m = h.average(); epochHr[i] = m
                epochHrSd[i] = sqrt(h.sumOf { (it - m) * (it - m) } / h.size)
            }
            val clean = cleanRr(byEpochRr[i])
            val sec = seen[i].count { it } * 15
            cover[i] = if (sec < 120) 0.0 else clean.sumOf { it } / 1000.0 / sec
            // Când lipsesc multe bătăi, cele rămase nu mai sunt una după alta și RMSSD-ul iese de câteva ori mai mare
            // (31.12: 70–300 ms în loc de ~28, HRV-ul nopții 67). Intervalul nu intră nici în HRV, nici în etape.
            epochHrv[i] = if (cover[i] >= HRV_COVER) rmssd(clean) else 0.0
        }

        // pauzele de veghe spuse de om nu intră în nimic din ce descrie somnul: nici în puls, nici în HRV, nici în mediile după care se aleg etapele
        fun out(ts: Long) = awake.any { ts in it }
        val inBreak = BooleanArray(epochs) { out(session.start + it * epochMs + epochMs / 2) }
        val sleepIdx = (0 until epochs).filter { !inBreak[it] }
        val allHr = hr.filter { !out(it.ts) }.map { it.bpm }
        val cleanAll = cleanRr(rr.filter { !out(it.ts) }.map { it.ms })
        val restingHr = if (sleepIdx.any { !epochHr[it].isNaN() })
            sleepIdx.map { epochHr[it] }.filter { !it.isNaN() }.sorted().let { it[(it.size * 0.1).toInt().coerceAtMost(it.size - 1)] }.toInt()
        else percentile(allHr, 0.1)

        // HRV de noapte: media RMSSD pe intervalele de 5 minute (ca la majoritatea trackerelor), fără intervale de veghe
        // în câte minute din fiecare interval s-a mișcat mâna; −1 = brățara n-a trimis mișcarea
        val moved = IntArray(epochs) { -1 }
        for (e in env) { val i = ((e.minute - session.start) / epochMs).toInt(); if (e.minute >= session.start && i in 0 until epochs) moved[i] = moved[i].coerceAtLeast(0) + if (e.move > Repository.MOVE_SLEEP) 1 else 0 }
        fun part(a: DoubleArray) = DoubleArray(sleepIdx.size) { a[sleepIdx[it]] }
        val staged = stageEpochs(part(epochHr), part(epochHrSd), part(epochHrv), IntArray(sleepIdx.size) { moved[sleepIdx[it]] })
        val hypnogram = MutableList(epochs) { Stage.AWAKE }.also { h -> sleepIdx.forEachIndexed { k, i -> h[i] = staged[k] } }
        val sleepEpochHrv = epochHrv.indices.filter { hypnogram[it] != Stage.AWAKE && epochHrv[it] > 0 }.map { epochHrv[it] }
        val asleepIdx = epochHrv.indices.filter { hypnogram[it] != Stage.AWAKE }
        // prea puține intervale bune: calculul strict, care știe să sară peste bătăile lipsă, din tot ce e cât de cât acoperit
        val nightRmssd = if (sleepEpochHrv.size >= HRV_MIN_WINDOWS) sleepEpochHrv.average()
        else asleepIdx.filter { cover[it] >= 0.4 }.mapNotNull { rmssdStrict(byEpochRr[it]) }.sorted().let { if (it.size < 3) 0.0 else it[it.size / 2] }

        val asleep = durationMin - hypnogram.count { it == Stage.AWAKE } * 5
        val performance = if (needMin > 0) (asleep * 100 / needMin).coerceIn(0, 100) else 0

        return SleepResult(
            session = session,
            durationMin = durationMin,
            needMin = needMin,
            performance = performance,
            restingHr = restingHr,
            avgHr = if (allHr.isNotEmpty()) allHr.average().toInt() else 0,
            rmssd = nightRmssd,
            sdnn = sdnn(cleanAll),
            hypnogram = hypnogram,
            hrPerMinute = hrPerMinute,
            hrvPerEpoch = epochHrv.toList(),
            hrvGood = sleepEpochHrv.size, hrvOf = asleepIdx.size,
        )
    }

    /**
     * Estimare simplificată a etapelor somnului din puls și HRV (nu e un EEG!).
     * Profund: puls scăzut, stabil, HRV ridicat. REM: puls mai mare și variabil, HRV scăzut. Veghe: puls mult peste nivelul nopții
     * ȘI mișcare. Doar pulsul nu ajunge: în prima oră de somn el încă scade, iar până în 3.32 ora aceea ieșea „treaz” deși mâna stătea nemișcată.
     */
    private fun stageEpochs(hr: DoubleArray, hrSd: DoubleArray, hrv: DoubleArray, moved: IntArray): List<Stage> {
        val n = hr.size
        val valid = hr.filter { !it.isNaN() }
        if (valid.size < 3) return List(n) { Stage.LIGHT }
        val hrMean = valid.average()
        val hrStd = sqrt(valid.sumOf { (it - hrMean) * (it - hrMean) } / valid.size).coerceAtLeast(1.0)
        val sdValid = hrSd.filter { !it.isNaN() }
        val sdMean = sdValid.average()
        val sdStd = sqrt(sdValid.sumOf { (it - sdMean) * (it - sdMean) } / sdValid.size).coerceAtLeast(0.3)
        val lnHrv = hrv.filter { it > 0 }.map { ln(it) }
        val hvMean = if (lnHrv.isNotEmpty()) lnHrv.average() else 0.0
        val hvStd = if (lnHrv.size > 2) sqrt(lnHrv.sumOf { (it - hvMean) * (it - hvMean) } / lnHrv.size).coerceAtLeast(0.05) else 1.0

        // nemișcat, dar cu pulsul atât de sus: treaz oricum
        val surelyAwake = valid.sorted()[(valid.size * 0.1).toInt()] * 1.4
        val zHrA = DoubleArray(n); val zSdA = DoubleArray(n); val zHvA = DoubleArray(n); val hasHv = BooleanArray(n)
        val raw = MutableList(n) { i ->
            if (hr[i].isNaN()) return@MutableList Stage.LIGHT
            val zHr = (hr[i] - hrMean) / hrStd
            val zSd = if (hrSd[i].isNaN()) 0.0 else (hrSd[i] - sdMean) / sdStd
            val zHv = if (hrv[i] > 0) (ln(hrv[i]) - hvMean) / hvStd else 0.0
            zHrA[i] = zHr; zSdA[i] = zSd; zHvA[i] = zHv; hasHv[i] = hrv[i] > 0
            val minutesIn = i * 5
            when {
                (zHr > 1.6 || (zHr > 1.0 && zSd > 1.2)) && (moved[i] < 0 || moved[i] >= 2 || hr[i] >= surelyAwake) -> Stage.AWAKE
                zHr < -0.4 && zSd < 0.2 && zHv > 0.2 -> Stage.DEEP
                minutesIn >= 60 && zHr > 0.3 && zHv < -0.2 && zSd > -0.2 -> Stage.REM
                else -> Stage.LIGHT
            }
        }
        // Somn profund = partea cea mai liniștită a nopții (puls jos și stabil, HRV sus), mai ales în prima jumătate.
        // Ca la trackerele comerciale, nu cerem ca intervalul să „iasă în evidență” față de o noapte deja calmă.
        val asleepN = raw.count { it != Stage.AWAKE }
        if (asleepN >= 24) {
            fun score(i: Int): Double {
                val pos = i.toDouble() / n
                val timeBonus = if (pos < 0.6) 0.6 * (1 - pos / 0.6) else -0.5 * ((pos - 0.6) / 0.4)
                return -zHrA[i] - 0.6 * zSdA[i] + (if (hasHv[i]) 0.7 * zHvA[i] else 0.0) + timeBonus
            }
            val cand = (0 until n).filter { raw[it] == Stage.LIGHT && !hr[it].isNaN() && zHrA[it] < 0.3 && it >= 2 }
            val already = raw.count { it == Stage.DEEP }
            val room = (asleepN * 0.22).toInt() - already
            if (room > 0) cand.sortedByDescending { score(it) }.take(room).filter { score(it) > 0.35 }.forEach { raw[it] = Stage.DEEP }
            // REM: puls ceva mai sus și neregulat, HRV mai jos, mai ales în a doua jumătate (după prima oră)
            fun remScore(i: Int): Double {
                val pos = i.toDouble() / n
                return zHrA[i] + 0.6 * zSdA[i] - (if (hasHv[i]) 0.7 * zHvA[i] else 0.0) + 0.6 * (pos - 0.4)
            }
            val remCand = (0 until n).filter { raw[it] == Stage.LIGHT && !hr[it].isNaN() && it * 5 >= 60 && zHrA[it] in -0.3..1.6 }
            val remRoom = (asleepN * 0.22).toInt() - raw.count { it == Stage.REM }
            if (remRoom > 0) remCand.sortedByDescending { remScore(it) }.take(remRoom).filter { remScore(it) > 0.5 }.forEach { raw[it] = Stage.REM }
        }
        // primele 10 minute: adormire
        for (i in 0 until minOf(2, n)) if (raw[i] == Stage.DEEP) raw[i] = Stage.LIGHT
        // netezire: un interval izolat ia valoarea vecinilor
        for (i in 1 until n - 1) if (raw[i - 1] == raw[i + 1] && raw[i] != raw[i - 1]) raw[i] = raw[i - 1]
        return raw
    }

    fun hrvFromRr(rr: List<RrSample>, hr: List<HrSample>, source: SessionType): HrvReading? {
        val clean = cleanRr(rr.map { it.ms })
        if (clean.size < 60) return null
        return HrvReading(rmssd(clean), percentile(hr.map { it.bpm }, 0.2), sdnn(clean), source)
    }

    /**
     * Antrenamente detectate singure din puls: reprize de cel puțin 1 minut peste 110 bpm, unite când pauza dintre
     * ele e sub 8 minute (seturile de la sală: urci peste 110, cobori la pauză, urci iar). Păstrez doar ce durează
     * minimum 10 minute în total și are cel puțin 4 minute peste 110.
     */
    fun detectWorkouts(hr: List<HrSample>): List<Pair<Long, Long>> {
        // 1) reprize peste prag (tolerez goluri de semnal sub 30 s)
        val bouts = ArrayList<LongArray>()   // [start, end, secunde peste prag]
        var st = -1L; var last = -1L; var above = 0L
        for (i in hr.indices) {
            val s = hr[i]
            if (s.bpm >= STRAIN_MIN_BPM) {
                if (st < 0 || s.ts - last > 30_000) { if (st >= 0) bouts += longArrayOf(st, last, above); st = s.ts; above = 0 }
                else above += (s.ts - last).coerceAtMost(10_000)
                last = s.ts
            }
        }
        if (st >= 0) bouts += longArrayOf(st, last, above)
        val real = bouts.filter { it[1] - it[0] >= 60_000 }
        // 2) unesc reprizele apropiate
        val merged = ArrayList<LongArray>()
        for (bt in real) {
            val m = merged.lastOrNull()
            if (m != null && bt[0] - m[1] <= 8 * 60_000L) { m[1] = bt[1]; m[2] += bt[2] } else merged += bt.copyOf()
        }
        return merged.filter { it[1] - it[0] >= 10 * 60_000L && it[2] >= 4 * 60_000L }.map { it[0] to it[1] }
    }

    /**
     * Încărcarea cardio a zilei = TRIMP Banister (minute × fracția din rezerva de puls × 0.64·e^(1.92·x)), metoda
     * publică folosită și de WHOOP/Firstbeat/TrainingPeaks ca bază. Se adună doar peste 110 bpm (regula userului) și
     * doar în reprize de cel puțin 1 minut peste 110 (vârfurile scurte sunt de obicei erori ale senzorului la mână).
     * Pauzele dintr-un antrenament intră doar la antrenamente adevărate (mediana pulsului peste 110 ≥ 130).
     * Întoarce (TRIMP, minute peste 110 socotite).
     */
    fun trimp(hr: List<HrSample>, restHr: Int, maxHr: Int): Pair<Double, Int> {
        if (maxHr <= restHr) return 0.0 to 0
        val (load, sec) = loadSeconds(hr)
        return trimpOf(load, restHr, maxHr) to (sec / 60).toInt()
    }

    /** TRIMP din secundele pe fiecare valoare a pulsului ([loadSeconds]). */
    fun trimpOf(load: Map<Int, Double>, restHr: Int, maxHr: Int): Double {
        if (maxHr <= restHr) return 0.0
        return load.entries.sumOf { (bpm, sec) ->
            val x = ((bpm - restHr).toDouble() / (maxHr - restHr)).coerceIn(0.0, 1.0)
            sec / 60.0 * x * 0.64 * exp(1.92 * x)
        }
    }

    /** Partea care nu depinde de pulsul în repaus: (secundele socotite pe fiecare bpm, secundele din reprizele peste 110). */
    fun loadSeconds(hr: List<HrSample>): Pair<Map<Int, Double>, Double> {
        if (hr.size < 2) return emptyMap<Int, Double>() to 0.0
        val workouts = detectWorkouts(hr).filter { (a, b) ->
            val hi = hr.filter { it.ts in a..b && it.bpm >= STRAIN_MIN_BPM }.map { it.bpm }.sorted()
            hi.isNotEmpty() && hi[hi.size / 2] >= 130
        }
        // reprize continue peste 110 (goluri ≤ 10 s), păstrate doar dacă țin ≥ 60 s
        val sustained = BooleanArray(hr.size)
        var i = 0
        while (i < hr.size) {
            if (hr[i].bpm < STRAIN_MIN_BPM) { i++; continue }
            var j = i
            while (j + 1 < hr.size && hr[j + 1].bpm >= STRAIN_MIN_BPM && hr[j + 1].ts - hr[j].ts <= 10_000L) j++
            if (hr[j].ts - hr[i].ts >= 60_000L) for (k in i..j) sustained[k] = true
            i = j + 1
        }
        val load = java.util.TreeMap<Int, Double>(); var sec = 0.0
        for (k in 1 until hr.size) {
            val inWorkout = workouts.any { hr[k].ts in it.first..it.second }
            if (!sustained[k] && !inWorkout) continue
            val dt = ((hr[k].ts - hr[k - 1].ts) / 1000.0).coerceAtMost(10.0)
            load[hr[k].bpm] = (load[hr[k].bpm] ?: 0.0) + dt
            if (sustained[k]) sec += dt
        }
        return load to sec
    }

    /**
     * Efortul 1–13 din TRIMP, pe scară logaritmică (ca strain-ul WHOOP: fiecare punct în plus cere tot mai multă
     * muncă). Ancore: 0 = 1; ~60 (o oră de alergare ușoară) ≈ 6; ~150 (o oră și jumătate tare) ≈ 9;
     * ~500 (concurs de ciclism de 3–4 ore, TRIMP-uri publicate pentru etape lungi 400–600) = 13. Peste, rămâne 13.
     */
    fun effort13FromTrimp(t: Double): Double =
        (1 + 12 * ln(1 + t / TRIMP_K) / ln(1 + TRIMP_TOP / TRIMP_K)).coerceIn(1.0, 13.0)

    const val TRIMP_K = 30.0
    const val TRIMP_TOP = 500.0

    /** Efortul pe scara internă 0–21 (restul aplicației afișează 1 + s/21·12, adică exact effort13FromTrimp). */
    fun strain(hr: List<HrSample>, restHr: Int, maxHr: Int): Double =
        strainOf(loadSeconds(hr).first, restHr, maxHr)

    fun strainOf(load: Map<Int, Double>, restHr: Int, maxHr: Int): Double =
        (effort13FromTrimp(trimpOf(load, restHr, maxHr)) - 1) / 12 * 21

    /** Varianta veche (fără bază personală): o păstrăm pentru zilele de dinainte de prima săptămână de date. */
    fun recovery(hrv: HrvReading, sleep: SleepResult?, baseHrv: Double?, baseRhr: Double?): Int =
        recoveryDetailed(hrv, sleep, null, null, null, null).first

    /**
     * Recuperarea (1–99), după ce spun public WHOOP și Bevel că intră în scor: HRV, pulsul în repaus, respirația,
     * temperatura pielii și somnul, fiecare comparat cu valorile TALE din ultimele 4 săptămâni (nu cu o medie a
     * populației). Abaterea se măsoară în „câte abateri standard” față de media ta (scor z), așa că o zi obișnuită
     * pentru tine dă ~50–60, iar o zi mult peste media ta urcă spre 90+.
     * Ponderi: HRV 45%, puls în repaus 20%, somn 25%, respirație 5%, temperatură 5% (lipsă = redistribuit).
     */
    fun recoveryDetailed(hrv: HrvReading, sleep: SleepResult?, base: Baseline?, resp: Double?, respBase: Double?, tempDev: Double?): Pair<Int, List<RecoveryPart>> {
        val parts = ArrayList<RecoveryPart>()
        fun z2score(z: Double) = (58 + 22 * z).coerceIn(0.0, 100.0).toInt()
        if (base != null && base.nights >= 5) {
            val zH = (ln(hrv.rmssd) - base.lnHrv) / base.lnHrvSd.coerceAtLeast(0.08)
            parts += RecoveryPart("HRV", "%.0f ms · media ta %.0f".format(hrv.rmssd, exp(base.lnHrv)), z2score(zH), 0.45)
            if (hrv.restingHr > 0) {
                val zR = (base.rhr - hrv.restingHr) / base.rhrSd.coerceAtLeast(2.0)
                parts += RecoveryPart("Puls în repaus", "%d bpm · media ta %.0f".format(hrv.restingHr, base.rhr), z2score(zR), 0.20)
            }
        } else {
            // primele zile: scară generală până se strâng 5 nopți
            val h = (ln(hrv.rmssd) - ln(15.0)) / (ln(110.0) - ln(15.0)) * 100
            parts += RecoveryPart("HRV", "%.0f ms · baza ta se formează".format(hrv.rmssd), h.coerceIn(0.0, 100.0).toInt(), 0.45)
            if (hrv.restingHr > 0) parts += RecoveryPart("Puls în repaus", "%d bpm".format(hrv.restingHr), (100 - (hrv.restingHr - 40) * 2.2).coerceIn(0.0, 100.0).toInt(), 0.20)
        }
        if (sleep != null) {
            // somnul: cât din necesar ai dormit, cu o mică corecție pentru treziri
            val sc = (sleep.performance * 0.85 + sleep.efficiency * 0.15).coerceIn(0.0, 100.0)
            parts += RecoveryPart("Somn", "${sleep.performance}% din necesar · eficiență ${sleep.efficiency}%", sc.toInt(), 0.25)
        }
        if (resp != null && respBase != null) {
            // respirația crește de obicei la răceală sau oboseală; sub +0.5/min e normal
            val d = resp - respBase
            parts += RecoveryPart("Respirație", "%.1f /min · media ta %.1f".format(resp, respBase), (100 - 40 * (d - 0.5).coerceAtLeast(0.0)).coerceIn(0.0, 100.0).toInt(), 0.05)
        }
        if (tempDev != null) {
            val a = kotlin.math.abs(tempDev)
            parts += RecoveryPart("Temperatura pielii", "%+.1f °C față de media ta".format(tempDev), (100 - 120 * (a - 0.2).coerceAtLeast(0.0)).coerceIn(0.0, 100.0).toInt(), 0.05)
        }
        val wSum = parts.sumOf { it.weight }
        val r = parts.sumOf { it.score * it.weight } / wSum
        return r.toInt().coerceIn(1, 99) to parts
    }

    /**
     * Scorul somnului (0–100), ca la Bevel/WHOOP: durata față de necesar (50%), eficiența (15%), cât din somn e
     * profund + REM față de ~40% (20%) și regularitatea orei de culcare (15%).
     */
    fun sleepScore(s: SleepResult, bedSdMin: Double?): Int {
        val restor = (s.stageMin(Stage.DEEP) + s.stageMin(Stage.REM)).toDouble() / s.asleepMin.coerceAtLeast(1)
        val restorScore = (restor / 0.40 * 100).coerceIn(0.0, 100.0)
        val consist = bedSdMin?.let { (100 - (it - 20).coerceAtLeast(0.0) * 1.2).coerceIn(0.0, 100.0) } ?: 75.0
        val effScore = ((s.efficiency - 70) / 25.0 * 100).coerceIn(0.0, 100.0)
        return (0.5 * s.performance + 0.15 * effScore + 0.2 * restorScore + 0.15 * consist).toInt().coerceIn(0, 100)
    }

    /**
     * Detectare automată a somnului din puls: caută cea mai lungă perioadă (minimum 3 ore) în care pulsul
     * stă aproape de minimul zilei și e stabil, permițând scurte treziri sau pierderi de semnal.
     * Returnează (început, sfârșit) doar dacă după perioadă urmează deja câteva minute de veghe.
     */
    /** [margin]: cât peste pulsul de repaus înseamnă „treaz” (învățat din butonul „M-am trezit”); [confirm]: câte intervale de 5 min de veghe confirmă trezirea; [after]: caută doar după ora asta (repausul se ia tot din toată fereastra). */
    fun detectSleep(hr: List<HrSample>, from: Long, to: Long, margin: Double? = null, confirm: Int = 4, after: Long = 0L): Pair<Long, Long>? {
        val epochMs = 5 * 60_000L
        val n = ((to - from) / epochMs).toInt()
        if (n < 40) return null
        val sum = DoubleArray(n); val sq = DoubleArray(n); val cnt = IntArray(n)
        for (s in hr) {
            val i = ((s.ts - from) / epochMs).toInt()
            if (i in 0 until n) { sum[i] += s.bpm.toDouble(); sq[i] += s.bpm.toDouble() * s.bpm; cnt[i]++ }
        }
        val mean = DoubleArray(n) { if (cnt[it] >= 10) sum[it] / cnt[it] else Double.NaN }
        val valid = mean.filter { !it.isNaN() }
        if (valid.size < 36) return null
        val rest = valid.sorted()[(valid.size * 0.1).toInt()]
        val limit = rest + (margin ?: maxOf(7.0, rest * 0.15))
        // 1 = somn, 0 = veghe, -1 = fără date
        val state = IntArray(n) { i ->
            if (from + i * epochMs < after) 0
            else if (mean[i].isNaN()) -1
            else {
                val sd = sqrt((sq[i] / cnt[i] - mean[i] * mean[i]).coerceAtLeast(0.0))
                if (mean[i] <= limit && sd <= 7.0) 1 else 0
            }
        }
        var best: Pair<Int, Int>? = null
        var i = 0
        while (i < n) {
            if (state[i] != 1) { i++; continue }
            val start = i
            var lastSleep = i
            var j = i + 1
            while (j < n) {
                if (state[j] == 1) lastSleep = j
                else {
                    val gap = j - lastSleep
                    val maxGap = if (state[j] == -1) 6 else 4
                    if (gap > maxGap) break
                }
                j++
            }
            if (best == null || lastSleep - start > best.second - best.first) best = start to lastSleep
            i = lastSleep + 1
        }
        val (a, b) = best ?: return null
        if ((b - a + 1) * 5 < 180) return null
        // trezire confirmată: cel puțin 4 intervale de veghe cu date după final
        val awakeAfter = (b + 1 until n).count { state[it] == 0 }
        if (awakeAfter < confirm) return null
        return (from + a * epochMs) to (from + (b + 1) * epochMs)
    }

    /**
     * Ora adormirii mai exactă. Detectarea nopții cere ca pulsul să fie deja aproape de minimul nopții, așa că
     * prinde adormirea târziu: în prima jumătate de oră de somn pulsul încă scade. Aici merg înapoi de la [start]
     * pe intervale de 5 minute cât timp pulsul e liniștit (abatere mică) și nu mai mare decât pulsul din prima
     * oră de somn + o marjă. Mă opresc la primul interval agitat sau fără date (cel mult 2,5 ore înapoi).
     */
    fun refineOnset(hr: List<HrSample>, start: Long): Long {
        val ep = 5 * 60_000L
        val first = hr.filter { it.ts >= start && it.ts < start + 3600_000L }.map { it.bpm }.sorted()
        if (first.size < 60) return start
        val med = first[first.size / 2].toDouble()
        val thr = med + maxOf(6.0, med * 0.12)
        var onset = start; var bad = 0
        for (k in 1..30) {
            val a = start - k * ep
            val w = hr.filter { it.ts >= a && it.ts < a + ep }.map { it.bpm.toDouble() }
            if (w.size < 10) break
            val m = w.average(); val sd = sqrt(w.sumOf { (it - m) * (it - m) } / w.size)
            if (m <= thr && sd <= 8.0) { onset = a; bad = 0 }
            else if (++bad > 1) break     // un singur interval mai agitat e tolerat (te întorci în pat)
        }
        return onset
    }

    /**
     * Taie de la capetele nopții timpul în care mâna se mișca des: pulsul liniștit seara, pe canapea, trece altfel drept somn
     * (31.12: „adormit” 22:13, de fapt 01:10). Cât timp în jumătatea de oră de la margine mâna s-a mișcat în cel puțin
     * [RESTLESS] minute, marginea se mută; apoi se așază pe primul minut după care e liniște. Fără date de mișcare nu schimbă nimic.
     */
    fun trimRestless(env: List<EnvMin>, start: Long, end: Long): Pair<Long, Long> {
        val m = 60_000L; val a = start / m; val n = (end / m - a).toInt()
        if (n < 180) return start to end
        val mv = BooleanArray(n); val has = BooleanArray(n)
        for (e in env) { val i = (e.minute / m - a).toInt(); if (i in 0 until n) { has[i] = true; mv[i] = e.move > Repository.MOVE_SLEEP } }
        if (has.count { it } < n * 0.6) return start to end
        /** Câte minute se taie de la un capăt; [at] numără de la capătul acela spre mijloc. */
        fun cut(at: (Int) -> Boolean): Int {
            fun moves(from: Int, len: Int) = (from until minOf(from + len, n)).count { at(it) }
            var t = 0
            while (t + 30 <= n && moves(t, 30) >= RESTLESS) t += 5
            if (t == 0) return 0
            while (t < n - 10 && moves(t, 10) > 1) t++
            while (t < n && at(t)) t++
            return t
        }
        val x = cut { mv[it] }; val y = cut { mv[n - 1 - it] }
        // rămâne prea puțin: mai bine noaptea întreagă decât una greșită altfel
        if (n - x - y < 180) return start to end
        return (if (x == 0) start else (a + x) * m) to (if (y == 0) end else (a + n - y) * m)
    }

    /**
     * Frecvența respiratorie (respirații/min) din aritmia sinusală respiratorie: pulsul crește la inspir și scade la expir.
     * Seria RR se reeșantionează la 4 Hz în ferestre de 5 minute; vârful spectrului între 6 și 30 respirații/min dă frecvența.
     */
    fun respRate(rr: List<RrSample>): Double? {
        if (rr.size < 300) return null
        val est = ArrayList<Double>()
        var i = 0
        val win = 5 * 60_000L
        while (i < rr.size) {
            val start = rr[i].ts
            var j = i
            while (j < rr.size && rr[j].ts < start + win) j++
            val clean = cleanRr(rr.subList(i, j).map { it.ms })
            if (clean.size >= 150) windowResp(clean)?.let { est += it }
            i = j
        }
        if (est.size < 3) return null
        est.sort()
        return est[est.size / 2]
    }

    private fun windowResp(rr: List<Int>): Double? {
        // timpii bătăilor (s) și valoarea RR la fiecare bătaie
        val t = DoubleArray(rr.size); var acc = 0.0
        for (k in rr.indices) { acc += rr[k] / 1000.0; t[k] = acc }
        val fs = 4.0
        val n = ((t.last() - t.first()) * fs).toInt()
        if (n < 400) return null
        val x = DoubleArray(n)
        var k = 0
        for (m in 0 until n) {
            val tm = t.first() + m / fs
            while (k + 1 < t.size - 1 && t[k + 1] < tm) k++
            val f = ((tm - t[k]) / (t[k + 1] - t[k])).coerceIn(0.0, 1.0)
            x[m] = rr[k] + (rr[k + 1] - rr[k]) * f
        }
        // eliminăm media și tendința liniară, apoi fereastră Hann
        val mx = x.average(); val mi = (n - 1) / 2.0
        var num = 0.0; var den = 0.0
        for (m in 0 until n) { num += (m - mi) * (x[m] - mx); den += (m - mi) * (m - mi) }
        val slope = num / den
        for (m in 0 until n) x[m] = (x[m] - mx - slope * (m - mi)) * (0.5 - 0.5 * Math.cos(2 * Math.PI * m / (n - 1)))
        var bestF = 0.0; var bestP = 0.0
        val powers = ArrayList<Double>()
        var f = 0.1
        while (f <= 0.5) {
            var re = 0.0; var im = 0.0
            val w = 2 * Math.PI * f / fs
            for (m in 0 until n) { re += x[m] * Math.cos(w * m); im -= x[m] * Math.sin(w * m) }
            val pw = re * re + im * im
            powers += pw
            if (pw > bestP) { bestP = pw; bestF = f }
            f += 0.005
        }
        powers.sort()
        val median = powers[powers.size / 2]
        if (bestP < median * 4) return null   // fără un vârf clar (mișcare, aritmie)
        return bestF * 60
    }
}
