package ro.vigor.app.data

import kotlin.math.roundToInt

/** O secundă dintr-o măsurare de oxigen a brățării: procentul calculat chiar de ea (sau un cod de stare, sub 70 ori peste 100). */
data class Spo2Sample(val ts: Long, val pct: Int)

/** Oxigenul unei nopți: [points] = câte o valoare de fiecare măsurare a brățării, [windows] din [total] măsurări reușite. */
data class Spo2Night(val points: List<Pair<Long, Double>>, val total: Int) : java.io.Serializable {
    val windows get() = points.size
    val pct: Int? get() = if (windows >= Spo2.MIN_WINDOWS) Spo2.median(points.map { it.second }).roundToInt() else null
    val min: Int? get() = points.minOfOrNull { it.second }?.roundToInt()
    val max: Int? get() = points.maxOfOrNull { it.second }?.roundToInt()
}

/**
 * Oxigenul din sânge, măsurat de WHOOP 4.0 doar în somn: cam la 19 minute pornește o fereastră de vreo 30 de secunde.
 * În istoricul v24, fereastra se vede la octetul 82 (= [WINDOW]), iar procentul stă la 86. Verificat pe datele din 24/25 decembrie:
 * 26 de ferestre, octetul 86 e zero în afara lor. Nu a fost comparat cu un pulsoximetru.
 */
object Spo2 {
    const val WINDOW = 82
    const val MIN_WINDOWS = 3
    private const val MIN_SAMPLES = 10
    /** Prima secundă repetă ultima valoare din fereastra trecută, iar următoarele sunt coduri de pornire. */
    private const val SKIP = 5
    private val VALID = 70..100

    /** Procentul din octeții unei înregistrări, numărați de la 72 încolo (ca în RawLog); null în afara ferestrelor. */
    fun fromTail(tail: ByteArray): Int? =
        if (tail.size > 14 && (tail[10].toInt() and 0xFF) == WINDOW) tail[14].toInt() and 0xFF else null

    /** [samples] în ordinea timpului. Null = brățara n-a pornit nicio măsurare. */
    fun night(samples: List<Spo2Sample>): Spo2Night? {
        val windows = ArrayList<ArrayList<Spo2Sample>>()
        for (s in samples) {
            if (windows.isEmpty() || s.ts - windows.last().last().ts > 60_000) windows.add(ArrayList())
            windows.last().add(s)
        }
        if (windows.isEmpty()) return null
        val points = windows.mapNotNull { w ->
            val good = w.filter { it.ts >= w[0].ts + SKIP * 1000 && it.pct in VALID }.map { it.pct.toDouble() }
            if (good.size >= MIN_SAMPLES) w[0].ts to median(good) else null
        }
        return Spo2Night(points, windows.size)
    }

    fun median(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
