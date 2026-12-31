package ro.vigor.app.data

import kotlin.math.abs
import kotlin.math.roundToInt

/** „De ce?”: din ce vine cifra fiecărui parametru, pe scurt, doar din ce s-a măsurat. Rânduri puține, cele mai importante întâi. */
object Why {
    /** [good]: true = ajută, false = trage în jos, null = doar informație. */
    class Line(val text: String, val good: Boolean? = null)
    /** [maybe]: rândurile sunt cauze posibile (s-au potrivit în timp), nu părți din calcul. */
    class Out(val lines: List<Line>, val maybe: Boolean = false)

    private const val MAX = 3
    /** Rândul pentru o noapte în care brățara a pierdut multe bătăi. */
    fun weak(d: DaySummary) = if (d.hrv == null) "Brățara a pierdut prea multe bătăi noaptea." else "Semnal slab noaptea, cifra e orientativă."
    /** Sub o abatere mai mică de atât (minute) ora de culcare e cea obișnuită. */
    private const val BED_SHIFT = 45

    /**
     * @param t ziua arătată (azi sau una aleasă), [hist] = zilele de până azi
     * @param noEffect factorii care, din nopțile tale, nu au legătură clară cu HRV-ul
     */
    fun of(key: String, t: Today, hist: List<DaySummary>, maxHr: Int, noEffect: Collection<HrvDrivers.Factor> = emptyList()): Out {
        val d = t.day; val hrv = d.hrv
        val out = when (key) {
            "recovery" -> Out(recovery(d))
            "hrv" -> {
                val b = d.baselineHrv
                if (hrv == null || b == null) Out(emptyList()) else change(hrv.rmssd / b - 1, 0.05, night(t, hist, hrv.rmssd > b, noEffect))
            }
            "rhr" -> {
                val v = hrv?.restingHr?.takeIf { it > 0 }; val b = d.baselineRhr
                // la puls invers: mai mare e mai rău
                if (v == null || b == null) Out(emptyList()) else change((b - v).roundToInt().toDouble(), 1.5, night(t, hist, v < b, emptyList()))
            }
            "sleep" -> Out(sleep(t, hist))
            "resp" -> {
                val r = t.resp; val b = t.respBase
                Out(if (r == null || b == null) emptyList() else if (r > b + 1.5) listOf(Line("Cu %.1f peste medie. Poate fi oboseală sau răceală.".format(r - b), false))
                else listOf(Line("E aproape de media ta de %.1f.".format(b), true)))
            }
            "spo2" -> Out(t.spo2?.pct?.let { p -> listOfNotNull(
                if (p >= 95) Line("De la 95% în sus e normal.", true) else Line("Sub 95%. Brățara poate greși dacă stă slab pe mână.", false),
                t.spo2.min?.takeIf { it < 95 }?.let { Line("Cea mai mică măsurare a nopții: $it%.") }) } ?: emptyList())
            "load" -> Out(load(t, hist))
            // citirea senzorului nu e încă sigură, deci nu dau cauze
            "temp" -> Out(if (d.tempDev == null) emptyList() else listOf(Line("Citirea e încă nesigură, nu te baza pe ea.")))
            "active" -> Out(if (t.activeMin == null) emptyList() else listOfNotNull(hrv?.restingHr?.takeIf { it in 30..100 }?.let {
                Line("Se numără de la 3 minute la rând cu puls peste ${(it + 0.4 * (maxHr - it)).roundToInt()}.") },
                d.maxHr?.let { Line("Pulsul cel mai mare din zi: $it.") }))
            "age" -> Out(t.bodyAge?.let { b -> listOfNotNull(
                b.factors.minByOrNull { it.years }?.takeIf { it.years < -0.05 }?.let { Line("Ajută cel mai mult: ${low(it.name)} (−%.1f ani).".format(-it.years), true) },
                b.factors.maxByOrNull { it.years }?.takeIf { it.years > 0.05 }?.let { Line("Strică cel mai mult: ${low(it.name)} (+%.1f ani).".format(it.years), false) }) } ?: emptyList())
            "effort" -> Out(listOfNotNull(
                d.maxHr?.let { if (it <= Metrics.STRAIN_MIN_BPM) Line("Pulsul n-a trecut de ${Metrics.STRAIN_MIN_BPM}, de acolo se adună. Maxim: $it.") else Line("Se adună peste ${Metrics.STRAIN_MIN_BPM} bpm. Pulsul maxim: $it.") },
                effortTarget13(d.recovery)?.let { Line("Ținta %.0f–%.0f vine din recuperarea de ${d.recovery}%%.".format(it.first, it.second)) }))
            "pulse" -> Out(listOfNotNull(
                hrv?.restingHr?.takeIf { it > 0 }?.let { Line("Repausul de $it e din somn. Treaz e firesc mai mare.") },
                Line("Peste ${Metrics.STRAIN_MIN_BPM} bpm începe să se adune efortul.")))
            else -> Out(energy(t))
        }
        if ((key == "hrv" || key == "recovery") && d.sleep?.weak == true)
            return Out((listOf(Line(weak(d), false)) + out.lines).take(MAX), out.maybe)
        return Out(out.lines.take(MAX), out.maybe)
    }

