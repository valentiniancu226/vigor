package ro.vigor.app.data

import kotlin.math.roundToInt

/** Cele două rânduri de sub om: ce e potrivit ACUM, după oră, recuperare, energie, efortul de azi și pulsul din clipa asta. */
object DayMessage {
    class In(
        val hour: Int,
        val recovery: Int?,
        val energy: Int?,
        /** efortul de azi și intervalul potrivit, pe scara 0–13 */
        val effort: Double,
        val target: Pair<Double, Double>?,
        /** pulsul de acum; null = brățara nu trimite */
        val bpm: Int? = null,
        /** mesajul arătat înainte era cel de efort (ca să nu clipească în jurul pragului) */
        val wasActive: Boolean = false,
    )
    class Out(val title: String, val line: String, val active: Boolean = false)

    fun of(x: In): Out {
        val done = x.effort.roundToInt()
        val lo = x.target?.first?.roundToInt() ?: 0; val hi = x.target?.second?.roundToInt() ?: 0
        val left = "Efort $done din $lo–$hi."
        // 110 = pragul de la care se numără efortul
        if (x.bpm != null && x.bpm >= (if (x.wasActive) 100 else 112))
            return Out("Ești în mișcare", if (x.target == null) "Efort azi: $done din 13." else if (done >= hi) "Ai trecut de efortul potrivit. Poți s-o lași mai moale." else left, true)
        if (x.hour >= 22 || x.hour < 4) return Out("E timpul de somn", when {
            x.energy != null && x.energy < 25 -> "Ești descărcat, somnul te reîncarcă."
            x.target != null && done >= lo -> "Ai avut o zi plină: efort $done din 13."
            else -> "Un somn bun ridică recuperarea de mâine."
        })
        if (x.recovery == null || x.target == null)
            return Out(if (x.hour < 11) "Bună dimineața" else if (x.hour < 18) "Bună ziua" else "Bună seara", "Recuperarea apare după o noapte cu brățara.")
        val low = x.recovery < 34
        val empty = x.energy != null && x.energy < 25
        return when {
            x.hour >= 18 -> when {
                done > hi -> Out("Azi ai tras tare", "Efort $done din 13. Acum odihnă.")
                empty -> Out("Ești descărcat", "Seară liniștită și culcă-te devreme.")
                done >= lo && !low -> Out("Ai muncit bine azi", "Efort $done din 13. Acum relaxare.")
                else -> Out("Zi ușoară azi", if (x.energy != null) "Efort $done din 13, energie ${x.energy}%." else "Efort $done din 13.")
            }
            x.hour < 11 && done < lo && !empty -> when {
                x.recovery >= 67 -> Out("Ești odihnit", "Efort potrivit azi: $lo–$hi din 13.")
                !low -> Out("Ești ca de obicei", "Efort potrivit azi: $lo–$hi din 13.")
                else -> Out("Ia-o ușor azi", "Recuperare mică. Efort cel mult $hi din 13.")
            }
            done > hi -> Out("Destul pentru azi", "Efort $done, peste cele $hi potrivite.")
            empty -> Out("Ești descărcat", "Energie ${x.energy}%. Ia o pauză.")
            low -> Out("Ia-o ușor azi", "Recuperare mică. Efort $done din cel mult $hi.")
            done >= lo -> Out("Ți-ai atins efortul", "$done din $lo–$hi. De aici e bonus.")
            x.energy != null && x.energy < 50 -> Out("Păstrează ritmul", "Energie ${x.energy}%. $left")
            else -> Out("Mai ai energie", left)
        }
    }
}
