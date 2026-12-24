package ro.vigor.app.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import ro.vigor.app.VigorApp
import ro.vigor.app.data.DaySummary
import ro.vigor.app.data.Repository
import ro.vigor.app.data.SleepResult
import ro.vigor.app.data.Stage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

val RO = Locale("ro", "RO")

fun hm(min: Int): String = "%d:%02d".format(min / 60, min % 60)
fun dayLabel(ts: Long): String = SimpleDateFormat("EEE", RO).format(Date(ts)).take(2).replaceFirstChar { it.uppercase() }
fun dateLong(ts: Long): String = SimpleDateFormat("EEEE, d MMMM", RO).format(Date(ts)).replaceFirstChar { it.uppercase() }
fun clock(ts: Long): String = SimpleDateFormat("HH:mm", RO).format(Date(ts))

/** Un ecran = o coloană care se poate derula + o metodă de reîncărcare a datelor. */
/** Pagină care derulează doar dacă n-are loc: [fit] primește înălțimea ecranului și poate micșora ceva; true = s-a schimbat. */
class FitScroll(ctx: Context) : ScrollView(ctx) {
    var fit: ((Int) -> Boolean)? = null
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        if (fit?.invoke(measuredHeight) == true) super.onMeasure(w, h)
    }
}

abstract class Screen(val ctx: Context) {
    val app = VigorApp.instance
    val col: LinearLayout = ctx.vbox().apply { setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(40)) }
    val scroll = FitScroll(ctx).apply { isFillViewport = true; addView(col) }
    open val root: View = scroll
    private val unsub = ArrayList<() -> Unit>()

    fun watch(u: () -> Unit) { unsub += u }
    open fun onShow() {}
    open fun onHide() {}
    /** true = ecranul a folosit butonul Înapoi */
    open fun onBack() = false
    fun dispose() { unsub.forEach { it() } }

    fun header(title: String, subtitle: String? = null): LinearLayout = ctx.vbox {
        if (subtitle != null) addView(ctx.label(subtitle, 13f, C.sub, BOLD))
        addView(ctx.label(title, 28f, C.text, BLACK))
    }

    fun gap(h: Int = 12) = col.add(ctx.space(h), h = ctx.dp(h))
}

// =====================================================================
// HRV
// =====================================================================
class HrvScreen(ctx: Context) : Screen(ctx) {
    private val ring = RingView(ctx).apply { valueSp = 40f; strokeDp = 12f; unit = "ms" }
    private val source = ctx.label("", 13f, C.sub).apply { gravity = Gravity.CENTER }
    private val baseRow = ctx.hbox()
    private val live = ctx.label("–", 30f, C.hrv, BLACK)
    private val liveSub = ctx.label("", 12f, C.sub)
    private val measureBox = ctx.vbox()
    private val chart = LineChartView(ctx).apply { color = C.hrv; dots = true }
    private val rhrChart = LineChartView(ctx).apply { color = C.heart; dots = true }
    private val sdnnLabel = ctx.label("", 13f, C.sub)
    private var tick: Runnable? = null
    private var days = 30

