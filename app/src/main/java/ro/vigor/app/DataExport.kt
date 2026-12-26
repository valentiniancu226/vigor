package ro.vigor.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Datele de azi ca texte (rezumat, stres cu calculul lui, puls, RR, mișcare): pentru arhiva .zip și pentru legătura cu Claude. */
object DataExport {
    val FILES = listOf("rezumat.txt", "stres.csv", "puls.csv", "rr.csv", "miscare.csv", "brut.csv")

    /** [only]: doar fișierele cerute (null = toate); [from]/[to]: intervalul pentru puls/rr/mișcare (implicit de la începutul nopții până acum). */
    fun texts(app: VigorApp, only: Set<String>? = null, from: Long? = null, to: Long? = null): LinkedHashMap<String, String> {
        val repo = app.repo
        val t = ro.vigor.app.data.Insights.today(repo)
        val d = t.day
        val now = System.currentTimeMillis()
        val a = from ?: (d.sleep?.session?.start ?: d.dayStart)
        val b = to ?: now
        val iso = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        fun ts(x: Long) = iso.format(Date(x))
        val out = LinkedHashMap<String, String>()
        fun entry(n: String, body: (StringBuilder) -> Unit) { if (only == null || n in only) { val sb = StringBuilder(); body(sb); out[n] = sb.toString() } }
        entry("rezumat.txt") { sb ->
            sb.append("Vigor ${Updater.currentName(app)}\nexport ${ts(now)} fus ${TimeZone.getDefault().id}\n")
            sb.append("ziua ${ts(d.dayStart)}\nsomn ${d.sleep?.session?.let { ts(it.start) + " - " + (it.end?.let(::ts) ?: "?") } ?: "-"}\n")
            repo.db.sessionsOverlapping(ro.vigor.app.data.SessionType.SLEEP, now - 36 * 3600_000L, now).forEach { sb.append("sesiune somn ${ts(it.start)} - ${it.end?.let(::ts) ?: "deschisa"}\n") }
            repo.db.awakeBetween(now - 36 * 3600_000L, now).forEach { sb.append("treaz ${ts(it.first)} - ${ts(it.last + 1)}\n") }
            sb.append("puls repaus ${d.hrv?.restingHr ?: repo.restHr()} · puls maxim ${repo.prefs.maxHr} · varsta ${repo.prefs.age}\n")
            sb.append("HRV noapte ${d.hrv?.rmssd} · baza HRV ${d.baselineHrv} · recuperare ${d.recovery}\n")
            sb.append("stres mediu ${t.stress} · referinta HRV zi ${t.stressRef} · zile ref ${repo.prefs.dayCalmHrv()} · puls calm ${repo.prefs.dayCalmHrr()}\n")
            sb.append("stres ultimele ferestre ${t.stressWin.takeLast(5).joinToString { ts(it.first) + "=" + it.second }}\n")
            val (tr, min110) = repo.dayTrimp(d.dayStart)
            sb.append("efort 0-21 ${d.strain} · TRIMP $tr · minute peste 110: $min110\n")
            repo.detectedWorkouts(d.dayStart).forEach { w -> sb.append("antrenament ${ts(w.start)} - ${ts(w.end)} puls mediu ${w.avgHr} max ${w.maxHr} efort ${w.strain}\n") }
        }
        entry("stres.csv") { sb ->
            val v = t.stressWin.toMap()
            sb.append("inceput,stres,rmssd_strict,hrr\n")
            t.stressRaw.forEach { (w, rm, hrr) -> sb.append("${ts(w)},${v[w] ?: ""},${rm?.let { "%.1f".format(Locale.US, it) } ?: ""},${"%.3f".format(Locale.US, hrr)}\n") }
        }
        entry("puls.csv") { sb -> sb.append("ts,bpm\n"); repo.db.hrBetween(a, b).forEach { sb.append("${it.ts},${it.bpm}\n") } }
        entry("rr.csv") { sb -> sb.append("ts,ms\n"); repo.db.rrBetween(a, b).forEach { sb.append("${it.ts},${it.ms}\n") } }
        entry("miscare.csv") { sb -> sb.append("minut,miscare,contact,n\n"); repo.db.envBetween(a, b).forEach { sb.append("${it.minute},${it.move},${it.contact},${it.n}\n") } }
        entry("brut.csv") { sb -> sb.append("secunda,octeti_de_la_72\n").append(ro.vigor.app.ble.RawLog.read(app)) }
        return out
    }
}
