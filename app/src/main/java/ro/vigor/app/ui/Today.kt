package ro.vigor.app.ui

import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import ro.vigor.app.ble.ConnState
import ro.vigor.app.data.Insights
import ro.vigor.app.data.Repository
import ro.vigor.app.data.Stage
import ro.vigor.app.data.Today
import ro.vigor.app.data.effort13
import ro.vigor.app.data.effortTarget13
import kotlin.math.roundToInt

// =====================================================================
// Bara orizontală a unui rând (umplere, zonă + marcaj, trei zone, faze de somn)
// =====================================================================
class MetricBar(ctx: Context) : View(ctx) {
    var fill: Float? = null                 // 0..1
    var fillColors: IntArray = intArrayOf(C.green, C.green)
    var zone: Pair<Float, Float>? = null    // zona ta (0..1)
    var zoneColor = C.green
    var three = false                       // verde / galben / roșu
    var marker: Float? = null
    var markerColor = C.text
    var stages: List<Pair<Int, Float>> = emptyList()   // (culoare, fracție din scară)
    var line: Float? = null                 // linie verticală (ex. necesarul de somn)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    fun refresh() = invalidate()

    override fun onDraw(c: Canvas) {
        val pad = dp(9).toFloat()
        val h = dp(10).toFloat()
        val top = (height - h) / 2
        val w = width - 2 * pad
        fun x(f: Float) = pad + w * f.coerceIn(0f, 1f)
        val rad = h / 2
        p.shader = null; p.style = Paint.Style.FILL
        r.set(pad, top, pad + w, top + h); p.color = C.card2; c.drawRoundRect(r, rad, rad, p)
        if (three) {
            val cols = intArrayOf(C.alpha(C.green, 0.3f), C.alpha(C.yellow, 0.25f), C.alpha(C.red, 0.22f))
            for (k in 0..2) { r.set(x(k / 3f) + if (k > 0) 1f else 0f, top, x((k + 1) / 3f) - if (k < 2) 1f else 0f, top + h); p.color = cols[k]; c.drawRoundRect(r, rad, rad, p) }
        }
        zone?.let { (a, b) -> r.set(x(a), top, x(b), top + h); p.color = C.alpha(zoneColor, 0.3f); c.drawRoundRect(r, rad, rad, p) }
        if (stages.isNotEmpty()) {
            c.save()
            val total = stages.sumOf { it.second.toDouble() }.toFloat()
            c.clipRect(pad, top, x(total), top + h)
            var cur = 0f
            for ((col, f) in stages) { p.color = col; c.drawRect(x(cur), top, x(cur + f) + 0.5f, top + h, p); cur += f }
            c.restore()
        }
        fill?.let { f ->
            if (f > 0f) {
                r.set(pad, top, maxOf(x(f), pad + h), top + h)
                p.shader = LinearGradient(pad, 0f, pad + w, 0f, fillColors, null, Shader.TileMode.CLAMP)
                c.drawRoundRect(r, rad, rad, p); p.shader = null
            }
        }
        line?.let { f -> p.color = C.alpha(C.text, 0.65f); c.drawRect(x(f) - dp(1), top - dp(4), x(f) + dp(1), top + h + dp(4), p) }
        marker?.let { f ->
            val cx = x(f); val cy = top + h / 2
            p.color = C.alpha(markerColor, 0.3f); c.drawCircle(cx, cy, dp(13).toFloat(), p)
            p.color = C.bg; c.drawCircle(cx, cy, dp(9).toFloat(), p)
            p.color = markerColor; c.drawCircle(cx, cy, dp(6).toFloat(), p)
        }
    }
}

// =====================================================================
// Un rând: iconiță (care deschide detaliul), nume, valoare, bară, axă
// =====================================================================
class MetricRow(private val ctx: Context, icon: String, name: String, private val buildDetail: (LinearLayout) -> Unit) {
    val value = ctx.label("–", 19f, C.text, BLACK)
    val small = ctx.label("", 11f, C.sub)
    val bar = MetricBar(ctx)
    private val axL = ctx.label("", 10f, 0xFF5D6676.toInt())
    private val axM = ctx.label("", 10f, 0xFF5D6676.toInt()).apply { gravity = Gravity.CENTER }
    private val axR = ctx.label("", 10f, 0xFF5D6676.toInt()).apply { gravity = Gravity.END }
    private val detail = ctx.vbox()
    private val chev = ctx.label("⌄", 15f, C.sub, BOLD)
    private val emoji = ctx.label(icon, 17f).apply { gravity = Gravity.CENTER }
    private val iconView = android.widget.FrameLayout(ctx).apply {
        background = rounded(C.card2, ctx.dp(12).toFloat())
        addView(emoji, android.widget.FrameLayout.LayoutParams(-1, -1))
    }
    /** apelat când rândul se deschide (ca să le închidem pe celelalte) */
    var onOpened: (() -> Unit)? = null
    var open = false; private set
    val root: LinearLayout

    init {
        // DOAR iconița și săgeata deschid detaliul, ca să nu se deschidă din greșeală la derulare
        val toggle = View.OnClickListener { setOpen(!open) }
        iconView.setOnClickListener(toggle)
        chev.setOnClickListener(toggle)
        chev.setPadding(ctx.dp(10), ctx.dp(6), 0, ctx.dp(6))
        root = ctx.vbox {
            setPadding(0, dp(12), 0, dp(12))
            add(ctx.hbox {
                add(iconView, dp(36), dp(36))
                add(ctx.label(name, 14f, C.text, BOLD).apply { setPadding(dp(10), 0, 0, 0) }, 0, weight = 1f)
                add(ctx.hbox(Gravity.BOTTOM) { addView(value); addView(small.apply { setPadding(dp(4), 0, 0, dp(3)) }) })
                addView(chev)
            })
            add(bar, h = dp(26), top = 4)
            add(ctx.hbox { add(axL, 0, weight = 1f); add(axM, 0, weight = 2f); add(axR, 0, weight = 1f) })
            add(detail)
        }
        detail.visibility = View.GONE
    }

    fun axis(l: String, m: String, r: String) { axL.text = l; axM.text = m; axR.text = r }

