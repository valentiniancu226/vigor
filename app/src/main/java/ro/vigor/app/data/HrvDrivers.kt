package ro.vigor.app.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Ce îți ridică sau îți coboară HRV-ul: compară nopțile tale între ele.
 *
 * Fiecare noapte se compară cu nopțile din jurul ei (±14 zile, același aparat), nu cu o medie veche, ca schimbările lente
 * (sezon, formă, alt ceas) să nu treacă drept obiceiuri. O legătură se arată doar dacă e clară, dacă iese la fel în prima și
 * în a doua jumătate a istoricului și dacă rămâne și când le ții pe celelalte pe loc. Sunt legături, nu dovezi.
 */
object HrvDrivers {
    enum class Factor { ONSET, DURATION, AWAKE, WEEKEND, EFFORT }

    /** [better] și [worse]: cu cât la sută e HRV-ul peste sau sub obișnuit; [highIsGood]: partea bună e valoarea mare a factorului. */
    data class Effect(val factor: Factor, val better: Double, val worse: Double, val highIsGood: Boolean, val nights: Int)

    data class Result(
        val effects: List<Effect>,          // cele clare, de la cea mai mare
        val unclear: List<Factor>,          // destule nopți, dar nicio legătură clară
        val nights: Int,
        val effortNights: Int,
        /** Ora (minute de la miezul nopții) până la care merită să adormi, dacă adormitul devreme te ajută. */
        val onsetGoal: Int?,
    )

    /** O noapte, cu valorile brute. [onset] = minute de la prânz, ca orele de după miezul nopții să fie mai mari. */
    class Night(val date: LocalDate, val hrv: Double, val onset: Double?, val asleep: Double?, val awake: Double?, val effort: Double?, val own: Boolean)

    const val MIN_NIGHTS = 30
    private const val AROUND = 14
    private const val MIN_AROUND = 10
    private const val T_MIN = 2.5

    fun nights(repo: Repository): List<Night> {
        val zone = ZoneId.systemDefault()
        fun date(ts: Long) = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        fun noon(ts: Long) = Instant.ofEpochMilli(ts).atZone(zone).let { ((it.hour * 60 + it.minute + 720) % 1440).toDouble() }
        val out = HashMap<LocalDate, Night>()
        for (d in repo.imported().values) {
            val h = d.hrv ?: continue
            val day = date(d.day)
            val before = repo.imported()[day.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()]
            out[day] = Night(day, h, d.onset?.let(::noon), d.asleep?.toDouble(), d.awake?.toDouble(), before?.strain, false)
        }
        var day = date(repo.db.firstSessionStart() ?: System.currentTimeMillis())
        val today = LocalDate.now(zone)
        while (day <= today) {
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val s = repo.daySummary(start, withBaseline = false).sleep
            if (s != null && s.session.id > 0 && s.session.end != null && s.rmssd > 0) {
                val prev = day.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                // efortul se știe doar dacă brățara a fost purtată în ziua dinainte
                val worn = repo.awakeHr(prev, start).mapTo(HashSet()) { it.ts / 60_000L }.size >= 360
                out[day] = Night(day, s.rmssd, noon(s.session.start), s.asleepMin.toDouble(), s.stageMin(Stage.AWAKE).toDouble(),
                    if (worn) repo.dayStrain(prev) else null, true)
            }
            day = day.plusDays(1)
        }
        return out.values.sortedBy { it.date }
    }

    /** O noapte față de cele din jur: HRV în procente, ceilalți factori ca diferență față de obișnuit. */
    private class Rel(val hrv: Double, val x: Map<Factor, Double>)

