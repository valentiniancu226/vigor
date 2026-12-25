package ro.vigor.app.ui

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
import ro.vigor.app.data.HrvDrivers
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
        val pad = if (marker != null) dp(9).toFloat() else 0f
        val h = dp(4).toFloat()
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
/** Sub atâtea minute cu puls nu are sens să alegi pe grafic ora trezirii. */
private const val MIN_PICK_MINUTES = 30

class TodayScreen(ctx: Context, private val openSettings: () -> Unit) : Screen(ctx) {
    private var t: Today? = null
    private var hrvDays = 30
    private var sleepDays = 7
    private var tempDays = 30
    private var rhrDays = 30
    private fun rangeTip(p: ro.vigor.app.data.Repository.LongPt): String {
        val f = java.text.SimpleDateFormat("d MMM yyyy", RO)
        return f.format(java.util.Date(p.start)) + " – " + f.format(java.util.Date(p.end))
    }

    // ---- antetul: data, vremea și bateria; în dreapta setările ----
    private val dateLbl = ctx.label("", 15f, C.text, BLACK, caps = true).apply { maxLines = 1 }
    private val batteryIcon = BatteryIcon(ctx)
    private val batteryPct = ctx.label("", 13f, C.sub)

    // ---- vremea (Open-Meteo): acum, în antet; apăsat = orele următoare și prognoza pe zile ----
    private val wIcon = WeatherIcon(ctx).apply {
        // fără culori în antet: aici doar cifrele zilei au culoare
        setLayerType(View.LAYER_TYPE_SOFTWARE, Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) }) })
        visibility = View.GONE
    }
    private val wNow = ctx.label("", 13f, C.sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val wSub = ctx.label("", 13f, C.sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val wHours = ctx.hbox(Gravity.CENTER_VERTICAL)
    private val wMore = ctx.vbox()
    private var weather: ro.vigor.app.data.Weather.Now? = null
    private val weatherCard = ctx.vbox {
        background = ctx.tileBg()
        setPadding(dp(16), dp(12), dp(14), dp(14))
        visibility = View.GONE
        add(ctx.hbox { add(wSub, 0, weight = 1f); add(wHours) })
        add(wMore)
        setOnClickListener { visibility = View.GONE }
    }
    private val status = ctx.label("", 12f, C.sub)
    private val updateBanner = ctx.vbox()

    private fun wakeAt(ts: Long) {
        app.bg({ app.repo.endSleepAt(ts) }) { st ->
            val pr = app.repo.prefs
            val learned = if (pr.wakeSamples > 0 && pr.wakeRise > 0) "\nÎnvăț tiparul tău (${pr.wakeSamples}× apăsat): la trezire pulsul îți crește cu ~%.0f bpm".format(pr.wakeRise) else ""
            android.widget.Toast.makeText(ctx, (if (st != null) "Somn salvat: ${clock(st)} – ${clock(ts)}" else "Nu am găsit somn în pulsul din ultimele 16 ore") + learned, android.widget.Toast.LENGTH_LONG).show()
            app.bump()
        }
    }

    // ---- omul din mijloc, cu recuperarea, pulsul, energia și efortul în jur (somnul are placa lui) ----
    private val figure = BodyFigure(ctx).apply {
        onPick = { s -> when (s) {
            BodyFigure.Spot.RECOVERY -> toggle("recovery")
            BodyFigure.Spot.ENERGY -> toggle("stress")
            BodyFigure.Spot.EFFORT -> toggle("effort")
            // pulsul deschide graficul pulsului
            BodyFigure.Spot.PULSE -> toggle("pulse")
            // apăsat pe corp: fereastra se strânge și revin plăcile
            null -> closeWindow()
        } }
    }
    private val headline = ctx.label("", 17f, C.text, BOLD).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val advice = ctx.label("", 13.5f, C.sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }

    // ---- cadranele de sus (sau omul, dacă l-a ales în Setări) și rândul cu pulsul și energia ----
    private val dials = ScoreDials(ctx).apply {
        onPick = { d -> toggle(when (d) { ScoreDials.D.SLEEP -> "sleep"; ScoreDials.D.RECOVERY -> "recovery"; ScoreDials.D.EFFORT -> "effort" }) }
    }
    private val liveDot = LiveDot(ctx)
    private val pulseVal = ctx.label("–", 21f, C.sub, BLACK)
    private val energyVal = ctx.label("–", 21f, C.sub, BLACK)
    private val strip = ctx.hbox {
        fun cell(name: String, value: TextView, unit: String, key: String, dot: View?) = ctx.hbox {
            background = rounded(T.tile, dp(R_CARD).toFloat())
            setPadding(dp(14), dp(8), dp(14), dp(8))
            if (dot != null) add(dot, dp(7), dp(7)).also { (it.layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8) }
            add(ctx.caption(name), 0, weight = 1f)
            addView(value); addView(ctx.label(unit, 12f, C.sub).apply { setPadding(dp(3), dp(4), 0, 0) })
            setOnClickListener { toggle(key) }
        }
        add(cell("Puls", pulseVal, "bpm", "pulse", liveDot), 0, weight = 1f)
        add(cell("Energie", energyVal, "%", "stress", null), 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8) }
    }

    // ---- plăcile, trei pe rând; cea apăsată se deschide într-o fereastră care iese din simbolul ei ----
    /** O măsurătoare: ca rând în listă (sub cadrane) sau ca placă (sub om). [color] e doar pentru graficele ei; simbolul rămâne neutru. */
    private inner class Tile(val key: String, private val glyph: G, val color: Int, private val name: String) {
        private val values = List(2) { ctx.label("–", 21f, C.text, BLACK).apply { maxLines = 1 } }
        private val units = List(2) { ctx.label("", 12f, C.sub).apply { maxLines = 1 } }
        private val ref = ctx.label("", 11.5f, C.sub).apply { maxLines = 1; gravity = Gravity.END }
        private val mark = TrendMark(ctx)
        private val icons = List(2) { GlyphIcon(ctx, glyph, T.label) }
        /** simbolul din care iese fereastra */
        val icon get() = icons[if (withFigure) 1 else 0]
        val row = ctx.hbox {
            setPadding(dp(14), 0, dp(12), 0)
            add(icons[0], dp(19), dp(19))
            add(ctx.caption(name).apply { setPadding(dp(14), 0, 0, 0) }, 0, weight = 1f)
            add(ctx.vbox(Gravity.END) {
                add(ctx.hbox(Gravity.BOTTOM) { addView(values[0].apply { setLineSpacing(0f, 1f); includeFontPadding = false }); addView(units[0].apply { setPadding(dp(3), 0, 0, 0) }) }, LinearLayout.LayoutParams.WRAP_CONTENT)
                add(ref, LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            add(mark, dp(9), dp(9)).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(10) }
            setOnClickListener { toggle(key) }
        }
        val card = ctx.vbox {
            background = rounded(T.tile, dp(R_CARD).toFloat())
            setPadding(dp(12), dp(11), dp(6), dp(9))
            add(icons[1], dp(18), dp(18))
            add(ctx.caption(name, 11.5f, C.sub), top = 8)
            add(ctx.hbox(Gravity.BOTTOM) { addView(values[1]); addView(units[1].apply { setPadding(dp(3), 0, 0, dp(3)) }) })
            setOnClickListener { toggle(key) }
        }
        /** [ref] = cu ce se compară; [dir] = peste (1) sau sub (-1) obișnuit, [good] = dacă asta e bine. */
        fun set(v: String, u: String, ref: String = "", dir: Int = 0, good: Boolean? = null) {
            values.forEach { it.text = v; it.setTextColor(if (v == "–") C.sub else C.text) }
            units.forEach { it.text = if (v == "–") "" else u }
            this.ref.text = ref; this.ref.visibility = if (ref.isEmpty()) View.GONE else View.VISIBLE
            mark.set(if (v == "–") 0 else dir, when (good) { true -> C.green; false -> C.yellow; null -> C.sub })
        }
    }
    /** true = omul în mijloc și plăcile; false = cadranele și lista (din 3.32) */
    private var withFigure = false
    private val tSleep = Tile("sleep", G.MOON, C.sleep, "Somn")
    private val tHrv = Tile("hrv", G.HRV, C.hrv, "HRV")
    private val tRhr = Tile("rhr", G.HEART, C.hrv, "Repaus")
    private val tResp = Tile("resp", G.WIND, C.hrv, "Respirație")
    private val tSpo2 = Tile("spo2", G.DROP, C.hrv, "SpO₂")
    private val tLoad = Tile("load", G.LOAD, C.strain, "Cardio")
    private val tTemp = Tile("temp", G.TEMP, C.hrv, "Piele")
    private val tActive = Tile("active", G.BOLT, C.strain, "Activ")
    private val tAge = Tile("age", G.AGE, C.green, "Vârsta")
    private val tiles = listOf(tSleep, tHrv, tRhr, tResp, tSpo2, tLoad, tTemp, tActive, tAge)

    // ---- detaliile: în fereastra de peste plăci, unul singur odată ----
    private val grid = ctx.vbox()
    private val rows get() = tiles.filter { it !== tSleep }   // somnul are cadranul lui
    private val window = TileWindow(ctx, grid)
    /** Așază pagina după alegerea din Setări: cadrane și listă sau omul și plăcile. */
    private fun arrange() {
        withFigure = app.repo.prefs.homeFigure
        figure.visibility = if (withFigure) View.VISIBLE else View.GONE
        dials.visibility = if (withFigure) View.GONE else View.VISIBLE
        strip.visibility = dials.visibility
        for (v in listOf(headline, advice)) v.gravity = if (withFigure) Gravity.CENTER else Gravity.START
        grid.removeAllViews()
        if (withFigure) {
            grid.background = null
            tiles.chunked(3).forEachIndexed { r, line ->
                grid.add(ctx.hbox {
                    line.forEachIndexed { i, x ->
                        (x.card.parent as? LinearLayout)?.removeView(x.card)
                        add(x.card, 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = if (i == 0) 0 else dp(8) }
                    }
                }, top = if (r == 0) 0 else 8)
            }
        } else {
            grid.background = rounded(T.tile, ctx.dp(R_CARD).toFloat())
            rows.forEachIndexed { i, x ->
                if (i > 0) grid.add(View(ctx).apply { setBackgroundColor(C.line) }, h = 1).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = ctx.dp(47) }
                grid.add(x.row, h = rowH)
            }
        }
    }
    private var rowH = ctx.dp(48)
    /** Rândurile listei iau înălțimea rămasă, între 42 și 68 dp. */
    private fun fitRows(h: Int): Boolean {
        val v = ((h - rows.size) / rows.size).coerceIn(ctx.dp(42), ctx.dp(68))
        if (v == rowH) return false
        rowH = v
        rows.forEach { it.row.layoutParams.height = v; it.row.forceLayout() }
        grid.forceLayout(); window.forceLayout(); col.forceLayout()
        return true
    }
    private var openKey: String? = null
    /** Ziua aleasă pe barele din panou (începutul ei); null = azi. */
    private var pickedDay: Long? = null
    /** Datele zilei alese, în aceeași formă ca pentru azi, ca panoul și detaliile să le arate la fel. */
    private var picked: Today? = null
    /** Ce arată panoul deschis: ziua aleasă sau azi. */
    private val shown: Today? get() = picked ?: t
    private fun isToday() = pickedDay == null
    /** [t], cu tot ce ține de o singură zi înlocuit cu datele zilei [day]. Citește din baza de date, deci nu pe firul ecranului. */
    private fun forDay(t: Today, day: Long): Today? {
        val i = t.history.indexOfFirst { it.dayStart == day }
        val d = t.history.getOrNull(i) ?: return null
        val back = t.history.size - 1 - i
        val ex = app.repo.extras(d)
        return t.copy(day = d, resp = ex.resp, respBase = ex.respBase, restless = ex.restless,
            spo2 = d.sleep?.session?.let { app.repo.nightSpo2(it) },
            activeMin = t.activeWeek.getOrNull(t.activeWeek.size - 1 - back),
            loadAcute = t.loadSeries.getOrNull(t.loadSeries.size - 1 - back)?.second,
            loadChronic = t.chronicSeries.getOrNull(t.chronicSeries.size - 1 - back))
    }

    private fun pickDay(day: Long) {
        val t = t ?: return
        if (day == t.day.dayStart) { pickedDay = null; picked = null; renderDetail(); return }
        pickedDay = day
        app.bg({ forDay(t, day) }) { p -> if (pickedDay == day && p != null) { picked = p; renderDetail() } }
    }
    private val builders: Map<String, (LinearLayout) -> Unit> by lazy {
        mapOf<String, (LinearLayout) -> Unit>(
            "effort" to ::effortDetail,
            "pulse" to ::liveDetail,
            "recovery" to ::recoveryDetail,
            "stress" to { b -> if (SHOW_STRESS) { stressDetail(b); b.add(ctx.space(14), h = ctx.dp(18)) }; energyDetail(b) },
        ) + tiles.associate { it.key to { b: LinearLayout -> tilePanel(it, b) } }
    }
    /** Deschide sau închide detaliul [key]. */
    private fun toggle(key: String) {
        openKey = if (openKey == key || t == null) null else key
        pickedDay = null; picked = null
        val k = openKey
        if (k == null) { window.close(); renderMessage(); return }
        window.toTop()
        renderDetail()
        if (!window.isOpen) window.open(tiles.find { it.key == k }?.icon)
        reveal(window)
    }
    private fun closeWindow(): Boolean {
        if (!window.isOpen) return false
        toggle(openKey ?: return false); return true
    }
    /** Butonul Înapoi al telefonului închide întâi fereastra. */
    override fun onBack() = closeWindow()
    /** Reconstruiește detaliul deschis (la date noi sau la schimbarea intervalului). */
    private fun reopen() = renderDetail()
    private fun renderDetail() = window.whenIdle(::buildDetail)
    private fun buildDetail() {
        // la închidere, fereastra se strânge cu tot cu ce arăta
        val build = builders[openKey ?: return] ?: return
        if (t == null) return
        (explorer.parent as? LinearLayout)?.removeView(explorer)
        (explorerTitle.parent as? LinearLayout)?.removeView(explorerTitle)
        (explorerStats.parent as? LinearLayout)?.removeView(explorerStats)
        window.fill(build)
        renderMessage()
    }
    /** Derulează pagina doar cât să se vadă toată fereastra. */
    private fun reveal(host: View) = scroll.post {
        val over = host.bottom + ctx.dp(16) - (scroll.scrollY + scroll.height)
        if (over > 0) scroll.smoothScrollBy(0, minOf(over, host.top - ctx.dp(8) - scroll.scrollY).coerceAtLeast(0))
        else if (host.top < scroll.scrollY) scroll.smoothScrollTo(0, host.top - ctx.dp(8))
    }

    // ---- panoul unei plăci: ultimele zile, apoi detaliile, mai jos la derulare. Ce înseamnă cifra scrie sub om, nu aici. ----
    private fun tilePanel(tile: Tile, box: LinearLayout) {
        val t = t ?: return
        val more: ((LinearLayout) -> Unit)? = when (tile.key) {
            "sleep" -> ::sleepDetail; "hrv" -> ::hrvDetail; "rhr" -> ::rhrDetail; "spo2" -> if (shown?.spo2?.pct == null) null else ::spo2Detail
            "load" -> ::effortDetail; "temp" -> ::tempDetail; "age" -> ::ageDetail
            else -> null
        }
        if (tile.key == "age") { ageSummary(box); more?.invoke(box); return }
        val days = t.history.takeLast(if (tile.key == "active") 7 else 14)
        val bars = TrendBars(ctx).apply {
            color = tile.color; fromZero = tile.key == "sleep" || tile.key == "active"; if (tile.key == "spo2") scale = 90f..100f
            firstLabel = days.firstOrNull()?.let { tipDate(it.dayStart) } ?: ""
            format = when (tile.key) {
                "sleep" -> { v -> clockDur(v.roundToInt()) }
                "load", "resp" -> { v -> "%.1f".format(v) }
                "temp" -> { v -> "%+.1f".format(v) }
                else -> { v -> "%.0f".format(v) }
            }
        }
        // singure, barele sunt mai înalte; altfel lasă să se vadă că mai urmează ceva dedesubt
        box.add(bars, h = ctx.dp(if (more == null) 220 else 160))
        when (tile.key) {
            "sleep" -> bars.values = days.map { it.sleep?.asleepMin?.toFloat() }
            "hrv" -> bars.values = days.map { it.hrv?.rmssd?.toFloat() }
            "rhr" -> bars.values = days.map { it.hrv?.restingHr?.takeIf { v -> v > 0 }?.toFloat() }
            "load" -> bars.values = t.loadSeries.takeLast(14).map { p -> p.second?.let { effort13(it).toFloat() } }
            "temp" -> bars.values = days.map { it.tempDev?.toFloat() }
            "active" -> bars.values = t.activeWeek.map { it?.toFloat() }
            "resp" -> app.bg({ days.map { d -> d.sleep?.session?.let { app.repo.respFor(it) } } }) { h -> bars.values = h.map { it?.toFloat() }; selectPicked(bars, days) }
            "spo2" -> app.bg({ app.repo.spo2History(14) }) { h -> bars.values = h.map { it.second?.pct?.toFloat() }; selectPicked(bars, days) }
        }
        selectPicked(bars, days)
        bars.onPick = { i -> days.getOrNull(i)?.let { pickDay(it.dayStart) } }
        if (more != null) { box.add(ctx.space(1), h = ctx.dp(14)); more(box) }
    }
    private fun selectPicked(bars: TrendBars, days: List<ro.vigor.app.data.DaySummary>) {
        bars.sel = days.indexOfFirst { it.dayStart == pickedDay }.takeIf { it >= 0 } ?: (days.size - 1)
    }

    private fun clockDur(min: Int) = "%d:%02d".format(min / 60, min % 60)

    /** Ce scrie sub om cât timp e deschisă o fereastră: cifra apăsată și, pe scurt, ce înseamnă pentru tine. */
    private class Brief(val title: String, val line: String, val good: Boolean? = null)

    private fun brief(key: String, t: Today): Brief {
        val d = t.day; val s = d.sleep; val hrv = d.hrv
        return when (key) {
            "sleep" -> if (s == null) Brief("Somn", "Niciun somn înregistrat.") else {
                val miss = s.needMin - s.asleepMin
                Brief("Somn: ${clockDur(s.asleepMin)} ore", if (miss <= 0) "Ai dormit cât ai nevoie." else "Cu ${clockDur(miss)} sub cât ai nevoie.", miss <= 30)
            }
            "hrv" -> {
                val base = d.baselineHrv
                val diff = if (hrv != null && base != null) hrv.rmssd / base - 1 else null
                Brief(hrv?.let { "HRV: ${it.rmssd.roundToInt()} ms" } ?: "HRV", when {
                    hrv == null -> "Apare după o noapte cu brățara."
                    diff == null || base == null -> "Media ta apare după 3 nopți."
                    else -> (if (diff > 0.05) "Peste media ta de " else if (diff < -0.05) "Sub media ta de " else "Ca de obicei, media ta e ") + "${base.roundToInt()} ms."
                }, diff?.let { it >= -0.05 })
            }
            "rhr" -> {
                val v = hrv?.restingHr?.takeIf { it > 0 }; val b = d.baselineRhr?.roundToInt()
                val df = if (v != null && d.baselineRhr != null) (v - d.baselineRhr).roundToInt() else null
                Brief(v?.let { "Puls în repaus: $it bpm" } ?: "Puls în repaus", when {
                    v == null -> "Apare după o noapte cu brățara."
                    df == null -> "Media ta apare după câteva nopți."
                    df >= 2 -> "Cu $df peste media ta de $b."
                    df <= -2 -> "Cu ${-df} sub media ta de $b, semn bun."
                    else -> "Ca de obicei, media ta e $b."
                }, df?.let { it < 3 })
            }
            "pulse" -> Brief(figure.bpm.takeIf { it > 0 }?.let { "Puls acum: $it bpm" } ?: "Puls", if (figure.bpm > 0) d.hrv?.restingHr?.takeIf { it > 0 }?.let { "În repaus ai $it." } ?: "" else "Brățara nu trimite acum.")
            "resp" -> {
                val rr = t.resp; val b = t.respBase
                Brief(rr?.let { "Respirație: %.1f pe minut".format(it) } ?: "Respirație", when {
                    rr == null -> "Apare după o noapte cu brățara."
                    b == null -> "Media ta apare după 3 nopți."
                    rr > b + 1.5 -> "Peste media ta de %.1f.".format(b)
                    else -> "Normală, media ta e %.1f.".format(b)
                }, if (rr != null && b != null) rr <= b + 1.5 else null)
            }
            "spo2" -> {
                val o = t.spo2
                Brief(o?.pct?.let { "Oxigen din sânge: $it%" } ?: "Oxigen din sânge", when {
                    o?.pct != null -> if (o.min == o.max) "La fel toată noaptea." else "În timpul nopții, între ${o.min} și ${o.max}%."
                    s == null -> "Apare după o noapte cu brățara."
                    else -> "Brățara n-a reușit să îl măsoare."
                }, if ((o?.pct ?: 0) >= 95) true else null)
            }
            "load" -> {
                val a = t.loadAcute; val c = t.loadChronic
                val q = if (a != null && c != null && c >= 0.5) a / c else null
                Brief(a?.let { "Cardio: %.1f din 13".format(effort13(it)) } ?: "Încărcare cardio", when {
                    q == null -> if (isToday()) "Strâng date: ${t.loadDays} din ${Insights.LOAD_MIN_MONTH} zile." else "Prea puține zile până atunci."
                    q < 0.8 -> "În scădere față de ultima lună."
                    q <= 1.3 -> "Echilibrată față de ultima lună."
                    q <= 1.5 -> "Crește repede față de ultima lună."
                    else -> "Prea mult față de ultima lună."
                }, q?.takeIf { it >= 0.8 }?.let { it <= 1.3 })
            }
            "temp" -> Brief(d.tempDev?.let { "Piele: %+.1f °C".format(it) } ?: "Temperatura pielii",
                d.tempDev?.let { tempWord(it).replaceFirstChar { c -> c.uppercase() } + " față de nopțile tale." } ?: tempStatus(t).replaceFirstChar { c -> c.uppercase() } + ".",
                d.tempDev?.let { kotlin.math.abs(it) < 0.5 })
            "active" -> {
                val wk = t.activeWeek.filterNotNull().sum(); val am = t.activeMin ?: 0
                Brief("Minute active: $am din 30", if (isToday()) "$wk minute în ultimele 7 zile." else if (am >= 30) "Obiectiv atins." else "Sub obiectivul zilei.", if (am >= 30) true else null)
            }
            "age" -> Brief(t.bodyAge?.let { "Vârsta corpului: %.0f ani".format(it.age) } ?: "Vârsta corpului", t.bodyAge?.let {
                val x = it.age - it.realAge; if (x <= 0) "Cu %.1f ani mai tânăr decât în acte.".format(-x) else "Cu %.1f ani peste vârsta din acte.".format(x)
            } ?: "Apare după 7 nopți cu brățara.", t.bodyAge?.let { it.age <= it.realAge })
            "recovery" -> Brief(d.recovery?.let { "Recuperare: $it%" } ?: "Recuperare", d.recovery?.let {
                if (it >= 67) "Ești odihnit, poți trage tare." else if (it >= 34) "O zi obișnuită pentru tine." else "Corpul cere o zi ușoară."
            } ?: "Apare după o noapte cu brățara.", d.recovery?.let { if (it >= 67) true else if (it < 34) false else null })
            "effort" -> Brief("Efort: ${effortText(d.strain)} din 13", effortTarget13(d.recovery)?.let { "Potrivit azi: %.0f–%.0f.".format(it.first, it.second) } ?: "Se adună peste 110 bpm.")
            else -> Brief(t.energyNow?.let { "Energie: $it%" } ?: "Energie", t.energyStart?.let { "La trezire aveai $it%." } ?: "Apare după somnul nopții.")
        }
    }
    private fun effortText(strain: Double) = "%.1f".format(effort13(strain)).removeSuffix(",0").removeSuffix(".0")

    // ---- exploratorul de puls (în fereastra pulsului) ----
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

    init {
        col.setPadding(ctx.dp(16), ctx.dp(6), ctx.dp(16), ctx.dp(10))
        col.add(ctx.hbox(Gravity.CENTER_VERTICAL) {
            add(ctx.vbox {
                addView(dateLbl)
                add(ctx.hbox {
                    add(ctx.hbox {
                        add(wIcon, dp(18), dp(18))
                        add(wNow.apply { setPadding(dp(5), 0, dp(12), 0); visibility = View.GONE })
                        setOnClickListener { weatherCard.visibility = if (weatherCard.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
                    })
                    add(batteryIcon, dp(17), dp(17))
                    add(batteryPct.apply { setPadding(dp(4), 0, 0, 0) })
                }, top = 2)
            }, 0, weight = 1f)
            add(GlyphIcon(ctx, G.TOOLS, C.sub).apply { setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = "Setări"; setOnClickListener { openSettings() } }, dp(42), dp(42))
                .also { (it.layoutParams as LinearLayout.LayoutParams).rightMargin = -dp(10) }
        })
        col.add(weatherCard, top = 10)
        col.add(status, top = 6)
        col.add(updateBanner)

        col.add(figure, top = 4)
        col.add(dials, top = 14)
        col.add(headline, top = 14)
        col.add(advice, top = 1)
        col.add(strip, top = 12)
        arrange()

        // Stresul e ascuns din 3.19, la cererea lui Valentin („nu mă ajută”); se calculează mai departe pentru energie
        // și jurnal. SHOW_STRESS = true îl readuce în detaliul energiei.
        col.add(window, top = 8)

        // omul sau lista ia înălțimea rămasă, ca toată pagina să încapă fără derulare
        scroll.fit = { h ->
            var used = col.paddingTop + col.paddingBottom
            for (i in 0 until col.childCount) { val v = col.getChildAt(i); if (v.visibility != View.GONE) {
                val lp = v.layoutParams as LinearLayout.LayoutParams
                used += lp.topMargin + lp.bottomMargin + if (v === (if (withFigure) figure else window)) 0 else v.measuredHeight
            } }
            if (withFigure) figure.fitTo(h - used) else fitRows(h - used)
        }

        watch(app.hr.live.observe { renderLive() })
        watch(app.hr.state.observe { renderLive() })
        watch(app.hr.recent.observe { if (openKey == "pulse") explorer.tick() })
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

    override fun onShow() {
        if (withFigure != app.repo.prefs.homeFigure) { closeWindow(); arrange() }
        load()
    }

    private fun load() {
        val day = pickedDay
        loadedAt = System.currentTimeMillis()
        app.bg({ val r = Insights.today(app.repo); r to day?.let { forDay(r, it) } }) { (r, p) ->
            t = r
            // dacă între timp s-a ales altă zi, rămâne aceea
            if (pickedDay == day) { picked = p; if (p == null) pickedDay = null }
            render(r)
        }
    }

    private fun loadWeather() {
        if (weather == null) ro.vigor.app.data.Weather.cached(ctx)?.let { renderWeather(it) }
        ro.vigor.app.data.Weather.refresh(ctx) { renderWeather(it ?: return@refresh) }
    }

    private fun renderWeather(w: ro.vigor.app.data.Weather.Now) {
        weather = w
        wIcon.visibility = View.VISIBLE; wNow.visibility = View.VISIBLE
        wIcon.code = w.code; wIcon.day = w.day
        wNow.text = "${w.temp}° " + ro.vigor.app.data.Weather.text(w.code, w.day).lowercase(RO)
        wSub.text = "↑${w.max}°  ↓${w.min}°" + if (w.rain >= 20) "  ·  ploaie ${w.rain}%" else "  ·  resimțit ${w.feels}°"
        // următoarele 3 ore din 3 în 3 (mini prognoză)
        wHours.removeAllViews()
        val now = System.currentTimeMillis()
        w.hours.filter { it.ts > now }.filterIndexed { i, _ -> i % 3 == 2 }.take(3).forEach { h ->
            wHours.add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
                addView(ctx.label(clock(h.ts).take(2), 11f, T.dim, BOLD).apply { gravity = Gravity.CENTER })
                add(WeatherIcon(ctx).apply { code = h.code; day = h.day }, dp(22), dp(22))
                addView(ctx.label("${h.temp}°", 13f, C.text, BOLD).apply { gravity = Gravity.CENTER })
            }, ctx.dp(38))
        }
        // prognoza pe zile (se deschide la apăsare)
        wMore.removeAllViews()
        val lo = (w.days.minOfOrNull { it.min } ?: w.min).coerceAtMost(w.min)
        val hi = (w.days.maxOfOrNull { it.max } ?: w.max).coerceAtLeast(w.max)
        wMore.add(View(ctx).apply { setBackgroundColor(0x14FFFFFF) }, -1, ctx.dp(1), top = 8)
        val dayName = java.text.SimpleDateFormat("EEEE", RO)
        for (d in w.days) {
            wMore.add(ctx.hbox(Gravity.CENTER_VERTICAL) {
                add(ctx.label(dayName.format(java.util.Date(d.ts)).replaceFirstChar { it.uppercase() }, 14f, C.text, BOLD), 0, weight = 1.1f)
                add(WeatherIcon(ctx).apply { code = d.code }, dp(26), dp(26))
                add(ctx.label(if (d.rain >= 20) "${d.rain}%" else "", 12f, T.blue, BOLD).apply { gravity = Gravity.END }, dp(40))
                add(ctx.label("${d.min}°", 14f, T.dim, BOLD).apply { gravity = Gravity.END }, dp(36))
                add(TempRange(ctx, lo, hi, d.min, d.max), 0, dp(6), weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).setMargins(dp(8), 0, dp(8), 0) }
                add(ctx.label("${d.max}°", 14f, C.text, BOLD), dp(32))
            }, top = 8)
        }
        val info = listOfNotNull(
            w.place.takeIf { it.isNotEmpty() },
            if (w.sunrise > 0) "răsărit ${clock(w.sunrise)}" else null,
            if (w.sunset > 0) "apus ${clock(w.sunset)}" else null,
            "vânt ${w.wind} km/h",
        ).joinToString("  ·  ")
        wMore.add(ctx.label(info, 12f, T.dim, BOLD), top = 10)
        wMore.add(ctx.label("Actualizat la ${clock(w.fetched)} · Open-Meteo", 11f, C.alpha(T.dim, 0.7f)), top = 2)
    }

    private fun renderStatus() {
        val st = app.hr.state.value
        // textul apare doar când e ceva de spus: descărcare din memorie sau brățară deconectată
        val msg = app.hr.syncStatus.value?.takeIf { it.startsWith("Descarc") }
            ?: when {
                st == ConnState.IDLE || st == ConnState.SCANNING -> "Brățara nu e conectată · apasă rotița ca s-o conectezi"
                // legătura se reface singură, dar după 10 minute fără puls trebuie să se vadă
                app.hr.lastPulseTs > 0 && System.currentTimeMillis() - app.hr.lastPulseTs > 10 * 60_000L ->
                    "Fără puls de la brățară din ${tipDate(app.hr.lastPulseTs)}, ${clock(app.hr.lastPulseTs)} · verifică bateria și dacă e pe mână"
                else -> null
            }
        status.text = msg ?: ""
        status.visibility = if (msg == null) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------------- puls
    private fun renderLive() {
        renderStatus()
        val l = app.hr.live.value
        val ok = app.hr.state.value == ConnState.CONNECTED && l.bpm > 0 && System.currentTimeMillis() - l.ts < 15_000
        figure.bpm = if (ok) l.bpm else 0
        figure.set(BodyFigure.Spot.PULSE, if (ok) l.bpm.toString() else "–", if (ok) "bpm" else "", if (ok) C.red else C.sub)
        liveDot.bpm = figure.bpm
        pulseVal.text = if (ok) l.bpm.toString() else "–"; pulseVal.setTextColor(if (ok) C.text else C.sub)
        renderMessage()
        // cât timp ecranul e deschis, energia și efortul se recalculează la 5 minute
        if (loadedAt > 0 && System.currentTimeMillis() - loadedAt > 5 * 60_000L) load()
        batteryIcon.level = l.battery
        batteryPct.text = l.battery?.let { "$it%" } ?: "–"
    }

    private fun liveDetail(box: LinearLayout) {
        box.add(ctx.hbox {
            add(explorerTitle, 0, weight = 1f)
            add(explorerStats)
        })
        box.add(explorer, h = ctx.dp(170), top = 6)
        explorer.tick()
        zones(box)
    }

    private fun rhrDetail(box: LinearLayout) {
        val rhr = LineChartView(ctx).apply { color = C.hrv; dots = rhrDays in 1..30; yAxis = true; unit = "bpm" }
        box.add(ctx.segmented(RANGES.map { it.first }, RANGES.indexOfFirst { it.second == rhrDays }, C.hrv) { i -> rhrDays = RANGES[i].second; reopen() })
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
    }

    private fun zones(box: LinearLayout) {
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
            app.toggleWorkout(); reopen()
        }, top = 12)
    }

    private var msgActive = false
    private var loadedAt = 0L
    /** Textul de sub om: despre fereastra deschisă sau, fără ea, mesajul după cifrele și ora din clipa asta. */
    private fun renderMessage() {
        val t = t ?: return
        openKey?.let { k ->
            val b = brief(k, shown ?: t)
            show(b.title + (pickedDay?.let { " · " + tipDate(it).lowercase(RO).trimEnd('.') } ?: ""), b.line, when (b.good) { true -> C.green; false -> C.yellow; null -> C.sub })
            return
        }
        val m = ro.vigor.app.data.DayMessage.of(ro.vigor.app.data.DayMessage.In(
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), t.day.recovery, t.energyNow,
            effort13(t.day.strain), effortTarget13(t.day.recovery), figure.bpm.takeIf { it > 0 }, msgActive))
        msgActive = m.active
        val name = app.repo.prefs.userName.trim().let { if (it.isEmpty()) "" else ", $it" }
        show(m.title + name, m.line, C.sub)
    }
    private fun show(title: String, line: String, color: Int) {
        if (headline.text.toString() != title) headline.text = title
        if (advice.text.toString() != line) advice.text = line
        advice.setTextColor(color)
    }

    // ------------------------------------------------------------- randare
    private fun render(t: Today) {
        val d = t.day
        renderLive()
        app.todayRecovery.value = d.recovery
        dateLbl.text = java.text.SimpleDateFormat("EEEE, d MMM", RO).format(java.util.Date()).trimEnd('.').uppercase(RO)
        loadWeather()

        // omul cu cifrele și ce urmează azi
        val rec = d.recovery
        figure.set(BodyFigure.Spot.RECOVERY, rec?.let { "$it%" } ?: "–", "", C.recovery(rec))
        val en = t.energyNow
        figure.set(BodyFigure.Spot.ENERGY, en?.let { "$it%" } ?: "–", "", when { en == null -> C.sub; en >= 50 -> C.green; en >= 25 -> C.yellow; else -> C.red })
        figure.set(BodyFigure.Spot.EFFORT, effortText(d.strain), "/13", C.strain)
        energyVal.text = en?.toString() ?: "–"
        energyVal.setTextColor(when { en == null -> C.sub; en >= 25 -> C.text; else -> C.red })
        dials.set(ScoreDials.D.SLEEP, d.sleep?.let { clockDur(it.asleepMin) } ?: "–", "", d.sleep?.let { it.asleepMin / it.needMin.toFloat() } ?: 0f, C.sleep)
        dials.set(ScoreDials.D.RECOVERY, rec?.toString() ?: "–", if (rec == null) "" else "%", (rec ?: 0) / 100f, C.recovery(rec))
        dials.set(ScoreDials.D.EFFORT, effortText(d.strain), "", (effort13(d.strain) / 13).toFloat(), C.strain)

        renderMessage()

        // plăci
        val rhr = d.hrv?.restingHr?.takeIf { it > 0 }
        tSleep.set(d.sleep?.let { clockDur(it.asleepMin) } ?: "–", "ore")
        fun dir(v: Double?, b: Double?, step: Double) = if (v == null || b == null) 0 else if (v >= b + step) 1 else if (v <= b - step) -1 else 0
        val hv = d.hrv?.rmssd; val hb = d.baselineHrv
        val hd = dir(hv, hb, (hb ?: 0.0) * 0.05)
        tHrv.set(hv?.roundToInt()?.toString() ?: "–", "ms", hb?.let { "media ${it.roundToInt()}" } ?: "", hd, hd > 0)
        val rd = dir(rhr?.toDouble(), d.baselineRhr, 2.0)
        tRhr.set(rhr?.toString() ?: "–", "bpm", d.baselineRhr?.let { "media ${it.roundToInt()}" } ?: "", rd, rd < 0)
        val bd = dir(t.resp, t.respBase, 1.0)
        tResp.set(t.resp?.let { "%.1f".format(it) } ?: "–", "/min", t.respBase?.let { "media %.1f".format(it) } ?: "", bd, if (bd > 0) false else null)
        tSpo2.set(t.spo2?.pct?.toString() ?: "–", "%", t.spo2?.takeIf { it.pct != null }?.let { "${it.min}–${it.max}" } ?: "")
        val la = t.loadAcute?.let { effort13(it) }; val lc = t.loadChronic?.let { effort13(it) }
        tLoad.set(la?.let { "%.1f".format(it) } ?: "–", "/13", lc?.let { "media lunii %.1f".format(it) } ?: "", dir(la, lc, 0.5))
        tTemp.set(d.tempDev?.let { "%+.1f".format(it) } ?: "–", "°C", d.tempDev?.let { tempWord(it) } ?: "")
        val am = t.activeMin
        tActive.set(am?.toString() ?: "–", "min", "obiectiv 30", if ((am ?: 0) >= 30) 1 else 0, true)
        val ad = t.bodyAge?.let { dir(it.age, it.realAge.toDouble(), 1.0) } ?: 0
        tAge.set(t.bodyAge?.let { "%.0f".format(it.age) } ?: "–", "ani", t.bodyAge?.let { "în acte ${it.realAge}" } ?: "", ad, ad < 0)

        renderDetail()
    }
    private fun tempWord(v: Double) = when { v >= 0.5 -> "crescută"; v <= -0.5 -> "scăzută"; kotlin.math.abs(v) < 0.3 -> "normală"; else -> "ușor " + (if (v > 0) "peste" else "sub") + " medie" }
    /** De ce nu avem încă abaterea: bază incompletă, brățara n-a trimis nimic sau valori în afara plajei. */
    private fun tempStatus(t: Today): String {
        val nights = t.history.dropLast(1).count { it.tempRaw != null }
        return when {
            t.day.tempRaw != null -> "bază ${nights.coerceAtMost(3)} din 3 nopți"
            t.day.sleep == null -> "fără somn"
            else -> if (isToday()) "lipsește azi-noapte" else "fără date"
        }
    }

    // benzile Garmin/Firstbeat: 0–25 odihnă, 26–50 scăzut, 51–75 mediu, 76–100 ridicat
    private fun stressWord(v: Double) = when { v <= 25 -> "odihnă"; v <= 50 -> "scăzut"; v <= 75 -> "mediu"; else -> "ridicat" }
    private fun stressColor(v: Double) = when { v <= 25 -> C.hrv; v <= 50 -> C.green; v <= 75 -> C.yellow; else -> C.red }

    // ------------------------------------------------------------- detalii
    private fun title(box: LinearLayout, s: String, top: Int = 0) = box.add(ctx.label(s, 13f, C.text, BOLD), top = top)
    private fun note(box: LinearLayout, s: String, top: Int = 8) = box.add(ctx.label(s, 12f, C.sub), top = top)

    private fun hrvDetail(box: LinearLayout) {
        val t = shown ?: return
        if (isToday()) { box.add(ctx.vbox().also(::hrvDrivers), LinearLayout.LayoutParams.MATCH_PARENT); box.add(ctx.space(1), h = ctx.dp(18)) }
        box.add(ctx.segmented(RANGES.map { it.first }, RANGES.indexOfFirst { it.second == hrvDays }, C.hrv) { i -> hrvDays = RANGES[i].second; reopen() })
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
        if (!isToday()) return
        val m = app.openMeasurement.value
        box.add(ctx.button(if (m == null) "Măsurare HRV de dimineață (3 min)" else "Anulează măsurarea", C.hrv, filled = m == null) {
            if (m != null) app.cancelMeasurement()
            else if (app.hr.state.value == ConnState.CONNECTED) app.startMeasurement()
            else android.widget.Toast.makeText(ctx, "Conectează mai întâi brățara", android.widget.Toast.LENGTH_SHORT).show()
            reopen()
        }, top = 10)
    }

    /** Ultimul calcul, ca fereastra să nu clipească la fiecare reconstruire; se reface când apare altă noapte. */
    private var drivers: HrvDrivers.Result? = null
    private var driversFor: Any? = null

    /** Ce îți ridică HRV-ul, din toate nopțile tale. */
    private fun hrvDrivers(box: LinearLayout) {
        val key = listOf(t?.day?.dayStart, t?.day?.hrv?.rmssd, app.repo.importedCount)
        drivers?.let { fillDrivers(box, it) }
        if (key == driversFor) return
        app.bg({ HrvDrivers.analyze(HrvDrivers.nights(app.repo)) }) { r ->
            driversFor = key; drivers = r
            // prin renderDetail, ca fereastra să nu se schimbe sub deget
            if (openKey == "hrv") renderDetail()
        }
    }

    private fun fillDrivers(box: LinearLayout, r: HrvDrivers.Result) {
        title(box, "Ce îți ridică HRV-ul")
        if (r.nights < HrvDrivers.MIN_NIGHTS) { note(box, "Strâng nopți: ${r.nights} din ${HrvDrivers.MIN_NIGHTS}.", 4); return }
        note(box, r.onsetGoal?.let { "Azi încearcă să adormi până la %d:%02d.".format(it / 60, it % 60) }
            ?: if (r.effects.isEmpty()) "Încă nu văd o legătură clară." else "Din ${r.nights} de nopți ale tale.", 4)
        val full = r.effects.maxOfOrNull { maxOf(kotlin.math.abs(it.better), kotlin.math.abs(it.worse)) } ?: 1.0
        for (e in r.effects) {
            val (name, low, high) = when (e.factor) {
                HrvDrivers.Factor.ONSET -> Triple("Când adormi", "devreme", "târziu")
                HrvDrivers.Factor.DURATION -> Triple("Cât dormi", "puțin", "mult")
                HrvDrivers.Factor.AWAKE -> Triple("Cât stai treaz noaptea", "puțin", "mult")
                HrvDrivers.Factor.WEEKEND -> Triple("Ziua", "în săptămână", "vineri, sâmbătă")
                HrvDrivers.Factor.EFFORT -> Triple("Efortul de ieri", "mic", "mare")
            }
            box.add(DriverBar(ctx, name, if (e.highIsGood) low else high, e.worse, if (e.highIsGood) high else low, e.better, full), LinearLayout.LayoutParams.MATCH_PARENT, top = 12)
        }
        val rest = ArrayList<String>()
        if (HrvDrivers.Factor.DURATION in r.unclear) rest += "Cât dormi: fără efect clar în plus."
        if (HrvDrivers.Factor.EFFORT in r.unclear) rest += "Efortul: fără efect clar."
        else if (r.effects.none { it.factor == HrvDrivers.Factor.EFFORT }) rest += "Efortul: strâng nopți, ${r.effortNights.coerceAtMost(HrvDrivers.MIN_NIGHTS - 1)} din ${HrvDrivers.MIN_NIGHTS}."
        if (rest.isNotEmpty()) note(box, rest.joinToString("\n"), 12)
    }

    private fun sleepDetail(box: LinearLayout) {
        val t = shown ?: return
        val s = t.day.sleep
        val need = s?.needMin ?: app.repo.prefs.sleepNeedMin
        if (s != null) {
        title(box, (if (isToday()) "Noaptea trecută · " else "Somnul: ") + "${clock(s.session.start)} – ${clock(s.session.end ?: 0)}")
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
            "Eficiență: ${s.efficiency}%",
            t.restless?.let { "Agitație: $it mișcări" + if (it <= 12) " (liniștit)" else if (it <= 25) " (mediu)" else " (agitat)" },
        ).joinToString(" · "))
        }
        box.add(ctx.segmented(RANGES.map { it.first }, RANGES.indexOfFirst { it.second == sleepDays }, C.sleep) { i -> sleepDays = RANGES[i].second; reopen() }, top = 12)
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
        // o zi trecută fără somn: nu există ce muta pe grafic
        if (s == null && !isToday()) return
        // „Când ai adormit / te-ai trezit?”: tragi mânerele pe graficul nopții și salvezi; Vigor învață din alegerea ta
        val now = System.currentTimeMillis()
        val sess = s?.session?.takeIf { it.id > 0 }
        val pFrom = s?.session?.start?.minus(3 * 3600_000L) ?: (now - 10 * 3600_000L)
        val pTo = if (isToday()) maxOf(now, s?.session?.end ?: now) else minOf(now, (s?.session?.end ?: now) + 3 * 3600_000L)
        val pickTitle = ctx.label(if (sess != null) "Când ai adormit și când te-ai trezit? Trage mânerele pe grafic." else "Când te-ai trezit? Trage cu degetul pe grafic.", 13f, C.text, BOLD)
        box.add(pickTitle, top = 14)
        val picker = WakePickerView(ctx).apply { from = pFrom; to = pTo; selected = s?.session?.end ?: now
            if (sess != null) { twoHandles = true; onset = sess.start } }
        val saveBtn = ctx.label("", 13f, C.sleep, BOLD).apply {
            gravity = Gravity.CENTER; background = rounded(C.alpha(C.sleep, 0.18f), dp(R_BTN).toFloat())
            setPadding(dp(14), dp(9), dp(14), dp(9))
        }
        picker.onChange = { ts -> saveBtn.text = if (sess != null) "Salvează ${clock(picker.onset)} – ${clock(ts)}" else "M-am trezit la ${clock(ts)}" }
        saveBtn.setOnClickListener {
            if (sess == null) wakeAt(picker.selected)
            else { val a = picker.onset; val e = picker.selected
                app.bg({ app.repo.setSleepTimes(sess.id, a, e) }) {
                    android.widget.Toast.makeText(ctx, "Somn salvat: ${clock(a)} – ${clock(e)}", android.widget.Toast.LENGTH_LONG).show()
                    app.bump()
                } }
        }
        box.add(picker, h = ctx.dp(150), top = 6)
        box.add(ctx.hbox(Gravity.CENTER_HORIZONTAL) { addView(saveBtn) }, top = 8)
        // fără somn salvat, graficul apare abia după ce știm că există puls de arătat
        val pickViews = listOf(pickTitle, picker, saveBtn)
        if (s == null) pickViews.forEach { it.visibility = View.GONE }
        val onsetNote = ctx.label("", 12f, C.sub).apply { visibility = View.GONE }
        box.add(onsetNote, top = 6)
        picker.onChange?.invoke(picker.selected)
        app.bg({
            val hr = app.repo.db.hrBetween(pFrom, pTo)
            val per = arrayOfNulls<Float>(((pTo - pFrom) / 60_000L).toInt() + 1)
            hr.groupBy { ((it.ts - pFrom) / 60_000L).toInt() }.forEach { (i, v) -> if (i in per.indices) per[i] = v.map { it.bpm }.average().toFloat() }
            val end = s?.session?.end
            val wake = if (end != null && (end == app.repo.prefs.lastWakePicked || end < now - 3 * 3600_000L)) end else app.repo.suggestWake(pFrom, pTo)
            // ora adormirii: dacă n-ai ales-o tu, propun una mai exactă din puls (vezi Metrics.refineOnset)
            val on = sess?.let { if (it.start == app.repo.prefs.lastOnsetPicked) it.start else app.repo.suggestOnset(it.start) }
            Triple(per.toList(), wake, on)
        }) { (per, sug, on) -> picker.perMin = per; picker.selected = sug
            if (s == null) {
                if (per.count { it != null } >= MIN_PICK_MINUTES) pickViews.forEach { it.visibility = View.VISIBLE }
                else { onsetNote.visibility = View.VISIBLE; onsetNote.text = noPulseText() }
            }
            if (on != null && sess != null) { picker.onset = on
                if (on < sess.start - 10 * 60_000L) { onsetNote.visibility = View.VISIBLE
                    onsetNote.text = "Din puls pare că ai adormit pe la ${clock(on)}, mai devreme decât am salvat (${clock(sess.start)}). Dacă e corect, apasă Salvează." } } }
        if (s != null && s.session.id > 0) box.add(ctx.button("Șterge somnul ăsta (greșit)", C.red, filled = false) {
            app.bg({ app.repo.db.deleteSession(s.session.id); app.repo.invalidate(); true }) { app.bump() }
        }, top = 10)
        else if (s != null) note(box, "Noapte adusă din importul Noop/WHOOP. Fazele sunt așezate aproximativ, din totalurile pe faze.", 8)
    }

    /** De ce nu există grafic: brățara n-a trimis puls. Spune de când și ce e de făcut. */
    private fun noPulseText(): String {
        val last = app.hr.lastPulseTs
        val since = if (last > 0) "Ultimul puls live a venit ${tipDate(last)}, la ${clock(last)}." else "Nu am încă niciun puls salvat."
        return "Nu am puls de azi-noapte, de aceea nu există grafic. $since\n" +
            "Verifică bateria brățării, pune-o pe mână și lasă Vigor deschis câteva minute. Dacă noaptea a rămas în memoria brățării, o descarc și somnul apare singur."
    }

    private fun stressDetail(box: LinearLayout) {
        val t = t ?: return
        title(box, "Stresul de azi, oră cu oră (0–100)")
        if (t.stressHours.isEmpty()) { note(box, "Încă nu am destule date de azi. Stresul se calculează din puls și HRV la fiecare 3 minute în care stai pe loc."); return }
        val chart = BarChartView(ctx).apply {
            values = t.stressHours.map { it.second.toFloat() }
            colors = t.stressHours.map { stressColor(it.second) }
            maxY = 100f
            labels = t.stressHours.mapIndexed { i, (h, _) -> if (t.stressHours.size <= 8 || i % 3 == 0) clock(h).take(2) else "" }
            scrub.tip = { i -> t.stressHours.getOrNull(i)?.let { (h, v) -> "${clock(h)}–${clock(h + 3600_000L)}\n%.0f · %s".format(v, stressWord(v)) } }
        }
        box.add(chart, h = ctx.dp(120), top = 8)
        // timpul petrecut în fiecare bandă (fiecare măsurare = 3 minute)
        val bands = listOf("Odihnă" to 0..25, "Scăzut" to 26..50, "Mediu" to 51..75, "Ridicat" to 76..100)
        val total = t.stressWin.size.coerceAtLeast(1)
        box.add(ctx.hbox {
            for ((n, r) in bands) {
                val cnt = t.stressWin.count { it.second in r }
                add(ctx.vbox {
                    addView(ctx.label(hm(cnt * 3), 15f, stressColor(r.first.toDouble()), BLACK))
                    addView(ctx.label("$n · ${cnt * 100 / total}%", 11f, C.sub))
                }, 0, weight = 1f)
            }
        }, top = 10)
        val peaks = t.stressHours.filter { it.second > 50 }.map { clock(it.first) }
        note(box, (if (peaks.isNotEmpty()) "Ore cu stres peste 50: ${peaks.joinToString(", ")}.\n" else "") +
            "Ca la Garmin (metoda Firstbeat): la fiecare 3 minute în care stai pe loc compar HRV-ul cu cel din somnul tău și pulsul cu cel de repaus. HRV mai mic și puls mai mare înseamnă stres. Mersul și antrenamentele nu sunt socotite.")
    }

    private fun effortDetail(box: LinearLayout) {
        val t = shown ?: return
        val tgt = effortTarget13(t.day.recovery)
        val wkBox = ctx.vbox()
        box.add(wkBox)
        app.bg({ app.repo.detectedWorkouts(t.day.dayStart) to app.repo.dayTrimp(t.day.dayStart) }) { (list, load) ->
            wkBox.removeAllViews()
            wkBox.add(ctx.label((pickedDay?.let { tipDate(it) } ?: "Azi") + ": ${hm(load.second)} peste 110 bpm", 13f, C.text, BOLD))
            wkBox.add(ctx.space(12), h = ctx.dp(12))
            if (list.isEmpty()) return@bg
            wkBox.add(ctx.label(if (isToday()) "Antrenamente detectate azi" else "Antrenamente detectate", 13f, C.text, BOLD))
            list.forEach { w ->
                wkBox.add(ctx.hbox {
                    add(ctx.vbox {
                        addView(ctx.label("${clock(w.start)} – ${clock(w.end)} · ${hm(((w.end - w.start) / 60_000L).toInt())}", 13f, C.text, BOLD))
                        addView(ctx.label("puls mediu ${w.avgHr} · maxim ${w.maxHr} bpm", 11f, C.sub))
                    }, 0, weight = 1f)
                    addView(ctx.label("%.1f".format(effort13(w.strain)), 16f, C.strain, BLACK))
                }, top = 8)
            }
            wkBox.add(ctx.space(12), h = ctx.dp(14))
        }
        title(box, "Efortul pe 7 zile")
        val w = t.history.takeLast(7)
        val chart = BarChartView(ctx).apply {
            values = w.map { effort13(it.strain).toFloat() }
            colors = listOf(C.strain); maxY = 13f
            target = tgt?.first?.toFloat()
            labels = w.map { dayLabel(it.dayStart) }
            scrub.tip = { i -> w.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\nEfort %.1f".format(effort13(d.strain)) } }
        }
        box.add(chart, h = ctx.dp(120), top = 8)
        val a = t.loadAcute; val c = t.loadChronic
        if (a != null && c != null && c >= 0.5) {
            val ratio = a / c
            val (word, col) = when { ratio < 0.8 -> "în scădere" to C.sub; ratio <= 1.3 -> "echilibrată" to C.green; ratio <= 1.5 -> "în creștere rapidă" to C.yellow; else -> "prea mult, prea repede" to C.red }
            title(box, "Cardio: 7 zile față de 28", 12)
            box.add(ctx.hbox {
                add(ctx.label("%.1f×".format(ratio), 22f, col, BLACK))
                add(ctx.label(word, 13f, C.text).apply { setPadding(dp(10), 0, 0, 0) }, 0, weight = 1f)
            }, top = 4)
        }
        if (!isToday()) return
        val open = app.openWorkout.value
        box.add(ctx.button(if (open == null) "Pornește un antrenament" else "Oprește antrenamentul", C.strain, filled = open == null) {
            app.toggleWorkout(); reopen()
        }, top = 10)
    }

    private fun energyDetail(box: LinearLayout) {
        val t = t ?: return
        if (t.energySeries.size < 2) { note(box, "Energia pornește dimineața de la recuperarea ta, după ce am somnul nopții."); return }
        val chart = LineChartView(ctx).apply {
            color = C.green; minY = 0f; maxY = 100f
            values = t.energySeries.map { it.second.toFloat() }
            labels = t.energySeries.mapIndexed { i, p -> if (i == 0 || i == t.energySeries.size - 1 || i % 4 == 0) clock(p.first) else "" }
            scrub.tip = { i -> t.energySeries.getOrNull(i)?.let { "${clock(it.first)}\nEnergie ${it.second}" } }
        }
        box.add(chart, h = ctx.dp(118), weight = 1f)
    }

    private fun tempDetail(box: LinearLayout) {
        val t = shown ?: return
        val tr = RANGES.take(3)
        box.add(ctx.segmented(tr.map { it.first }, tr.indexOfFirst { it.second == tempDays }.coerceAtLeast(0), C.hrv) { i -> tempDays = tr[i].second; reopen() })
        val chart = LineChartView(ctx).apply { color = C.hrv; dots = tempDays <= 30; yAxis = true; unit = "°C"; baseline = 0f; minY = -1.5f; maxY = 1.5f }
        box.add(chart, h = ctx.dp(150), top = 10)
        app.bg({ if (tempDays <= 30) t.history.takeLast(tempDays) else app.repo.history(tempDays) }) { h ->
            chart.values = h.map { it.tempDev?.toFloat() }
            chart.labels = sparseLabels(h.map { it.dayStart })
            chart.scrub.tip = { i -> h.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.tempDev?.let { "%+.1f °C · %s".format(it, tempWord(it)) } ?: "fără date") } }
        }
    }

    private fun recoveryDetail(box: LinearLayout) {
        val t = t ?: return
        val d = t.day
        if (d.recoveryParts.isNotEmpty()) {
            val wSum = d.recoveryParts.sumOf { it.weight }
            d.recoveryParts.forEach { p ->
                box.add(ctx.hbox {
                    add(ctx.vbox {
                        addView(ctx.label(p.name + " · ${(p.weight / wSum * 100).roundToInt()}%", 13f, C.text, BOLD))
                        addView(ctx.label(p.detail, 11f, C.sub))
                    }, 0, weight = 1f)
                    addView(ctx.label("${p.score}", 16f, C.recovery(p.score), BLACK))
                }, top = 10)
                box.add(MetricBar(ctx).apply { fill = p.score / 100f; fillColors = intArrayOf(C.recovery(p.score), C.recovery(p.score)) }, h = ctx.dp(12), top = 2)
            }
        }
        val w = t.history.takeLast(7)
        box.add(ctx.label("Ultimele 7 zile", 12f, C.sub, BOLD), top = 12)
        box.add(BarChartView(ctx).apply {
            values = w.map { it.recovery?.toFloat() }
            colors = w.map { C.recovery(it.recovery) }; maxY = 100f
            labels = w.map { dayLabel(it.dayStart) }
            scrub.tip = { i -> w.getOrNull(i)?.let { x -> tipDate(x.dayStart) + "\n" + (x.recovery?.let { "Recuperare $it%" } ?: "fără date") } }
        }, h = ctx.dp(110), top = 6)
    }

    /** Oxigenul pe parcursul nopții, câte un punct la fiecare măsurare. */
    private fun spo2Detail(box: LinearLayout) {
        val o = shown?.spo2 ?: return
        title(box, "Pe parcursul nopții")
        val lo = minOf(90f, o.points.minOf { it.second }.toFloat())
        box.add(LineChartView(ctx).apply {
            color = C.hrv; dots = true; yAxis = true; unit = "%"; minY = lo; maxY = 102f   // loc deasupra pentru cifra maximă
            values = o.points.map { it.second.toFloat() }
            labels = o.points.mapIndexed { i, p -> if (i == 0 || i == o.points.size / 2 || i == o.points.size - 1) clock(p.first) else "" }
            scrub.tip = { i -> o.points.getOrNull(i)?.let { (ts, v) -> clock(ts) + "\n${v.roundToInt()}%" } }
        }, h = ctx.dp(150), top = 8)
        note(box, "Măsurat de brățară, orientativ, nu medical.")
    }

    /** Pe scurt: sfera mică în stânga, cifrele în dreapta. */
    private fun ageSummary(box: LinearLayout) {
        val b = t?.bodyAge
        if (b == null) { note(box, "Am nevoie de cel puțin 7 nopți cu brățara. Vârsta reală o schimbi în Setări (acum: ${app.repo.prefs.age} ani)."); return }
        box.add(ctx.hbox {
            add(AgeOrbView(ctx).apply { big = "%.1f".format(b.age); color = if (b.age <= b.realAge) C.green else C.yellow }, dp(112), dp(112))
            for ((v, n) in listOf("${b.realAge}" to "vârsta reală", "%.1f×".format(b.pace) to "ritmul")) add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
                add(ctx.label(v, 19f, C.text, BLACK).apply { gravity = Gravity.CENTER })
                add(ctx.label(n, 13f, C.sub).apply { gravity = Gravity.CENTER })
            }, 0, weight = 1f)
        }, top = 8)
    }

    private fun ageDetail(box: LinearLayout) {
        val b = t?.bodyAge ?: return
        b.factors.forEachIndexed { i, f ->
            box.add(ctx.hbox {
                add(ctx.vbox { addView(ctx.label(f.name, 13f, C.text, BOLD)); addView(ctx.label(f.detail, 11.5f, C.sub)) }, 0, weight = 1f)
                addView(ctx.label((if (f.years <= 0) "−" else "+") + "%.1f ani".format(kotlin.math.abs(f.years)), 13f, if (f.years <= 0) C.green else C.yellow, BOLD))
            }, top = if (i == 0) 0 else 9)
        }
        note(box, "Estimare din ${b.days} nopți, nu diagnostic medical.", 11)
    }
}