    fun setOpen(o: Boolean) {
        if (o && !open) onOpened?.invoke()
        open = o
        chev.text = if (o) "⌃" else "⌄"
        iconView.background = rounded(if (o) C.alpha(C.green, 0.25f) else C.card2, ctx.dp(12).toFloat())
        detail.removeAllViews()
        if (o) {
            val box = ctx.vbox {
                background = rounded(C.card2, dp(14).toFloat())
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            buildDetail(box)
            detail.add(box, top = 10)
            detail.visibility = View.VISIBLE
        } else detail.visibility = View.GONE
    }

    /** Reconstruiește detaliul dacă e deschis (la date noi). */
    fun rebuild() { if (open) setOpen(true) }
}

// =====================================================================
// PAGINA „AZI” – singura pagină a aplicației
// =====================================================================
class TodayScreen(ctx: Context, private val openSettings: () -> Unit) : Screen(ctx) {
    private var t: Today? = null
    private var hrvDays = 30
    private var sleepDays = 7
    private var tempDays = 30
    private var rhrDays = 30
    private val tNow = ctx.label("–", 20f, C.heart, BLACK)
    private val tMin = ctx.label("–", 20f, C.text, BLACK)
    private val tMax = ctx.label("–", 20f, C.text, BLACK)
    private val tAvg = ctx.label("–", 20f, C.text, BLACK)
    private val zoneNote = ctx.label("", 12f, C.sub)
    private fun updateTiles() {
        val r = app.hr.recent.value
        val vals = r.map { it.second }
        val l = app.hr.live.value
        val now = l.bpm.takeIf { it > 0 && app.hr.state.value == ConnState.CONNECTED && System.currentTimeMillis() - l.ts < 15_000 }
        tNow.text = now?.toString() ?: "–"
        tMin.text = vals.minOrNull()?.toString() ?: "–"
        tMax.text = vals.maxOrNull()?.toString() ?: "–"
        tAvg.text = if (vals.isEmpty()) "–" else vals.average().roundToInt().toString()
        val maxHr = app.repo.prefs.maxHr
        zoneNote.text = now?.let { b ->
            val pct = b * 100 / maxHr
            val zone = when { pct < 50 -> "repaus"; pct < 60 -> "Z1 ușor"; pct < 70 -> "Z2 aerob"; pct < 80 -> "Z3 tempo"; pct < 90 -> "Z4 prag"; else -> "Z5 maxim" }
            "Acum: $pct% din pulsul maxim · $zone" + (t?.day?.hrv?.restingHr?.takeIf { it > 0 }?.let { " · +${b - it} față de repausul de azi-noapte" } ?: "")
        } ?: "Pulsul de acum apare când brățara e conectată."
        if (r.size >= 2) liveChart.labels = List(r.size) { i -> if (i == 0) clock(r.first().first) else if (i == r.size / 2) clock(r[i].first) else if (i == r.size - 1) "acum" else "" }
    }
    private fun rangeTip(p: ro.vigor.app.data.Repository.LongPt): String {
        val f = java.text.SimpleDateFormat("d MMM yyyy", RO)
        return f.format(java.util.Date(p.start)) + " – " + f.format(java.util.Date(p.end))
    }

    // rândul de puls de sus
    private val liveBpm = ctx.label("–", 26f, C.text, BLACK)
    private val liveSub = ctx.label("", 12f, C.sub)
    private val miniMonitor = PulseMonitorView(ctx).apply {
        showHeart = false
        // inima din stânga bate în ritmul pulsului tău
        onBeat = { b -> val sc = 0.9f + 0.32f * b.coerceIn(0f, 1f); heartGlyph.scaleX = sc; heartGlyph.scaleY = sc }
    }
    private val strapIcon = StrapIcon(ctx)
    private val batteryIcon = BatteryIcon(ctx)
    private val batteryPct = ctx.label("", 13f, C.text, BOLD)
    private val pulseDetail = ctx.vbox()
    private var pulseOpen = false
    private val pulseChev = ctx.label("⌄", 15f, C.sub, BOLD)
    private val heartGlyph = ctx.label("♥", 20f, C.heart).apply { gravity = Gravity.CENTER }
    private val heartIcon = android.widget.FrameLayout(ctx).apply {
        background = rounded(C.card2, ctx.dp(12).toFloat())
        addView(heartGlyph, android.widget.FrameLayout.LayoutParams(-1, -1))
    }
    private val bigMonitor = PulseMonitorView(ctx)
    private val liveChart = LineChartView(ctx).apply { color = C.heart }
    private val explorerTitle = ctx.label("Ultimele 10 minute", 12f, C.sub, BOLD)
    private val explorerStats = ctx.label("", 12f, C.text, BOLD)
    private val explorer = HrExplorerView(ctx).apply {
        loader = { from, to, b -> app.repo.db.hrBuckets(from, to, b) }
        app.bg({ app.repo.db.firstHrTs() ?: 0L }) { earliest = it }
        onWindow = { st, en, isLive, mn, av, mx ->
            explorerTitle.text = windowTitle(st, en, isLive)
            explorerStats.text = if (av == null) "" else "$mn · $av · $mx bpm"
        }
    }
    private fun windowTitle(st: Long, en: Long, isLive: Boolean): String {
        val span = en - st
        val len = when {
            span < 90 * 60_000L -> "${(span / 60_000L).coerceAtLeast(1)} min"
            span < 36 * 3_600_000L -> "${((span + 1_800_000L) / 3_600_000L)} h"
            else -> "${((span + 43_200_000L) / 86_400_000L)} zile"
        }
        if (isLive) return "Ultimele $len"
        val sameDay = java.text.SimpleDateFormat("yyyyMMdd", RO).let { it.format(java.util.Date(st)) == it.format(java.util.Date(en)) }
        val f = java.text.SimpleDateFormat(if (span >= 86_400_000L) "d MMM" else "d MMM HH:mm", RO)
        val f2 = java.text.SimpleDateFormat(if (span >= 86_400_000L) "d MMM" else if (sameDay) "HH:mm" else "d MMM HH:mm", RO)
        return f.format(java.util.Date(st)) + " – " + f2.format(java.util.Date(en))
    }

    private val rHrv = MetricRow(ctx, "💚", "HRV") { hrvDetail(it) }
    private val rSleep = MetricRow(ctx, "🌙", "Somn") { sleepDetail(it) }
    private val rTemp = MetricRow(ctx, "🌡", "Temperatura pielii") { tempDetail(it) }
    private val rStress = MetricRow(ctx, "🧠", "Stres") { stressDetail(it) }
    private val rEffort = MetricRow(ctx, "⚡", "Efort") { effortDetail(it) }
    private val rEnergy = MetricRow(ctx, "🔋", "Energie") { energyDetail(it) }
    private val rActive = MetricRow(ctx, "🏃", "Minute active") { activeDetail(it) }
    private val rows = listOf(rHrv, rSleep, rTemp, rStress, rEffort, rEnergy, rActive)

