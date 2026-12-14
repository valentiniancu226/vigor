package ro.vigor.app.ui

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import ro.vigor.app.ble.ConnState
import ro.vigor.app.data.DaySummary
import ro.vigor.app.data.Repository
import ro.vigor.app.data.Stage
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt

// =====================================================================
// ACASĂ – dashboard
// =====================================================================
class HomeScreen(ctx: Context) : Screen(ctx) {
    private val subtitle = ctx.label("", 13f, C.sub, BOLD)
    private val status = ctx.label("", 12f, C.sub)
    private val pill = ctx.hbox()
    private val updateBanner = ctx.vbox()
    private val recRing = RingView(ctx).apply { valueSp = 40f; strokeDp = 13f }
    private val recSentence = ctx.label("", 14f, C.text).apply { gravity = Gravity.CENTER }
    private val recTitle = ctx.label("", 18f, C.text, BLACK).apply { gravity = Gravity.CENTER }
    private val sleepRing = RingView(ctx).apply { color = C.sleep; valueSp = 20f; strokeDp = 8f }
    private val strainRing = RingView(ctx).apply { color = C.strain; valueSp = 20f; strokeDp = 8f }
    private val tiles = ctx.vbox()
    private val nightTitle = ctx.label("", 12f, C.sub, BOLD)
    private val strip = StageStripView(ctx)
    private val nightLegend = ctx.hbox()
    private val combo = ComboChartView(ctx)
    private val advice = ctx.vbox()