    init {
        col.addView(header("HRV", "VARIABILITATEA RITMULUI CARDIAC"))
        gap(14)
        col.add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
            add(ring, dp(190), dp(190))
            add(source, top = 8)
        })
        gap(14)
        col.add(ctx.card("Comparat cu baza ta (14 zile)") { addView(baseRow); add(sdnnLabel, top = 10) })
        gap()
        col.add(ctx.card("HRV acum (ultimul minut)") {
            addView(ctx.hbox(Gravity.BOTTOM) { addView(live); addView(ctx.label(" ms RMSSD", 13f, C.sub).apply { setPadding(0, 0, 0, dp(5)) }) })
            addView(liveSub)
        })
        gap()
        col.add(ctx.card("Măsurare HRV de dimineață") {
            addView(ctx.label("Întins, nemișcat, respirând normal, imediat după trezire. Durează 3 minute. Folosită pentru recuperare când nu ai somnul înregistrat.", 13f, C.sub))
            add(measureBox, top = 12)
        })
        gap()
        col.add(ctx.segmented(RANGES.map { it.first }, 1, C.hrv) { i -> days = RANGES[i].second; load() })
        gap(10)
        col.add(ctx.card("HRV · atinge graficul pentru detalii") { add(chart, h = dp(160)) })
        gap()
        col.add(ctx.card("Puls în repaus") { add(rhrChart, h = dp(140)) })
        gap()
        col.add(ctx.card("Ce înseamnă") {
            addView(ctx.label(
                "HRV (RMSSD) măsoară cât de mult variază timpul dintre bătăile inimii. O valoare mai mare decât baza ta înseamnă de obicei că sistemul nervos e odihnit. O scădere bruscă poate însemna oboseală, stres, alcool, boală sau somn insuficient. Contează tendința față de propria ta bază, nu comparația cu alții.",
                13f, C.sub))
        })

        watch(app.hr.live.observe { l ->
            live.text = if (l.rmssd60s > 0) l.rmssd60s.roundToInt().toString() else "–"
            liveSub.text = when {
                app.hr.state.value != ro.vigor.app.ble.ConnState.CONNECTED -> "Conectează brățara din Setări."
                !l.hasRr -> "Aștept intervale RR de la brățară…"
                else -> "Puls ${l.bpm} bpm. Valoarea e stabilă doar când stai nemișcat."
            }
        })
        watch(app.openMeasurement.observe { renderMeasure() })
        watch(app.dataVersion.observe { load() })
    }

    private fun renderMeasure() {
        measureBox.removeAllViews()
        tick?.let { root.removeCallbacks(it) }
        val m = app.openMeasurement.value
        if (m == null) {
            measureBox.add(ctx.button("Pornește măsurarea", C.hrv) {
                if (app.hr.state.value == ro.vigor.app.ble.ConnState.CONNECTED) app.startMeasurement()
                else android.widget.Toast.makeText(ctx, "Conectează mai întâi brățara", android.widget.Toast.LENGTH_SHORT).show()
            })
        } else {
            val bar = ProgressBarView(ctx).apply { color = C.hrv }
            val t = ctx.label("", 15f, C.text, BOLD)
            measureBox.add(t); measureBox.add(bar, h = ctx.dp(8), top = 8)
            measureBox.add(ctx.button("Anulează", C.sub, filled = false) { app.cancelMeasurement() }, top = 12)
            val r = object : Runnable {
                override fun run() {
                    val el = System.currentTimeMillis() - m.second
                    val left = ((VigorApp.MEASURE_MS - el) / 1000).coerceAtLeast(0)
                    t.text = "Stai liniștit… %d:%02d rămase".format(left / 60, left % 60)
                    bar.fraction = el.toFloat() / VigorApp.MEASURE_MS
                    root.postDelayed(this, 1000)
                }
            }
            tick = r; r.run()
        }
    }

    override fun onShow() { ring.replay(); load() }
    override fun onHide() { tick?.let { root.removeCallbacks(it) } }

    private fun load() {
        val n = days
        app.bg({ app.repo.history(n) }) { h -> render(h) }
    }

    private fun render(h: List<DaySummary>) {
        val last = h.lastOrNull { it.hrv != null }
        val today = h.last()
        val hrv = last?.hrv
        ring.value = hrv?.rmssd?.roundToInt()?.toString() ?: "–"
        ring.color = C.recovery(last?.recovery)
        val base = last?.baselineHrv
        ring.fraction = if (hrv != null) (hrv.rmssd / ((base ?: hrv.rmssd) * 1.5)).toFloat() else 0f
        source.text = when {
            hrv == null -> "Nicio măsurare încă"
            last !== today -> "Ultima valoare: ${dateLong(last.dayStart)}"
            hrv.source == ro.vigor.app.data.SessionType.SLEEP -> "Media nopții trecute"
            else -> "Măsurarea de dimineață"
        }
        baseRow.removeAllViews()
        val delta = if (hrv != null && base != null) ((hrv.rmssd / base - 1) * 100).roundToInt() else null
        baseRow.add(ctx.stat(base?.roundToInt()?.toString() ?: "–", "ms", "Baza HRV"), 0, weight = 1f)
        baseRow.add(ctx.stat(delta?.let { (if (it >= 0) "+" else "") + it } ?: "–", "%", "Diferență",
            if (delta == null) C.text else if (delta >= -5) C.green else if (delta >= -20) C.yellow else C.red), 0, weight = 1f)
        baseRow.add(ctx.stat(last?.baselineRhr?.roundToInt()?.toString() ?: "–", "bpm", "Puls repaus bază"), 0, weight = 1f)
        sdnnLabel.text = if (hrv != null) "SDNN: ${hrv.sdnn.roundToInt()} ms · Puls în repaus: ${hrv.restingHr} bpm" +
            (if (base == null) "\nBaza se formează după minimum 3 nopți măsurate." else "") else "Baza se formează după minimum 3 nopți măsurate."

        chart.dots = h.size <= 31
        rhrChart.dots = chart.dots
        chart.values = h.map { it.hrv?.rmssd?.toFloat() }
        chart.baseline = base?.toFloat()
        chart.labels = sparseLabels(h.map { it.dayStart })
        chart.scrub.tip = { i -> h.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.hrv?.let { "HRV ${it.rmssd.roundToInt()} ms" } ?: "fără măsurare") } }
        rhrChart.values = h.map { it.hrv?.restingHr?.toFloat() }
        rhrChart.labels = chart.labels
        rhrChart.scrub.tip = { i -> h.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.hrv?.let { "Repaus ${it.restingHr} bpm" } ?: "fără măsurare") } }
    }
}