    /** [x] = abaterea față de medie, pozitiv = mai bine; sub [min] e o noapte obișnuită. */
    private fun change(x: Double, min: Double, causes: List<Line>): Out = when {
        abs(x) < min -> Out(listOf(Line("E aproape de media ta, nimic ieșit din comun.")))
        causes.isEmpty() -> Out(listOf(Line("Nu văd o cauză clară în somn sau în efortul de ieri.")))
        else -> Out(causes, true)
    }

    private fun recovery(d: DaySummary): List<Line> {
        if (d.recovery == null || d.recoveryParts.isEmpty()) return emptyList()
        // 58 = scorul unei nopți obișnuite; cât mută fiecare parte nota finală
        val parts = d.recoveryParts.filter { it.name != "Temperatura pielii" }.sortedByDescending { it.weight * abs(it.score - 58) }
        fun say(p: RecoveryPart) = "${p.name}: ${p.detail.replace(" · ", ", ")}."
        val down = parts.filter { it.score < 50 }.map { Line(say(it), false) }
        // partea mică (respirația) nu merită un rând când e doar în regulă
        val up = parts.filter { it.score > (if (it.name == "Somn") 84 else 66) && it.weight >= 0.2 }.map { Line(say(it), true) }
        val r = if (d.recovery < 67) down + up else up + down
        return r.ifEmpty { listOf(Line("Toate sunt aproape de media ta.")) }
    }

    private class Bed(val shift: Int)
    /** Cu câte minute mai târziu (+) sau mai devreme (−) ai adormit față de mediana nopților dinainte. */
    private fun bed(t: Today, hist: List<DaySummary>): Bed? {
        fun min(ts: Long) = java.util.Calendar.getInstance().run { timeInMillis = ts; (get(java.util.Calendar.HOUR_OF_DAY) * 60 + get(java.util.Calendar.MINUTE) + 720) % 1440 }
        val s = t.day.sleep?.session?.start ?: return null
        val before = hist.filter { it.dayStart < t.day.dayStart }.mapNotNull { it.sleep?.session?.start }.map(::min).sorted()
        return if (before.size < 5) null else Bed(min(s) - before[before.size / 2])
    }
    private fun bedLine(t: Today, hist: List<DaySummary>, good: Boolean): Line? = bed(t, hist)?.shift?.let {
        if (!good && it >= BED_SHIFT) Line("Ai adormit cu ${hm(it)} mai târziu ca de obicei.", false)
        else if (good && it <= -BED_SHIFT) Line("Ai adormit cu ${hm(-it)} mai devreme ca de obicei.", true) else null
    }