    fun analyze(all: List<Night>): Result {
        val by = all.associateBy { it.date }
        val rel = ArrayList<Rel>()
        for (n in all) {
            val near = (-AROUND..AROUND).filter { it != 0 }.mapNotNull { by[n.date.plusDays(it.toLong())] }.filter { it.own == n.own }
            if (near.size < MIN_AROUND) continue
            val x = HashMap<Factor, Double>()
            fun put(f: Factor, get: (Night) -> Double?) {
                val v = get(n) ?: return
                val o = near.mapNotNull(get)
                if (o.size >= MIN_AROUND) x[f] = v - median(o)
            }
            put(Factor.ONSET) { it.onset }; put(Factor.DURATION) { it.asleep }; put(Factor.AWAKE) { it.awake }; put(Factor.EFFORT) { it.effort }
            // ziua e cea în care te trezești: sâmbătă și duminică = nopțile de vineri și sâmbătă
            x[Factor.WEEKEND] = if (n.date.dayOfWeek == DayOfWeek.SATURDAY || n.date.dayOfWeek == DayOfWeek.SUNDAY) 1.0 else 0.0
            rel += Rel(100 * (n.hrv / median(near.map { it.hrv }) - 1), x)
        }

        // efortul are mult mai puține nopți, deci nu intră în comparația cu toate deodată
        val joint = listOf(Factor.ONSET, Factor.DURATION, Factor.AWAKE, Factor.WEEKEND)
        val full = rel.filter { r -> joint.all { it in r.x } }
        val adj = if (full.size >= MIN_NIGHTS) tValues(full.map { r -> DoubleArray(joint.size) { r.x[joint[it]]!! } }, full.map { it.hrv }) else null

        val effects = ArrayList<Effect>(); val unclear = ArrayList<Factor>()
        for (f in Factor.values()) {
            val r = rel.filter { f in it.x }
            if (r.size < MIN_NIGHTS) continue
            val c = compare(r, f) ?: continue
            val a = compare(r.subList(0, r.size / 2), f); val b = compare(r.subList(r.size / 2, r.size), f)
            val steady = a != null && b != null && a.diff * c.diff > 0 && b.diff * c.diff > 0
            val alone = f !in joint || (adj != null && abs(adj[joint.indexOf(f)]) >= T_MIN && adj[joint.indexOf(f)] * c.diff > 0)
            if (abs(c.t) >= T_MIN && steady && alone) {
                val up = c.diff > 0
                effects += Effect(f, if (up) c.high else c.low, if (up) c.low else c.high, up, r.size)
            } else unclear += f
        }
        effects.sortByDescending { it.better - it.worse }

        val goal = effects.find { it.factor == Factor.ONSET && !it.highIsGood }?.let {
            val shift = rel.mapNotNull { r -> r.x[Factor.ONSET] }.sorted().let { s -> s[s.size / 3 - 1] }
            // obișnuitul de acum: ultimele 14 nopți
            val usual = all.takeLast(14).mapNotNull { n -> n.onset }
            if (usual.size < 7) null else (Math.floor((median(usual) + shift) / 5).toInt() * 5 + 720).mod(1440)
        }
        return Result(effects, unclear, rel.size, all.count { it.effort != null }, goal)
    }

    private class Cmp(val low: Double, val high: Double, val t: Double) { val diff get() = high - low }

    /** Treimea cu valorile cele mai mici față de cea cu valorile cele mai mari (la weekend: da sau nu). */
    private fun compare(r: List<Rel>, f: Factor): Cmp? {
        val lo: List<Double>; val hi: List<Double>
        if (f == Factor.WEEKEND) { lo = r.filter { it.x[f] == 0.0 }.map { it.hrv }; hi = r.filter { it.x[f] == 1.0 }.map { it.hrv } }
        else { val s = r.sortedBy { it.x[f]!! }; val k = s.size / 3; lo = s.take(k).map { it.hrv }; hi = s.takeLast(k).map { it.hrv } }
        if (lo.size < 5 || hi.size < 5) return null
        val se = sqrt(variance(lo) / lo.size + variance(hi) / hi.size)
        return if (se <= 0) null else Cmp(lo.average(), hi.average(), (hi.average() - lo.average()) / se)
    }

    /** Regresie liniară cu toți factorii deodată: raportul t al fiecăruia, cu ceilalți ținuți pe loc. Null dacă nu se poate calcula. */
    private fun tValues(x: List<DoubleArray>, y: List<Double>): DoubleArray? {
        val k = x[0].size + 1
        fun at(r: DoubleArray, i: Int) = if (i == 0) 1.0 else r[i - 1]
        // [XᵀX | Xᵀy | I], redus Gauss–Jordan
        val a = Array(k) { i -> DoubleArray(2 * k + 1).also { row ->
            for (n in x.indices) { for (j in 0 until k) row[j] += at(x[n], i) * at(x[n], j); row[k] += at(x[n], i) * y[n] }
            row[k + 1 + i] = 1.0
        } }
        for (i in 0 until k) {
            val p = (i until k).maxByOrNull { abs(a[it][i]) }!!
            if (abs(a[p][i]) < 1e-9) return null
            val tmp = a[i]; a[i] = a[p]; a[p] = tmp
            val q = a[i][i]; for (c in a[i].indices) a[i][c] /= q
            for (j in 0 until k) if (j != i) { val m = a[j][i]; if (m != 0.0) for (c in a[j].indices) a[j][c] -= m * a[i][c] }
        }
        val sse = x.indices.sumOf { n -> val e = y[n] - (0 until k).sumOf { a[it][k] * at(x[n], it) }; e * e }
        val s2 = sse / (x.size - k)
        return DoubleArray(k - 1) { a[it + 1][k] / sqrt(s2 * a[it + 1][k + 2 + it]) }
    }

    private fun median(v: List<Double>): Double { val s = v.sorted(); val m = s.size / 2; return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2 }
    private fun variance(v: List<Double>): Double { val m = v.average(); return v.sumOf { (it - m) * (it - m) } / (v.size - 1) }
}
