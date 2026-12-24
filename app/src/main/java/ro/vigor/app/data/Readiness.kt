package ro.vigor.app.data

import kotlin.math.roundToInt

/**
 * Cât de pregătit ești pentru un antrenament, 0–100, din patru motive: HRV-ul și somnul de azi-noapte, efortul din
 * ultimele zile și somnul din ultimele 3 nopți. Ingredientele sunt cele pe care Garmin le descrie public la
 * „Training Readiness”; formula și ponderile sunt ale Vigor. Motivul fără date lipsește și nu se socotește.
 */
class Readiness(val score: Int, val reasons: List<Reason>) {
    /** [key] = placa unde se văd detaliile, [weight] = cât cântărește în scor. */
    class Reason(val key: String, val name: String, val word: String, val score: Int, val weight: Double)

    /** Efortul potrivit azi, pe scara 1–13. */
    val target: Pair<Double, Double> get() = when {
        score >= HIGH -> effort13(14.0) to effort13(18.0)
        score >= MID -> effort13(10.0) to effort13(14.0)
        score >= LOW -> effort13(5.0) to effort13(10.0)
        else -> 1.0 to effort13(5.0)
    }

    companion object {
        const val LOW = 25; const val MID = 50; const val HIGH = 75; const val PEAK = 95

        /** Trece [x] prin punctele [p] (x crescător), cu linii drepte între ele. */
        private fun curve(x: Double, vararg p: Pair<Double, Double>): Int {
            if (x <= p.first().first) return p.first().second.roundToInt()
            for (i in 1 until p.size) if (x <= p[i].first) {
                val (x0, y0) = p[i - 1]; val (x1, y1) = p[i]
                return (y0 + (y1 - y0) * (x - x0) / (x1 - x0)).roundToInt()
            }
            return p.last().second.roundToInt()
        }

        /** Null fără noaptea de azi: fără somn și HRV nota n-ar spune nimic despre azi. */
        fun of(day: DaySummary, history: List<DaySummary>, sleepScore: Int?, acute: Double?, chronic: Double?): Readiness? {
            val out = ArrayList<Reason>()
            if (sleepScore != null) out += Reason("sleep", "Somnul de azi-noapte",
                when { sleepScore >= 85 -> "foarte bun"; sleepScore >= 70 -> "bun"; sleepScore >= 50 -> "așa și așa"; else -> "slab" }, sleepScore, 0.25)
            val hrv = day.hrv?.rmssd; val base = day.baselineHrv
            if (hrv != null && base != null && base > 0) {
                val r = hrv / base
                // aceleași praguri ca în panoul HRV (±5%)
                out += Reason("hrv", "HRV", when { r > 1.05 -> "peste medie"; r >= 0.95 -> "ca de obicei"; r >= 0.8 -> "sub medie"; else -> "mult sub medie" },
                    curve(r, 0.6 to 0.0, 0.8 to 35.0, 0.95 to 70.0, 1.0 to 80.0, 1.2 to 100.0), 0.35)
            }
            if (out.isEmpty()) return null
            if (acute != null && chronic != null && chronic >= 0.5) {
                val r = acute / chronic
                // aceleași praguri ca la încărcarea cardio
                out += Reason("load", "Efortul din ultimele zile", when { r < 0.8 -> "ușor"; r <= 1.3 -> "echilibrat"; r <= 1.5 -> "în creștere"; else -> "prea mult" },
                    curve(r, 1.0 to 100.0, 1.3 to 75.0, 1.5 to 45.0, 2.0 to 0.0), 0.25)
            }
            val nights = history.takeLast(3).mapNotNull { it.sleep }
            if (nights.size >= 2) {
                val r = nights.sumOf { it.asleepMin }.toDouble() / nights.sumOf { it.needMin }.coerceAtLeast(1)
                out += Reason("sleep", "Somnul din ultimele ${nights.size} nopți", when { r >= 0.95 -> "destul"; r >= 0.8 -> "cam puțin"; else -> "prea puțin" },
                    curve(r, 0.5 to 0.0, 0.8 to 50.0, 0.95 to 80.0, 1.0 to 100.0), 0.15)
            }
            return Readiness((out.sumOf { it.score * it.weight } / out.sumOf { it.weight }).roundToInt().coerceIn(0, 100), out)
        }
    }
}