    /** Ce din noaptea și ziua dinainte s-a abătut în aceeași direcție. */
    private fun night(t: Today, hist: List<DaySummary>, good: Boolean, noEffect: Collection<HrvDrivers.Factor>): List<Line> {
        val s = t.day.sleep; val out = ArrayList<Line>()
        if (HrvDrivers.Factor.ONSET !in noEffect) bedLine(t, hist, good)?.let { out += it }
        val worn = hist.filter { it.dayStart < t.day.dayStart && (it.importedStrain || it.wornMin >= Insights.LOAD_MIN_WORN) }
        val y = worn.lastOrNull()?.takeIf { t.day.dayStart - it.dayStart < 36 * 3_600_000L }
        if (y != null && worn.size >= 5 && HrvDrivers.Factor.EFFORT !in noEffect) {
            val e = effort13(y.strain); val usual = worn.dropLast(1).map { effort13(it.strain) }.average()
            if (!good && e >= usual + 2) out += Line("Ieri ai tras mai tare: efort %.0f, de obicei %.0f.".format(e, usual), false)
            if (good && e <= usual - 2) out += Line("Ieri a fost mai ușor: efort %.0f, de obicei %.0f.".format(e, usual), true)
        }
        if (s != null) {
            val awake = s.stageMin(Stage.AWAKE)
            if (!good && awake >= 45 && HrvDrivers.Factor.AWAKE !in noEffect) out += Line("Ai stat treaz ${hm(awake)} în timpul nopții.", false)
            if (HrvDrivers.Factor.DURATION !in noEffect) {
                val miss = s.needMin - s.asleepMin
                if (!good && miss > 30) out += Line("Ai dormit ${hm(s.asleepMin)} din ${hm(s.needMin)}.", false)
                if (good && miss <= 0) out += Line("Ai dormit cât ai nevoie: ${hm(s.asleepMin)}.", true)
            }
        }
        if (!good && t.resp != null && t.respBase != null && t.resp > t.respBase + 1.5) out += Line("Ai respirat mai repede: %.1f, media ta %.1f.".format(t.resp, t.respBase), false)
        return out
    }

    private fun sleep(t: Today, hist: List<DaySummary>): List<Line> {
        val s = t.day.sleep ?: return emptyList()
        val awake = s.stageMin(Stage.AWAKE); val miss = s.needMin - s.asleepMin
        return listOfNotNull(
            if (miss > 30) Line("Ai dormit ${hm(s.asleepMin)} din ${hm(s.needMin)}.", false) else Line("Ai dormit destul: ${hm(s.asleepMin)}.", true),
            bedLine(t, hist, false) ?: bedLine(t, hist, true),
            if (awake >= 45) Line("Ai stat treaz ${hm(awake)} în timpul nopții.", false)
            else if (s.efficiency >= 90) Line("Ai dormit aproape tot timpul cât ai stat în pat: ${s.efficiency}%.", true) else null)
    }

    private fun load(t: Today, hist: List<DaySummary>): List<Line> {
        val a = t.loadAcute ?: return emptyList(); val c = t.loadChronic
        val hard = hist.filter { it.dayStart < t.day.dayStart && it.dayStart >= t.day.dayStart - 7 * Repository.DAY - 3_600_000L }.maxByOrNull { it.strain }
        val f = java.text.SimpleDateFormat("EEEE", java.util.Locale("ro"))
        return listOfNotNull(
            c?.let { Line("Ultimele 7 zile: %.1f. Ultimele 28: %.1f.".format(effort13(a), effort13(it))) },
            hard?.let { Line("Ziua cea mai grea: ${f.format(java.util.Date(it.dayStart))}, efort %.0f din 13.".format(effort13(it.strain))) })
    }

    private fun energy(t: Today): List<Line> {
        val a = t.energyStart ?: return emptyList(); val n = t.energyNow ?: return emptyList()
        val wake = t.day.sleep?.session?.end
        return listOfNotNull(
            if (t.day.recovery != null) Line("Ai pornit de la $a%, cât recuperarea din ziua asta.") else Line("Ai pornit de la $a%."),
            wake?.let { (((t.energySeries.lastOrNull()?.first ?: it) - it) / 60_000L).toInt() }?.takeIf { it > 0 && a > n }?.let { Line("S-au dus ${a - n}% în ${hm(it)} de la trezire.") },
            if (effort13(t.day.strain) >= 4) Line("Efortul zilei a consumat o parte: %.0f din 13.".format(effort13(t.day.strain)), false) else null)
    }

    private fun low(name: String) = name.substringBefore(" (").let { s -> if (s.length > 1 && s[1].isUpperCase()) s else s.replaceFirstChar { it.lowercase() } }
    private fun hm(min: Int) = "%d:%02d".format(min / 60, min % 60)
}
