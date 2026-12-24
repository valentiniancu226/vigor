package ro.vigor.app.data

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** O secundă din memoria brățării: lumina roșie și infraroșie întoarsă din piele (ADC brut). */
data class Spo2Sample(val ts: Long, val red: Int, val ir: Int)

/**
 * SpO2-ul unei nopți.
 * [raw] = rezultatul formulei, chiar dacă nu e credibil; [pct] = același rezultat, doar dacă e în [Spo2.CREDIBLE].
 * [points] = mediane pe 10 minute, pentru grafic. [windows] = minute bune din [total] minute cu semnal.
 */
data class Spo2Night(val raw: Double?, val points: List<Pair<Long, Double>>, val windows: Int, val total: Int) {
    val pct: Int? get() = raw?.takeIf { it in Spo2.CREDIBLE }?.roundToInt()
}

/**
 * Oxigenul din sânge, estimat din semnalele brute ale WHOOP 4.0. Brățara nu trimite un procent.
 * Metoda pulsoximetrelor: R = (AC/DC roșu) / (AC/DC infraroșu), SpO2 = 110 - 25·R (constantele generale din
 * literatură, NU calibrate pe acest senzor). La o valoare pe secundă, AC = împrăștierea semnalului într-un minut.
 */
object Spo2 {
    private const val A = 110.0
    private const val B = 25.0
    /** Sub 90 sau peste 100, un senzor necalibrat greșește mult mai probabil decât corpul: nu afișăm un număr. */
    val CREDIBLE = 90.0..100.0
    private const val MIN_SAMPLES = 40
    const val MIN_WINDOWS = 20
    /** Împrăștierea pe care o produce singură rotunjirea la numere întregi */
    private const val QUANT_VAR = 1.0 / 12
    private const val MIN_CORR = 0.6

    /** R pentru un minut, sau null dacă semnalul e slab, mișcat sau cele două culori nu variază împreună. */
    fun ratio(w: List<Spo2Sample>): Double? {
        if (w.size < MIN_SAMPLES) return null
        val dcR = w.sumOf { it.red.toDouble() } / w.size
        val dcI = w.sumOf { it.ir.toDouble() } / w.size
        val red = detrend(w) { it.red }
        val ir = detrend(w) { it.ir }
        val vr = red.sumOf { it * it } / w.size
        val vi = ir.sumOf { it * it } / w.size
        // variația trebuie să fie clar peste rotunjire, altfel R tinde fals spre 1 (adică 85%)
        if (vr < 4 * QUANT_VAR || vi < 4 * QUANT_VAR) return null
        val corr = red.indices.sumOf { red[it] * ir[it] } / w.size / sqrt(vr * vi)
        if (corr < MIN_CORR) return null
        val acR = sqrt(vr - QUANT_VAR) / dcR
        val acI = sqrt(vi - QUANT_VAR) / dcI
        if (acR > 0.1 || acI > 0.1) return null   // peste 10% = mișcare, nu puls
        return acR / acI
    }

    private fun detrend(w: List<Spo2Sample>, f: (Spo2Sample) -> Int): DoubleArray {
        val t0 = w[0].ts
        val xs = DoubleArray(w.size) { (w[it].ts - t0) / 1000.0 }
        val ys = DoubleArray(w.size) { f(w[it]).toDouble() }
        val mx = xs.average(); val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        val k = if (sxx > 0) xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx else 0.0
        return DoubleArray(w.size) { ys[it] - my - k * (xs[it] - mx) }
    }

    /** [moving] = minutele (începutul lor, ms) în care te-ai mișcat; se sar. Null = brățara n-a trimis semnal. */
    fun night(samples: List<Spo2Sample>, moving: Set<Long>): Spo2Night? {
        val minutes = samples.filter { it.red > 0 && it.ir > 0 }.groupBy { it.ts / 60_000 * 60_000 }
        if (minutes.isEmpty()) return null
        val good = minutes.filterKeys { it !in moving }
            .mapNotNull { (m, w) -> ratio(w.sortedBy { it.ts })?.let { m to A - B * it } }
        val points = good.groupBy { it.first / 600_000 * 600_000 }.filterValues { it.size >= 3 }
            .map { (k, v) -> k to median(v.map { it.second }) }.sortedBy { it.first }
        val raw = if (good.size >= MIN_WINDOWS) median(good.map { it.second }) else null
        return Spo2Night(raw, points, good.size, minutes.size)
    }

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
