package ro.vigor.app.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import ro.vigor.app.ble.ConnState
import ro.vigor.app.data.HrvDrivers
import ro.vigor.app.data.Insights
import ro.vigor.app.data.NightHours
import ro.vigor.app.data.Repository
import ro.vigor.app.data.Session
import ro.vigor.app.data.Stage
import ro.vigor.app.data.Today
import ro.vigor.app.data.effort13
import ro.vigor.app.data.effortTarget13
import kotlin.math.roundToInt

// =====================================================================
// PAGINA „AZI” – singura pagină a aplicației
// =====================================================================
/** Zilele recente se arată din ce e deja calculat, cu toate cele 14 nopți de pe grafice în spate. */
private const val QUICK_DAYS = 16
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
    private val dateLbl = ctx.label("", 19f, C.text, BLACK).apply { maxLines = 1 }
    private val batteryIcon = BatteryIcon(ctx)
    private val batteryPct = ctx.label("", 13f, C.sub)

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

    // ---- omul din mijloc, cu toți parametrii în jur ----
    private val figure = BodyFigure(ctx).apply {
        onPick = { s -> show(s.key) }
    }
    private val headline = ctx.label("", 19f, C.text, BLACK).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val advice = ctx.label("", 13.5f, C.sub).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }

    // ---- „De ce?”, sub om: pe rând, de unde vin cifrele care ies din comun ----
    private val hints = HintCard(ctx) { show(it) }
    private fun renderHints(t: Today) {
        val d = t.day; val rhr = d.hrv?.restingHr?.takeIf { it > 0 }
        val asks = listOf(
            "recovery" to d.recovery?.let { "De ce ai recuperare $it%?" }, "hrv" to d.hrv?.rmssd?.let { "De ce ai HRV ${it.roundToInt()} ms?" },
            "sleep" to t.sleepScore?.let { "De ce ai scor de somn $it%?" }, "stress" to t.energyNow?.let { "De ce ai energie $it%?" },
            "rhr" to rhr?.let { "De ce ai puls în repaus $it?" }, "effort" to "De ce ai efort ${effortText(d.strain)}?",
            "load" to t.loadAcute?.let { "De ce ai cardio %.1f?".format(effort13(it)) }, "age" to t.bodyAge?.let { "De ce ai vârsta corpului %.0f?".format(it.age) },
            "resp" to t.resp?.let { "De ce ai respirația %.1f?".format(it) }, "spo2" to t.spo2?.pct?.let { "De ce ai oxigen $it%?" })
        hints.items = asks.mapNotNull { (key, ask) ->
            val w = ro.vigor.app.data.Why.of(key, t, t.history, app.repo.prefs.maxHr)
            if (ask == null || w.lines.isEmpty()) null else HintCard.Hint(key, ask, w.lines.take(2), w.maybe)
        }
    }

    // ---- trasul în jos: datele din brățară, apoi somnul ----
    private val puller = PullSleep(ctx, scroll).apply {
        ready = { t != null }
        onRefresh = { app.checkSleep(::sleepChecked) }
        onLate = { a, b -> android.widget.Toast.makeText(ctx, "$a · $b", android.widget.Toast.LENGTH_LONG).show() }
    }
    private fun sleepChecked(r: Repository.SleepCheck, fresh: Boolean) {
        val s = r.night
        if (s == null) puller.finish("Nu văd somnul încă", if (fresh) "Brățara nu are destul puls din noapte" else "Brățara nu răspunde acum", false)
        else puller.finish("Somn ${hm(r.asleepMin)} h", "${clock(s.start)} – ${clock(s.end ?: System.currentTimeMillis())}" +
            when { r.found == Repository.Found.HAND -> " · orele puse de tine"; !fresh -> " · fără date noi din brățară"; else -> "" }, true)
    }

    // ---- ecranul parametrului apăsat ----
    private val detail = DetailScreen(ctx, scroll, { closeDetail() }, ::step)
    override val root: View = android.widget.FrameLayout(ctx).apply { addView(puller, -1, -1); addView(detail, -1, -1) }
    private val ring = GlowRing(ctx)
    /** Intervalul ales pe graficul fiecărui parametru, în zile (0 = tot). */
    private val ranges = HashMap<String, Int>()
    private var openKey: String? = null
    /** Ziua aleasă cu săgețile sau pe grafic (începutul ei); null = azi. */
    private var pickedDay: Long? = null
    /** Datele zilei alese, în aceeași formă ca pentru azi, ca panoul și detaliile să le arate la fel. */
    private var picked: Today? = null
    /** Pulsul zilei alese, pe 10 minute, pentru ecranul „Puls”. */
    private var pickedHr: List<ro.vigor.app.data.HrBucket> = emptyList()
    /** Cea mai veche zi cu date; până se află, săgeata din stânga merge oricum. */
    private var firstDay = 0L
    /** Ce arată panoul deschis: ziua aleasă sau azi. */
    private val shown: Today? get() = picked ?: t
    private fun isToday() = pickedDay == null
    /** [t], cu tot ce ține de o singură zi înlocuit cu datele zilei [day]. Citește din baza de date, deci nu pe firul ecranului. */
    private fun forDay(t: Today, day: Long, key: String?): Today? {
        if (firstDay == 0L) firstDay = app.repo.firstDay()
        // s-a trecut deja la altă zi
        if (pickedDay != day) return null
        val i = t.history.indexOfFirst { it.dayStart == day }
        // energia, vârsta și minutele active țin de mai multe zile la rând; la fel zilele prea vechi pentru ce e deja calculat
        if (i < t.history.size - QUICK_DAYS || key == "stress" || key == "age" || key == "active") return Insights.of(app.repo, day)
        val d = t.history.getOrNull(i) ?: return null
        val back = t.history.size - 1 - i
        val ex = app.repo.extras(d)
        return t.copy(day = d, sleepScore = Insights.sleepScore(t.history.take(i + 1)), resp = ex.resp, respBase = ex.respBase, restless = ex.restless,
            spo2 = d.sleep?.session?.let { app.repo.nightSpo2(it) },
            activeMin = t.activeWeek.getOrNull(t.activeWeek.size - 1 - back),
            loadAcute = t.loadSeries.getOrNull(t.loadSeries.size - 1 - back)?.second,
            loadChronic = t.chronicSeries.getOrNull(t.chronicSeries.size - 1 - back))
    }

    private fun pickDay(day: Long) {
        val t = t ?: return
        if (day == t.day.dayStart) { pickedDay = null; picked = null; renderDetail(); return }
        pickedDay = day
        renderDay()
        val key = openKey
        app.bg({ forDay(t, day, key)?.let { it to hrOf(day, key) } }) { r -> if (pickedDay == day && openKey == key && r != null) { picked = r.first; pickedHr = r.second; renderDetail() } }
    }
    private fun hrOf(day: Long, key: String?) = if (key == "pulse") app.repo.db.hrBuckets(day, Repository.daysBefore(day, -1), 600_000L) else emptyList()

    /** Săgețile de sus: cu [n] zile mai în față sau mai în spate, nu după ziua de azi și nu înainte de prima zi cu date. */
    private fun step(n: Int) {
        val today = t?.day?.dayStart ?: return
        val to = Repository.daysBefore(pickedDay ?: today, -n)
        if (to in firstDay..today) pickDay(to)
    }
    /** Data dintre săgeți. */
    private fun renderDay() {
        val today = t?.day?.dayStart ?: return
        val d = pickedDay ?: today
        val date = java.util.Date(d)
        val name = when (d) {
            today -> "Azi"
            Repository.daysBefore(today, 1) -> "Ieri"
            else -> java.text.SimpleDateFormat("EEE", RO).format(date).replaceFirstChar { it.uppercase() }
        }
        val year = java.text.SimpleDateFormat("yyyy", RO)
        val f = if (year.format(date) == year.format(java.util.Date(today))) "d MMM" else "d MMM yyyy"
        detail.day((name + ", " + java.text.SimpleDateFormat(f, RO).format(date)).replace(".", ""), d > firstDay, d < today)
    }
    /** Ultimele [n] zile de pe grafice: până azi sau, dacă ziua aleasă e mai veche de atât, până la ea. */
    private fun lastDays(n: Int): List<ro.vigor.app.data.DaySummary> {
        val now = t?.history ?: return emptyList(); val day = pickedDay
        if (day == null || now.takeLast(n).any { it.dayStart == day }) return now.takeLast(n)
        val h = shown?.history ?: now
        return h.take(h.indexOfFirst { it.dayStart == day } + 1).takeLast(n)
    }
    /** Deschide ecranul parametrului [key]. */
    private fun show(key: String) {
        if (t == null) return
        openKey = key; pickedDay = null; picked = null
        ring.reset()
        buildDetail()
        detail.open()
        if (firstDay == 0L) app.bg({ app.repo.firstDay() }) { firstDay = it; renderDay() }
    }
    private fun closeDetail(): Boolean {
        if (!detail.isOpen) return false
        openKey = null; pickedDay = null; picked = null
        detail.close(); figure.invalidate()
        return true
    }
    /** Butonul Înapoi al telefonului închide întâi ecranul parametrului. */
    override fun onBack() = closeDetail()
    /** Reconstruiește ecranul deschis (la date noi sau la schimbarea intervalului). */
    private fun reopen() = renderDetail()
    private fun renderDetail() = detail.whenIdle(::buildDetail)
    private fun buildDetail() {
        val key = openKey ?: return
        val t = shown ?: return
        renderDay()
        // ziua aleasă încă se citește; ecranul se schimbă când e gata
        if (t.day.dayStart != (pickedDay ?: this.t?.day?.dayStart)) return
        for (v in listOf(explorer, explorerTitle, ring)) (v.parent as? android.view.ViewGroup)?.removeView(v)
        val box = detail.content
        box.removeAllViews()
        detail.title(BodyFigure.Spot.values().first { it.key == key }.title)
        setRing(key, t)
        box.add(ring)
        val b = if (!isToday() && ring.empty) Brief("Nu sunt date din ziua asta.") else brief(key, t)
        box.add(ctx.label(b.line, 13.5f, when (b.good) { true -> C.green; false -> C.yellow; null -> N.sub }).apply { gravity = Gravity.CENTER }, top = -6)
        page(key, t, box)
        if (isToday() || !ring.empty) why(box, ro.vigor.app.data.Why.of(key, t, lastDays(30), app.repo.prefs.maxHr, if (key == "hrv") drivers?.unclear ?: emptyList() else emptyList()))
    }

    /** Caseta „De ce?” din josul fiecărui ecran. */
    private fun why(box: LinearLayout, w: ro.vigor.app.data.Why.Out) {
        if (w.lines.isEmpty()) return
        val c = section(box, "De ce?", if (w.maybe) ctx.label("cauze posibile", 12.5f, N.sub) else null)
        w.lines.forEach { c.add(ctx.whyLine(it), LinearLayout.LayoutParams.MATCH_PARENT, top = 9) }
    }

    private fun clockDur(min: Int) = "%d:%02d".format(min / 60, min % 60)

    /** Rândul de sub inel: pe scurt, ce înseamnă cifra pentru tine. */
    private class Brief( val line: String, val good: Boolean? = null)

    private fun brief(key: String, t: Today): Brief {
        val d = t.day; val s = d.sleep; val hrv = d.hrv
        return when (key) {
            "sleep" -> if (s == null) Brief("Niciun somn înregistrat.") else {
                val miss = s.needMin - s.asleepMin
                Brief(if (miss <= 0) "Ai dormit cât ai nevoie." else "Cu ${clockDur(miss)} sub cât ai nevoie.", miss <= 30)
            }
            "hrv" -> {
                val base = d.baselineHrv
                val diff = if (hrv != null && base != null) hrv.rmssd / base - 1 else null
                Brief(when {
                    hrv == null -> "Apare după o noapte cu brățara."
                    diff == null || base == null -> "Media ta apare după 3 nopți."
                    else -> (if (diff > 0.05) "Peste media ta de " else if (diff < -0.05) "Sub media ta de " else "Ca de obicei, media ta e ") + "${base.roundToInt()} ms."
                }, diff?.let { it >= -0.05 })
            }
            "rhr" -> {
                val v = hrv?.restingHr?.takeIf { it > 0 }; val b = d.baselineRhr?.roundToInt()
                val df = if (v != null && d.baselineRhr != null) (v - d.baselineRhr).roundToInt() else null
                Brief(when {
                    v == null -> "Apare după o noapte cu brățara."
                    df == null -> "Media ta apare după câteva nopți."
                    df >= 2 -> "Cu $df peste media ta de $b."
                    df <= -2 -> "Cu ${-df} sub media ta de $b, semn bun."
                    else -> "Ca de obicei, media ta e $b."
                }, df?.let { it < 3 })
            }
            "pulse" -> if (!isToday()) Brief(d.hrv?.restingHr?.takeIf { it > 0 }?.let { "În repaus ai avut $it." } ?: "") else Brief(if (figure.bpm > 0) d.hrv?.restingHr?.takeIf { it > 0 }?.let { "În repaus ai $it." } ?: "" else "Brățara nu trimite acum.")
            "resp" -> {
                val rr = t.resp; val b = t.respBase
                Brief(when {
                    rr == null -> "Apare după o noapte cu brățara."
                    b == null -> "Media ta apare după 3 nopți."
                    rr > b + 1.5 -> "Peste media ta de %.1f.".format(b)
                    else -> "Normală, media ta e %.1f.".format(b)
                }, if (rr != null && b != null) rr <= b + 1.5 else null)
            }
            "spo2" -> {
                val o = t.spo2
                Brief(when {
                    o?.pct != null -> if (o.min == o.max) "La fel toată noaptea." else "În timpul nopții, între ${o.min} și ${o.max}%."
                    s == null -> "Apare după o noapte cu brățara."
                    else -> "Brățara n-a reușit să îl măsoare."
                }, if ((o?.pct ?: 0) >= 95) true else null)
            }
            "load" -> {
                val a = t.loadAcute; val c = t.loadChronic
                val q = if (a != null && c != null && c >= 0.5) a / c else null
                Brief(when {
                    q == null -> if (isToday()) "Strâng date: ${t.loadDays} din ${Insights.LOAD_MIN_MONTH} zile." else "Prea puține zile până atunci."
                    q < 0.8 -> "În scădere față de ultima lună."
                    q <= 1.3 -> "Echilibrată față de ultima lună."
                    q <= 1.5 -> "Crește repede față de ultima lună."
                    else -> "Prea mult față de ultima lună."
                }, q?.takeIf { it >= 0.8 }?.let { it <= 1.3 })
            }
            "temp" -> Brief(d.tempDev?.let { tempWord(it).replaceFirstChar { c -> c.uppercase() } + " față de nopțile tale." } ?: tempStatus(t).replaceFirstChar { c -> c.uppercase() } + ".",
                d.tempDev?.let { kotlin.math.abs(it) < 0.5 })
            "active" -> {
                val wk = t.activeWeek.filterNotNull().sum(); val am = t.activeMin ?: 0
                Brief(if (isToday()) "$wk minute în ultimele 7 zile." else if (am >= 30) "Obiectiv atins." else "Sub obiectivul zilei.", if (am >= 30) true else null)
            }
            "age" -> Brief(t.bodyAge?.let {
                val x = it.age - it.realAge; if (x <= 0) "Cu %.1f ani mai tânăr decât în acte.".format(-x) else "Cu %.1f ani peste vârsta din acte.".format(x)
            } ?: "Apare după 7 nopți cu brățara.", t.bodyAge?.let { it.age <= it.realAge })
            "recovery" -> Brief(d.recovery?.let {
                if (!isToday()) { if (it >= 67) "Erai odihnit." else if (it >= 34) "O zi obișnuită pentru tine." else "Corpul cerea o zi ușoară." }
                else if (it >= 67) "Ești odihnit, poți trage tare." else if (it >= 34) "O zi obișnuită pentru tine." else "Corpul cere o zi ușoară."
            } ?: "Apare după o noapte cu brățara.", d.recovery?.let { if (it >= 67) true else if (it < 34) false else null })
            "effort" -> Brief(effortTarget13(d.recovery)?.let { (if (isToday()) "Potrivit azi" else "Potrivit atunci") + ": %.0f–%.0f.".format(it.first, it.second) } ?: "Se adună peste 110 bpm.")
            else -> Brief(t.energyStart?.let { "La trezire aveai $it%." } ?: "Apare după somnul nopții.")
        }
    }
    private fun effortText(strain: Double) = "%.1f".format(effort13(strain)).removeSuffix(",0").removeSuffix(".0")

    // ---- exploratorul de puls (în fereastra pulsului) ----
    private val explorerTitle = ctx.label("Ultimele 10 minute", 15f, C.text, BOLD)
    private val pulseStats = ctx.hbox()
    private val explorer = HrExplorerView(ctx).apply {
        loader = { from, to, b -> app.repo.db.hrBuckets(from, to, b) }
        app.bg({ app.repo.db.firstHrTs() ?: 0L }) { earliest = it }
        onWindow = { st, en, isLive, mn, av, mx ->
            explorerTitle.text = windowTitle(st, en, isLive)
            fillStats(pulseStats, stat(G.MIN, N.violet, "Minim", mn?.toString() ?: "–", "bpm"), stat(G.AVG, N.cyan, "Medie", av?.toString() ?: "–", "bpm"), stat(G.MAX, N.violet, "Maxim", mx?.toString() ?: "–", "bpm"))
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
                        add(wNow.apply { setPadding(dp(5), 0, dp(12), 0) })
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
        col.add(headline, top = 2)
        col.add(advice, top = 2)

        col.add(hints, LinearLayout.LayoutParams.MATCH_PARENT, top = 12)

        // omul ia înălțimea rămasă, ca toată pagina să încapă fără derulare
        scroll.fit = { h ->
            var used = col.paddingTop + col.paddingBottom
            for (i in 0 until col.childCount) { val v = col.getChildAt(i); if (v.visibility != View.GONE) {
                val lp = v.layoutParams as LinearLayout.LayoutParams
                used += lp.topMargin + lp.bottomMargin + if (v === figure) 0 else v.measuredHeight
            } }
            figure.fitTo(h - used)
        }

        watch(app.hr.live.observe { renderLive() })
        watch(app.hr.state.observe { renderLive() })
        watch(app.hr.recent.observe { if (openKey == "pulse" && detail.isOpen) explorer.tick() })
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

    override fun onShow() = load()

    @Volatile private var queued = false

    private fun load() {
        loadedAt = System.currentTimeMillis()
        // o încărcare care încă așteaptă la rând va citi oricum datele de atunci
        if (queued) return
        queued = true
        // la pornire: cifrele salvate data trecută apar imediat, cele noi le înlocuiesc când sunt gata
        if (t == null) app.bg({ app.repo.savedToday() }) { s -> if (t == null && s != null) { t = s; render(s) } }
        val day = pickedDay; val key = openKey
        app.bg({ queued = false; val r = app.repo.today(); Triple(r, day?.let { forDay(r, it, key) }, day?.let { hrOf(it, key) }) }) { (r, p, h) ->
            t = r
            // dacă între timp s-a ales altă zi, rămâne aceea
            if (pickedDay == day && openKey == key) { picked = p; pickedHr = h ?: emptyList(); if (p == null) pickedDay = null }
            render(r)
        }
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
        figure.bpm = if (ok) l.bpm else 0
        figure.set(BodyFigure.Spot.PULSE, if (ok) l.bpm.toString() else "–", if (ok) "bpm" else "", if (ok) C.red else C.sub)
        if (openKey == "pulse") shown?.let { setRing("pulse", it) }
        renderMessage()
        // cât timp ecranul e deschis, energia și efortul se recalculează la 5 minute
        if (loadedAt > 0 && System.currentTimeMillis() - loadedAt > 5 * 60_000L) load()
        batteryIcon.level = l.battery
        batteryPct.text = l.battery?.let { "$it%" } ?: "–"
    }

    private var msgActive = false
    private var loadedAt = 0L
    /** Textul de sub om: mesajul după cifrele și ora din clipa asta. */
    private fun renderMessage() {
        val t = t ?: return
        val m = ro.vigor.app.data.DayMessage.of(ro.vigor.app.data.DayMessage.In(
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), t.day.recovery, t.energyNow,
            effort13(t.day.strain), effortTarget13(t.day.recovery), figure.bpm.takeIf { it > 0 }, msgActive))
        msgActive = m.active
        val name = app.repo.prefs.userName.trim().let { if (it.isEmpty()) "" else ", $it" }
        val title = m.title + name
        if (headline.text.toString() != title) headline.text = title
        if (advice.text.toString() != m.line) advice.text = m.line
    }
    // ------------------------------------------------------------- randare
    private fun render(t: Today) {
        val d = t.day
        renderLive()
        app.todayRecovery.value = d.recovery
        dateLbl.text = java.text.SimpleDateFormat("EEEE, d MMM", RO).format(java.util.Date()).replaceFirstChar { it.uppercase() }
        loadWeather()

        // omul cu cifrele și ce urmează azi
        val rec = d.recovery
        figure.set(BodyFigure.Spot.RECOVERY, rec?.let { "$it%" } ?: "–", "", C.recovery(rec))
        val en = t.energyNow
        figure.set(BodyFigure.Spot.ENERGY, en?.let { "$it%" } ?: "–", "", when { en == null -> C.sub; en >= 50 -> C.green; en >= 25 -> C.yellow; else -> C.red })
        figure.set(BodyFigure.Spot.EFFORT, effortText(d.strain), "/13", T.blue)

        renderMessage()
        renderHints(t)

        val rhr = d.hrv?.restingHr?.takeIf { it > 0 }
        figure.set(BodyFigure.Spot.SLEEP, d.sleep?.let { clockDur(it.asleepMin) } ?: "–", "h", C.light)
        figure.set(BodyFigure.Spot.HRV, d.hrv?.rmssd?.roundToInt()?.toString() ?: "–", "ms", C.hrv)
        figure.set(BodyFigure.Spot.RHR, rhr?.toString() ?: "–", "bpm", C.heart)
        figure.set(BodyFigure.Spot.RESP, t.resp?.let { "%.1f".format(it) } ?: "–", "/min", T.blue)
        figure.set(BodyFigure.Spot.SPO2, t.spo2?.pct?.toString() ?: "–", "%", T.blue)
        figure.set(BodyFigure.Spot.LOAD, t.loadAcute?.let { "%.1f".format(effort13(it)) } ?: "–", "/13", C.light)
        figure.set(BodyFigure.Spot.TEMP, d.tempDev?.let { "%+.1f".format(it) } ?: "–", "°C", C.yellow)
        figure.set(BodyFigure.Spot.ACTIVE, t.activeMin?.toString() ?: "–", "min", T.orange)
        figure.set(BodyFigure.Spot.AGE, t.bodyAge?.let { "%.0f".format(it.age) } ?: "–", "ani", C.green)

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

    // ------------------------------------------------------------- ecranele parametrilor
    private fun note(box: LinearLayout, s: String, top: Int = 8) = box.add(ctx.label(s, 12.5f, N.sub), top = top)
    /** O casetă de sticlă pe toată lățimea, cu titlu. */
    private fun section(box: LinearLayout, title: String?, right: View? = null): LinearLayout {
        val c = ctx.vbox { background = ctx.glass(); setPadding(dp(14), dp(14), dp(14), dp(14)) }
        if (title != null) c.add(ctx.hbox { add(ctx.label(title, 15f, C.text, BOLD), 0, weight = 1f); if (right != null) add(right) })
        box.add(c, LinearLayout.LayoutParams.MATCH_PARENT, top = 12)
        return c
    }
    private fun stat(g: G, color: Int, name: String, value: String, sub: String) = ctx.statCard(g, color, name, value, sub)
    private fun fillStats(row: LinearLayout, vararg cards: View) {
        row.removeAllViews()
        cards.forEachIndexed { i, v -> row.add(v, 0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = if (i == 0) 0 else ctx.dp(9) } }
    }
    private fun stats(box: LinearLayout, vararg cards: View) { val row = ctx.hbox(); fillStats(row, *cards); box.add(row, top = 12) }

    /** Inelul de sus: cifra, starea într-un cuvânt și cât e plin. */
    private fun setRing(key: String, t: Today) {
        val d = t.day; val s = d.sleep; val hrv = d.hrv
        fun put(v: String?, unit: String, name: String, pill: String?, side: String?, f: Number?) =
            ring.set(v ?: "–", if (v == null) "" else unit, name, if (v == null) "" else pill ?: "", if (v == null) "" else side ?: "", if (v == null) 0f else f?.toFloat() ?: 0f)
        when (key) {
            "sleep" -> {
                val sc = s?.let { t.sleepScore ?: it.performance }
                put(sc?.toString(), "%", "Scor somn", sc?.let { if (it >= 85) "Excelent" else if (it >= 70) "Bun" else if (it >= 50) "Mediu" else "Slab" }, s?.let { hm(it.asleepMin) }, (sc ?: 0) / 100f)
            }
            "recovery" -> put(d.recovery?.toString(), "%", "Recuperare", d.recovery?.let { if (it >= 67) "Bună" else if (it >= 34) "Medie" else "Mică" }, null, (d.recovery ?: 0) / 100f)
            "hrv" -> { val b = d.baselineHrv; val v = hrv?.rmssd
                put(v?.roundToInt()?.toString(), "ms", "HRV", if (v == null || b == null) null else if (v > b * 1.05) "Peste medie" else if (v < b * 0.95) "Sub medie" else "Normal", null, if (v == null) 0 else v / ((b ?: v) * 1.5)) }
            "rhr" -> { val v = hrv?.restingHr?.takeIf { it > 0 }; val b = d.baselineRhr
                put(v?.toString(), "bpm", "Puls în repaus", if (v == null || b == null) null else (v - b).roundToInt().let { if (it >= 2) "Mai mare" else if (it <= -2) "Mai mic" else "Normal" }, null, (v ?: 0) / 100f) }
            "pulse" -> if (!isToday()) { val max = app.repo.prefs.maxHr; val v = pickedHr.map { it.avg }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
                put(v?.toString(), "bpm", "Puls mediu", null, null, (v ?: 0) / max.toFloat()) } else { val v = figure.bpm.takeIf { it > 0 }; val max = app.repo.prefs.maxHr
                put(v?.toString(), "bpm", "Puls acum", v?.let { x -> ZONES.lastOrNull { x >= max * it.second }?.first ?: "Repaus" }, null, (v ?: 0) / max.toFloat()) }
            "resp" -> { val v = t.resp; val b = t.respBase
                put(v?.let { "%.1f".format(it) }, "", "pe minut", if (v == null || b == null) null else if (v > b + 1.5) "Crescută" else "Normală", null, (v ?: 0.0) / 24) }
            "spo2" -> put(t.spo2?.pct?.toString(), "%", "Oxigen din sânge", t.spo2?.pct?.let { if (it >= 95) "Normal" else "Mai mic" }, null, (t.spo2?.pct ?: 0) / 100f)
            "load" -> { val a = t.loadAcute?.let { effort13(it) }; val c = t.loadChronic; val q = if (t.loadAcute != null && c != null && c >= 0.5) t.loadAcute / c else null
                put(a?.let { "%.1f".format(it) }, "", "Încărcare, din 13", q?.let { if (it < 0.8) "În scădere" else if (it <= 1.3) "Echilibrată" else if (it <= 1.5) "Crește repede" else "Prea mult" }, null, (a ?: 0.0) / 13) }
            "temp" -> put(d.tempDev?.let { "%+.1f".format(it) }, "°C", "față de medie", d.tempDev?.let { tempWord(it).replaceFirstChar { c -> c.uppercase() } }, null, d.tempDev?.let { 0.5 + it / 3 })
            "active" -> { val m = t.activeMin; put(m?.toString(), "min", "Minute active", m?.let { if (it >= 30) "Atins" else "Mai ai ${30 - it}" }, null, (m ?: 0) / 30f) }
            "age" -> { val b = t.bodyAge; put(b?.let { "%.1f".format(it.age) }, "", "Vârsta corpului", b?.let { if (it.age <= it.realAge) "Mai tânăr" else "Peste acte" }, null, b?.let { it.age / 90 }) }
            "effort" -> { val tg = effortTarget13(d.recovery); val e = effort13(d.strain)
                put(effortText(d.strain).takeIf { isToday() || d.wornMin > 0 || d.importedStrain }, "", "Efort, din 13", tg?.let { if (e < it.first) "Sub țintă" else if (e <= it.second) "În țintă" else "Peste țintă" }, null, e / 13) }
            else -> put(t.energyNow?.toString(), "%", if (isToday()) "Energie" else "Energie seara", t.energyNow?.let { if (it >= 50) "Bună" else if (it >= 25) "Medie" else "Mică" }, null, (t.energyNow ?: 0) / 100f)
        }
    }

    /** Pulsul mediu pe 10 minute al zilei [day], de la miezul nopții până acum. */
    private fun dayHr(day: Long): List<Float?> {
        val step = 600_000L; val to = minOf(System.currentTimeMillis(), day + 86_400_000L)
        val out = arrayOfNulls<Float>(((to - day) / step).toInt() + 1)
        for (b in app.repo.db.hrBuckets(day, to, step)) ((b.ts - day) / step).toInt().let { if (it in out.indices) out[it] = b.avg }
        return out.toList()
    }
    /** Ore fixe sub un grafic cu o valoare la 10 minute. */
    private fun hourLabels(from: Long, n: Int): List<String> {
        val every = when { n <= 36 -> 6; n <= 72 -> 12; n <= 108 -> 18; else -> 24 }
        return List(n) { if (it % every == 0) clock(from + it * 600_000L) else "" }
    }

    /**
     * Graficul pe zile al unui parametru, cu intervalul ales deasupra. Până la 90 de zile e câte un punct pe zi; mai mult, medii.
     * Apăsat pe o zi din ultimele 30, tot ecranul arată ziua aceea.
     */
    private fun trend(box: LinearLayout, key: String, title: String, fmt: (Float) -> String, unit: String, long: ((Repository.LongPt) -> Double?)? = null, base: Double? = null, of: (ro.vigor.app.data.DaySummary) -> Double?) {
        val opts = if (long != null) RANGES else RANGES.take(3)
        val n = ranges.getOrPut(key) { 30 }
        val recent = lastDays(minOf(n, 30).coerceAtLeast(1)); val today = t?.day?.dayStart ?: return
        val last = (pickedDay ?: today).let { if (it > Repository.daysBefore(today, n)) today else it }
        val c = section(box, title)
        c.add(ctx.segmented(opts.map { it.first }, opts.indexOfFirst { it.second == n }, N.violet) { i -> ranges[key] = opts[i].second; reopen() }, top = 10)
        val chart = SmoothChart(ctx).apply { format = fmt; baseline = base?.toFloat(); if (key == "effort") minY = 0f; straight = key == "hrv" }
        c.add(chart, h = ctx.dp(176), top = 10)
        if (long != null && (n == 0 || n > 90)) app.bg({ app.repo.longHistory(n) }) { h ->
            chart.values = h.map { long(it)?.toFloat() }; chart.labels = sparseLabelsLong(h.map { it.start })
            chart.scrub.tip = { i -> h.getOrNull(i)?.let { p -> rangeTip(p) + "\n" + (long(p)?.let { "în medie " + fmt(it.toFloat()) + unit } ?: "fără date") } }
        } else app.bg({ if (n <= 30) recent else app.repo.history(n, last) }) { h ->
            daily(chart, h.map { it.dayStart }, h.map { of(it)?.toFloat() }, unit)
        }
    }
    /** Pune zilele pe grafic și leagă apăsarea de alegerea zilei. */
    private fun daily(chart: SmoothChart, allDays: List<Long>, all: List<Float?>, unit: String) {
        // zilele de dinaintea primei măsurări nu ocupă loc degeaba
        val skip = all.indexOfFirst { it != null }.coerceIn(0, maxOf(0, all.size - 7))
        val days = allDays.drop(skip); val v = all.drop(skip)
        chart.values = v; chart.labels = sparseLabels(days)
        chart.sel = days.indexOf(pickedDay ?: t?.day?.dayStart ?: 0L)
        chart.scrub.tip = { i -> days.getOrNull(i)?.let { d -> tipDate(d) + "\n" + (v.getOrNull(i)?.let { chart.format(it) + unit } ?: "fără date") } }
        chart.onPick = { i -> days.getOrNull(i)?.let { d -> pickDay(d) } }
    }
    /** Grafic pe ultimele zile, pentru parametrii fără istoric lung. */
    private fun short(box: LinearLayout, title: String, fmt: (Float) -> String, unit: String, base: Double? = null, load: () -> List<Pair<Long, Float?>>) {
        val chart = SmoothChart(ctx).apply { format = fmt; baseline = base?.toFloat(); if (unit == " min") minY = 0f }
        section(box, title).add(chart, h = ctx.dp(176), top = 8)
        app.bg(load) { h -> daily(chart, h.map { it.first }, h.map { it.second }, unit) }
    }
    private fun f0(v: Float) = "%.0f".format(v)
    private fun f1(v: Float) = "%.1f".format(v)

    private fun page(key: String, t: Today, box: LinearLayout) {
        val d = t.day; val hist = lastDays(30)
        when (key) {
            "sleep" -> sleepPage(t, box)
            "recovery" -> {
                if (d.recoveryParts.isNotEmpty()) {
                    val c = section(box, "Din ce e făcută"); val sum = d.recoveryParts.sumOf { it.weight }
                    d.recoveryParts.forEach { p ->
                        c.add(ctx.hbox {
                            add(ctx.label(p.name, 13.5f, C.text, BOLD)); add(ctx.label("  ${p.detail}", 12f, N.sub).apply { maxLines = 1 }, 0, weight = 1f)
                            add(ctx.label("${p.score}", 15f, C.text, BLACK))
                        }, top = 12)
                        c.add(GlowBar(ctx, p.score / 100f), h = ctx.dp(12), top = 1)
                    }
                    note(c, "Contează cel mai mult ${d.recoveryParts.maxByOrNull { it.weight }!!.let { "${it.name}: ${(it.weight / sum * 100).roundToInt()}%" }}.", 10)
                }
                trend(box, key, "Pe zile", ::f0, "%") { it.recovery?.toDouble() }
            }
            "hrv" -> {
                trend(box, key, "HRV pe nopți", ::f0, " ms", { it.hrv }, d.baselineHrv) { it.hrv?.rmssd }
                val v = hist.mapNotNull { it.hrv?.rmssd }
                stats(box, stat(G.AVG, N.violet, "Media ta", d.baselineHrv?.let { "${it.roundToInt()} ms" } ?: "–", "28 de nopți"),
                    stat(G.MAX, N.cyan, "Cea mai mare", v.maxOrNull()?.let { "${it.roundToInt()} ms" } ?: "–", "30 de zile"), stat(G.MIN, N.violet, "Cea mai mică", v.minOrNull()?.let { "${it.roundToInt()} ms" } ?: "–", "30 de zile"))
                if (!isToday()) return
                hrvDrivers(section(box, "Ce îți ridică HRV-ul"))
                val m = app.openMeasurement.value
                box.add(ctx.button(if (m == null) "Măsurare HRV de dimineață (3 min)" else "Anulează măsurarea", N.violet, filled = m == null) {
                    if (m != null) app.cancelMeasurement()
                    else if (app.hr.state.value == ConnState.CONNECTED) app.startMeasurement()
                    else android.widget.Toast.makeText(ctx, "Conectează mai întâi brățara", android.widget.Toast.LENGTH_SHORT).show()
                    reopen()
                }, top = 14)
            }
            "rhr" -> {
                d.sleep?.takeIf { it.hrPerMinute.count { v -> v > 0 } > 30 }?.let { s ->
                    // pulsul nopții, media pe 5 minute
                    val v = s.hrPerMinute.chunked(5).map { q -> q.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()?.toFloat() }
                    section(box, "Pulsul din somn").add(SmoothChart(ctx).apply { values = v; labels = nightLabels(s.session.start, v.size, 300_000L); maxGap = 6
                        scrub.tip = { i -> v.getOrNull(i)?.let { clock(s.session.start + i * 300_000L) + "\n${it.roundToInt()} bpm" } } }, h = ctx.dp(168), top = 8)
                }
                val v = hist.mapNotNull { it.hrv?.restingHr?.takeIf { x -> x > 0 } }
                stats(box, stat(G.AVG, N.violet, "Media ta", d.baselineRhr?.let { "${it.roundToInt()}" } ?: "–", "bpm"), stat(G.MIN, N.cyan, "Minim", v.minOrNull()?.toString() ?: "–", "30 de zile"), stat(G.MAX, N.violet, "Maxim", v.maxOrNull()?.toString() ?: "–", "30 de zile"))
                trend(box, key, "Pe nopți", ::f0, " bpm", { it.rhr }, d.baselineRhr) { it.hrv?.restingHr?.takeIf { x -> x > 0 }?.toDouble() }
            }
            "pulse" -> {
                if (!isToday()) {
                    val h = pickedHr; if (h.isEmpty()) return
                    val v = arrayOfNulls<Float>(144); h.forEach { b -> ((b.ts - d.dayStart) / 600_000L).toInt().let { if (it in v.indices) v[it] = b.avg } }
                    section(box, "Pulsul zilei").add(SmoothChart(ctx).apply { values = v.toList(); maxGap = 6; labels = hourLabels(d.dayStart, v.size)
                        scrub.tip = { i -> v.getOrNull(i)?.let { clock(d.dayStart + i * 600_000L) + "\n${it.roundToInt()} bpm" } } }, h = ctx.dp(190), top = 8)
                    stats(box, stat(G.MIN, N.violet, "Minim", "${h.minOf { it.min }}", "bpm"), stat(G.AVG, N.cyan, "Medie", "${h.map { it.avg }.average().roundToInt()}", "bpm"), stat(G.MAX, N.violet, "Maxim", "${h.maxOf { it.max }}", "bpm"))
                    return
                }
                val c = section(box, null); c.add(explorerTitle); c.add(explorer, h = ctx.dp(190), top = 8); explorer.tick()
                (pulseStats.parent as? LinearLayout)?.removeView(pulseStats); box.add(pulseStats, top = 12)
                val max = app.repo.prefs.maxHr; val z = section(box, "Zonele tale")
                val cols = listOf(N.light, N.cyan, N.blue, N.violet, N.red)
                ZONES.forEachIndexed { i, (n, f) -> z.add(ctx.hbox {
                    add(View(ctx).apply { background = rounded(cols[i], dp(4).toFloat()) }, dp(8), dp(8))
                    add(ctx.label(n, 13.5f, C.text).apply { setPadding(dp(10), 0, 0, 0) }, 0, weight = 1f)
                    add(ctx.label("${(max * f).toInt()}–${if (i == 4) max else (max * (f + 0.1)).toInt()}", 13.5f, N.sub))
                }, top = 9) }
                workoutButton(box)
            }
            "resp" -> {
                val days = lastDays(14)
                val row = ctx.hbox(); val vs = { v: List<Float> -> fillStats(row, stat(G.AVG, N.violet, "Media ta", t.respBase?.let { "%.1f".format(it) } ?: "–", "pe minut"),
                    stat(G.MIN, N.cyan, "Minim", v.minOrNull()?.let(::f1) ?: "–", "14 nopți"), stat(G.MAX, N.violet, "Maxim", v.maxOrNull()?.let(::f1) ?: "–", "14 nopți")) }
                vs(emptyList())
                short(box, "Pe nopți", ::f1, " /min", t.respBase) { days.map { it.dayStart to it.sleep?.session?.let { s -> app.repo.respFor(s) }?.toFloat() } }
                app.bg({ days.mapNotNull { it.sleep?.session?.let { s -> app.repo.respFor(s) }?.toFloat() } }) { vs(it) }
                box.add(row, top = 12)
            }
            "spo2" -> {
                val o = t.spo2; val spo2Last = lastDays(14).last().dayStart
                if (o != null && o.points.isNotEmpty()) section(box, "Pe parcursul nopții").add(SmoothChart(ctx).apply {
                    values = o.points.map { it.second.toFloat() }; minY = minOf(88f, o.points.minOf { it.second }.toFloat() - 1); maxY = 101f
                    labels = o.points.mapIndexed { i, p -> if (i == 0 || i == o.points.size / 2 || i == o.points.size - 1) clock(p.first) else "" }
                    scrub.tip = { i -> o.points.getOrNull(i)?.let { (ts, v) -> clock(ts) + "\n${v.roundToInt()}%" } }
                }, h = ctx.dp(176), top = 8)
                stats(box, stat(G.MIN, N.violet, "Minim", o?.min?.let { "$it%" } ?: "–", "azi-noapte".takeIf { isToday() } ?: "în noapte"), stat(G.MAX, N.cyan, "Maxim", o?.max?.let { "$it%" } ?: "–", "azi-noapte".takeIf { isToday() } ?: "în noapte"),
                    stat(G.DROP, N.violet, "Măsurări", o?.windows?.toString() ?: "–", "reușite"))
                short(box, "Pe nopți", ::f0, "%") { app.repo.spo2History(14, spo2Last).map { it.first to it.second?.pct?.toFloat() } }
                note(box, "Măsurat de brățară, orientativ, nu medical.", 12)
            }
            "load" -> {
                // încărcarea unei zile e socotită până în ziua dinainte
                val full = this.t?.takeIf { x -> isToday() || x.loadSeries.any { it.first == d.dayStart } } ?: t
                short(box, "Încărcarea pe zile", ::f1, "") { full.loadSeries.takeLast(28).map { p -> p.first to p.second?.let { effort13(it).toFloat() } } }
                val a = t.loadAcute; val c = t.loadChronic
                stats(box, stat(G.LOAD, N.violet, "7 zile", a?.let { "%.1f".format(effort13(it)) } ?: "–", "din 13"), stat(G.CLOCK, N.cyan, "28 de zile", c?.let { "%.1f".format(effort13(it)) } ?: "–", "din 13"),
                    stat(G.TARGET, N.violet, "Raport", if (a != null && c != null && c >= 0.5) "%.1f×".format(a / c) else "–", "bine: 0,8–1,3"))
            }
            "temp" -> {
                trend(box, key, "Pe nopți", { "%+.1f".format(it) }, " °C", null, 0.0) { it.tempDev }
                val v = hist.mapNotNull { it.tempDev }
                stats(box, stat(G.MIN, N.violet, "Cea mai mică", v.minOrNull()?.let { "%+.1f°".format(it) } ?: "–", "30 de zile"), stat(G.MAX, N.cyan, "Cea mai mare", v.maxOrNull()?.let { "%+.1f°".format(it) } ?: "–", "30 de zile"),
                    stat(G.MOON, N.violet, "Nopți", "${v.size}", "măsurate"))
            }
            "active" -> {
                val days = lastDays(7); val wk = (this.t?.takeIf { it.day.dayStart == days.last().dayStart } ?: t).activeWeek
                short(box, if (days.last().dayStart == this.t?.day?.dayStart) "Ultimele 7 zile" else "Cele 7 zile de până atunci", ::f0, " min", 30.0) { days.mapIndexed { i, x -> x.dayStart to wk.getOrNull(i)?.toFloat() } }
                stats(box, stat(G.BOLT, N.violet, if (isToday()) "Azi" else "În ziua aceea", t.activeMin?.toString() ?: if (isToday()) "0" else "–", "minute"), stat(G.LOAD, N.cyan, "7 zile", "${wk.filterNotNull().sum()}", "minute"), stat(G.TARGET, N.violet, "Zile bune", "${wk.count { (it ?: 0) >= 30 }}", "peste 30 min"))
            }
            "age" -> {
                val b = t.bodyAge ?: return
                stats(box, stat(G.USER, N.violet, "În acte", "${b.realAge}", "ani"), stat(G.AGE, N.cyan, "Diferență", "%+.1f".format(b.age - b.realAge), "ani"), stat(G.CLOCK, N.violet, "Ritm", "%.1f×".format(b.pace), "îmbătrânire"))
                val c = section(box, "Ce o schimbă")
                b.factors.forEach { f -> c.add(ctx.hbox {
                    add(ctx.vbox { addView(ctx.label(f.name, 13.5f, C.text, BOLD)); addView(ctx.label(f.detail, 12f, N.sub)) }, 0, weight = 1f)
                    addView(ctx.label((if (f.years <= 0) "−" else "+") + "%.1f ani".format(kotlin.math.abs(f.years)), 13.5f, if (f.years <= 0) N.cyan else C.yellow, BOLD))
                }, top = 11) }
                note(c, "Estimare din ${b.days} nopți, nu diagnostic medical.", 12)
            }
            "effort" -> effortPage(t, box)
            else -> {
                val e = t.energySeries
                if (e.size >= 2) section(box, if (isToday()) "Energia de azi" else "Energia zilei").add(SmoothChart(ctx).apply {
                    minY = 0f; maxY = 100f; values = e.map { it.second.toFloat() }
                    labels = e.mapIndexed { i, p -> if (i == 0 || i == e.size - 1 || (e.size > 6 && i == e.size / 2)) clock(p.first) else "" }
                    scrub.tip = { i -> e.getOrNull(i)?.let { "${clock(it.first)}\nEnergie ${it.second}%" } }
                }, h = ctx.dp(190), top = 8)
                val a = t.energyStart; val n = t.energyNow
                stats(box, stat(G.MOON, N.violet, "La trezire", a?.let { "$it%" } ?: "–", "după somn"), stat(G.BOLT, N.cyan, if (isToday()) "Acum" else "Seara", n?.let { "$it%" } ?: "–", "rămasă"), stat(G.LOAD, N.violet, "Consumată", if (a != null && n != null) "${(a - n).coerceAtLeast(0)}%" else "–", if (isToday()) "azi" else "în zi"))
            }
        }
    }

    private fun nightLabels(from: Long, n: Int, step: Long): List<String> {
        val out = MutableList(n) { "" }
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = from; set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); add(java.util.Calendar.HOUR_OF_DAY, 1) }
        val every = if (n * step > 6 * 3_600_000L) 2 else 1
        while (true) { val i = ((cal.timeInMillis - from + step / 2) / step).toInt(); if (i >= n) break; out[i] = clock(cal.timeInMillis); cal.add(java.util.Calendar.HOUR_OF_DAY, every) }
        return out
    }

    private fun sleepPage(t: Today, box: LinearLayout) {
        val s = t.day.sleep
        if (s != null) {
            val c = section(box, "Etapele somnului", ctx.label("${clock(s.session.start)} – ${clock(s.session.end ?: 0)}", 12.5f, N.sub))
            fun col(st: Stage) = when (st) { Stage.AWAKE -> N.red; Stage.REM -> N.cyan; Stage.LIGHT -> N.blue; Stage.DEEP -> N.violet }
            val order = listOf(Stage.AWAKE, Stage.REM, Stage.LIGHT, Stage.DEEP)
            c.add(ctx.hbox { order.forEach { st ->
                add(View(ctx).apply { background = rounded(col(st), dp(4).toFloat()) }, dp(7), dp(7))
                add(ctx.label(stageName(st), 12f, 0xFFC9CCE0.toInt()).apply { setPadding(dp(6), 0, dp(14), 0) })
            } }, top = 8)
            fun level(st: Stage) = when (st) { Stage.AWAKE -> 3f; Stage.REM -> 2f; Stage.LIGHT -> 1f; Stage.DEEP -> 0f }
            c.add(SmoothChart(ctx).apply {
                minY = -0.55f; maxY = 3.1f; redAbove = 2.15f
                levels = order.map { level(it) to stageName(it) }
                values = s.hypnogram.map { level(it) }; labels = nightLabels(s.session.start, s.hypnogram.size, 300_000L)
                scrub.tip = { i -> s.hypnogram.getOrNull(i)?.let { clock(s.session.start + i * 300_000L) + "\n" + stageName(it) } }
            }, h = ctx.dp(196), top = 8)
            fun pct(st: Stage) = "${s.stageMin(st) * 100 / s.asleepMin.coerceAtLeast(1)}%"
            stats(box, stat(G.MOON, N.violet, "Durată", hm(s.asleepMin), "din ${hm(s.needMin)}"), stat(G.BRAIN, N.cyan, "Somn REM", pct(Stage.REM), hm(s.stageMin(Stage.REM))), stat(G.BED, N.violet, "Somn profund", pct(Stage.DEEP), hm(s.stageMin(Stage.DEEP))))
            stats(box, stat(G.CLOCK, N.cyan, "Treaz", hm(s.stageMin(Stage.AWAKE)), "în noapte"), stat(G.TARGET, N.violet, "Eficiență", "${s.efficiency}%", "din pat"), stat(G.HRV, N.cyan, "Mișcări", t.restless?.toString() ?: "–", t.restless?.let { if (it <= 12) "liniștit" else if (it <= 25) "mediu" else "agitat" } ?: "fără date"))
        }
        trend(box, "sleep", "Somnul pe nopți", ::f1, " h", { p -> p.sleepMin?.let { it / 60 } }, (s?.needMin ?: app.repo.prefs.sleepNeedMin) / 60.0) { it.sleep?.asleepMin?.let { m -> m / 60.0 } }
        sleepTimes(box)
    }

    private fun effortPage(t: Today, box: LinearLayout) {
        val d = t.day
        val chart = SmoothChart(ctx).apply { maxGap = 6; baseline = 110f }
        section(box, if (isToday()) "Pulsul de azi" else "Pulsul zilei").add(chart, h = ctx.dp(176), top = 8)
        val row = ctx.hbox(); box.add(row, top = 12)
        val list = ctx.vbox(); box.add(list, LinearLayout.LayoutParams.MATCH_PARENT)
        val tg = effortTarget13(d.recovery)
        fun cards(over: String, n: String) = fillStats(row, stat(G.CLOCK, N.violet, "Peste 110", over, "ore"), stat(G.TARGET, N.cyan, "Potrivit", tg?.let { "%.0f–%.0f".format(it.first, it.second) } ?: "–", "din 13"), stat(G.RUN, N.violet, "Antrenamente", n, if (isToday()) "azi" else "în zi"))
        cards("–", "–")
        app.bg({ Triple(dayHr(d.dayStart), app.repo.detectedWorkouts(d.dayStart), app.repo.dayTrimp(d.dayStart)) }) { (h, w, load) ->
            chart.values = h; chart.labels = hourLabels(d.dayStart, h.size)
            chart.scrub.tip = { i -> h.getOrNull(i)?.let { clock(d.dayStart + i * 600_000L) + "\n${it.roundToInt()} bpm" } }
            cards(hm(load.second), "${w.size}")
            list.removeAllViews()
            if (w.isNotEmpty()) { val c = section(list, "Antrenamente"); w.forEach { x -> c.add(ctx.hbox {
                add(ctx.vbox {
                    addView(ctx.label("${clock(x.start)} – ${clock(x.end)} · ${hm(((x.end - x.start) / 60_000L).toInt())}", 13.5f, C.text, BOLD))
                    addView(ctx.label("puls mediu ${x.avgHr} · maxim ${x.maxHr}", 12f, N.sub))
                }, 0, weight = 1f)
                addView(ctx.label("%.1f".format(effort13(x.strain)), 17f, N.cyan, BLACK))
            }, top = 10) } }
        }
        trend(box, "effort", "Efortul pe zile", ::f1, "", null, tg?.first) { x -> effort13(x.strain).takeIf { x.wornMin > 0 || x.importedStrain } }
        workoutButton(box)
    }

    private fun workoutButton(box: LinearLayout) {
        if (!isToday()) return
        val open = app.openWorkout.value
        box.add(ctx.button(if (open == null) "Pornește un antrenament" else "Oprește antrenamentul", N.violet, filled = open == null) { app.toggleWorkout(); reopen() }, top = 14)
    }

    /** Ultimul calcul, ca fereastra să nu clipească la fiecare reconstruire; se reface când apare altă noapte. */
    private var drivers: HrvDrivers.Result? = null
    private var driversFor: Any? = null

    /** Ce îți ridică HRV-ul, din toate nopțile tale. */
    private fun hrvDrivers(box: LinearLayout) {
        val key = listOf(t?.day?.dayStart, t?.day?.hrv?.rmssd, app.repo.importedCount, app.repo.imported().values.count { it.hrv != null })
        drivers?.let { if (it.nights > 0) fillDrivers(box, it) }
        if (key == driversFor) return
        app.bg({ HrvDrivers.analyze(HrvDrivers.nights(app.repo)) }) { r ->
            driversFor = key; drivers = r
            // prin renderDetail, ca fereastra să nu se schimbe sub deget
            if (openKey == "hrv") renderDetail()
        }
    }

    private fun fillDrivers(box: LinearLayout, r: HrvDrivers.Result) {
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

    /** Corectarea orelor de somn: tragi mânerele pe graficul nopții și salvezi. */
    private fun sleepTimes(outer: LinearLayout) {
        val s = (shown ?: return).day.sleep
        // o zi trecută fără somn: nu există ce muta pe grafic
        if (s == null && !isToday()) return
        val box = section(outer, null)
        // „Când ai adormit / te-ai trezit?”: tragi mânerele pe graficul nopții și salvezi; Vigor învață din alegerea ta
        val now = System.currentTimeMillis()
        val sess = s?.session?.takeIf { it.id > 0 }
        val pFrom = s?.session?.start?.minus(3 * 3600_000L) ?: (now - 10 * 3600_000L)
        val pTo = if (isToday()) maxOf(now, s?.session?.end ?: now) else minOf(now, (s?.session?.end ?: now) + 3 * 3600_000L)
        val pickTitle = ctx.label(if (sess != null) "Când ai adormit și când te-ai trezit? Trage mânerele pe grafic." else "Când te-ai trezit? Trage cu degetul pe grafic.", 13f, C.text, BOLD)
        box.add(pickTitle)
        val picker = WakePickerView(ctx).apply { from = pFrom; to = pTo; selected = s?.session?.end ?: now
            if (sess != null) { twoHandles = true; onset = sess.start } }
        val saveBtn = ctx.label("", 13f, C.text, BOLD).apply {
            gravity = Gravity.CENTER; background = rounded(C.alpha(N.violet, 0.28f), dp(12).toFloat(), dp(1), N.violet)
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
        if (s != null && s.session.id > 0) {
            val breaks = app.repo.db.awakeBetween(s.session.start, s.session.end ?: now)
            box.add(ctx.button(if (breaks.isEmpty()) "Am fost treaz noaptea" else "Treaz " + breaks.joinToString { "${clock(it.first)}–${clock(it.last + 1)}" }, N.violet, filled = false) { nightHours(s.session, breaks) }, top = 10)
        }
        if (s != null && s.session.id > 0) box.add(ctx.button("Șterge somnul ăsta (greșit)", C.red, filled = false) {
            app.bg({ app.repo.db.deleteSession(s.session.id); app.repo.invalidate(); true }) { app.bump() }
        }, top = 10)
        else if (s != null) note(box, "Noapte adusă din importul Noop/WHOOP. Fazele sunt așezate aproximativ, din totalurile pe faze.", 8)
    }

    /** Orele nopții scrise de mână: adormit, trezit și cât ai fost treaz la mijloc. */
    private fun nightHours(sess: Session, breaks: List<LongRange>) {
        val end = sess.end ?: return
        fun field(hint: String, v: String) = android.widget.EditText(ctx).apply { this.hint = hint; setText(v); setSingleLine() }
        val on = field("22:30", clock(sess.start)); val off = field("7:00", clock(end))
        val br = field("2:30-4:00", breaks.joinToString(", ") { "${clock(it.first)}-${clock(it.last + 1)}" })
        val form = ctx.vbox {
            setPadding(dp(22), dp(8), dp(22), 0)
            listOf("Adormit" to on, "Trezit" to off, "Treaz între" to br).forEach { (t, f) -> add(ctx.label(t, 12.5f, C.sub), top = 8); add(f, LinearLayout.LayoutParams.MATCH_PARENT) }
        }
        val dlg = android.app.AlertDialog.Builder(ctx).setTitle("Orele nopții").setView(form)
            .setPositiveButton("Salvează", null).setNegativeButton("Renunță", null).create()
        dlg.setOnShowListener {
            // la o oră greșită fereastra rămâne deschisă
            dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val h = NightHours.parse(sess.start, end, on.text.toString(), off.text.toString(), br.text.toString())
                if (h == null) android.widget.Toast.makeText(ctx, "Verifică orele, de exemplu 2:30-4:00", android.widget.Toast.LENGTH_LONG).show()
                else { dlg.dismiss(); app.bg({ app.repo.saveNight(sess.id, h.start, h.end, h.awake); true }) { app.bump() } }
            }
        }
        dlg.show()
    }

    /** De ce nu există grafic: brățara n-a trimis puls. Spune de când și ce e de făcut. */
    private fun noPulseText(): String {
        val last = app.hr.lastPulseTs
        val since = if (last > 0) "Ultimul puls live a venit ${tipDate(last)}, la ${clock(last)}." else "Nu am încă niciun puls salvat."
        return "Nu am puls de azi-noapte, de aceea nu există grafic. $since\n" +
            "Verifică bateria brățării, pune-o pe mână și lasă Vigor deschis câteva minute. Dacă noaptea a rămas în memoria brățării, o descarc și somnul apare singur."
    }
}

private val ZONES = listOf("Z1 Ușor" to 0.5, "Z2 Aerob" to 0.6, "Z3 Tempo" to 0.7, "Z4 Prag" to 0.8, "Z5 Maxim" to 0.9)