    private val alarmTime = ctx.label("", 20f, C.text, BLACK)
    private val alarmSub = ctx.label("", 12f, C.sub)
    private val alarmSwitch = android.widget.Switch(ctx)
    private val alarmDetail = ctx.vbox()
    private var alarmOpen = false
    private val ageValue = ctx.label("–", 22f, C.green, BLACK)
    private val ageSub = ctx.label("", 12f, C.sub)
    private val ageDetail = ctx.vbox()
    private val ageBar = MetricBar(ctx)
    private val alarmBar = MetricBar(ctx)
    private fun axLabel(t: String, g: Int = Gravity.START) = ctx.label(t, 10f, 0xFF5D6676.toInt()).apply { gravity = g }
    private val ageAxL = axLabel("mai tânăr"); private val ageAxM = axLabel("", Gravity.CENTER); private val ageAxR = axLabel("mai bătrân", Gravity.END)
    private var ageOpen = false
    private val status = ctx.label("", 12f, C.sub)
    private val updateBanner = ctx.vbox()

    init {
        col.add(ctx.hbox(Gravity.CENTER_VERTICAL) {
            add(ctx.vbox {
                addView(ctx.label(dateLong(System.currentTimeMillis()).uppercase(RO), 12f, C.sub, BOLD).apply { letterSpacing = 0.08f })
                addView(ctx.label("Azi", 30f, C.text, BLACK))
            }, 0, weight = 1f)
            // pictograma de conexiune + bateria + rotița colorată, în dreapta sus
            add(strapIcon, dp(34), dp(34))
            add(batteryIcon, dp(26), dp(26)).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12) }
            add(batteryPct.apply { setPadding(dp(4), 0, 0, 0) })
            add(GearIcon(ctx).apply { setOnClickListener { openSettings() } }, dp(44), dp(44)).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12) }
        })
        strapIcon.setOnClickListener {
            android.widget.Toast.makeText(ctx, when (app.hr.state.value) {
                ConnState.CONNECTED -> "Brățară conectată" + app.hr.lastSync.value.let { if (it > 0) " · sincronizat la ${clock(it)}" else "" }
                ConnState.CONNECTING, ConnState.RECONNECTING -> "Se conectează…"
                else -> "Brățara nu e conectată · intră în setări"
            }, android.widget.Toast.LENGTH_SHORT).show()
        }
        col.add(status, top = 4)
        col.add(updateBanner)
        gap(12)

        val card = ctx.vbox {
            background = rounded(C.card, dp(20).toFloat())
            setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        // --- pulsul de sus ---
        rows.forEach { r -> r.onOpened = { closeOthers(r) } }
        val toggle = View.OnClickListener { pulseOpen = !pulseOpen; if (pulseOpen) closeOthers("pulse"); renderPulseDetail() }
        heartIcon.setOnClickListener(toggle); pulseChev.setOnClickListener(toggle)
        pulseChev.setPadding(ctx.dp(10), ctx.dp(6), 0, ctx.dp(6))
        card.add(ctx.vbox {
            setPadding(0, dp(12), 0, dp(12))
            add(ctx.hbox {
                add(heartIcon, dp(36), dp(36))
                add(ctx.vbox {
                    setPadding(dp(10), 0, 0, 0)
                    addView(ctx.hbox(Gravity.BOTTOM) { addView(liveBpm); addView(ctx.label(" bpm", 12f, C.sub).apply { setPadding(0, 0, 0, dp(4)) }) })
                    addView(liveSub)
                })
                add(miniMonitor, 0, dp(34), weight = 1f)
                addView(pulseChev)
            })
            add(pulseDetail)
        })
        rows.forEach { card.addView(divider()); card.addView(it.root) }
        // alarma a fost scoasă la cererea utilizatorului
        // --- vârsta corpului ---
        card.addView(divider())
        val ageIcon = AgeOrbView(ctx).apply { setOnClickListener { ageOpen = !ageOpen; if (ageOpen) closeOthers("age"); renderAge() } }
        card.add(ctx.vbox {
            setPadding(0, dp(12), 0, dp(12))
            add(ctx.hbox {
                add(ageIcon, dp(36), dp(36))
                add(ctx.vbox { setPadding(dp(10), 0, 0, 0); addView(ctx.label("Vârsta corpului", 14f, C.text, BOLD)); addView(ageSub) }, 0, weight = 1f)
                addView(ageValue)
            })
            add(ageBar, h = dp(26), top = 4)
            add(ctx.hbox { add(ageAxL, 0, weight = 1f); add(ageAxM, 0, weight = 2f); add(ageAxR, 0, weight = 1f) })
            add(ageDetail)
        })
        col.addView(card)
        gap(10)
        col.add(ctx.label("Valorile sunt estimate din pulsul, HRV-ul și mișcarea înregistrate de brățară. Nu sunt diagnostic medical.", 11f, C.sub).apply { gravity = Gravity.CENTER })

        watch(app.hr.live.observe { renderLive() })
        watch(app.hr.state.observe { renderLive(); renderStatus() })
        watch(app.hr.recent.observe { r ->
            liveChart.values = r.map { it.second.toFloat() }
            liveChart.scrub.tip = { i -> r.getOrNull(i)?.let { "${clock(it.first)}\n${it.second} bpm" } }
            if (pulseOpen) { updateTiles(); explorer.tick() }
        })
        watch(app.hr.lastSync.observe { renderStatus() })
        watch(app.hr.syncStatus.observe { renderStatus() })
        watch(app.dataVersion.observe { load() })
        watch(ro.vigor.app.Updater.available.observe { a ->
            updateBanner.removeAllViews()
            if (a != null) updateBanner.add(ctx.card {
                addView(ctx.label("Versiune nouă: ${a.versionName}", 15f, C.green, BOLD))
                if (a.notes.isNotEmpty()) add(ctx.label(a.notes, 12f, C.sub), top = 4)
                add(ctx.button("Actualizează", C.green) { ro.vigor.app.Updater.downloadAndInstall(ctx as android.app.Activity, a) }, top = 10)
            }, top = 10)
        })
    }

    /** Un singur rând deschis odată: închide tot în afară de [keep]. */
    private fun closeOthers(keep: Any) {
        rows.forEach { if (it !== keep && it.open) it.setOpen(false) }
        if (keep != "pulse" && pulseOpen) { pulseOpen = false; renderPulseDetail() }
        if (keep != "age" && ageOpen) { ageOpen = false; renderAge() }
    }

    private fun divider() = View(ctx).apply { setBackgroundColor(0xFF1E252F.toInt()); layoutParams = LinearLayout.LayoutParams(-1, 1) }

    override fun onShow() = load()

    private fun load() {
        app.bg({ Insights.today(app.repo) }) { r -> t = r; render(r) }
    }

    private fun renderStatus() {
        val st = app.hr.state.value
        strapIcon.state = when (st) {
            ConnState.CONNECTED -> StrapIcon.S.ON
            ConnState.CONNECTING, ConnState.RECONNECTING -> StrapIcon.S.BUSY
            else -> StrapIcon.S.OFF
        }
        // textul apare doar când e ceva de spus: descărcare din memorie sau brățară deconectată
        val msg = app.hr.syncStatus.value?.takeIf { it.startsWith("Descarc") }
            ?: if (st == ConnState.CONNECTED || st == ConnState.CONNECTING || st == ConnState.RECONNECTING) null
            else "Brățara nu e conectată · apasă rotița ca s-o conectezi"
        status.text = msg ?: ""
        status.visibility = if (msg == null) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------------- puls
    private fun renderLive() {
        val l = app.hr.live.value
        val ok = app.hr.state.value == ConnState.CONNECTED && l.bpm > 0 && System.currentTimeMillis() - l.ts < 15_000
        liveBpm.text = if (ok) l.bpm.toString() else "–"
        liveBpm.setTextColor(if (ok) C.text else C.sub)
        miniMonitor.bpm = if (ok) l.bpm else 0
        bigMonitor.bpm = miniMonitor.bpm
        val rest = t?.day?.hrv?.restingHr
        liveSub.text = listOfNotNull("acum", rest?.let { "repaus $it" }).joinToString(" · ")
        batteryIcon.level = l.battery
        batteryPct.text = l.battery?.let { "$it%" } ?: "–"
    }

    private fun renderPulseDetail() {
        pulseChev.text = if (pulseOpen) "⌃" else "⌄"
        heartIcon.background = rounded(if (pulseOpen) C.alpha(C.heart, 0.25f) else C.card2, ctx.dp(12).toFloat())
        pulseDetail.removeAllViews()
        if (!pulseOpen) return
        val box = ctx.vbox { background = rounded(C.card2, dp(14).toFloat()); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        (explorer.parent as? LinearLayout)?.removeView(explorer)
        (explorerTitle.parent as? LinearLayout)?.removeView(explorerTitle)
        (explorerStats.parent as? LinearLayout)?.removeView(explorerStats)
        box.add(ctx.hbox {
            add(explorerTitle, 0, weight = 1f)
            add(explorerStats)
        })
        box.add(explorer, h = ctx.dp(170), top = 6)
        box.add(ctx.label("Trage stânga-dreapta ca să mergi în trecut, strânge sau depărtează cu două degete pentru zoom. După 5 secunde revine singur la acum.", 11f, C.sub), top = 4)
        explorer.tick()
        val rhr = LineChartView(ctx).apply { color = C.heart; dots = rhrDays in 1..30; yAxis = true; unit = "bpm" }
        box.add(ctx.label("Puls în repaus", 12f, C.sub, BOLD), top = 12)
        box.add(ctx.segmented(RANGES.map { it.first }, RANGES.indexOfFirst { it.second == rhrDays }, C.heart) { i -> rhrDays = RANGES[i].second; renderPulseDetail() }, top = 6)
        box.add(rhr, h = ctx.dp(120), top = 8)
        if (rhrDays == 0 || rhrDays > 90) app.bg({ app.repo.longHistory(rhrDays) }) { h ->
            rhr.values = h.map { it.rhr?.toFloat() }
            rhr.labels = sparseLabelsLong(h.map { it.start })
            rhr.scrub.tip = { i -> h.getOrNull(i)?.let { p -> rangeTip(p) + "\n" + (p.rhr?.let { "Repaus mediu ${it.roundToInt()} bpm" } ?: "fără măsurare") } }
        } else app.bg({ if (rhrDays <= 30) (t?.history ?: emptyList()).takeLast(rhrDays) else app.repo.history(rhrDays) }) { h ->
            rhr.values = h.map { it.hrv?.restingHr?.takeIf { v -> v > 0 }?.toFloat() }
            rhr.labels = sparseLabels(h.map { it.dayStart })
            rhr.scrub.tip = { i -> h.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.hrv?.let { "Repaus ${it.restingHr} bpm" } ?: "fără măsurare") } }
        }
        val max = app.repo.prefs.maxHr
        box.add(ctx.label("Zonele tale de puls (maxim $max bpm)", 12f, C.sub, BOLD), top = 12)
        val z = listOf("Z1 Ușor" to 0.5, "Z2 Aerob" to 0.6, "Z3 Tempo" to 0.7, "Z4 Prag" to 0.8, "Z5 Maxim" to 0.9)
        val colors = listOf(C.sub, C.strain, C.green, C.yellow, C.red)
        z.forEachIndexed { i, (n, f) ->
            box.add(ctx.hbox {
                add(ctx.label("●", 13f, colors[i]), ctx.dp(20))
                add(ctx.label(n, 13f, C.text), 0, weight = 1f)
                addView(ctx.label("${(max * f).toInt()}–${if (i == 4) max else (max * (f + 0.1)).toInt()} bpm", 13f, C.sub))
            }, top = 4)
        }
        val open = app.openWorkout.value
        box.add(ctx.button(if (open == null) "Pornește un antrenament" else "Oprește antrenamentul", C.strain, filled = open == null) {
            app.toggleWorkout(); renderPulseDetail()
        }, top = 12)
        pulseDetail.add(box, top = 10)
    }

    // ------------------------------------------------------------- randare
    private fun render(t: Today) {
        val d = t.day
        renderLive()
        app.todayRecovery.value = d.recovery

        // HRV
        val hrv = d.hrv
        val base = d.baselineHrv
        val delta = if (hrv != null && base != null) ((hrv.rmssd / base - 1) * 100).roundToInt() else null
        rHrv.value.text = hrv?.rmssd?.roundToInt()?.toString() ?: "–"
        rHrv.small.text = "ms" + (delta?.let { " · " + (if (it >= 0) "▲ $it%" else "▼ ${-it}%") } ?: "")
        val hrvHist = t.history.mapNotNull { it.hrv?.rmssd }
        val lo = 20f; val hi = 100f
        fun hf(v: Double) = ((v - lo) / (hi - lo)).toFloat()
        rHrv.bar.apply {
            zone = if (hrvHist.size >= 3) hrvHist.sorted().let { s -> hf(s[s.size / 5]) to hf(s[s.size * 4 / 5]) } else null
            zoneColor = C.hrv; marker = hrv?.let { hf(it.rmssd) }; markerColor = C.hrv; refresh()
        }
        rHrv.axis("20", if (hrvHist.size >= 3) hrvHist.sorted().let { "zona ta ${it[it.size / 5].roundToInt()}–${it[it.size * 4 / 5].roundToInt()}" } else "zona ta se formează", "100")

        // Somn
        val s = d.sleep
        rSleep.value.text = s?.let { hm(it.asleepMin) } ?: "–"
        rSleep.small.text = s?.let { "${it.performance}% din necesar" } ?: "fără date"
        rSleep.bar.apply {
            stages = if (s == null) emptyList() else listOf(Stage.DEEP, Stage.LIGHT, Stage.REM, Stage.AWAKE).map { st -> stageColor(st) to s.stageMin(st) / 600f }
            line = (s?.needMin ?: app.repo.prefs.sleepNeedMin) / 600f
            refresh()
        }
        rSleep.axis("0 h", "linia = necesar ${hm(s?.needMin ?: app.repo.prefs.sleepNeedMin)}", "10 h")

        // Temperatura pielii: abaterea față de media ta din nopțile anterioare
        val td = d.tempDev
        rTemp.value.text = td?.let { "%+.1f".format(it) } ?: "–"
        rTemp.small.text = if (td != null) "°C · " + tempWord(td) else tempStatus(t)
        fun tf(v: Double) = ((v + 1.5) / 3.0).toFloat().coerceIn(0f, 1f)
        rTemp.bar.apply {
            zone = tf(-0.3) to tf(0.3); zoneColor = C.green
            marker = td?.let { tf(it) }; markerColor = td?.let { tempColor(it) } ?: C.sub; refresh()
        }
        rTemp.axis("−1.5 °C", "zona normală ±0.3", "+1.5 °C")

        // Stres
        val st = t.stress
        rStress.value.text = st?.let { "%.1f".format(it) } ?: "–"
        rStress.small.text = st?.let { "/ 3 · " + stressWord(it) } ?: "se strâng date"
        rStress.bar.apply { three = true; marker = st?.let { (it / 3).toFloat() }; markerColor = st?.let { stressColor(it) } ?: C.sub; refresh() }
        rStress.axis("calm", "moderat", "ridicat")

        // Efort 1–13
        val eff = effort13(d.strain)
        val tgt = effortTarget13(d.recovery)
        rEffort.value.text = "%.1f".format(eff)
        rEffort.small.text = "/ 13" + (tgt?.let { " · țintă %.0f–%.0f".format(it.first, it.second) } ?: "")
        rEffort.bar.apply {
            fill = ((eff - 1) / 12).toFloat(); fillColors = intArrayOf(C.alpha(C.strain, 0.5f), C.strain)
            zone = tgt?.let { ((it.first - 1) / 12).toFloat() to ((it.second - 1) / 12).toFloat() }; zoneColor = C.strain; refresh()
        }
        rEffort.axis("1", "ușor · moderat · intens", "13")

        // Energie
        val en = t.energyNow
        rEnergy.value.text = en?.toString() ?: "–"
        rEnergy.small.text = if (en != null) "/ 100" else "după prima noapte"
        rEnergy.bar.apply { fill = (en ?: 0) / 100f; fillColors = intArrayOf(C.red, C.yellow, C.green); refresh() }
        rEnergy.axis("golit", if (en != null && t.energyStart != null) "dimineața ${t.energyStart} · consumat ${t.energyStart - en}" else "", "plin")

        // Minute active
        val goal = 90
        val am = t.activeMin
        rActive.value.text = am?.toString() ?: "–"
        rActive.small.text = "/ $goal obiectiv"
        rActive.bar.apply { fill = ((am ?: 0) / goal.toFloat()).coerceAtMost(1f); fillColors = intArrayOf(C.alpha(C.strain, 0.5f), C.strain); refresh() }
        rActive.axis("0", "", "$goal")

        rows.forEach { it.rebuild() }
        if (pulseOpen) renderPulseDetail()
        renderAge()
    }

    private fun tempWord(v: Double) = when { v >= 0.5 -> "crescută"; v <= -0.5 -> "scăzută"; kotlin.math.abs(v) < 0.3 -> "normală"; else -> "ușor " + (if (v > 0) "peste" else "sub") + " medie" }
    private fun tempColor(v: Double) = when { kotlin.math.abs(v) < 0.3 -> C.green; kotlin.math.abs(v) < 0.5 -> C.yellow; v > 0 -> C.red; else -> C.strain }
    /** De ce nu avem încă abaterea: bază incompletă, brățara n-a trimis nimic sau valori în afara plajei. */
    private fun tempStatus(t: Today): String {
        val nights = t.history.dropLast(1).count { it.tempRaw != null }
        return when {
            t.day.tempRaw != null -> "bază ${nights.coerceAtMost(3)} din 3 nopți"
            t.day.sleep == null -> "fără somn"
            else -> "lipsește azi-noapte"
        }
    }

    private fun stressWord(v: Double) = when { v < 1.0 -> "calm"; v < 2.0 -> "moderat"; else -> "ridicat" }
    private fun stressColor(v: Double) = when { v < 1.0 -> C.green; v < 2.0 -> C.yellow; else -> C.red }

    // ------------------------------------------------------------- detalii
    private fun title(box: LinearLayout, s: String, top: Int = 0) = box.add(ctx.label(s, 13f, C.text, BOLD), top = top)
    private fun note(box: LinearLayout, s: String, top: Int = 8) = box.add(ctx.label(s, 12f, C.sub), top = top)

    private fun hrvDetail(box: LinearLayout) {
        val t = t ?: return
        box.add(ctx.segmented(RANGES.map { it.first }, RANGES.indexOfFirst { it.second == hrvDays }, C.hrv) { i -> hrvDays = RANGES[i].second; rHrv.rebuild() })
        val chart = LineChartView(ctx).apply { color = C.hrv; dots = hrvDays in 1..30; yAxis = true; unit = "ms" }
        box.add(chart, h = ctx.dp(150), top = 10)
        if (hrvDays == 0 || hrvDays > 90) {
            app.bg({ app.repo.longHistory(hrvDays) }) { h ->
                chart.values = h.map { it.hrv?.toFloat() }
                chart.baseline = t.day.baselineHrv?.toFloat()
                chart.labels = sparseLabelsLong(h.map { it.start })
                chart.scrub.tip = { i -> h.getOrNull(i)?.let { p -> rangeTip(p) + "\n" + (p.hrv?.let { "HRV mediu ${it.roundToInt()} ms" } ?: "fără măsurare") } }
            }
        } else app.bg({ if (hrvDays <= 30) t.history.takeLast(hrvDays) else app.repo.history(hrvDays) }) { h ->
            chart.values = h.map { it.hrv?.rmssd?.toFloat() }
            chart.baseline = t.day.baselineHrv?.toFloat()
            chart.labels = sparseLabels(h.map { it.dayStart })
            chart.scrub.tip = { i -> h.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.hrv?.let { "HRV ${it.rmssd.roundToInt()} ms" } ?: "fără măsurare") } }
        }
        val hrv = t.day.hrv
        note(box, listOfNotNull(
            t.day.baselineHrv?.let { "Baza ta (14 zile): ${it.roundToInt()} ms (linia punctată)" },
            hrv?.let { "SDNN: ${it.sdnn.roundToInt()} ms" },
            hrv?.let { if (it.source == ro.vigor.app.data.SessionType.SLEEP) "Măsurat: media nopții" else "Măsurat: dimineața" },
        ).joinToString("\n").ifEmpty { "Baza se formează după 3 nopți." })
        note(box, "HRV mai mare decât baza = corp odihnit. O scădere bruscă poate însemna oboseală, stres, alcool sau o răceală.")
        val m = app.openMeasurement.value
        box.add(ctx.button(if (m == null) "Măsurare HRV de dimineață (3 min)" else "Anulează măsurarea", C.hrv, filled = m == null) {
            if (m != null) app.cancelMeasurement()
            else if (app.hr.state.value == ConnState.CONNECTED) app.startMeasurement()
            else android.widget.Toast.makeText(ctx, "Conectează mai întâi brățara", android.widget.Toast.LENGTH_SHORT).show()
            rHrv.rebuild()
        }, top = 10)
    }

    private fun sleepDetail(box: LinearLayout) {
        val t = t ?: return
        val s = t.day.sleep
        val need = s?.needMin ?: app.repo.prefs.sleepNeedMin
        if (s == null) note(box, "Niciun somn înregistrat azi-noapte. Somnul se detectează automat din puls când porți brățara noaptea. Mai jos vezi nopțile anterioare.", 0) else {
        title(box, "Noaptea trecută · ${clock(s.session.start)} – ${clock(s.session.end ?: 0)}")
        val hyp = HypnogramView(ctx).apply { startTs = s.session.start; endTs = s.session.end ?: 0; stages = s.hypnogram }
        box.add(hyp, h = ctx.dp(130), top = 8)
        val grid = ctx.vbox()
        for (pair in listOf(Stage.DEEP to Stage.REM, Stage.LIGHT to Stage.AWAKE)) {
            grid.add(ctx.hbox {
                for (st in listOf(pair.first, pair.second)) add(ctx.hbox {
                    addView(ctx.label("● ", 12f, stageColor(st)))
                    addView(ctx.label("${stageName(st)} ", 13f, C.text))
                    addView(ctx.label(hm(s.stageMin(st)), 13f, C.text, BOLD))
                }, 0, weight = 1f)
            }, top = 4)
        }
        box.add(grid, top = 8)
        note(box, listOfNotNull(
            "Eficiență: ${s.efficiency}% · puls minim ${s.restingHr} bpm",
            t.restless?.let { "Agitație: $it mișcări" + if (it <= 12) " (liniștit)" else if (it <= 25) " (mediu)" else " (agitat)" },
            t.resp?.let { r -> "Respirație: %.1f /min".format(r) + (t.respBase?.let { b -> if (r > b + 1.5) " · peste media ta (%.1f)".format(b) else " · normal" } ?: "") },
            "HRV noapte: ${s.rmssd.roundToInt()} ms",
        ).joinToString("\n"))
        }
        box.add(ctx.segmented(RANGES.map { it.first }, RANGES.indexOfFirst { it.second == sleepDays }, C.sleep) { i -> sleepDays = RANGES[i].second; rSleep.rebuild() }, top = 12)
        val bars = BarChartView(ctx)
        box.add(bars, h = ctx.dp(130), top = 8)
        if (sleepDays == 0 || sleepDays > 90) {
            app.bg({ app.repo.longHistory(sleepDays) }) { h ->
                bars.values = h.map { p -> p.sleepMin?.let { it / 60f }?.toFloat() }
                bars.colors = h.map { C.sleep }
                bars.maxY = 11f
                bars.target = need / 60f
                bars.labels = sparseLabelsLong(h.map { it.start })
                bars.scrub.tip = { i -> h.getOrNull(i)?.let { p -> rangeTip(p) + "\n" + (p.sleepMin?.let { "în medie ${hm(it.roundToInt())} pe noapte" } ?: "fără somn") } }
            }
        } else app.bg({ if (sleepDays <= 30) t.history.takeLast(sleepDays) else app.repo.history(sleepDays) }) { hb ->
            bars.values = hb.map { d -> d.sleep?.asleepMin?.let { it / 60f } }
            bars.colors = hb.map { d -> val p = d.sleep?.performance ?: 0; if (p >= 85) C.sleep else if (p >= 70) C.light else C.alpha(C.light, 0.55f) }
            bars.maxY = 11f
            bars.target = need / 60f
            bars.labels = sparseLabels(hb.map { it.dayStart })
            bars.scrub.tip = { i -> hb.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.sleep?.let { "${hm(it.asleepMin)} dormit · ${it.performance}%" } ?: "fără somn") } }
        }
        if (s != null && s.session.id > 0) box.add(ctx.button("Șterge somnul ăsta (greșit)", C.red, filled = false) {
            app.bg({ app.repo.db.deleteSession(s.session.id); app.repo.invalidate(); true }) { app.bump() }
        }, top = 10)
        else if (s != null) note(box, "Noapte adusă din importul Noop/WHOOP. Fazele sunt așezate aproximativ, din totalurile pe faze.", 8)
    }

    private fun stressDetail(box: LinearLayout) {
        val t = t ?: return
        title(box, "Stresul de azi, oră cu oră")
        if (t.stressHours.isEmpty()) { note(box, "Încă nu am destule date de azi. Stresul se calculează din puls și HRV în momentele în care stai pe loc."); return }
        val chart = BarChartView(ctx).apply {
            values = t.stressHours.map { it.second.toFloat() }
            colors = t.stressHours.map { stressColor(it.second) }
            maxY = 3f
            labels = t.stressHours.mapIndexed { i, (h, _) -> if (t.stressHours.size <= 8 || i % 3 == 0) clock(h).take(2) else "" }
            scrub.tip = { i -> t.stressHours.getOrNull(i)?.let { (h, v) -> "${clock(h)}–${clock(h + 3600_000L)}\n%.1f · %s".format(v, stressWord(v)) } }
        }
        box.add(chart, h = ctx.dp(120), top = 8)
        val peaks = t.stressHours.filter { it.second >= 2.0 }.map { clock(it.first) }
        note(box, (if (peaks.isNotEmpty()) "Vârfuri: ${peaks.joinToString(", ")}.\n" else "") +
            "Calculat din puls și HRV când stai pe loc, față de baza ta. Antrenamentele și mersul nu sunt socotite stres.")
    }

    private fun effortDetail(box: LinearLayout) {
        val t = t ?: return
        val tgt = effortTarget13(t.day.recovery)
        title(box, "Efortul pe ultimele 7 zile (1–13)")
        val w = t.history.takeLast(7)
        val chart = BarChartView(ctx).apply {
            values = w.map { effort13(it.strain).toFloat() }
            colors = listOf(C.strain); maxY = 13f
            target = tgt?.first?.toFloat()
            labels = w.map { dayLabel(it.dayStart) }
            scrub.tip = { i -> w.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\nEfort %.1f".format(effort13(d.strain)) } }
        }
        box.add(chart, h = ctx.dp(120), top = 8)
        note(box, (tgt?.let { "Ținta de azi, după recuperarea ta (${t.day.recovery}%%): %.0f–%.0f.\n".format(it.first, it.second) } ?: "") +
            "Efortul crește cu timpul petrecut la puls ridicat. 1–5 ușor, 6–9 moderat, 10–13 intens.")
        val open = app.openWorkout.value
        box.add(ctx.button(if (open == null) "Pornește un antrenament" else "Oprește antrenamentul", C.strain, filled = open == null) {
            app.toggleWorkout(); rEffort.rebuild()
        }, top = 10)
    }

    private fun energyDetail(box: LinearLayout) {
        val t = t ?: return
        title(box, "Energia de azi")
        if (t.energySeries.size < 2) { note(box, "Energia pornește dimineața de la recuperarea ta, după ce am somnul nopții."); return }
        val chart = LineChartView(ctx).apply {
            color = C.green; minY = 0f; maxY = 100f
            values = t.energySeries.map { it.second.toFloat() }
            labels = t.energySeries.mapIndexed { i, p -> if (i == 0 || i == t.energySeries.size - 1 || i % 4 == 0) clock(p.first) else "" }
            scrub.tip = { i -> t.energySeries.getOrNull(i)?.let { "${clock(it.first)}\nEnergie ${it.second}" } }
        }
        box.add(chart, h = ctx.dp(130), top = 8)
        note(box, "Pornește dimineața de la recuperare (${t.energyStart}) și scade peste zi: puțin doar pentru că ești treaz, mai mult cu efortul și stresul. Un somn bun o reîncarcă.")
    }

    private fun tempDetail(box: LinearLayout) {
        val t = t ?: return
        val tr = RANGES.take(3)
        box.add(ctx.segmented(tr.map { it.first }, tr.indexOfFirst { it.second == tempDays }.coerceAtLeast(0), C.yellow) { i -> tempDays = tr[i].second; rTemp.rebuild() })
        val chart = LineChartView(ctx).apply { color = C.yellow; dots = tempDays <= 30; yAxis = true; unit = "°C"; baseline = 0f; minY = -1.5f; maxY = 1.5f }
        box.add(chart, h = ctx.dp(150), top = 10)
        app.bg({ if (tempDays <= 30) t.history.takeLast(tempDays) else app.repo.history(tempDays) }) { h ->
            chart.values = h.map { it.tempDev?.toFloat() }
            chart.labels = sparseLabels(h.map { it.dayStart })
            chart.scrub.tip = { i -> h.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.tempDev?.let { "%+.1f °C · %s".format(it, tempWord(it)) } ?: "fără date") } }
        }
        val td = t.day.tempDev
        note(box, if (td != null) "Azi-noapte: %+.1f °C față de media ta din nopțile anterioare (linia punctată = media).".format(td)
            else "Încă nu am abaterea (" + tempStatus(t) + "). Am nevoie de temperatura din cel puțin 3 nopți anterioare, din memoria brățării.")
        note(box, "Senzorul măsoară pielea, nu temperatura corpului, așa că arăt doar diferența față de tine. Peste +0.5 °C poate însemna început de răceală, alcool sau o cameră prea caldă.")
    }

    private fun activeDetail(box: LinearLayout) {
        val t = t ?: return
        title(box, "Minute active · 7 zile")
        val w = t.history.takeLast(7)
        val chart = BarChartView(ctx).apply {
            values = t.activeWeek.map { it?.toFloat() }
            colors = listOf(C.strain); target = 90f
            labels = w.map { dayLabel(it.dayStart) }
            scrub.tip = { i -> w.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (t.activeWeek.getOrNull(i)?.let { "$it minute active" } ?: "fără date") } }
        }
        box.add(chart, h = ctx.dp(120), top = 8)
        val wk = t.activeWeek.filterNotNull().sum()
        note(box, "Săptămâna asta: $wk minute (recomandat: cel puțin 150). Socotesc minutele în care te miști susținut, fără somn.")
    }

    // ------------------------------------------------------------- alarmă
    private fun renderAlarm() {
        val p = app.repo.prefs
        alarmTime.text = "%02d:%02d".format(p.alarmMin / 60, p.alarmMin % 60)
        alarmTime.setTextColor(if (p.alarmOn) C.text else C.sub)
        if (alarmSwitch.isChecked != p.alarmOn) alarmSwitch.isChecked = p.alarmOn
        val from = p.alarmMin - p.alarmWindow
        alarmSub.text = if (p.alarmOn) "trezire între %02d:%02d și %02d:%02d · %s".format((from + 1440) % 1440 / 60, (from + 1440) % 60, p.alarmMin / 60, p.alarmMin % 60, daysText(p.alarmDays)) else "oprită"
        // bara: 04:00 → 10:00, zona = fereastra blândă, punctul = ora alarmei
        fun fr(m: Int) = ((m - 240).toFloat() / 360f).coerceIn(0f, 1f)
        alarmBar.zone = if (p.alarmWindow > 0) fr(p.alarmMin - p.alarmWindow) to fr(p.alarmMin) else null
        alarmBar.zoneColor = C.sleep
        alarmBar.marker = fr(p.alarmMin)
        alarmBar.markerColor = if (p.alarmOn) C.sleep else C.sub
        alarmBar.refresh()
        alarmDetail.removeAllViews()
        if (!alarmOpen) return
        val box = ctx.vbox { background = rounded(C.card2, dp(14).toFloat()); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        box.add(ctx.button("Schimbă ora", C.sleep, filled = false) {
            TimePickerDialog(ctx, { _, h, m -> p.alarmMin = h * 60 + m; app.alarm.rearm(); renderAlarm() }, p.alarmMin / 60, p.alarmMin % 60, true).show()
        })
        title(box, "Fereastra de trezire blândă", 12)
        box.add(ctx.segmented(listOf("fără", "15 min", "30 min", "45 min"), listOf(0, 15, 30, 45).indexOf(p.alarmWindow).coerceAtLeast(0), C.sleep) { i ->
            p.alarmWindow = listOf(0, 15, 30, 45)[i]; renderAlarm()
        }, top = 6)
        title(box, "Zilele", 12)
        val names = listOf("L", "Ma", "Mi", "J", "V", "S", "D")
        box.add(ctx.hbox {
            names.forEachIndexed { i, n ->
                val on = (p.alarmDays shr i) and 1 == 1
                add(ctx.label(n, 13f, if (on) C.bg else C.sub, BOLD).apply {
                    gravity = Gravity.CENTER
                    background = rounded(if (on) C.sleep else C.card, dp(16).toFloat())
                    setPadding(0, dp(8), 0, dp(8))
                    setOnClickListener { p.alarmDays = p.alarmDays xor (1 shl i); app.alarm.rearm(); renderAlarm() }
                }, 0, weight = 1f)
                if (i < 6) addView(View(ctx), LinearLayout.LayoutParams(dp(4), 1))
            }
        }, top = 6)
        box.add(ctx.button("Testează vibrația", C.sleep) {
            if (app.hr.canBuzz) app.hr.buzz() else android.widget.Toast.makeText(ctx, "Conectează mai întâi brățara", android.widget.Toast.LENGTH_SHORT).show()
        }, top = 12)
        note(box, "Cum funcționează: în fereastra dinaintea orei, când pulsul arată că ești în somn ușor, brățara vibrează ușor pe mână. Dacă nu te-a trezit până atunci, la ora aleasă vibrează alarma programată în brățară, chiar dacă telefonul nu e lângă tine. Aplicația trebuie să ruleze noaptea (vezi Setări → optimizarea bateriei).")
        alarmDetail.add(box, top = 10)
    }

    private fun daysText(mask: Int): String = when (mask) {
        0b1111111 -> "zilnic"; 0b0011111 -> "Lu–Vi"; 0b1100000 -> "weekend"
        else -> listOf("L", "Ma", "Mi", "J", "V", "S", "D").filterIndexed { i, _ -> (mask shr i) and 1 == 1 }.joinToString(" ")
    }

    // ------------------------------------------------------------- vârsta corpului
    private fun renderAge() {
        val b = t?.bodyAge
        val days = t?.history?.count { it.hrv != null } ?: 0
        if (b == null) {
            ageValue.text = "–"; ageValue.setTextColor(C.sub)
            ageSub.text = "se strâng date ($days / 7 nopți)"
        } else {
            val diff = b.age - b.realAge
            ageValue.text = "%.1f".format(b.age)
            ageValue.setTextColor(if (diff <= 0) C.green else if (diff < 3) C.yellow else C.red)
            ageSub.text = (if (diff <= 0) "cu %.1f ani mai tânăr".format(-diff) else "cu %.1f ani peste vârstă".format(diff)) + " · ritm %.1f×".format(b.pace)
        }
        // bara: vârsta reală ±12 ani; punctul = vârsta corpului, linia = vârsta din buletin
        val real = app.repo.prefs.age
        ageBar.three = true
        ageBar.line = 0.5f
        ageBar.marker = b?.let { ((it.age - real + 12) / 24.0).toFloat().coerceIn(0f, 1f) }
        ageBar.markerColor = ageValue.currentTextColor
        ageBar.refresh()
        ageAxM.text = "linia = $real ani"
        ageDetail.removeAllViews()
        if (!ageOpen) return
        val box = ctx.vbox { background = rounded(C.card2, dp(14).toFloat()); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        box.add(AgeOrbView(ctx).apply {
            big = b?.let { "%.1f".format(it.age) } ?: "–"
            caption = "ANI · VÂRSTA CORPULUI"
            val diff = b?.let { it.age - it.realAge }
            sub = when { diff == null -> "se strâng date"; diff <= 0 -> "cu %.1f ani mai tânăr".format(-diff); else -> "cu %.1f ani peste vârstă".format(diff) }
            subColor = if (diff == null) C.sub else if (diff <= 0) C.green else C.yellow
        }, h = ctx.dp(260))
        if (b == null) {
            note(box, "Am nevoie de cel puțin 7 nopți cu brățara ca să estimez vârsta corpului. Setează-ți vârsta reală în Setări (acum: ${app.repo.prefs.age} ani).", 0)
        } else {
            title(box, "Vârsta din buletin: ${b.realAge} · vârsta corpului: %.1f".format(b.age))
            b.factors.forEach { f ->
                box.add(ctx.hbox {
                    add(ctx.vbox { addView(ctx.label(f.name, 13f, C.text, BOLD)); addView(ctx.label(f.detail, 11f, C.sub)) }, 0, weight = 1f)
                    addView(ctx.label((if (f.years <= 0) "−" else "+") + "%.1f ani".format(kotlin.math.abs(f.years)), 14f, if (f.years <= 0) C.green else C.yellow, BLACK))
                }, top = 10)
            }
            note(box, "Ritmul arată cât de repede „îmbătrânește” corpul față de calendar (sub 1× = mai lent). Estimare orientativă din ${b.days} nopți, bazată pe studii publice despre VO₂max, puls în repaus, HRV, activitate și somn. Nu e diagnostic medical.", 12)
        }
        ageDetail.add(box, top = 10)
    }
}
