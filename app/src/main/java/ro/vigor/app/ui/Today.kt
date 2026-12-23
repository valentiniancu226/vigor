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

    // ---- antetul ----
    private val strapIcon = StrapIcon(ctx)
    private val batteryIcon = BatteryIcon(ctx)
    private val batteryPct = ctx.label("", 13f, C.text, BOLD)
    private val dateLbl = ctx.label("", 14f, T.label, BOLD)
    private val greeting = ctx.label("", 24f, C.text, BLACK).apply {
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(14, (24 * Fonts.SCALE).toInt(), 1, android.util.TypedValue.COMPLEX_UNIT_SP)
    }

    // ---- vremea (Open-Meteo): acum + 3 ore următoare; apăsat = prognoza pe zile ----
    private val wIcon = WeatherIcon(ctx)
    private val wTemp = ctx.label("", 30f, C.text, BLACK)
    private val wDesc = ctx.label("", 15f, C.text, BOLD).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val wSub = ctx.label("", 12.5f, T.dim, BOLD).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val wHours = ctx.hbox(Gravity.CENTER_VERTICAL)
    private val wMore = ctx.vbox().apply { visibility = View.GONE }
    private var weather: ro.vigor.app.data.Weather.Now? = null
    private val weatherCard = ctx.vbox {
        background = rounded(T.tile, dp(20).toFloat())
        setPadding(dp(12), dp(8), dp(10), dp(8))
        visibility = View.GONE
        add(ctx.hbox(Gravity.CENTER_VERTICAL) {
            add(wIcon, dp(44), dp(44))
            add(wTemp.apply { setPadding(dp(6), 0, dp(8), 0) })
            add(ctx.vbox { addView(wDesc); addView(wSub) }, 0, weight = 1f)
            add(wHours)
        })
        add(wMore)
        setOnClickListener {
            wMore.visibility = if (wMore.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
    }
    private val status = ctx.label("", 12f, C.sub)
    private val updateBanner = ctx.vbox()

    // ---- butonul „M-am trezit” (dimineața, cât timp somnul nopții nu e încă închis) ----
    private val wakeBtn = ctx.button("🌙  M-am trezit · închide somnul", C.sleep) { wakeNow() }
    private fun wakeNow() = wakeAt(System.currentTimeMillis())
    private fun wakeAt(ts: Long) {
        app.bg({ app.repo.endSleepAt(ts) }) { st ->
            val pr = app.repo.prefs
            val learned = if (pr.wakeSamples > 0 && pr.wakeRise > 0) "\nÎnvăț tiparul tău (${pr.wakeSamples}× apăsat): la trezire pulsul îți crește cu ~%.0f bpm".format(pr.wakeRise) else ""
            android.widget.Toast.makeText(ctx, (if (st != null) "Somn salvat: ${clock(st)} – ${clock(ts)}" else "Nu am găsit somn în pulsul din ultimele 16 ore") + learned, android.widget.Toast.LENGTH_LONG).show()
            app.bump()
        }
    }

    // ---- cele trei inele ----
    private val ringEffort = ScoreRing(ctx).apply { c1 = T.orange; c2 = T.orange2 }
    private val ringRecovery = ScoreRing(ctx).apply { c1 = C.green; c2 = T.teal }
    private val ringSleep = ScoreRing(ctx).apply { c1 = C.sleep; c2 = T.blue }

    // ---- stres și energie ----
    private val stressDial = StressDial(ctx)
    private val stressUpdated = ctx.label("", 14f, T.dim, BOLD)
    private val stressDot = View(ctx)
    private val sMax = ctx.label("–", 22f, C.text, BLACK)
    private val sMin = ctx.label("–", 22f, C.text, BLACK)
    private val sAvg = ctx.label("–", 22f, C.text, BLACK)
    private val energyBar = TickBar(ctx)
    private val energyPct = ctx.label("–", 21f, C.text, BLACK)

    // ---- plăcile „Monitorul sănătății” ----
    private inner class Tile(val key: String, icon: String, name: String, val build: (LinearLayout) -> Unit) {
        val value = ctx.label("–", 32f, C.text, BLACK)
        val unit = ctx.label("", 15f, C.sub, BOLD)
        val sub = ctx.label("", 13f, T.dim)
        val bar = VBar(ctx)
        val root = android.widget.FrameLayout(ctx).apply {
            background = rounded(T.tile, ctx.dp(20).toFloat())
            val inner = ctx.vbox {
                setPadding(dp(16), dp(14), dp(28), dp(14))
                add(ctx.label("$icon  $name", 16f, T.label, BOLD).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                add(ctx.hbox(Gravity.BOTTOM) { addView(value); addView(unit.apply { setPadding(dp(4), 0, 0, dp(4)) }) }, top = 8)
                add(sub.apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, top = 1)
            }
            addView(inner, android.widget.FrameLayout.LayoutParams(-1, -2))
            addView(bar, android.widget.FrameLayout.LayoutParams(ctx.dp(8), -1).apply { gravity = Gravity.END; setMargins(0, ctx.dp(14), ctx.dp(12), ctx.dp(14)) })
            setOnClickListener { toggle(key) }
        }
        fun set(v: String, u: String, s: String, f: Float?, col: Int) {
            value.text = v; value.setTextColor(if (v == "–") C.sub else C.text)
            unit.text = u; sub.text = s; bar.fraction = f; bar.color = col
        }
    }

    private val tRhr = Tile("rhr", "❤️", "Puls repaus") { pulseDetail(it) }
    private val tHrv = Tile("hrv", "💚", "HRV") { hrvDetail(it) }
    private val tResp = Tile("resp", "🌬️", "Respirație") { respDetail(it) }
    private val tTemp = Tile("temp", "🌡", "Temp. piele") { tempDetail(it) }
    private val tSpo2 = Tile("spo2", "🩸", "SpO₂") { spo2Detail(it) }
    private val tActive = Tile("active", "🏃", "Activ") { activeDetail(it) }
    private val tAge = Tile("age", "🟢", "Vârsta") { ageDetail(it) }

    // ---- încărcarea cardio ----
    private val loadValue = ctx.label("–", 36f, C.text, BLACK)
    private val loadWord = ctx.label("", 14f, C.sub, BOLD)
    private val loadChart = LineChartView(ctx).apply { color = 0xFF8E7CFF.toInt(); minY = 1f; maxY = 13f }
    private val hostLoad = ctx.vbox()

    // ---- somnul de azi-noapte ----
    private val sleepTitle = ctx.label("–", 16f, C.text, BLACK)
    private val sleepStrip = MetricBar(ctx)
    private val sleepLegend = ctx.label("", 11f, T.dim)

    // ---- pastila cu pulsul live (plutește jos) ----
    private val liveBpm = ctx.label("–", 22f, C.text, BLACK)
    private val heartGlyph = ctx.label("♥", 24f, C.heart).apply { gravity = Gravity.CENTER }
    private val miniMonitor = PulseMonitorView(ctx).apply {
        showHeart = false
        // inima din stânga bate în ritmul pulsului tău
        onBeat = { b -> val sc = 0.9f + 0.32f * b.coerceIn(0f, 1f); heartGlyph.scaleX = sc; heartGlyph.scaleY = sc }
    }
    private val livePill = ctx.hbox {
        background = rounded(0xE6262C35.toInt(), dp(30).toFloat(), dp(1), 0x22FFFFFF)
        elevation = dp(10).toFloat()
        setPadding(dp(18), 0, dp(18), 0)
        add(heartGlyph, dp(30), dp(30))
        add(liveBpm.apply { setPadding(dp(10), 0, 0, 0) })
        add(ctx.label(" bpm acum", 12f, C.sub).apply { setPadding(0, dp(4), 0, 0) })
        add(miniMonitor, 0, dp(32), weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12) }
        add(ctx.label("›", 22f, C.sub, BOLD).apply { setPadding(dp(10), 0, 0, dp(3)) })
        setOnClickListener { toggle("rhr"); scrollTo(hostOf("rhr")) }
    }
    // ---- jurnalul de stare: butonul cu microfon (oricând), notele de azi ----
    private val micBtn = MicButton(ctx).apply {
        elevation = ctx.dp(10).toFloat()
        contentDescription = "Notă vocală în jurnal"
        setOnClickListener { JournalUi.record(ctx) { loadJournal() } }
        // ținut apăsat = scrii nota în loc s-o spui
        setOnLongClickListener { JournalUi.write(ctx) { loadJournal() }; true }
    }
    private val journalList = ctx.vbox()
    private val journalCount = ctx.label("", 13f, T.dim, BOLD)
    private val hostJournal = ctx.vbox()
    private var journalToday: List<ro.vigor.app.data.JournalNote> = emptyList()
    private fun loadJournal() {
        val from = ro.vigor.app.data.Repository.startOfDay(System.currentTimeMillis())
        app.bg({ ro.vigor.app.data.Journal.between(app.repo.db, from, from + ro.vigor.app.data.Repository.DAY) to ro.vigor.app.data.Journal.count(app.repo.db) }) { (list, total) ->
            journalToday = list
            journalCount.text = if (total == 0) "" else "$total note în total"
            journalList.removeAllViews()
            if (list.isEmpty()) journalList.add(ctx.label("Spune sau scrie oricând cum te simți, ce ai mâncat sau băut, cum ai dormit. Salvez nota cu pulsul, energia și efortul din orele dinainte, ca după câteva săptămâni să găsim tipare.", 13f, C.sub))
            else list.takeLast(3).reversed().forEach { n -> journalList.add(JournalUi.noteRow(ctx, n, false) { loadJournal() }) }
            if (openKey == "journal") reopen()
        }
    }

    override val root: View = android.widget.FrameLayout(ctx).apply {
        addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1))
        addView(livePill, android.widget.FrameLayout.LayoutParams(-1, ctx.dp(58)).apply {
            gravity = Gravity.BOTTOM; setMargins(ctx.dp(16), 0, ctx.dp(16 + 58 + 10), ctx.dp(18))
        })
        addView(micBtn, android.widget.FrameLayout.LayoutParams(ctx.dp(58), ctx.dp(58)).apply {
            gravity = Gravity.BOTTOM or Gravity.END; setMargins(0, 0, ctx.dp(16), ctx.dp(18))
        })
    }

    // ---- detaliile: se deschid sub secțiunea apăsată, unul singur odată ----
    private val hostRings = ctx.vbox()
    private val hostStress = ctx.vbox()
    private val hostGrid = List(4) { ctx.vbox() }
    private val hostSleep = ctx.vbox()
    private var openKey: String? = null
    private val builders: Map<String, Pair<LinearLayout, (LinearLayout) -> Unit>> by lazy {
        mapOf(
            "effort" to (hostRings to { b: LinearLayout -> effortDetail(b) }),
            "recovery" to (hostRings to { b: LinearLayout -> recoveryDetail(b) }),
            "sleepRing" to (hostRings to { b: LinearLayout -> sleepDetail(b) }),
            "stress" to (hostStress to { b: LinearLayout -> if (SHOW_STRESS) { stressDetail(b); b.add(ctx.space(14), h = ctx.dp(18)) }; energyDetail(b) }),
            "rhr" to (hostGrid[0] to tRhr.build), "hrv" to (hostGrid[0] to tHrv.build),
            "resp" to (hostGrid[1] to tResp.build), "spo2" to (hostGrid[1] to tSpo2.build),
            "temp" to (hostGrid[2] to tTemp.build), "active" to (hostGrid[2] to tActive.build),
            "age" to (hostGrid[3] to tAge.build),
            "sleep" to (hostSleep to { b: LinearLayout -> sleepDetail(b) }),
            "load" to (hostLoad to { b: LinearLayout -> effortDetail(b) }),
            "journal" to (hostJournal to { b: LinearLayout -> journalDetail(b) }),
        )
    }
    private fun hostOf(key: String) = builders[key]?.first
    private fun toggle(key: String) { openKey = if (openKey == key) null else key; renderDetail() }
    /** Reconstruiește detaliul deschis (la date noi sau la schimbarea intervalului). */
    private fun reopen() = renderDetail()
    private fun renderDetail() {
        (explorer.parent as? LinearLayout)?.removeView(explorer)
        (explorerTitle.parent as? LinearLayout)?.removeView(explorerTitle)
        (explorerStats.parent as? LinearLayout)?.removeView(explorerStats)
        (listOf(hostRings, hostStress, hostSleep, hostLoad, hostJournal) + hostGrid).forEach { it.removeAllViews() }
        val tiles = listOf(tRhr, tHrv, tResp, tSpo2, tTemp, tActive, tAge)
        tiles.forEach { it.root.background = rounded(if (it.key == openKey) T.tileHi else T.tile, ctx.dp(20).toFloat(), if (it.key == openKey) ctx.dp(1) else 0, C.alpha(C.green, 0.5f)) }
        val k = openKey ?: return
        val (host, build) = builders[k] ?: return
        val box = ctx.vbox { background = rounded(T.tile, dp(20).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(14)) }
        build(box)
        host.add(box, top = 12)
    }
    private fun scrollTo(v: View?) { v ?: return; scroll.post { scroll.smoothScrollTo(0, (v.top - ctx.dp(200)).coerceAtLeast(0)) } }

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

    private fun section(title: String) = col.add(ctx.label(title, 22f, C.text, BLACK), top = 30)

    init {
        col.setPadding(ctx.dp(18), ctx.dp(10), ctx.dp(18), ctx.dp(100))
        // antet compact: data + salutul în stânga, conexiune + baterie + rotiță în dreapta; dedesubt vremea
        col.add(ctx.hbox(Gravity.CENTER_VERTICAL) {
            add(ctx.vbox {
                addView(dateLbl)
                addView(greeting)
            }, 0, weight = 1f)
            add(ctx.hbox(Gravity.CENTER_VERTICAL) {
                background = rounded(T.tile, dp(26).toFloat(), dp(1), 0x14FFFFFF)
                setPadding(dp(8), dp(4), dp(4), dp(4))
                add(strapIcon, dp(32), dp(32))
                add(batteryIcon, dp(22), dp(22)).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8) }
                add(batteryPct.apply { setPadding(dp(3), 0, dp(4), 0) })
                add(GearIcon(ctx).apply { setOnClickListener { openSettings() } }, dp(40), dp(40))
            }).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = ctx.dp(8) }
        })
        col.add(weatherCard, top = 12)
        strapIcon.setOnClickListener {
            android.widget.Toast.makeText(ctx, when (app.hr.state.value) {
                ConnState.CONNECTED -> "Brățară conectată" + app.hr.lastSync.value.let { if (it > 0) " · sincronizat la ${clock(it)}" else "" }
                ConnState.CONNECTING, ConnState.RECONNECTING -> "Se conectează…"
                else -> "Brățara nu e conectată · intră în setări"
            }, android.widget.Toast.LENGTH_SHORT).show()
        }
        col.add(status, top = 6)
        col.add(updateBanner)

        // inelele
        col.add(ctx.hbox {
            for ((ring, name, key) in listOf(Triple(ringEffort, "Efort", "effort"), Triple(ringRecovery, "Recuperare", "recovery"), Triple(ringSleep, "Somn", "sleepRing"))) {
                add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
                    setPadding(dp(2), 0, dp(2), 0)
                    add(ring, -1, 0); ring.layoutParams = LinearLayout.LayoutParams(-1, 0).also { ring.square = true }
                    add(ctx.label(name, 17f, T.label, BOLD).apply { gravity = Gravity.CENTER }, top = 6)
                    setOnClickListener { toggle(key) }
                }, 0, weight = 1f)
            }
        }, top = 18)
        col.add(hostRings)

        // energie (stresul e ascuns din 3.19, la cererea lui Valentin: „nu mă ajută”; se calculează mai departe
        // pentru energie și jurnal. Pentru a-l readuce: SHOW_STRESS = true)
        section(if (SHOW_STRESS) "Stres și energie" else "Energie")
        stressDot.background = rounded(C.green, ctx.dp(5).toFloat())
        if (SHOW_STRESS) col.add(ctx.hbox {
            background = rounded(T.tile, dp(20).toFloat())
            setPadding(dp(16), dp(14), dp(14), dp(14))
            add(ctx.vbox {
                add(ctx.hbox { add(stressDot, dp(9), dp(9)); add(ctx.label("Stresul de azi", 18f, C.text, BLACK).apply { setPadding(dp(8), 0, 0, 0) }) })
                add(stressUpdated, top = 3)
                add(ctx.hbox {
                    for ((v, n) in listOf(sMax to "Maxim", sMin to "Minim", sAvg to "Medie")) add(ctx.vbox { addView(v); addView(ctx.label(n, 14f, T.dim, BOLD)) }, 0, weight = 1f)
                }, top = 14)
            }, 0, weight = 1f)
            add(stressDial, dp(100), dp(100))
            setOnClickListener { toggle("stress") }
        }, top = 4)
        col.add(ctx.hbox {
            background = rounded(T.tile, dp(20).toFloat())
            setPadding(dp(16), dp(12), dp(16), dp(12))
            add(ctx.label("⚡", 21f, T.orange))
            add(energyBar, 0, dp(28), weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).setMargins(dp(10), 0, dp(10), 0) }
            add(energyPct)
            setOnClickListener { toggle("stress") }
        }, top = if (SHOW_STRESS) 10 else 4)
        col.add(hostStress)

        // jurnalul de stare
        section("Jurnal de stare")
        col.add(ctx.vbox {
            background = rounded(T.tile, dp(20).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            add(ctx.hbox {
                add(ctx.vbox { addView(ctx.label("🎙  Notele de azi", 18f, C.text, BLACK)); addView(journalCount) }, 0, weight = 1f)
                add(ctx.label("›", 22f, C.sub, BOLD))
            })
            add(journalList, top = 4)
            add(ctx.hbox {
                add(ctx.button("🎤  Spune", T.orange) { JournalUi.record(ctx) { loadJournal() } }, 0, weight = 1f)
                add(ctx.button("✍️  Scrie", T.orange, filled = false) { JournalUi.write(ctx) { loadJournal() } }, 0, weight = 1f)
                    .also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(10) }
            }, top = 10)
            setOnClickListener { toggle("journal") }
        }, top = 4)
        col.add(hostJournal)

        // monitorul sănătății: plăci câte două
        section("Monitorul sănătății")
        listOf(tRhr to tHrv, tResp to tSpo2, tTemp to tActive, tAge to null).forEachIndexed { i, (a, b) ->
            col.add(ctx.hbox {
                add(a.root, 0, dp(132), weight = 1f)
                if (b != null) add(b.root, 0, dp(132), weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12) }
            }, top = if (i == 0) 4 else 12)
            col.add(hostGrid[i])
        }

        // încărcarea cardio (ca „Cardio Load” la Bevel)
        section("Încărcare cardio")
        col.add(ctx.vbox {
            background = rounded(T.tile, dp(20).toFloat())
            setPadding(dp(14), dp(14), dp(14), dp(12))
            add(ctx.hbox { add(ctx.label("⚡  Încărcare cardio · 7 zile", 17f, C.text, BLACK), 0, weight = 1f); add(ctx.label("›", 20f, C.sub, BOLD)) })
            add(ctx.hbox(Gravity.BOTTOM) {
                add(ctx.vbox { addView(loadValue); addView(loadWord) }, dp(120))
                add(loadChart, 0, dp(80), weight = 1f)
            }, top = 6)
            setOnClickListener { toggle("load") }
        }, top = 4)
        col.add(hostLoad)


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
        app.bg({ Insights.today(app.repo) }) { r -> t = r; render(r) }
    }

    private fun loadWeather() {
        if (weather == null) ro.vigor.app.data.Weather.cached(ctx)?.let { renderWeather(it) }
        ro.vigor.app.data.Weather.refresh(ctx) { renderWeather(it ?: return@refresh) }
    }

    private fun renderWeather(w: ro.vigor.app.data.Weather.Now) {
        weather = w
        weatherCard.visibility = View.VISIBLE
        wIcon.code = w.code; wIcon.day = w.day
        wTemp.text = "${w.temp}°"
        wDesc.text = ro.vigor.app.data.Weather.text(w.code, w.day)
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
        strapIcon.state = when (st) {
            ConnState.CONNECTED -> StrapIcon.S.ON
            ConnState.CONNECTING, ConnState.RECONNECTING -> StrapIcon.S.BUSY
            else -> StrapIcon.S.OFF
        }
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
        miniMonitor.bpm = if (ok) l.bpm else 0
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
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val hello = when (hour) { in 5..11 -> "Bună dimineața"; in 12..17 -> "Bună ziua"; else -> "Bună seara" }
        greeting.text = app.repo.prefs.userName.trim().let { if (it.isEmpty()) "$hello!" else "$hello, $it!" }
        dateLbl.text = dateLong(System.currentTimeMillis())
        loadWeather()

        // „M-am trezit”: dimineața (4–13), când somnul nopții lipsește sau s-a încheiat în ultima oră (poate prea devreme)
        val hourNow = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val sEnd = d.sleep?.session?.end

        // inele
        val eff = effort13(d.strain)
        ringEffort.value = "%.1f".format(eff).removeSuffix(",0").removeSuffix(".0"); ringEffort.sub = "/ 13"
        ringEffort.fraction = ((eff - 1) / 12).toFloat()
        ringRecovery.value = d.recovery?.let { "$it%" } ?: "–"; ringRecovery.sub = ""
        ringRecovery.fraction = (d.recovery ?: 0) / 100f
        d.recovery?.let { r ->
            when { r >= 67 -> { ringRecovery.c1 = C.green; ringRecovery.c2 = T.teal }
                r >= 34 -> { ringRecovery.c1 = C.yellow; ringRecovery.c2 = T.orange }
                else -> { ringRecovery.c1 = C.red; ringRecovery.c2 = T.orange2 } }
        }
        val s = d.sleep
        ringSleep.value = s?.let { "${it.asleepMin / 60}h%02d".format(it.asleepMin % 60) } ?: "–"
        ringSleep.sub = t.sleepScore?.let { "scor $it" } ?: ""
        ringSleep.fraction = (t.sleepScore ?: s?.performance ?: 0) / 100f

        // stres
        val sh = t.stressHours.map { it.second }
        val st = t.stress
        stressDial.value = st
        stressDot.background = rounded(st?.let { stressColor(it) } ?: C.sub, ctx.dp(5).toFloat())
        stressUpdated.text = t.stressWin.lastOrNull()?.let { "acum ${it.second} (${stressWord(it.second.toDouble())}) · la ${clock(it.first + 180_000L)}" } ?: "se strâng date de azi"
        val sw = t.stressWin.map { it.second }
        sMax.text = sw.maxOrNull()?.toString() ?: "–"
        sMin.text = sw.minOrNull()?.toString() ?: "–"
        sAvg.text = st?.roundToInt()?.toString() ?: "–"
        val en = t.energyNow
        energyBar.fraction = (en ?: 0) / 100f
        energyBar.color = when { en == null -> C.sub; en >= 50 -> T.orange; en >= 25 -> C.yellow; else -> C.red }
        energyPct.text = en?.let { "$it%" } ?: "–"

        // plăci
        val rhr = d.hrv?.restingHr?.takeIf { it > 0 }
        val bRhr = d.baselineRhr
        tRhr.set(rhr?.toString() ?: "–", "bpm",
            if (rhr != null && bRhr != null) (rhr - bRhr).roundToInt().let { if (it <= 0) "▼ ${-it} față de medie" else "▲ $it față de medie" } else "azi-noapte",
            rhr?.let { ((80 - it) / 40f) }, C.heart)
        val hrv = d.hrv
        val base = d.baselineHrv
        val delta = if (hrv != null && base != null) ((hrv.rmssd / base - 1) * 100).roundToInt() else null
        val hrvHist = t.history.mapNotNull { it.hrv?.rmssd }.sorted()
        val zone = if (hrvHist.size >= 3) "zona ${hrvHist[hrvHist.size / 5].roundToInt()}–${hrvHist[hrvHist.size * 4 / 5].roundToInt()}" else "zona se formează"
        tHrv.set(hrv?.rmssd?.roundToInt()?.toString() ?: "–", "ms",
            (delta?.let { (if (it >= 0) "▲ $it%" else "▼ ${-it}%") + " · " } ?: "") + zone,
            hrv?.let { ((it.rmssd - 20) / 80).toFloat() }, C.hrv)
        val resp = t.resp
        tResp.set(resp?.let { "%.1f".format(it) } ?: "–", "/min",
            resp?.let { r -> t.respBase?.let { b -> if (r > b + 1.5) "peste media ta" else "normal" } ?: "baza se formează" } ?: "din somn",
            resp?.let { ((it - 8) / 12).toFloat() }, T.blue)
        val ox = t.spo2
        tSpo2.set(ox?.pct?.let { "~$it" } ?: "–", "%", spo2Status(t),
            ox?.pct?.let { (it - 88) / 12f }, T.teal)
        val td = d.tempDev
        tTemp.set(td?.let { "%+.1f".format(it) } ?: "–", "°C", if (td != null) tempWord(td) else tempStatus(t),
            td?.let { ((it + 1.5) / 3.0).toFloat() }, td?.let { tempColor(it) } ?: C.sub)
        val am = t.activeMin
        tActive.set(am?.toString() ?: "–", "min", "obiectiv 30 pe zi", am?.let { it / 30f }, T.orange)
        val b = t.bodyAge
        val days = t.history.count { it.hrv != null }
        tAge.set(b?.let { "%.0f".format(it.age) } ?: "–", "ani",
            b?.let { val df = it.age - it.realAge; if (df <= 0) "%.1f sub vârsta reală".format(-df) else "%.1f peste vârsta reală".format(df) } ?: "se strâng date ($days / 7)",
            b?.let { ((it.realAge + 12 - it.age) / 24.0).toFloat() }, b?.let { if (it.age <= it.realAge) C.green else C.yellow } ?: C.sub)

        // încărcare cardio, pe scara efortului 1–13
        val la = t.loadAcute; val lc = t.loadChronic
        loadValue.text = la?.let { "%.1f".format(effort13(it)) } ?: "–"
        loadWord.text = if (la != null && lc != null && lc >= 0.5) { val r = la / lc
            when { r < 0.8 -> "în scădere"; r <= 1.3 -> "echilibrată"; r <= 1.5 -> "în creștere"; else -> "prea mult" } } else "se strâng date (${t.loadDays} / ${Insights.LOAD_MIN_MONTH} zile)"
        loadWord.setTextColor(if (loadWord.text == "prea mult") C.red else if (loadWord.text == "echilibrată") C.green else C.sub)
        loadChart.values = t.loadSeries.map { p -> p.second?.let { effort13(it).toFloat() } }

        // somn
        sleepTitle.text = s?.let { "🌙  ${hm(it.asleepMin)} · ${it.performance}% din necesar" } ?: "🌙  Niciun somn azi-noapte"
        sleepStrip.apply {
            stages = if (s == null) emptyList() else listOf(Stage.DEEP, Stage.LIGHT, Stage.REM, Stage.AWAKE).map { st2 -> stageColor(st2) to s.stageMin(st2) / maxOf(s.durationMin, 1).toFloat() }
            refresh()
        }
        sleepLegend.text = s?.let { sl -> val tot = maxOf(sl.durationMin, 1)
            listOf(Stage.DEEP, Stage.LIGHT, Stage.REM, Stage.AWAKE).joinToString("   ") { "${stageName(it).lowercase(RO)} ${sl.stageMin(it) * 100 / tot}%" } } ?: "Somnul se detectează singur din puls când porți brățara noaptea."

        renderDetail()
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

    // benzile Garmin/Firstbeat: 0–25 odihnă, 26–50 scăzut, 51–75 mediu, 76–100 ridicat
    private fun stressWord(v: Double) = when { v <= 25 -> "odihnă"; v <= 50 -> "scăzut"; v <= 75 -> "mediu"; else -> "ridicat" }
    private fun stressColor(v: Double) = when { v <= 25 -> C.hrv; v <= 50 -> C.green; v <= 75 -> C.yellow; else -> C.red }

    // ------------------------------------------------------------- detalii
    private fun title(box: LinearLayout, s: String, top: Int = 0) = box.add(ctx.label(s, 13f, C.text, BOLD), top = top)
    private fun note(box: LinearLayout, s: String, top: Int = 8) = box.add(ctx.label(s, 12f, C.sub), top = top)

    private fun hrvDetail(box: LinearLayout) {
        val t = t ?: return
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
        val m = app.openMeasurement.value
        box.add(ctx.button(if (m == null) "Măsurare HRV de dimineață (3 min)" else "Anulează măsurarea", C.hrv, filled = m == null) {
            if (m != null) app.cancelMeasurement()
            else if (app.hr.state.value == ConnState.CONNECTED) app.startMeasurement()
            else android.widget.Toast.makeText(ctx, "Conectează mai întâi brățara", android.widget.Toast.LENGTH_SHORT).show()
            reopen()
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
        // „Când ai adormit / te-ai trezit?”: tragi mânerele pe graficul nopții și salvezi; Vigor învață din alegerea ta
        val now = System.currentTimeMillis()
        val sess = s?.session?.takeIf { it.id > 0 }
        val pFrom = s?.session?.start?.minus(3 * 3600_000L) ?: (now - 10 * 3600_000L)
        val pTo = maxOf(now, s?.session?.end ?: now)
        val pickTitle = ctx.label(if (sess != null) "Când ai adormit și când te-ai trezit? Trage mânerele pe grafic." else "Când te-ai trezit? Trage cu degetul pe grafic.", 14f, C.text, BOLD)
        box.add(pickTitle, top = 14)
        val picker = WakePickerView(ctx).apply { from = pFrom; to = pTo; selected = s?.session?.end ?: now
            if (sess != null) { twoHandles = true; onset = sess.start } }
        val saveBtn = ctx.label("", 14f, C.sleep, BOLD).apply {
            gravity = Gravity.CENTER; background = rounded(C.alpha(C.sleep, 0.18f), dp(18).toFloat())
            setPadding(dp(16), dp(9), dp(16), dp(9))
        }
        picker.onChange = { ts -> saveBtn.text = if (sess != null) "🌙  Salvează ${clock(picker.onset)} – ${clock(ts)}" else "🌙  M-am trezit la ${clock(ts)}" }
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
        box.add(ctx.label("Tipare", 17f, C.text, BLACK), top = 18)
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
        box.add(ctx.button("✍️  Scrie o notă", C.sub, filled = false) { JournalUi.write(ctx) { loadJournal() } }, top = 16)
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
        val t = t ?: return
        val tgt = effortTarget13(t.day.recovery)
        val wkBox = ctx.vbox()
        box.add(wkBox)
        app.bg({ app.repo.detectedWorkouts(t.day.dayStart) to app.repo.dayTrimp(t.day.dayStart) }) { (list, load) ->
            wkBox.removeAllViews()
            wkBox.add(ctx.label("Azi: ${hm(load.second)} peste 110 bpm · încărcare cardio %.0f (TRIMP)".format(load.first), 13f, C.text, BOLD))
            wkBox.add(ctx.label("Scara e logaritmică, ca la WHOOP: încărcare 60 ≈ efort 6, 150 ≈ 9, 500 (concurs de ciclism de 3–4 ore) = 13.", 11f, C.sub), top = 3)
            wkBox.add(ctx.space(12), h = ctx.dp(12))
            if (list.isEmpty()) return@bg
            wkBox.add(ctx.label("Antrenamente detectate azi", 13f, C.text, BOLD))
            list.forEach { w ->
                wkBox.add(ctx.hbox {
                    add(ctx.vbox {
                        addView(ctx.label("${clock(w.start)} – ${clock(w.end)} · ${hm(((w.end - w.start) / 60_000L).toInt())}", 13f, C.text, BOLD))
                        addView(ctx.label("puls mediu ${w.avgHr} · maxim ${w.maxHr} bpm", 11f, C.sub))
                    }, 0, weight = 1f)
                    addView(ctx.label("%.1f".format(effort13(w.strain)), 18f, T.orange, BLACK))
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
        note(box, (tgt?.let { "Ținta de azi, după recuperarea ta (${t.day.recovery}%%): %.0f–%.0f.\n".format(it.first, it.second) } ?: "") +
            "Efortul crește cu timpul petrecut peste 110 bpm, mai repede cu cât pulsul e mai mare. 1–5 ușor, 6–9 moderat, 10–13 intens.")
        val a = t.loadAcute; val c = t.loadChronic
        title(box, "Încărcarea cardio", 12)
        if (a == null || c == null || c < 0.5) note(box, "Compar efortul din ultimele 7 zile cu ultimele 4 săptămâni. Am nevoie de ${Insights.LOAD_MIN_MONTH} zile în care ai purtat brățara cel puțin 6 ore cât erai treaz; acum am ${t.loadDays}. Zilele fără date nu le număr ca zile de odihnă.", 4)
        else {
            val ratio = a / c
            val (word, col) = when { ratio < 0.8 -> "în scădere (te odihnești sau ai luat o pauză)" to C.sub; ratio <= 1.3 -> "echilibrată (zona bună pentru progres)" to C.green; ratio <= 1.5 -> "în creștere rapidă" to C.yellow; else -> "prea mult prea repede (risc de suprasolicitare)" to C.red }
            box.add(ctx.hbox {
                add(ctx.label("%.1f×".format(ratio), 22f, col, BLACK))
                add(ctx.label(word, 13f, C.text).apply { setPadding(dp(10), 0, 0, 0) }, 0, weight = 1f)
            }, top = 4)
            note(box, "Media ultimelor 7 zile (efort %.1f) față de media ultimelor 4 săptămâni (%.1f), doar din zilele în care ai purtat brățara (${t.loadDays} din 28). Între 0.8× și 1.3× e zona în care corpul se adaptează fără să se suprasolicite.".format(effort13(a), effort13(c)), 4)
        }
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
        val t = t ?: return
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
            colors = listOf(C.strain); target = 30f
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
            else -> "de la noapte"
        }
    }

    private fun spo2Detail(box: LinearLayout) {
        val t = t ?: return
        val o = t.spo2
        title(box, "Oxigenul din sânge, azi-noapte")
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
        note(box, when {
            o?.pct != null -> "Mediana nopții: ~${o.pct}%, din ${o.windows} minute cu semnal bun."
            o?.raw != null -> "Calculul a dat ${o.raw.roundToInt()}%, în afara intervalului 90–100% în care pot avea încredere în el. Nu îl arăt ca rezultat."
            o != null -> "Brățara a trimis semnalul, dar doar ${o.windows} din ${o.total} minute sunt destul de clare (am nevoie de ${ro.vigor.app.data.Spo2.MIN_WINDOWS})."
            t.day.sleep == null -> "Apare după o noapte cu brățara pe mână."
            else -> "Nu am semnalul de oxigen pentru noaptea asta. Vigor îl salvează începând cu versiunea 3.21."
        })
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

    private fun ageDetail(box: LinearLayout) {
        val b = t?.bodyAge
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
            title(box, "Vârsta din buletin: ${b.realAge} · vârsta corpului: %.1f · ritm %.1f×".format(b.age, b.pace))
            b.factors.forEach { f ->
                box.add(ctx.hbox {
                    add(ctx.vbox { addView(ctx.label(f.name, 13f, C.text, BOLD)); addView(ctx.label(f.detail, 11f, C.sub)) }, 0, weight = 1f)
                    addView(ctx.label((if (f.years <= 0) "−" else "+") + "%.1f ani".format(kotlin.math.abs(f.years)), 14f, if (f.years <= 0) C.green else C.yellow, BLACK))
                }, top = 10)
            }
            note(box, "Ritmul arată cât de repede „îmbătrânește” corpul față de calendar (sub 1× = mai lent). Estimare orientativă din ${b.days} nopți, bazată pe studii publice despre VO₂max, puls în repaus, HRV, activitate și somn. Nu e diagnostic medical.", 12)
        }
    }
}
