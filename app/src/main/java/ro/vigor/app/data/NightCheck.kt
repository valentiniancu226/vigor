package ro.vigor.app.data

import kotlin.math.abs
import kotlin.math.ln

/** Verificarea de dimineață: datele nopții sunt destul de bune ca cifrele să fie crezute? O dată pe zi, singură. */
object NightCheck {
    enum class Problem(val text: String) {
        MISSING("noaptea lipsește"), PULSE("puls lipsă în somn"), SIGNAL("semnal slab, bătăi pierdute"), ODD("HRV neobișnuit, de verificat")
    }

    /** Cât să fi trecut de la trezire ca datele din brățară să fi ajuns și orele să se fi așezat. */
    private const val SETTLE = 60 * 60_000L

    /** null = încă e prea devreme de spus; listă goală = totul e în regulă. */
    fun of(d: DaySummary, now: Long): List<Problem>? {
        val s = d.sleep?.takeIf { it.session.id > 0 }
        val end = s?.session?.end
        if (s == null || end == null) return if (now - d.dayStart >= 12 * 3600_000L) listOf(Problem.MISSING) else null
        if (now - end < SETTLE) return null
        val out = ArrayList<Problem>()
        if (s.hrPerMinute.isEmpty() || s.hrPerMinute.count { it == 0 } > s.hrPerMinute.size * 0.25) out += Problem.PULSE
        if (s.weak) out += Problem.SIGNAL
        val b = d.baselineHrv
        // o noapte foarte bună sau foarte proastă poate fi reală: se verifică, nu se ascunde
        if (!s.weak && b != null && b > 0 && s.rmssd > 0 && abs(ln(s.rmssd / b)) > ln(1.6)) out += Problem.ODD
        return out
    }
}