    init {
        col.add(ctx.hbox {
            add(ctx.vbox { addView(subtitle); addView(ctx.label("Azi", 28f, C.text, BLACK)) }, 0, weight = 1f)
            addView(pill)
        })
        col.add(status, top = 2)
        col.add(updateBanner)
        gap(16)
        col.add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
            add(recRing, dp(200), dp(200))
            add(ctx.label("RECUPERARE", 11f, C.sub, BOLD), top = 6)
            add(recTitle, top = 8)
            add(recSentence, top = 2)
        })
        gap(18)
        col.add(ctx.hbox(Gravity.CENTER) {
            add(ctx.ring(sleepRing, 86, "Somn"), 0, weight = 1f)
            add(ctx.ring(strainRing, 86, "Efort"), 0, weight = 1f)
        })
        gap(18)
        col.add(tiles)
        gap()
        col.add(ctx.card {
            addView(nightTitle)
            add(strip, h = dp(14), top = 10)
            add(nightLegend, top = 8)
        })
        gap()
        col.add(ctx.card("Recuperare și HRV · 7 zile") {
            add(combo, h = dp(150))
            add(ctx.hbox {
                addView(ctx.label("■ ", 12f, C.green)); addView(ctx.label("recuperare %   ", 12f, C.sub))
                addView(ctx.label("● ", 12f, C.hrv)); addView(ctx.label("HRV", 12f, C.sub))
            }, top = 6)
        })
        gap()
        col.add(ctx.card("Recomandarea zilei") { addView(advice) })

        watch(app.hr.state.observe { renderStatus() })
        watch(app.hr.live.observe { renderStatus() })
        watch(app.hr.lastSync.observe { renderStatus() })
        watch(app.hr.syncStatus.observe { renderStatus() })
        watch(app.dataVersion.observe { load() })
        watch(ro.vigor.app.Updater.available.observe { a ->
            updateBanner.removeAllViews()
            if (a != null) updateBanner.add(ctx.card {
                addView(ctx.label("Versiune nouă disponibilă: ${a.versionName}", 15f, C.green, BOLD))
                if (a.notes.isNotEmpty()) add(ctx.label(a.notes, 13f, C.sub), top = 4)
                add(ctx.button("Actualizează acum", C.green) { ro.vigor.app.Updater.downloadAndInstall(ctx as android.app.Activity, a) }, top = 10)
                add(ctx.label("", 12f, C.sub).also { st -> watch(ro.vigor.app.Updater.status.observe { st.text = it ?: "" }) }, top = 6)
            }, top = 14)
        })
    }

    override fun onShow() { recRing.replay(); sleepRing.replay(); strainRing.replay(); load() }

    private fun renderStatus() {
        pill.removeAllViews()
        val s = app.hr.state.value
        val l = app.hr.live.value
        pill.addView(when (s) {
            ConnState.CONNECTED -> ctx.pill((if (l.bpm > 0) "♥ ${l.bpm}" else "Conectat") + (l.battery?.let { " · $it%" } ?: ""), C.green)
            ConnState.CONNECTING, ConnState.RECONNECTING -> ctx.pill("Se conectează", C.yellow)
            else -> ctx.pill("Deconectat", C.sub)
        })
        val ls = app.hr.lastSync.value
        status.text = app.hr.syncStatus.value?.takeIf { it.startsWith("Descarc") }
            ?: if (ls > 0) "Sincronizat cu brățara la ${clock(ls)}" else "Încă nesincronizat cu memoria brățării"
    }

    private fun load() {
        subtitle.text = dateLong(System.currentTimeMillis()).uppercase(RO)
        app.bg({
            val week = app.repo.history(7)
            val need = app.repo.sleepNeedFor(week.last().strain)
            Triple(week.last(), week, need)
        }) { (d, week, need) -> render(d, week, need) }
    }

    private fun tile(value: String, unit: String, name: String, trend: String, trendColor: Int, color: Int) = ctx.vbox {
        background = rounded(C.card, dp(18).toFloat())
        setPadding(dp(14), dp(14), dp(14), dp(14))
        addView(ctx.label(name.uppercase(RO), 11f, C.sub, BOLD))
        add(ctx.hbox(Gravity.BOTTOM) {
            addView(ctx.label(value, 24f, color, BLACK))
            if (unit.isNotEmpty()) addView(ctx.label(" $unit", 12f, C.sub).apply { setPadding(0, 0, 0, dp(3)) })
        }, top = 6)
        add(ctx.label(trend, 12f, trendColor, BOLD), top = 2)
    }

    private fun arrow(delta: Double?, unitFmt: (Double) -> String, goodWhenUp: Boolean): Pair<String, Int> {
        if (delta == null) return "bază în formare" to C.sub
        if (abs(delta) < 1e-9) return "= bază" to C.sub
        val up = delta > 0
        val good = up == goodWhenUp
        return ((if (up) "▲ " else "▼ ") + unitFmt(delta) + " față de bază") to (if (good) C.green else C.yellow)
    }

    private fun render(d: DaySummary, week: List<DaySummary>, need: Int) {
        val rec = d.recovery
        app.todayRecovery.value = rec
        recRing.color = C.recovery(rec)
        recRing.fraction = (rec ?: 0) / 100f
        recRing.value = rec?.let { "$it%" } ?: "–"
        recTitle.setTextColor(C.recovery(rec))
        val hrv = d.hrv
        val hrvDelta = if (hrv != null && d.baselineHrv != null) (hrv.rmssd / d.baselineHrv - 1) * 100 else null
        recTitle.text = when {
            rec == null -> "Aștept datele nopții"
            rec >= 67 -> "Pregătit pentru efort"
            rec >= 34 -> "Recuperare moderată"
            else -> "Corpul cere odihnă"
        }
        recSentence.text = if (rec == null) "Poartă brățara la somn. Dimineața, la conectare, descarc noaptea automat."
        else listOfNotNull(
            hrvDelta?.let { "HRV ${if (it >= 0) "+" else ""}${it.roundToInt()}% față de bază" },
            d.sleep?.let { if (it.performance >= 85) "ai dormit bine" else if (it.performance >= 70) "somn suficient" else "somn insuficient" },
            d.tempDev?.let { if (it >= 0.5) "temperatură crescută" else null },
        ).joinToString(", ").replaceFirstChar { it.uppercase() }

        sleepRing.fraction = (d.sleep?.performance ?: 0) / 100f
        sleepRing.value = d.sleep?.let { "${it.performance}%" } ?: "–"
        strainRing.fraction = (d.strain / 21.0).toFloat()
        strainRing.value = "%.1f".format(d.strain)

        // plăcuțe
        tiles.removeAllViews()
        val (hT, hC) = arrow(hrvDelta, { "${abs(it).roundToInt()}%" }, goodWhenUp = true)
        val rhrDelta = if (hrv != null && d.baselineRhr != null) hrv.restingHr - d.baselineRhr else null
        val (rT, rC) = arrow(rhrDelta, { "${abs(it).roundToInt()} bpm" }, goodWhenUp = false)
        val (tT, tC) = if (d.tempDev != null) arrow(d.tempDev, { "%.1f °C".format(abs(it)) }, goodWhenUp = false).let {
            if (abs(d.tempDev) < 0.3) "în limite normale" to C.green else it
        } else (if (d.tempRaw != null) "se calibrează" else "fără date") to C.sub
        val sleepDelta = d.sleep?.let { (it.asleepMin - it.needMin).toDouble() }
        val (sT, sC) = if (sleepDelta == null) "fără date" to C.sub
        else (if (sleepDelta >= 0) "▲ ${hm(sleepDelta.toInt())} peste necesar" else "▼ ${hm((-sleepDelta).toInt())} sub necesar") to (if (sleepDelta >= -30) C.green else C.yellow)
        tiles.add(ctx.hbox {
            add(tile(hrv?.rmssd?.roundToInt()?.toString() ?: "–", "ms", "HRV", hT, hC, C.hrv), 0, weight = 1f)
            addView(ctx.space(1), LinearLayout.LayoutParams(dp(10), 1))
            add(tile(hrv?.restingHr?.toString() ?: "–", "bpm", "Puls repaus", rT, rC, C.heart), 0, weight = 1f)
        })
        tiles.add(ctx.hbox {
            add(tile(d.tempDev?.let { "%+.1f".format(it) } ?: "–", "°C", "Temp. piele", tT, tC, C.yellow), 0, weight = 1f)
            addView(ctx.space(1), LinearLayout.LayoutParams(dp(10), 1))
            add(tile(d.sleep?.let { hm(it.asleepMin) } ?: "–", "", "Somn", sT, sC, C.sleep), 0, weight = 1f)
        }, top = 10)

        // ultima noapte
        val s = d.sleep
        nightTitle.text = if (s == null) "ULTIMA NOAPTE · FĂRĂ DATE"
        else "ULTIMA NOAPTE · ${clock(s.session.start)} – ${clock(s.session.end ?: 0)}"
        strip.stages = s?.hypnogram ?: emptyList()
        nightLegend.removeAllViews()
        if (s != null) for (st in listOf(Stage.AWAKE, Stage.LIGHT, Stage.DEEP, Stage.REM)) {
            nightLegend.add(ctx.vbox {
                addView(ctx.hbox { addView(ctx.label("● ", 11f, stageColor(st))); addView(ctx.label(stageName(st), 11f, C.sub)) })
                addView(ctx.label(hm(s.stageMin(st)), 14f, C.text, BOLD))
            }, 0, weight = 1f)
        }

        combo.bars = week.map { it.recovery }
        combo.line = week.map { it.hrv?.rmssd?.toFloat() }
        combo.labels = week.map { dayLabel(it.dayStart) }
        combo.scrub.tip = { i -> week.getOrNull(i)?.let { w -> tipDate(w.dayStart) + "\n" + (w.recovery?.let { "Recuperare $it%" } ?: "fără recuperare") + (w.hrv?.let { " · HRV ${it.rmssd.roundToInt()}" } ?: "") } }

        // recomandare
        advice.removeAllViews()
        val target = when {
            rec == null -> null
            rec >= 67 -> "14 – 18"
            rec >= 34 -> "10 – 14"
            else -> "0 – 10"
        }
        if (target != null) advice.addView(ctx.hbox {
            add(ctx.label("Țintă de efort azi", 14f, C.text, BOLD), 0, weight = 1f)
            addView(ctx.label(target, 18f, C.strain, BLACK))
        })
        val deficit = s?.let { (it.needMin - it.asleepMin).coerceAtLeast(0) } ?: 0
        val tonightNeed = need + deficit / 2
        val wake = s?.session?.end ?: Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 7); set(Calendar.MINUTE, 0) }.timeInMillis
        val bed = wake + Repository.DAY - tonightNeed * 60_000L - 15 * 60_000L
        advice.add(ctx.hbox {
            add(ctx.label("Culcă-te până la", 14f, C.text, BOLD), 0, weight = 1f)
            addView(ctx.label(clock(bed), 18f, C.sleep, BLACK))
        }, top = 10)
        advice.add(ctx.label(
            "Pentru ${hm(tonightNeed)} de somn" + (if (deficit > 0) " (include jumătate din deficitul de azi-noapte)" else "") +
                ", dacă te trezești la ${clock(wake)}." +
                if (d.tempDev != null && d.tempDev >= 0.5) " Temperatura pielii e crescută: ia-o mai ușor și hidratează-te." else "",
            12f, C.sub), top = 6)
    }
}