// =====================================================================
// SOMN
// =====================================================================
class SleepScreen(ctx: Context) : Screen(ctx) {
    private val action = ctx.vbox()
    private val summary = ctx.vbox()
    private val perfRing = RingView(ctx).apply { color = C.sleep; valueSp = 26f; strokeDp = 10f }
    private val hyp = HypnogramView(ctx)
    private val stages = ctx.vbox()
    private val hrChart = LineChartView(ctx).apply { color = C.heart }
    private val hrvChart = LineChartView(ctx).apply { color = C.hrv }
    private val weekBars = BarChartView(ctx)
    private val lastNightTitle = ctx.label("", 13f, C.sub, BOLD)
    private val tempLine = ctx.label("", 24f, C.text, BLACK)
    private val tempChart = LineChartView(ctx).apply { color = C.yellow; dots = true; baseline = 0f }
    private var tick: Runnable? = null
    private var lastSleep: SleepResult? = null
    private val donut = StageDonutView(ctx)
    private var days = 7

    init {
        col.addView(header("Somn", "SOMN ȘI REFACERE"))
        gap(14)
        col.add(action)
        gap(14)
        col.add(ctx.card {
            addView(lastNightTitle)
            add(ctx.hbox {
                add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
                    add(perfRing, dp(120), dp(120))
                    add(ctx.label("PERFORMANȚĂ", 11f, C.sub, BOLD), top = 6)
                }, dp(130))
                add(summary, 0, weight = 1f)
            }, top = 10)
        })
        gap()
        col.add(ctx.card("Etapele somnului (estimate)") {
            add(hyp, h = dp(140))
            add(ctx.hbox {
                add(donut, dp(130), dp(130))
                add(stages, 0, weight = 1f)
            }, top = 14)
        })
        gap()
        col.add(ctx.card("Temperatura pielii") {
            addView(tempLine)
            add(tempChart, h = dp(120), top = 10)
            add(ctx.label("Abaterea nopții față de media ta din ultimele 14 nopți. O creștere de peste +0,5 °C poate anunța o răceală, stres sau ciclul menstrual. Senzorul nu e calibrat pentru valoarea absolută.", 12f, C.sub), top = 8)
        })
        gap()
        col.add(ctx.card("Pulsul în timpul nopții") { add(hrChart, h = dp(130)) })
        gap()
        col.add(ctx.card("HRV în timpul nopții (la 5 minute)") { add(hrvChart, h = dp(130)) })
        gap()
        col.add(ctx.segmented(RANGES.map { it.first }, 0, C.sleep) { i -> days = RANGES[i].second; load() })
        gap(10)
        col.add(ctx.card("Ore dormite · atinge pentru detalii") { add(weekBars, h = dp(140)); add(ctx.label("Linia punctată = necesarul tău de somn", 12f, C.sub), top = 6) })
        gap()
        col.add(ctx.card("Cum funcționează") {
            addView(ctx.label("Somnul se detectează automat din puls. Brățara memorează noaptea chiar dacă telefonul nu e lângă ea; când se conectează, Vigor descarcă datele și calculează somnul, HRV-ul și temperatura. Etapele sunt estimate din puls și HRV, nu dintr-o electroencefalogramă, deci tratează-le orientativ. Necesarul de somn crește puțin după zilele cu efort mare.", 13f, C.sub))
            add(ctx.button("Șterge ultimul somn", C.red, filled = false) {
                val s = lastSleep ?: return@button
                app.bg({ app.repo.db.deleteSession(s.session.id); app.repo.invalidate(); true }) { app.bump() }
            }, top = 12)
        })

        watch(app.openSleep.observe { renderAction() })
        watch(app.hr.syncStatus.observe { renderAction() })
        watch(app.dataVersion.observe { load() })
    }

    private fun renderAction() {
        action.removeAllViews()
        tick?.let { root.removeCallbacks(it) }
        val open = app.openSleep.value
        if (open == null) {
            action.addView(ctx.card {
                addView(ctx.label("SOMN DETECTAT AUTOMAT", 12f, C.sleep, BOLD))
                add(ctx.label(syncLine(), 13f, C.sub), top = 4)
            })
        } else {
            val t = ctx.label("", 15f, C.text, BOLD).apply { gravity = Gravity.CENTER }
            action.addView(ctx.card {
                addView(ctx.label("ÎNREGISTREZ SOMNUL", 12f, C.sleep, BOLD))
                add(t, top = 6)
                add(ctx.button("M-am trezit", C.sleep) { app.toggleSleep() }, top = 12)
            })
            val r = object : Runnable {
                override fun run() {
                    val m = ((System.currentTimeMillis() - open.second) / 60000).toInt()
                    val conn = app.hr.state.value == ro.vigor.app.ble.ConnState.CONNECTED
                    t.text = "De la ${clock(open.second)} · ${hm(m)}" + if (!conn) "\n⚠ Brățara nu e conectată" else ""
                    t.setTextColor(if (conn) C.text else C.yellow)
                    root.postDelayed(this, 30_000)
                }
            }
            tick = r; r.run()
        }
    }

    private fun syncLine(): String {
        val ls = app.hr.lastSync.value
        return (app.hr.syncStatus.value ?: "") .let { if (it.isNotEmpty()) "$it\n" else "" } +
            (if (ls > 0) "Ultima descărcare din brățară: ${clock(ls)}, ${dateLong(ls)}" else "Nicio descărcare din brățară încă. Se face automat la conectare.")
    }

    override fun onShow() { perfRing.replay(); load() }
    override fun onHide() { tick?.let { root.removeCallbacks(it) } }

    private fun load() {
        val n = maxOf(days, 14)
        app.bg({ app.repo.history(n) }) { h -> render(h) }
    }

    private fun render(h: List<DaySummary>) {
        val day = h.lastOrNull { it.sleep != null }
        val s = day?.sleep
        lastSleep = s
        lastNightTitle.text = if (s == null) "NICIUN SOMN ÎNREGISTRAT ÎNCĂ"
        else "${clock(s.session.start)} – ${clock(s.session.end ?: 0)} · ${dateLong(day.dayStart)}".uppercase(RO)
        perfRing.fraction = (s?.performance ?: 0) / 100f
        perfRing.value = s?.let { "${it.performance}%" } ?: "–"
        summary.removeAllViews()
        summary.addView(ctx.stat(s?.let { hm(it.asleepMin) } ?: "–", "", "Somn efectiv", C.sleep))
        summary.add(ctx.stat(s?.let { hm(it.needMin) } ?: "–", "", "Necesar"), top = 10)
        summary.add(ctx.hbox {
            add(ctx.stat(s?.let { "${it.efficiency}" } ?: "–", "%", "Eficiență"), 0, weight = 1f)
            add(ctx.stat(s?.restingHr?.toString() ?: "–", "bpm", "Puls min."), 0, weight = 1f)
        }, top = 10)

        hyp.startTs = s?.session?.start ?: 0L
        hyp.endTs = s?.session?.end ?: 0L
        hyp.stages = s?.hypnogram ?: emptyList()
        stages.removeAllViews()
        if (s != null) {
            val total = s.durationMin.coerceAtLeast(1)
            donut.center = hm(s.asleepMin)
            donut.minutes = Stage.values().associateWith { s.stageMin(it) }
            for (st in listOf(Stage.DEEP, Stage.REM, Stage.LIGHT, Stage.AWAKE)) {
                val m = s.stageMin(st)
                stages.add(ctx.hbox {
                    add(ctx.label("●", 14f, stageColor(st)), dp(18))
                    add(ctx.vbox {
                        addView(ctx.label(stageName(st), 13f, C.text, BOLD))
                        addView(ctx.label("${hm(m)} · ${m * 100 / total}%", 12f, C.sub))
                    }, 0, weight = 1f)
                }, top = if (st == Stage.DEEP) 0 else 6)
            }
            stages.setPadding(ctx.dp(12), 0, 0, 0)
            stages.add(ctx.label("HRV noapte: ${s.rmssd.roundToInt()} ms\nPuls mediu: ${s.avgHr} bpm", 11f, C.sub), top = 8)
        } else { donut.center = "–"; donut.minutes = emptyMap() }
        hrChart.values = s?.hrPerMinute?.map { if (it > 0) it.toFloat() else null } ?: emptyList()
        hrChart.labels = s?.let { listOf(clock(it.session.start)) + List(maxOf(0, it.hrPerMinute.size - 2)) { "" } + clock(it.session.end ?: 0) } ?: emptyList()
        hrvChart.values = s?.hrvPerEpoch?.map { if (it > 0) it.toFloat() else null } ?: emptyList()
        hrvChart.labels = s?.let { listOf(clock(it.session.start)) + List(maxOf(0, it.hrvPerEpoch.size - 2)) { "" } + clock(it.session.end ?: 0) } ?: emptyList()

        val td = day?.tempDev
        tempLine.text = when {
            td != null -> "%+.1f °C".format(td)
            day?.tempRaw != null -> "Se calibrează…"
            else -> "–"
        }
        tempLine.setTextColor(if (td == null) C.sub else if (td >= 0.5) C.red else if (td <= -0.5) C.strain else C.text)
        val t14 = h.takeLast(14)
        tempChart.values = t14.map { it.tempDev?.toFloat() }
        tempChart.labels = t14.map { dayLabel(it.dayStart) }
        tempChart.scrub.tip = { i -> t14.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.tempDev?.let { "%+.1f °C".format(it) } ?: "fără date") } }
        hrChart.scrub.tip = { i -> s?.let { r -> r.hrPerMinute.getOrNull(i)?.takeIf { it > 0 }?.let { "${clock(r.session.start + i * 60_000L)}\n$it bpm" } } }
        hrvChart.scrub.tip = { i -> s?.let { r -> r.hrvPerEpoch.getOrNull(i)?.takeIf { it > 0 }?.let { "${clock(r.session.start + i * 300_000L)}\nHRV ${it.roundToInt()} ms" } } }

        val hb = h.takeLast(days)
        weekBars.values = hb.map { d -> d.sleep?.asleepMin?.let { it / 60f } }
        weekBars.colors = hb.map { d -> val p = d.sleep?.performance ?: 0; if (p >= 85) C.sleep else if (p >= 70) C.light else C.alpha(C.light, 0.55f) }
        weekBars.maxY = 11f
        weekBars.target = (s?.needMin ?: app.repo.prefs.sleepNeedMin) / 60f
        weekBars.labels = sparseLabels(hb.map { it.dayStart })
        weekBars.scrub.tip = { i -> hb.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.sleep?.let { "${hm(it.asleepMin)} dormit · ${it.performance}%" } ?: "fără somn") } }
    }
}
