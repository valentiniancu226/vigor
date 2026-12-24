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

    // ---- antetul: data, vremea și bateria; în dreapta pulsul de acum și setările ----
    private val dateLbl = ctx.label("", 19f, C.text, BLACK).apply { maxLines = 1 }
    private val batteryIcon = BatteryIcon(ctx)
    private val batteryPct = ctx.label("", 13f, C.sub)
    private val heart = GlyphIcon(ctx, G.HEART, C.heart, filled = true)
    private val liveBpm = ctx.label("–", 16f, C.text, BOLD)

    // ---- vremea (Open-Meteo): acum, în antet; apăsat = orele următoare și prognoza pe zile ----
    private val wIcon = WeatherIcon(ctx)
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

    // ---- cadranul zilei, cu recuperarea în mijloc; dedesubt energia și efortul (somnul are placa lui) ----
    private val dial = DayDial(ctx).apply { onCenter = { toggle("recovery") } }
    private val headline = ctx.label("", 21f, C.text, BLACK).apply { gravity = Gravity.CENTER }
    private val advice = ctx.label("", 14f, C.sub).apply { gravity = Gravity.CENTER }
    private val energyVal = ctx.label("–", 19f, C.green, BLACK)
    private val effortVal = ctx.label("–", 19f, C.strain, BLACK)
    private fun heroBg(tint: Int) = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(blend(T.tile, tint, 0.15f), blend(T.tile, tint, 0.05f), T.tile)).apply { cornerRadius = ctx.dp(30).toFloat(); setStroke(ctx.dp(1), C.line) }
    private val hero = ctx.vbox(Gravity.CENTER_HORIZONTAL) {
        setPadding(dp(16), dp(12), dp(16), dp(14))
        add(dial)
        add(headline, top = 4)
        add(advice, top = 2)
        add(View(ctx).apply { setBackgroundColor(C.line) }, h = dp(1), top = 14)
        add(ctx.hbox {
            for ((v, n, key) in listOf(Triple(energyVal, "energie", "stress"), Triple(effortVal, "efort", "effort"))) add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
                setPadding(0, dp(12), 0, dp(4))
                add(v.apply { gravity = Gravity.CENTER })
                add(ctx.label(n, 13f, C.sub).apply { gravity = Gravity.CENTER })
                setOnClickListener { toggle(key) }
            }, 0, weight = 1f)
        })
    }

    // ---- plăcile, trei pe rând; cea apăsată se deschide în panoul de dedesubt ----
    private inner class Tile(val key: String, glyph: G, val color: Int, name: String) {
        val value = ctx.label("–", 19f, C.text, BLACK).apply { maxLines = 1 }
        val unit = ctx.label("", 12f, C.sub).apply { maxLines = 1 }
        val root = ctx.vbox {
            setPadding(dp(13), dp(12), dp(8), dp(11))
            add(GlyphIcon(ctx, glyph, color), dp(19), dp(19))
            add(ctx.label(name, 13f, C.sub).apply { maxLines = 1 }, top = 8)
            add(ctx.hbox(Gravity.BOTTOM) { addView(value); addView(unit.apply { setPadding(dp(3), 0, 0, dp(2)) }) })
            setOnClickListener { toggle(key); if (openKey == key) reveal(hostGrid) }
        }
        fun set(v: String, u: String) {
            value.text = v; value.setTextColor(if (v == "–") C.sub else C.text); unit.text = u
        }
        fun mark(on: Boolean) { root.background = rounded(T.tile, ctx.dp(18).toFloat(), ctx.dp(if (on) 1.6f else 1f), if (on) color else C.line) }
    }
    private val tSleep = Tile("sleep", G.MOON, C.light, "Somn")
    private val tHrv = Tile("hrv", G.HRV, C.hrv, "HRV")
    private val tRhr = Tile("rhr", G.HEART, C.heart, "Repaus")
    private val tResp = Tile("resp", G.WIND, T.blue, "Respirație")
    private val tSpo2 = Tile("spo2", G.DROP, C.heart, "SpO₂")
    private val tLoad = Tile("load", G.LOAD, C.light, "Cardio")
    private val tTemp = Tile("temp", G.TEMP, C.yellow, "Piele")
    private val tActive = Tile("active", G.BOLT, T.blue, "Activ")
    private val tAge = Tile("age", G.AGE, C.green, "Vârsta")
    private val tiles = listOf(tSleep, tHrv, tRhr, tResp, tSpo2, tLoad, tTemp, tActive, tAge)

    // ---- jurnalul de stare: butonul cu microfon (oricând), notele de azi ----
    private val micBtn = MicButton(ctx).apply {
        elevation = ctx.dp(10).toFloat()
        contentDescription = "Notă vocală în jurnal"
        setOnClickListener { JournalUi.record(ctx) { loadJournal() } }
        // ținut apăsat = scrii nota în loc s-o spui
        setOnLongClickListener { JournalUi.write(ctx) { loadJournal() }; true }
    }
    private val journalLast = ctx.label("", 13f, C.sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val hostJournal = ctx.vbox()
    private fun loadJournal() {
        val from = ro.vigor.app.data.Repository.startOfDay(System.currentTimeMillis())
        app.bg({ ro.vigor.app.data.Journal.between(app.repo.db, from, from + ro.vigor.app.data.Repository.DAY) to ro.vigor.app.data.Journal.count(app.repo.db) }) { (list, total) ->
            journalLast.text = list.lastOrNull()?.let { clock(it.ts) + " · " + it.text.ifEmpty { "notă fără text" } }
                ?: if (total == 0) "cum te simți, ce ai mâncat, cum ai dormit" else if (total == 1) "1 notă în total" else "$total note în total"
            if (openKey == "journal") reopen()
        }
    }

    override val root: View = android.widget.FrameLayout(ctx).apply {
        addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1))
        addView(micBtn, android.widget.FrameLayout.LayoutParams(ctx.dp(46), ctx.dp(46)).apply {
            gravity = Gravity.BOTTOM or Gravity.END; setMargins(0, 0, ctx.dp(16), ctx.dp(14))
        })
    }

    // ---- detaliile: se deschid sub secțiunea apăsată, unul singur odată ----
    private val hostRings = ctx.vbox()
    private val hostGrid = ctx.vbox()
    private var openKey: String? = "hrv"
    /** panoul plăcii arată și detaliile lungi, nu doar ultimele zile */
    private var expanded = false
    /** Ziua aleasă pe barele din panou (începutul ei); null = azi. */
    private var pickedDay: Long? = null
    /** Datele zilei alese, în aceeași formă ca pentru azi, ca panoul și detaliile să le arate la fel. */
    private var picked: Today? = null
    /** Ce arată panoul deschis: ziua aleasă sau azi. */
    private val shown: Today? get() = picked ?: t
    private fun isToday() = pickedDay == null
    /** „azi-noapte” pentru azi, altfel „noaptea spre vin. 18 dec” */
    private fun nightWord() = pickedDay?.let { "noaptea spre " + tipDate(it).lowercase(RO).trimEnd('.') } ?: "azi-noapte"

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
    private val builders: Map<String, Pair<LinearLayout, (LinearLayout) -> Unit>> by lazy {
        mapOf(
            "effort" to (hostRings to { b: LinearLayout -> effortDetail(b) }),
            "recovery" to (hostRings to { b: LinearLayout -> recoveryDetail(b) }),
            "stress" to (hostRings to { b: LinearLayout -> if (SHOW_STRESS) { stressDetail(b); b.add(ctx.space(14), h = ctx.dp(18)) }; energyDetail(b) }),
            "journal" to (hostJournal to { b: LinearLayout -> journalDetail(b) }),
        ) + tiles.associate { it.key to (hostGrid to { b: LinearLayout -> tilePanel(it, b) }) }
    }
    private fun toggle(key: String) { openKey = if (openKey == key) null else key; expanded = false; pickedDay = null; picked = null; renderDetail() }
    /** Reconstruiește detaliul deschis (la date noi sau la schimbarea intervalului). */
    private fun reopen() = renderDetail()
    private fun renderDetail() {
        (explorer.parent as? LinearLayout)?.removeView(explorer)
        (explorerTitle.parent as? LinearLayout)?.removeView(explorerTitle)
        (explorerStats.parent as? LinearLayout)?.removeView(explorerStats)
        listOf(hostRings, hostGrid, hostJournal).forEach { it.removeAllViews() }
        tiles.forEach { it.mark(it.key == openKey) }
        val k = openKey ?: return
        val (host, build) = builders[k] ?: return
        if (t == null && k != "journal") return
        val box = ctx.vbox { background = rounded(T.tile, dp(22).toFloat(), dp(1), C.line); setPadding(dp(16), dp(15), dp(16), dp(16)) }
        build(box)
        host.add(box, top = 10)
    }
    /** Derulează doar cât să se vadă tot panoul deschis. */
    private fun reveal(host: View) = scroll.post {
        val over = host.bottom + ctx.dp(16) - (scroll.scrollY + scroll.height)
        if (over > 0) scroll.smoothScrollBy(0, minOf(over, host.top - ctx.dp(8) - scroll.scrollY).coerceAtLeast(0))
    }

    // ---- panoul unei plăci: ultimele zile, o propoziție, apoi detaliile lungi la cerere ----
    private class Info(val title: String, val status: String, val good: Boolean?, val line: String)

    private fun tilePanel(tile: Tile, box: LinearLayout) {
        val t = t ?: return
        val inf = info(tile.key, shown ?: t)
        box.add(ctx.hbox {
            add(ctx.label(inf.title, 15f, C.text, BOLD))
            add(ctx.label(pickedDay?.let { tipDate(it).lowercase(RO) } ?: "", 13f, C.sub).apply { setPadding(dp(8), 0, dp(8), 0); maxLines = 1 }, 0, weight = 1f)
            add(ctx.label(inf.status, 13f, when (inf.good) { true -> C.green; false -> C.yellow; null -> C.sub }, BOLD))
        })
        val long: (LinearLayout) -> Unit = when (tile.key) {
            "sleep" -> ::sleepDetail; "hrv" -> ::hrvDetail; "rhr" -> ::pulseDetail; "resp" -> ::respDetail; "spo2" -> ::spo2Detail
            "load" -> ::effortDetail; "temp" -> ::tempDetail; "active" -> ::activeDetail; else -> ::ageDetail
        }
        if (tile.key == "age") { ageSummary(box); if (t.bodyAge != null) more(box, long); return }
        // respirația nu are valori pe zile, deci arată direct detaliul, care e scurt
        if (tile.key == "resp") { box.add(ctx.space(1), h = ctx.dp(8)); long(box); return }
        val days = t.history.takeLast(if (tile.key == "active") 7 else 14)
        val bars = TrendBars(ctx).apply {
            color = tile.color; fromZero = tile.key == "sleep" || tile.key == "active"
            firstLabel = days.firstOrNull()?.let { tipDate(it.dayStart) } ?: ""
            format = when (tile.key) {
                "sleep" -> { v -> clockDur(v.roundToInt()) }
                "load" -> { v -> "%.1f".format(v) }
                "temp" -> { v -> "%+.1f".format(v) }
                else -> { v -> "%.0f".format(v) }
            }
        }
        box.add(bars, h = ctx.dp(118), top = 6)
        when (tile.key) {
            "sleep" -> bars.values = days.map { it.sleep?.asleepMin?.toFloat() }
            "hrv" -> bars.values = days.map { it.hrv?.rmssd?.toFloat() }
            "rhr" -> bars.values = days.map { it.hrv?.restingHr?.takeIf { v -> v > 0 }?.toFloat() }
            "load" -> bars.values = t.loadSeries.takeLast(14).map { p -> p.second?.let { effort13(it).toFloat() } }
            "temp" -> bars.values = days.map { it.tempDev?.toFloat() }
            "active" -> bars.values = t.activeWeek.map { it?.toFloat() }
            "spo2" -> app.bg({ app.repo.spo2History(14) }) { h -> bars.values = h.map { it.second?.pct?.toFloat() } }
        }
        bars.sel = days.indexOfFirst { it.dayStart == pickedDay }.takeIf { it >= 0 } ?: (days.size - 1)
        bars.onPick = { i -> days.getOrNull(i)?.let { pickDay(it.dayStart) } }
        box.add(ctx.label(inf.line, 13.5f, C.sub), top = 8)
        more(box, long)
    }

    /** Butonul „Mai multe detalii” și, după apăsare, detaliul lung. */
    private fun more(box: LinearLayout, long: (LinearLayout) -> Unit) {
        box.add(ctx.label(if (expanded) "Mai puțin" else "Mai multe detalii", 13.5f, C.hrv, BOLD).apply {
            setPadding(0, dp(10), dp(20), dp(if (expanded) 12 else 2))
            setOnClickListener { expanded = !expanded; reopen() }
        })
        if (expanded) long(box)
    }

    private fun clockDur(min: Int) = "%d:%02d".format(min / 60, min % 60)

    private fun info(key: String, t: Today): Info {
        val d = t.day; val s = d.sleep; val hrv = d.hrv
        return when (key) {
            "sleep" -> if (s == null) Info("Somn", "lipsește", null, "Niciun somn înregistrat ${nightWord()}.") else {
                val miss = s.needMin - s.asleepMin
                Info("Somn", if (miss <= 0) "cât ai nevoie" else "${hm(miss)} sub necesar", miss <= 30,
                    "Profund ${clockDur(s.stageMin(Stage.DEEP))}, REM ${clockDur(s.stageMin(Stage.REM))}, eficiență ${s.efficiency}%.")
            }
            "hrv" -> {
                val base = d.baselineHrv
                val h = t.history.mapNotNull { it.hrv?.rmssd }.sorted()
                val zone = if (h.size >= 3) "zona obișnuită ${h[h.size / 5].roundToInt()}–${h[h.size * 4 / 5].roundToInt()} ms" else null
                val diff = if (hrv != null && base != null) hrv.rmssd / base - 1 else null
                Info("HRV", when { hrv == null -> "lipsește"; diff == null -> "se formează media"; diff > 0.05 -> "peste medie"; diff < -0.05 -> "sub medie"; else -> "ca de obicei" },
                    diff?.let { it >= -0.05 }, if (base == null) "Media ta apare după 3 nopți." else "Media ta e ${base.roundToInt()} ms" + (zone?.let { ", iar $it." } ?: "."))
            }
            "rhr" -> {
                val v = hrv?.restingHr?.takeIf { it > 0 }; val df = if (v != null && d.baselineRhr != null) (v - d.baselineRhr).roundToInt() else null
                Info("Puls în repaus", when { v == null -> "lipsește"; df == null -> "se formează media"; df >= 2 -> "$df peste medie"; df <= -2 -> "${-df} sub medie"; else -> "ca de obicei" },
                    df?.let { it < 3 }, d.baselineRhr?.let { "Media ta e ${it.roundToInt()} bpm. Mai mic înseamnă de obicei mai odihnit." } ?: "Media ta apare după câteva nopți.")
            }
            "resp" -> Info("Respirație", t.resp?.let { r -> t.respBase?.let { b -> if (r > b + 1.5) "peste medie" else "normală" } ?: "se formează media" } ?: "lipsește",
                t.resp?.let { r -> t.respBase?.let { b -> r <= b + 1.5 } }, "")
            "spo2" -> Info("Oxigen din sânge", if (t.spo2?.pct != null) "estimare" else spo2Status(t), null, spo2Why(t))
            "load" -> {
                val a = t.loadAcute; val c = t.loadChronic
                val r = if (a != null && c != null && c >= 0.5) a / c else null
                Info("Încărcare cardio", when { r == null -> if (isToday()) "se strâng date" else ""; r < 0.8 -> "în scădere"; r <= 1.3 -> "echilibrată"; r <= 1.5 -> "în creștere"; else -> "prea mult" },
                    r?.takeIf { it >= 0.8 }?.let { it <= 1.3 },
                    if (r == null && !isToday()) "Nu am destule zile cu brățara până atunci." else if (r == null) "Am ${t.loadDays} din ${Insights.LOAD_MIN_MONTH} zile de care am nevoie." else "Ultimele 7 zile sunt la %.1f× din ultimele 28.".format(r))
            }
            "temp" -> Info("Temperatura pielii", d.tempDev?.let { tempWord(it) } ?: tempStatus(t), d.tempDev?.let { kotlin.math.abs(it) < 0.5 }, "Diferența față de temperatura ta obișnuită din somn.")
            "active" -> {
                val wk = t.activeWeek.filterNotNull().sum(); val am = t.activeMin ?: 0
                Info("Minute active", if (am >= 30) "obiectiv atins" else "$am din 30", if (am >= 30) true else null, "$wk minute în ultimele 7 zile. Recomandat: cel puțin 150.")
            }
            else -> Info("Vârsta corpului", t.bodyAge?.let { val x = it.age - it.realAge; if (x <= 0) "%.1f ani mai tânăr".format(-x) else "cu %.1f ani peste".format(x) } ?: "se strâng date", t.bodyAge?.let { it.age <= it.realAge }, "")
        }
    }

    // ---- exploratorul de puls (în detaliul „Puls repaus”) ----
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
        col.setPadding(ctx.dp(16), ctx.dp(10), ctx.dp(16), ctx.dp(80))
        col.add(ctx.hbox(Gravity.CENTER_VERTICAL) {
            add(ctx.vbox {
                addView(dateLbl)
                add(ctx.hbox {
                    add(ctx.hbox {
                        add(wIcon, dp(18), dp(18))
                        add(wNow.apply { setPadding(dp(5), 0, dp(12), 0) })
                        setOnClickListener { weatherCard.visibility = if (weatherCard.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
                    })
                    add(batteryIcon, dp(17), dp(17))
                    add(batteryPct.apply { setPadding(dp(4), 0, 0, 0) })
                }, top = 2)
            }, 0, weight = 1f)
            add(ctx.hbox {
                setPadding(dp(8), dp(8), dp(4), dp(8))
                add(heart, dp(16), dp(16))
                add(liveBpm.apply { setPadding(dp(6), 0, dp(4), 0) })
                add(ctx.label("bpm", 13f, C.sub))
                // pulsul de acum deschide graficul pulsului
                setOnClickListener { openKey = "rhr"; expanded = true; pickedDay = null; picked = null; renderDetail(); scroll.post { scroll.smoothScrollTo(0, hostGrid.top - ctx.dp(8)) } }
            })
            add(GlyphIcon(ctx, G.TOOLS, C.sub).apply { setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = "Setări"; setOnClickListener { openSettings() } }, dp(42), dp(42))
                .also { (it.layoutParams as LinearLayout.LayoutParams).rightMargin = -dp(10) }
        })
        col.add(weatherCard, top = 10)
        col.add(status, top = 6)
        col.add(updateBanner)

        col.add(hero, top = 12)
        col.add(hostRings)

        // Stresul e ascuns din 3.19, la cererea lui Valentin („nu mă ajută”); se calculează mai departe pentru energie
        // și jurnal. SHOW_STRESS = true îl readuce în detaliul energiei.
        tiles.chunked(3).forEachIndexed { r, row ->
            col.add(ctx.hbox {
                row.forEachIndexed { i, x -> add(x.root, 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = if (i == 0) 0 else dp(9) } }
            }, top = if (r == 0) 14 else 9)
        }
        col.add(hostGrid)

        // jurnalul de stare, ultimul pe pagină (cererea lui Valentin, 3.22)
        col.add(ctx.hbox {
            background = rounded(T.tile, dp(22).toFloat(), dp(1), C.line)
            setPadding(dp(16), dp(11), dp(8), dp(11))
            add(GlyphIcon(ctx, G.NOTE, C.sub), dp(19), dp(19))
            add(ctx.vbox {
                setPadding(dp(12), 0, 0, 0)
                addView(ctx.label("Jurnal de stare", 14f, C.text, BOLD))
                addView(journalLast)
            }, 0, weight = 1f)
            add(ctx.label("Adaugă", 14f, C.hrv, BOLD).apply { setPadding(dp(10), dp(10), dp(10), dp(10)); setOnClickListener { JournalUi.write(ctx) { loadJournal() } } })
            setOnClickListener { toggle("journal") }
        }, top = 14)
        col.add(hostJournal)

        col.add(ctx.label("Valorile sunt estimate din pulsul, HRV-ul și mișcarea înregistrate de brățară. Nu sunt diagnostic medical.", 11f, C.sub).apply { gravity = Gravity.CENTER }, top = 20)

        watch(app.hr.live.observe { renderLive() })
        watch(app.hr.state.observe { renderLive() })
        watch(app.hr.recent.observe { if (openKey == "rhr") explorer.tick() })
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

    override fun onShow() { load(); loadJournal() }

    private fun load() {
        val day = pickedDay
        app.bg({ val r = Insights.today(app.repo); Triple(r, daySlots(), day?.let { forDay(r, it) }) }) { (r, sl, p) ->
            t = r; dial.slots = sl
            // dacă între timp s-a ales altă zi, rămâne aceea
            if (pickedDay == day) { picked = p; if (p == null) pickedDay = null }
            render(r)
        }
    }

    /** Pulsul mediu pentru fiecare rază a cadranului (ultimele 12 ore) și dacă dormeai. */
    private fun daySlots(): List<DayDial.Slot> {
        val q = DayDial.STEP; val now = System.currentTimeMillis()
        val from = now / q * q - (DayDial.COUNT - 1) * q
        val hr = app.repo.db.hrBuckets(from, now + 1, q).associate { it.ts to it.avg }
        val sleeps = app.repo.db.sessionsOverlapping(ro.vigor.app.data.SessionType.SLEEP, from, now).map { it.start to (it.end ?: now) }
        val today = Repository.startOfDay(now)
        return (0 until DayDial.COUNT).map { i -> val ts = from + i * q; val mid = ts + q / 2
            DayDial.Slot(ts, hr[ts], sleeps.any { (a, b) -> mid >= a && mid < b }, ts < today) }
    }

    private fun loadWeather() {
        if (weather == null) ro.vigor.app.data.Weather.cached(ctx)?.let { renderWeather(it) }
        ro.vigor.app.data.Weather.refresh(ctx) { renderWeather(it ?: return@refresh) }
    }

    private fun renderWeather(w: ro.vigor.app.data.Weather.Now) {
        weather = w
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
        liveBpm.text = if (ok) l.bpm.toString() else "–"
        liveBpm.setTextColor(if (ok) C.text else C.sub)
        heart.color = if (ok) C.heart else C.sub
        batteryIcon.level = l.battery
        batteryPct.text = l.battery?.let { "$it%" } ?: "–"
    }

    private fun pulseDetail(box: LinearLayout) {
        box.add(ctx.hbox {
            add(explorerTitle, 0, weight = 1f)
            add(explorerStats)
        })
        box.add(explorer, h = ctx.dp(170), top = 6)
        box.add(ctx.label("Trage stânga-dreapta ca să mergi în trecut, strânge sau depărtează cu două degete pentru zoom. După 5 secunde revine singur la acum.", 11f, C.sub), top = 4)
        explorer.tick()
        val rhr = LineChartView(ctx).apply { color = C.heart; dots = rhrDays in 1..30; yAxis = true; unit = "bpm" }
        box.add(ctx.label("Puls în repaus", 12f, C.sub, BOLD), top = 12)
        box.add(ctx.segmented(RANGES.map { it.first }, RANGES.indexOfFirst { it.second == rhrDays }, C.heart) { i -> rhrDays = RANGES[i].second; reopen() }, top = 6)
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
            app.toggleWorkout(); reopen()
        }, top = 12)
    }

    // ------------------------------------------------------------- randare
    private fun render(t: Today) {
        val d = t.day
        renderLive()
        app.todayRecovery.value = d.recovery
        dateLbl.text = java.text.SimpleDateFormat("EEEE, d MMM", RO).format(java.util.Date()).replaceFirstChar { it.uppercase() }
        loadWeather()

        // cadranul și ce urmează azi
        val rec = d.recovery
        dial.value = rec?.let { "$it%" } ?: "–"; dial.valueColor = C.recovery(rec)
        hero.background = heroBg(if (rec == null) T.tile else C.recovery(rec))
        val name = app.repo.prefs.userName.trim().let { if (it.isEmpty()) "" else ", $it" }
        headline.text = when { rec == null -> "Bună$name"; rec >= 67 -> "Ești odihnit$name"; rec >= 34 -> "Ești ca de obicei$name"; else -> "Ia-o ușor azi$name" }
        val tgt = effortTarget13(rec)
        advice.text = if (tgt == null) "Recuperarea apare după o noapte cu brățara." else "Efort potrivit azi: %.0f–%.0f din 13.".format(tgt.first, tgt.second)
        val en = t.energyNow
        energyVal.text = en?.let { "$it%" } ?: "–"
        energyVal.setTextColor(when { en == null -> C.sub; en >= 50 -> C.green; en >= 25 -> C.yellow; else -> C.red })
        effortVal.text = "%.1f".format(effort13(d.strain)).removeSuffix(",0").removeSuffix(".0") + " / 13"

        // plăci
        val rhr = d.hrv?.restingHr?.takeIf { it > 0 }
        tSleep.set(d.sleep?.let { clockDur(it.asleepMin) } ?: "–", "ore")
        tHrv.set(d.hrv?.rmssd?.roundToInt()?.toString() ?: "–", "ms")
        tRhr.set(rhr?.toString() ?: "–", "bpm")
        tResp.set(t.resp?.let { "%.1f".format(it) } ?: "–", "/min")
        tSpo2.set(t.spo2?.pct?.let { "~$it" } ?: "–", "%")
        tLoad.set(t.loadAcute?.let { "%.1f".format(effort13(it)) } ?: "–", "/ 13")
        tTemp.set(d.tempDev?.let { "%+.1f".format(it) } ?: "–", "°C")
        tActive.set(t.activeMin?.toString() ?: "–", "min")
        tAge.set(t.bodyAge?.let { "%.0f".format(it.age) } ?: "–", "ani")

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
        val hrv = t.day.hrv
        note(box, listOfNotNull(
            t.day.baselineHrv?.let { "Baza ta (14 zile): ${it.roundToInt()} ms (linia punctată)" },
            hrv?.let { "SDNN: ${it.sdnn.roundToInt()} ms" },
            hrv?.let { if (it.source == ro.vigor.app.data.SessionType.SLEEP) "Măsurat: media nopții" else "Măsurat: dimineața" },
        ).joinToString("\n").ifEmpty { "Baza se formează după 3 nopți." })
        note(box, "HRV mai mare decât baza = corp odihnit. O scădere bruscă poate însemna oboseală, stres, alcool sau o răceală.")
        if (!isToday()) return
        val m = app.openMeasurement.value
        box.add(ctx.button(if (m == null) "Măsurare HRV de dimineață (3 min)" else "Anulează măsurarea", C.hrv, filled = m == null) {
            if (m != null) app.cancelMeasurement()
            else if (app.hr.state.value == ConnState.CONNECTED) app.startMeasurement()
            else android.widget.Toast.makeText(ctx, "Conectează mai întâi brățara", android.widget.Toast.LENGTH_SHORT).show()
            reopen()
        }, top = 10)
    }

    private fun sleepDetail(box: LinearLayout) {
        val t = shown ?: return
        val s = t.day.sleep
        val need = s?.needMin ?: app.repo.prefs.sleepNeedMin
        if (s == null) note(box, "Niciun somn înregistrat ${nightWord()}. Somnul se detectează automat din puls când porți brățara noaptea. Mai jos vezi nopțile anterioare.", 0) else {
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
            "Eficiență: ${s.efficiency}% · puls minim ${s.restingHr} bpm",
            t.restless?.let { "Agitație: $it mișcări" + if (it <= 12) " (liniștit)" else if (it <= 25) " (mediu)" else " (agitat)" },
            t.resp?.let { r -> "Respirație: %.1f /min".format(r) + (t.respBase?.let { b -> if (r > b + 1.5) " · peste media ta (%.1f)".format(b) else " · normal" } ?: "") },
            "HRV noapte: ${s.rmssd.roundToInt()} ms",
        ).joinToString("\n"))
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
            gravity = Gravity.CENTER; background = rounded(C.alpha(C.sleep, 0.18f), dp(11).toFloat())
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

    private fun journalDetail(box: LinearLayout) {
        title(box, "Toate notele")
        val list = ctx.vbox()
        val pat = ctx.vbox()
        box.add(list)
        box.add(ctx.label("Tipare", 14f, C.text, BLACK), top = 18)
        box.add(pat, top = 4)
        pat.add(ctx.label("Le caut…", 12f, C.sub))
        app.bg({
            val all = ro.vigor.app.data.Journal.all(app.repo.db)
            all to ro.vigor.app.data.Journal.patterns(app.repo, all)
        }) { (all, res) ->
            list.removeAllViews()
            if (all.isEmpty()) list.add(ctx.label("Încă nicio notă.", 13f, C.sub))
            var lastDay = -1L
            all.reversed().take(40).forEach { n ->
                val day = ro.vigor.app.data.Repository.startOfDay(n.ts)
                if (day != lastDay) { list.add(ctx.label(tipDate(n.ts), 13f, C.sub, BOLD), top = 10); lastDay = day }
                list.add(JournalUi.noteRow(ctx, n, false) { loadJournal() })
            }
            if (all.size > 40) list.add(ctx.label("… și încă ${all.size - 40} note mai vechi (sunt toate în export).", 12f, T.dim), top = 6)
            pat.removeAllViews()
            val (tags, general) = res
            if (tags.isEmpty() && general.isEmpty()) pat.add(ctx.label("Tiparele apar când un subiect (vin, cafea, stres, sport…) apare în cel puțin ${ro.vigor.app.data.Journal.MIN_DAYS} zile diferite și am măsurat nopțile de după. Cu cât sunt mai multe note (săptămâni, luni), cu atât e mai sigur ce vezi aici.", 13f, C.sub))
            for (p in tags) {
                val tg = ro.vigor.app.data.Journal.tag(p.tag) ?: continue
                pat.add(ctx.label("${tg.emoji}  ${tg.label} · ${p.days} zile, ${p.notes} note", 15f, C.text, BOLD), top = 12)
                p.lines.forEach { pat.add(ctx.label("• $it", 13f, T.label), top = 2) }
            }
            if (general.isNotEmpty()) {
                pat.add(ctx.label("😐  Starea ta", 15f, C.text, BOLD), top = 12)
                general.forEach { pat.add(ctx.label("• $it", 13f, T.label), top = 2) }
            }
            pat.add(ctx.label("Arată potriviri, nu cauze. Compar nopțile de după zilele cu acel subiect cu celelalte nopți de când ții jurnalul.", 11f, T.dim), top = 12)
        }
        box.add(ctx.button("Scrie o notă", C.sub, filled = false) { JournalUi.write(ctx) { loadJournal() } }, top = 16)
        box.add(ctx.button("Exportă jurnalul (.zip)", C.hrv, filled = false) {
            val act = ctx as? ro.vigor.app.MainActivity ?: return@button
            val name = "vigor-jurnal-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".zip"
            act.createFile(name, "application/zip") { uri ->
                app.bg({
                    try { ctx.contentResolver.openOutputStream(uri)?.use { ro.vigor.app.data.Journal.export(app.repo, it, ro.vigor.app.Updater.currentName(ctx)) }; true } catch (e: Exception) { false }
                }) { ok -> android.widget.Toast.makeText(ctx, if (ok) "Gata: $name" else "Nu am putut salva fișierul.", android.widget.Toast.LENGTH_LONG).show() }
            }
        }, top = 8)
        note(box, "Notele stau doar pe telefon. Exportul are jurnal.csv (fiecare notă cu pulsul, HRV-ul, stresul și efortul din orele dinainte și noaptea de după) și zile.csv, bune de deschis în Excel sau de dat lui Claude.", 10)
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
            wkBox.add(ctx.label((pickedDay?.let { tipDate(it) } ?: "Azi") + ": ${hm(load.second)} peste 110 bpm · încărcare cardio " + "%.0f (TRIMP)".format(load.first), 13f, C.text, BOLD))
            wkBox.add(ctx.label("Scara e logaritmică, ca la WHOOP: încărcare 60 ≈ efort 6, 150 ≈ 9, 500 (concurs de ciclism de 3–4 ore) = 13.", 11f, C.sub), top = 3)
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
            wkBox.add(ctx.label("Le găsesc singur: urcări peste 110 bpm apropiate între ele (sub 8 minute pauză) se unesc într-un antrenament, iar la antrenamentele adevărate (puls median peste 130) intră și pauzele dintre seturi.", 11f, C.sub), top = 6)
            wkBox.add(ctx.space(12), h = ctx.dp(14))
        }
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
        note(box, (tgt?.let { (if (isToday()) "Ținta de azi" else "Ținta zilei") + ", după recuperarea ta (${t.day.recovery}%%): %.0f–%.0f.\n".format(it.first, it.second) } ?: "") +
            "Efortul crește cu timpul petrecut peste 110 bpm, mai repede cu cât pulsul e mai mare. 1–5 ușor, 6–9 moderat, 10–13 intens.")
        val a = t.loadAcute; val c = t.loadChronic
        title(box, "Încărcarea cardio", 12)
        if ((a == null || c == null || c < 0.5) && !isToday()) note(box, "Nu am destule zile cu brățara până atunci ca să compar.", 4)
        else if (a == null || c == null || c < 0.5) note(box, "Compar efortul din ultimele 7 zile cu ultimele 4 săptămâni. Am nevoie de ${Insights.LOAD_MIN_MONTH} zile în care ai purtat brățara cel puțin 6 ore cât erai treaz; acum am ${t.loadDays}. Zilele fără date nu le număr ca zile de odihnă.", 4)
        else {
            val ratio = a / c
            val (word, col) = when { ratio < 0.8 -> "în scădere (te odihnești sau ai luat o pauză)" to C.sub; ratio <= 1.3 -> "echilibrată (zona bună pentru progres)" to C.green; ratio <= 1.5 -> "în creștere rapidă" to C.yellow; else -> "prea mult prea repede (risc de suprasolicitare)" to C.red }
            box.add(ctx.hbox {
                add(ctx.label("%.1f×".format(ratio), 22f, col, BLACK))
                add(ctx.label(word, 13f, C.text).apply { setPadding(dp(10), 0, 0, 0) }, 0, weight = 1f)
            }, top = 4)
            note(box, "Media ultimelor 7 zile (efort %.1f) față de media ultimelor 4 săptămâni (%.1f), doar din zilele în care ai purtat brățara${if (isToday()) " (${t.loadDays} din 28)" else ""}. Între 0.8× și 1.3× e zona în care corpul se adaptează fără să se suprasolicite.".format(effort13(a), effort13(c)), 4)
        }
        if (!isToday()) return
        val open = app.openWorkout.value
        box.add(ctx.button(if (open == null) "Pornește un antrenament" else "Oprește antrenamentul", C.strain, filled = open == null) {
            app.toggleWorkout(); reopen()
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
        note(box, "Ca „Body Battery” de la Garmin: pornește dimineața de la cât te-a încărcat somnul (${t.energyStart}), se reîncarcă puțin când stai liniștit și se consumă cu stresul și cu efortul. Un somn bun o umple la loc.")
    }

    private fun tempDetail(box: LinearLayout) {
        val t = shown ?: return
        val tr = RANGES.take(3)
        box.add(ctx.segmented(tr.map { it.first }, tr.indexOfFirst { it.second == tempDays }.coerceAtLeast(0), C.yellow) { i -> tempDays = tr[i].second; reopen() })
        val chart = LineChartView(ctx).apply { color = C.yellow; dots = tempDays <= 30; yAxis = true; unit = "°C"; baseline = 0f; minY = -1.5f; maxY = 1.5f }
        box.add(chart, h = ctx.dp(150), top = 10)
        app.bg({ if (tempDays <= 30) t.history.takeLast(tempDays) else app.repo.history(tempDays) }) { h ->
            chart.values = h.map { it.tempDev?.toFloat() }
            chart.labels = sparseLabels(h.map { it.dayStart })
            chart.scrub.tip = { i -> h.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (d.tempDev?.let { "%+.1f °C · %s".format(it, tempWord(it)) } ?: "fără date") } }
        }
        val td = t.day.tempDev
        note(box, if (td != null) nightWord().replaceFirstChar { it.uppercase() } + ": %+.1f °C față de media ta din nopțile anterioare (linia punctată = media).".format(td)
            else "Încă nu am abaterea (" + tempStatus(t) + "). Am nevoie de temperatura din cel puțin 3 nopți anterioare, din memoria brățării.")
        note(box, "Senzorul măsoară pielea, nu temperatura corpului, așa că arăt doar diferența față de tine. Peste +0.5 °C poate însemna început de răceală, alcool sau o cameră prea caldă.")
    }

    private fun activeDetail(box: LinearLayout) {
        val t = t ?: return
        title(box, "Minute active · 7 zile")
        val w = t.history.takeLast(7)
        val chart = BarChartView(ctx).apply {
            values = t.activeWeek.map { it?.toFloat() }
            colors = listOf(T.blue); target = 30f
            labels = w.map { dayLabel(it.dayStart) }
            scrub.tip = { i -> w.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n" + (t.activeWeek.getOrNull(i)?.let { "$it minute active" } ?: "fără date") } }
        }
        box.add(chart, h = ctx.dp(120), top = 8)
        val wk = t.activeWeek.filterNotNull().sum()
        note(box, "Săptămâna asta: $wk minute (recomandat: cel puțin 150). Ca la Garmin: socotesc doar minutele de efort cel puțin moderat (puls peste 40% din rezerva ta, de ex. mers alert), în reprize de minimum 3 minute; cele intense (peste 60%) contează dublu. Mersul prin casă nu intră.")
    }

    private fun recoveryDetail(box: LinearLayout) {
        val t = t ?: return
        val d = t.day
        title(box, d.recovery?.let { "Recuperarea de azi: $it%" } ?: "Recuperarea apare după prima noapte cu brățara")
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
                box.add(MetricBar(ctx).apply { fill = p.score / 100f; fillColors = intArrayOf(C.alpha(C.recovery(p.score), 0.5f), C.recovery(p.score)) }, h = ctx.dp(18))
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
        note(box, "Fiecare valoare e comparată cu media TA din ultimele 4 săptămâni, nu cu media altor oameni. O zi obișnuită pentru tine iese în jur de 55–65%; peste 67% ești odihnit, sub 34% corpul cere o zi ușoară. " +
            "Ingredientele sunt cele pe care WHOOP și Bevel le descriu public (HRV, puls în repaus, somn, respirație, temperatura pielii); ponderile sunt ale Vigor.")
    }

    private fun respDetail(box: LinearLayout) {
        val t = t ?: return
        val r = t.resp
        title(box, r?.let { "Respirația în somn: %.1f pe minut".format(it) } ?: "Respirația apare după o noapte cu brățara")
        note(box, listOfNotNull(
            t.respBase?.let { "Media ta din nopțile anterioare: %.1f pe minut.".format(it) },
            "O calculez din cum variază pulsul cu fiecare respirație, în timpul somnului. La adulți, 12–20 pe minut e obișnuit, dar contează mai ales diferența față de tine: peste +1.5 față de medie poate anunța o răceală sau oboseală, și scade puțin recuperarea.",
        ).joinToString("\n\n"))
    }

    private fun spo2Status(t: Today): String {
        val o = t.spo2
        return when {
            o?.pct != null -> "estimare din somn"
            o?.raw != null -> "calcul nesigur"
            o != null -> "semnal prea slab"
            t.day.sleep == null -> "fără somn"
            else -> "fără semnal"
        }
    }

    /** De ce există sau nu un procent pentru noaptea arătată. */
    private fun spo2Why(t: Today): String {
        val o = t.spo2
        return when {
            o?.pct != null -> "Mediana nopții: ~${o.pct}%, din ${o.windows} minute cu semnal bun."
            o?.raw != null -> "Calculul a dat ${o.raw.roundToInt()}%, în afara intervalului 90–100% în care pot avea încredere în el. Nu îl arăt ca rezultat."
            o != null -> "Brățara a trimis semnalul, dar numai ${o.windows} din ${o.total} minute sunt destul de clare (am nevoie de ${ro.vigor.app.data.Spo2.MIN_WINDOWS})."
            t.day.sleep == null -> "Apare după o noapte cu brățara pe mână."
            else -> "Nu am semnalul de oxigen pentru noaptea asta. Vigor îl salvează începând cu versiunea 3.21."
        }
    }

    private fun spo2Detail(box: LinearLayout) {
        val t = shown ?: return
        val o = t.spo2
        title(box, "Oxigenul din sânge, ${nightWord()}")
        if (o?.pct != null) {
            val chart = LineChartView(ctx).apply {
                color = T.teal; yAxis = true; unit = "%"
                values = o.points.map { it.second.toFloat() }
                minY = minOf(90f, values.minOf { it!! }); maxY = maxOf(100f, values.maxOf { it!! })
                labels = o.points.mapIndexed { i, p -> if (i == 0 || i == o.points.size / 2 || i == o.points.size - 1) clock(p.first) else "" }
                scrub.tip = { i -> o.points.getOrNull(i)?.let { (ts, v) -> clock(ts) + "\n~${v.roundToInt()}%" } }
            }
            box.add(chart, h = ctx.dp(150), top = 8)
        }
        note(box, spo2Why(t))
        title(box, "Ultimele 30 de nopți", 14)
        val hist = LineChartView(ctx).apply { color = T.teal; dots = true; yAxis = true; unit = "%"; minY = 90f; maxY = 100f }
        box.add(hist, h = ctx.dp(130), top = 8)
        app.bg({ app.repo.spo2History(30) }) { h ->
            hist.values = h.map { it.second?.pct?.toFloat() }
            hist.labels = sparseLabels(h.map { it.first })
            hist.scrub.tip = { i -> h.getOrNull(i)?.let { (d, n) -> tipDate(d) + "\n" + (n?.pct?.let { "~$it%" } ?: "fără estimare") } }
        }
        note(box, "WHOOP nu trimite procentul, ci doar lumina roșie și infraroșie. Procentul e estimat cu o formulă generală, necalibrată pe brățara ta, și poate greși cu câteva procente. Nu îl folosi pentru decizii medicale; pentru asta ai nevoie de un pulsoximetru.")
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
        note(box, "Ritm sub 1× = îmbătrânești mai lent decât calendarul. Estimare din ${b.days} nopți, nu diagnostic medical.", 11)
    }
}
