package ro.vigor.app.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Toast
import ro.vigor.app.ble.ConnState
import ro.vigor.app.ble.FoundDevice
import ro.vigor.app.data.Metrics
import kotlin.math.roundToInt

// =====================================================================
// LIVE
// =====================================================================
class LiveScreen(ctx: Context) : Screen(ctx) {
    private val bpm = ctx.label("–", 84f, C.text, BLACK).apply { gravity = Gravity.CENTER }
    private val zone = ctx.label("", 15f, C.sub, BOLD).apply { gravity = Gravity.CENTER }
    private val dev = ctx.label("", 13f, C.sub).apply { gravity = Gravity.CENTER }
    private val chart = LineChartView(ctx).apply { color = C.heart }
    private val monitor = PulseMonitorView(ctx)
    private val stats = ctx.hbox()
    private val workout = ctx.vbox()
    private val workoutStats = ctx.label("", 14f, C.text, BOLD)
    private var tick: Runnable? = null

    init {
        col.addView(header("Live", "PULS ÎN TIMP REAL"))
        gap(20)
        col.add(monitor, h = ctx.dp(96))
        col.add(ctx.vbox(Gravity.CENTER_HORIZONTAL) {
            addView(bpm)
            addView(ctx.label("BPM", 12f, C.sub, BOLD).apply { gravity = Gravity.CENTER })
            add(zone, top = 8)
            add(dev, top = 4)
        })
        gap(16)
        col.add(ctx.card("Ultimele 10 minute · atinge pentru detalii") { add(chart, h = dp(150)) })
        gap()
        col.add(ctx.card { addView(stats) })
        gap()
        col.add(ctx.card("Antrenament") { addView(workout) })
        gap()
        col.add(ctx.card("Zone de puls") {
            val max = app.repo.prefs.maxHr
            val z = listOf("Z1 Ușor" to 0.5, "Z2 Aerob" to 0.6, "Z3 Tempo" to 0.7, "Z4 Prag" to 0.8, "Z5 Maxim" to 0.9)
            val colors = listOf(C.sub, C.strain, C.green, C.yellow, C.red)
            z.forEachIndexed { i, (n, f) ->
                add(ctx.hbox {
                    add(ctx.label("●", 14f, colors[i]), ctx.dp(22))
                    add(ctx.label(n, 13f, C.text, BOLD), 0, weight = 1f)
                    addView(ctx.label("${(max * f).toInt()}–${if (i == 4) max else (max * (f + 0.1)).toInt()} bpm", 13f, C.sub))
                }, top = if (i == 0) 0 else 6)
            }
            add(ctx.label("Puls maxim estimat: $max bpm (se schimbă din Setări).", 12f, C.sub), top = 8)
        })

        watch(app.hr.live.observe { render() })
        watch(app.hr.state.observe { render() })
        watch(app.hr.recent.observe { r ->
            chart.values = r.map { it.second.toFloat() }
            chart.scrub.tip = { i -> r.getOrNull(i)?.let { "${clock(it.first)}\n${it.second} bpm" } }
        })
        watch(app.openWorkout.observe { renderWorkout() })
    }

    private fun zoneOf(b: Int): Pair<String, Int> {
        val f = b.toFloat() / app.repo.prefs.maxHr
        return when {
            f >= 0.9 -> "Zona 5 · Maxim" to C.red
            f >= 0.8 -> "Zona 4 · Prag" to C.yellow
            f >= 0.7 -> "Zona 3 · Tempo" to C.green
            f >= 0.6 -> "Zona 2 · Aerob" to C.strain
            f >= 0.5 -> "Zona 1 · Ușor" to C.sub
            else -> "Repaus" to C.sub
        }
    }

    private fun render() {
        val l = app.hr.live.value
        val s = app.hr.state.value
        val connected = s == ConnState.CONNECTED && l.bpm > 0 && System.currentTimeMillis() - l.ts < 15_000
        bpm.text = if (connected) l.bpm.toString() else "–"
        monitor.bpm = if (connected) l.bpm else 0
        val (zn, zc) = zoneOf(l.bpm)
        zone.text = if (connected) zn else when (s) {
            ConnState.CONNECTING -> "Se conectează…"
            ConnState.RECONNECTING -> "Se reconectează…"
            ConnState.CONNECTED -> "Aștept date de la brățară…"
            else -> "Brățara nu e conectată"
        }
        zone.setTextColor(if (connected) zc else C.sub)
        bpm.setTextColor(if (connected) C.text else C.sub)
        dev.text = listOfNotNull(app.hr.familyName.value ?: app.hr.deviceName.value, l.battery?.let { "baterie $it%" }).joinToString(" · ")
        stats.removeAllViews()
        stats.add(ctx.stat(if (l.rmssd60s > 0) l.rmssd60s.roundToInt().toString() else "–", "ms", "HRV (1 min)", C.hrv), 0, weight = 1f)
        val rec = app.hr.recent.value
        stats.add(ctx.stat(rec.maxOfOrNull { it.second }?.toString() ?: "–", "bpm", "Max 10 min", C.heart), 0, weight = 1f)
        stats.add(ctx.stat(if (rec.isNotEmpty()) rec.map { it.second }.average().roundToInt().toString() else "–", "bpm", "Medie 10 min"), 0, weight = 1f)
    }

    private fun renderWorkout() {
        workout.removeAllViews()
        tick?.let { root.removeCallbacks(it) }
        val open = app.openWorkout.value
        if (open == null) {
            workout.addView(ctx.label("Pornește un antrenament ca să vezi efortul acumulat (0–21) pe sesiune.", 13f, C.sub))
            workout.add(ctx.button("Start antrenament", C.strain) { app.toggleWorkout() }, top = 12)
        } else {
            workout.addView(workoutStats)
            workout.add(ctx.button("Stop antrenament", C.strain, filled = false) { app.toggleWorkout() }, top = 12)
            val r = object : Runnable {
                override fun run() {
                    app.bg({
                        val hr = app.repo.db.hrBetween(open.second, System.currentTimeMillis())
                        Metrics.strain(hr, app.repo.restHr(), app.repo.prefs.maxHr) to hr.map { it.bpm }
                    }) { (st, list) ->
                        val m = ((System.currentTimeMillis() - open.second) / 60000).toInt()
                        workoutStats.text = "Durată ${hm(m)}   ·   Efort %.1f   ·   Puls mediu %s".format(st, if (list.isEmpty()) "–" else list.average().roundToInt().toString())
                    }
                    root.postDelayed(this, 10_000)
                }
            }
            tick = r; r.run()
        }
    }

    override fun onHide() { tick?.let { root.removeCallbacks(it) } }
    override fun onShow() { renderWorkout() }
}

// =====================================================================
// SETĂRI
// =====================================================================
class SettingsScreen(ctx: Context, private val requestPerms: () -> Unit, private val back: () -> Unit = {}) : Screen(ctx) {
    private val strap = ctx.vbox()
    private val profile = ctx.vbox()
    private val night = ctx.vbox()
    private val bell = ctx.vbox()
    private val updBox = ctx.vbox()
    private val advanced = ctx.vbox()
    private val impBox = ctx.vbox()
    private val pcBox = ctx.vbox()
    private var impStatus: String? = null
    private val headName = ctx.label("", 23f, C.text, BLACK)
    private val headSub = ctx.label("", 13f, N.sub)
    private val goalSleep = MiniRing(ctx, 0xFFA6E22E.toInt(), "Somn")
    private val goalActive = MiniRing(ctx, 0xFFFF7A1A.toInt(), "Activ")
    private val goalEffort = MiniRing(ctx, N.cyan, "Efort")
    private val weekSum = ctx.label("", 12.5f, N.sub)
    private val weekChart = SmoothChart(ctx).apply { minY = 0f }

    /** Sus: poza, numele, obiectivele de azi și minutele active din ultima săptămână. */
    private fun renderHead() {
        val p = app.repo.prefs
        headName.text = p.userName.ifEmpty { "Profil" }
        val b = app.hr.live.value.battery
        headSub.text = (if (app.hr.state.value == ConnState.CONNECTED) "Brățara e conectată" else "Brățara nu e conectată") + (b?.let { " · $it%" } ?: "")
        app.bg({ ro.vigor.app.data.Insights.today(app.repo) }) { t ->
            val s = t.day.sleep; val need = s?.needMin ?: p.sleepNeedMin
            goalSleep.set(s?.let { hm(it.asleepMin) } ?: "–", "din ${hm(need)}", (s?.asleepMin ?: 0) / need.toFloat())
            goalActive.set("${t.activeMin ?: 0}", "din 30 min", (t.activeMin ?: 0) / 30f)
            val e = ro.vigor.app.data.effort13(t.day.strain); val tg = ro.vigor.app.data.effortTarget13(t.day.recovery)
            goalEffort.set("%.0f".format(e), "din " + (tg?.let { "%.0f".format(it.first) } ?: "13"), (e / (tg?.first ?: 13.0)).toFloat())
            val days = t.history.takeLast(t.activeWeek.size)
            weekChart.values = t.activeWeek.map { it?.toFloat() }; weekChart.labels = days.map { dayLabel(it.dayStart) }; weekChart.sel = days.size - 1
            weekChart.scrub.tip = { i -> days.getOrNull(i)?.let { d -> tipDate(d.dayStart) + "\n${t.activeWeek[i] ?: 0} min active" } }
            weekSum.text = "${t.activeWeek.filterNotNull().sum()} min active în 7 zile"
        }
    }
    private val diagText = ctx.label("", 11f, C.sub).apply { typeface = android.graphics.Typeface.MONOSPACE }

    private fun divider() = android.view.View(ctx).apply { setBackgroundColor(C.alpha(C.text, 0.08f)); layoutParams = android.widget.LinearLayout.LayoutParams(-1, 1) }
    /** Rândurile deschise: apăsat pe un rând îi arată sau îi ascunde opțiunile. */
    private val open = HashSet<String>()
    private fun section(g: G, title: String, sub: String? = null, right: android.view.View? = null, key: String? = null, render: () -> Unit = {}) = ctx.hbox {
        minimumHeight = dp(40)
        add(GlyphIcon(ctx, g, C.sub), dp(20), dp(20))
        add(ctx.vbox {
            setPadding(dp(14), 0, dp(8), 0)
            addView(ctx.label(title, 14.5f, C.text, BOLD))
            if (sub != null) addView(ctx.label(sub, 12.5f, C.sub))
        }, 0, weight = 1f)
        if (right != null) addView(right)
        if (key != null) {
            add(ctx.label(if (key in open) "⌃" else "⌄", 14f, C.sub).apply { setPadding(dp(10), 0, 0, 0) })
            setOnClickListener { if (!open.remove(key)) open.add(key); render() }
        }
    }
    private fun word(t: String, color: Int) = ctx.label(t, 13f, color, BOLD)
    private fun block(v: android.view.View) = ctx.vbox { setPadding(0, dp(9), 0, dp(9)); addView(v) }

    init {
        col.add(ctx.hbox {
            add(GlyphIcon(ctx, G.BACK, C.text).apply { contentDescription = "Înapoi"; setPadding(0, dp(9), dp(14), dp(9)); setOnClickListener { back() } }, dp(36), dp(40))
            add(ctx.label("Profil și setări", 18f, C.text, BLACK).apply { gravity = Gravity.CENTER; setPadding(0, 0, dp(36), 0) }, 0, weight = 1f)
        })
        scroll.background = NightBg(ctx.resources.displayMetrics.density)
        col.add(ctx.hbox {
            add(Avatar(ctx), dp(84), dp(84))
            add(ctx.vbox { setPadding(dp(14), 0, 0, 0); addView(headName); addView(headSub) }, 0, weight = 1f)
        }, top = 10)
        fun card(title: String, right: android.view.View?, body: android.view.View, h: Int) = col.add(ctx.vbox {
            background = ctx.glass(); setPadding(dp(14), dp(14), dp(14), dp(10))
            add(ctx.hbox { add(ctx.label(title, 15f, C.text, BOLD), 0, weight = 1f); if (right != null) add(right) })
            add(body, h = h, top = 10)
        }, top = 14)
        card("Obiectivele de azi", null, ctx.hbox { for (r in listOf(goalSleep, goalActive, goalEffort)) add(r, 0, weight = 1f) }, ctx.dp(126))
        card("Istoric", weekSum, weekChart, ctx.dp(140))
        gap(14)
        col.addView(ctx.vbox {
            background = ctx.glass()
            setPadding(dp(16), dp(4), dp(14), dp(4))
            addView(block(strap)); addView(divider())
            addView(block(bell)); addView(divider())
            addView(profile)
            addView(block(night)); addView(divider())
            addView(block(pcBox)); addView(divider())
            addView(block(impBox)); addView(divider())
            addView(block(updBox)); addView(divider())
            addView(block(advanced))
        })
        gap(10)
        col.add(ctx.label("Vigor citește direct brățara WHOOP 4.0 / 5.0 sau orice senzor de puls Bluetooth. Datele rămân doar pe telefon. Valorile sunt orientative, nu sfaturi medicale. Vigor nu este afiliată cu WHOOP.", 11f, C.sub).apply { gravity = Gravity.CENTER }, top = 14)

        watch(app.hr.state.observe { renderStrap() })
        watch(app.hr.familyName.observe { renderStrap() })
        watch(app.hr.live.observe { if (it.battery != lastBattery) renderStrap() })
        watch(app.hr.devices.observe { renderStrap() })
        watch(app.hr.simulating.observe { renderStrap() })
        watch(app.hr.diag.observe { diagText.text = if (it.isEmpty()) "Nicio conexiune încă." else it.takeLast(12).joinToString("\n") })
        watch(ro.vigor.app.Updater.available.observe { renderUpdate() })
        watch(ro.vigor.app.Updater.status.observe { renderUpdate() })
        watch(ro.vigor.app.PcSync.lastClient.observe { renderPc() })
        renderBell(); renderProfile(); renderNight(); renderImport(); renderPc(); renderAdvanced()
    }

    // ---------------------------------------------------------------- brățara
    private var lastBattery: Int? = null

    private fun renderStrap() {
        strap.removeAllViews()
        val hr = app.hr
        lastBattery = hr.live.value.battery
        val st = hr.state.value
        val known = app.repo.prefs.lastDeviceAddress != null && hr.deviceName.value != null
        val (txt, col) = when (st) {
            ConnState.CONNECTED -> "conectată" to C.green
            ConnState.CONNECTING -> "se conectează…" to C.yellow
            ConnState.RECONNECTING -> "se reconectează…" to C.yellow
            ConnState.SCANNING -> "caut…" to C.strain
            ConnState.IDLE -> "neconectată" to C.sub
        }
        val sub = listOfNotNull(if (known) hr.deviceName.value else "nicio brățară aleasă", hr.live.value.battery?.let { "baterie $it%" }).joinToString(" · ")
        strap.addView(section(G.WATCH, "Brățara", sub, word(txt, col), "strap") { renderStrap() })
        if (!hr.bluetoothOn()) strap.add(ctx.label("Bluetooth e oprit. Pornește-l din setările telefonului.", 13f, C.yellow), top = 10)

        // conectată și în regulă = doar rândul; altfel opțiunile se văd singure
        if (st == ConnState.CONNECTED && "strap" !in open && System.currentTimeMillis() - hr.lastPulseTs < 10 * 60_000L) return
        when {
            st == ConnState.CONNECTED || st == ConnState.CONNECTING || st == ConnState.RECONNECTING -> {
                strap.add(ctx.label(if (st == ConnState.CONNECTED && System.currentTimeMillis() - hr.lastPulseTs > 10 * 60_000L) "Conectată, dar fără puls în ultimele 10 minute. Verifică dacă e pe mână; dacă nu răspunde, Vigor reface singur legătura." else if (st == ConnState.CONNECTED) "Totul e în regulă. Aplicația se reconectează singură după repornire sau actualizare." else "Aștept brățara. Dacă durează peste un minut, bate de 2 ori pe ea.", 12f, C.sub), top = 10)
                if (!hr.simulating.value) strap.add(ctx.button("Nu se conectează? Reasociază brățara", C.sub, filled = false) { confirmRepair() }, top = 12)
                else strap.add(ctx.button("Oprește simulatorul", C.sub, filled = false) { hr.disconnect() }, top = 12)
            }
            st == ConnState.SCANNING -> {
                strap.add(ctx.label("Caut brățări WHOOP și senzori de puls în apropiere…", 12f, C.sub), top = 10)
                deviceList()
                strap.add(ctx.button("Oprește căutarea", C.sub, filled = false) { hr.stopScan() }, top = 12)
            }
            known -> {
                strap.add(ctx.button("Conectează ${hr.deviceName.value}", C.green) { requestPerms(); hr.reconnectLast() }, top = 12)
                strap.add(ctx.button("Folosește altă brățară", C.sub, filled = false) { requestPerms(); hr.startScan() }, top = 10)
            }
            else -> {
                strap.add(ctx.label("Pune brățara aproape de telefon și bate de 2 ori pe ea până clipește albastru.", 12f, C.sub), top = 10)
                strap.add(ctx.button("Caută brățara", C.green) { requestPerms(); hr.startScan() }, top = 12)
                deviceList()
            }
        }
    }

    /** Doar brățări WHOOP și senzori de puls compatibili (fără căști, mașină etc.). */
    private fun deviceList() {
        val found = app.hr.devices.value.filter { it.hasHrService }
        for (d in found.take(6)) strap.add(ctx.hbox {
            background = rounded(C.alpha(C.text, 0.06f), dp(14).toFloat())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            add(ctx.vbox {
                addView(ctx.label(d.name, 15f, C.text, BOLD))
                addView(ctx.label(if (d.rssi != 0) "semnal ${if (d.rssi > -65) "bun" else if (d.rssi > -80) "mediu" else "slab"}" else "", 12f, C.sub))
            }, 0, weight = 1f)
            addView(ctx.pill("Alege", C.green))
            isClickable = true
            setOnClickListener { requestPerms(); app.hr.connect(d.address, d.name) }
        }, top = 8)
    }

    private fun confirmRepair() {
        AlertDialog.Builder(ctx)
            .setTitle("Reasociezi brățara?")
            .setMessage("Folosește asta doar dacă brățara nu se mai conectează.\n\n1. Apasă Reasociază.\n2. Bate de 2 ori pe brățară până clipește albastru.\n3. Alege brățara din listă și acceptă cererea de asociere.\n\nDatele tale nu se șterg.")
            .setPositiveButton("Reasociază") { _, _ -> app.hr.forget(); requestPerms(); app.hr.startScan() }
            .setNegativeButton("Renunță", null).show()
    }

    // ---------------------------------------------------------------- profil
    private fun renderProfile() {
        profile.removeAllViews()
        val p = app.repo.prefs
        fun row(v: android.view.View) { profile.addView(block(v)); profile.addView(divider()) }
        row(section(G.NOTE, "Nume", "cum te salută Vigor", word(p.userName.ifEmpty { "adaugă" }, N.cyan)).apply { setOnClickListener { askName() } })
        row(section(G.USER, "Vârsta", "pentru zonele de puls", stepper("${p.age} ani", { p.age = (p.age - 1).coerceAtLeast(12) }, { p.age = (p.age + 1).coerceAtMost(99) })))
        row(section(G.HEART, "Puls maxim", if (p.maxHrOverride == 0) "calculat din vârstă" else "ales de tine", stepper("${p.maxHr}",
            { p.maxHrOverride = (p.maxHr - 1).coerceAtLeast(120) }, { p.maxHrOverride = (p.maxHr + 1).coerceAtMost(230) })))
        row(section(G.MOON, "Somn necesar", "pe noapte", stepper("%d:%02d".format(p.sleepNeedMin / 60, p.sleepNeedMin % 60),
            { p.sleepNeedMin = (p.sleepNeedMin - 15).coerceAtLeast(300) }, { p.sleepNeedMin = (p.sleepNeedMin + 15).coerceAtMost(660) })))
    }

    private fun askName() {
        val p = app.repo.prefs
        val input = android.widget.EditText(ctx).apply { setText(p.userName); setSingleLine() }
        AlertDialog.Builder(ctx).setTitle("Cum să te salut?").setView(input)
            .setPositiveButton("Salvează") { _, _ -> p.userName = input.text.toString().trim().take(20); renderProfile(); renderHead(); app.bump() }
            .setNegativeButton("Renunță", null).show()
    }

    private fun stepper(value: String, minus: () -> Unit, plus: () -> Unit) = ctx.hbox {
        addView(roundBtn("−") { minus(); renderProfile(); app.bump() })
        add(ctx.label(value, 14f, C.text, BOLD).apply { gravity = Gravity.CENTER; maxLines = 1 }, dp(54))
        addView(roundBtn("+") { plus(); renderProfile(); app.bump() })
    }

    private fun roundBtn(t: String, f: () -> Unit) = ctx.label(t, 19f, N.cyan).apply {
        gravity = Gravity.CENTER
        layoutParams = android.widget.LinearLayout.LayoutParams(dp(38), dp(40))
        setOnClickListener { f() }
    }

    // ---------------------------------------------------------------- notificări pe brățară
    private fun renderBell() {
        bell.removeAllViews()
        val S = ro.vigor.app.StrapNotify
        val p = app.repo.prefs
        val on = p.notifyBuzz; val ok = S.allowed(ctx)
        bell.addView(section(G.BELL, "Vibrează la notificări", when {
            !on -> "brățara îți bâzâie la mână"
            !ok -> "mai trebuie accesul la notificări"
            else -> "pornit, în afară de cele mute"
        }, Toggle(ctx, on && ok, "Vibrează la notificări") {
            if (on && ok) { p.notifyBuzz = false; app.hr.log("vibrația la notificări: oprită"); app.hr.stopBuzz() }
            else {
                p.notifyBuzz = true; app.hr.log("vibrația la notificări: pornită" + if (ok) "" else ", fără acces încă")
                if (ok) tryBuzz() else S.openAccess(ctx)
            }
            renderBell()
        }))
        if (on && !ok) bell.add(ctx.label("Dacă Android nu te lasă: Setări > Aplicații > Vigor > ⋮ sus > „Permite setările restricționate”, apoi încearcă din nou.", 12f, C.sub), top = 8)
        else if (on) bell.add(ctx.button("Alege vibrația", N.cyan, filled = false) { pickBuzz() }, top = 10)
    }

    /** Brățara are mai multe modele gata făcute; cum se simt se află doar pe mână, așa că fiecare se aude la atingere. */
    private fun pickBuzz() {
        val p = app.repo.prefs; val ids = listOf(2, 0, 1, 3, 4, 5, 6, 7)
        AlertDialog.Builder(ctx).setTitle("Apasă și simte pe mână")
            .setSingleChoiceItems(Array(ids.size) { "Varianta ${it + 1}" }, ids.indexOf(p.buzzPattern.first)) { _, i ->
                p.buzzPattern = ids[i] to 0
                if (app.hr.canBuzz) app.hr.buzz("varianta ${i + 1}") else Toast.makeText(ctx, "Brățara nu e conectată acum", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Gata", null).show()
    }

    private fun tryBuzz() {
        if (app.hr.canBuzz) app.hr.buzz("probă") else Toast.makeText(ctx, "Brățara nu e conectată acum", Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------- noaptea
    private fun renderNight() {
        night.removeAllViews()
        val pm = ctx.getSystemService(PowerManager::class.java)
        val ok = pm != null && pm.isIgnoringBatteryOptimizations(ctx.packageName)
        night.addView(section(G.BOLT, "Rulează noaptea", if (ok) "ca să prindă tot somnul" else "Android poate opri aplicația și pierzi somnul",
            word(if (ok) "pregătit" else "de făcut", if (ok) C.green else C.yellow)))
        if (!ok) night.add(ctx.button("Permite rularea noaptea", C.yellow) { batteryOpt() }, top = 12)
    }

    private fun batteryOpt() {
        try {
            ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        } catch (_: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    // ---------------------------------------------------------------- actualizări
    private fun renderUpdate() {
        updBox.removeAllViews()
        val U = ro.vigor.app.Updater
        val a = U.available.value
        updBox.addView(section(G.IMPORT, "Actualizări", "versiunea ${U.currentName(ctx)}" + (U.status.value?.let { " · $it" } ?: ""),
            if (a != null) word("nouă: ${a.versionName}", C.green) else word("Verifică", N.cyan).apply { setPadding(dp(8), dp(9), 0, dp(9)); setOnClickListener { checkUpdate() } }))
        if (a != null) {
            if (a.notes.isNotEmpty()) updBox.add(ctx.label(a.notes, 12f, C.sub), top = 8)
            updBox.add(ctx.button("Instalează ${a.versionName}", C.green) { U.downloadAndInstall(ctx as android.app.Activity, a) }, top = 12)
        }
    }

    private fun checkUpdate() {
        val U = ro.vigor.app.Updater
        U.status.value = "verific…"
        app.bg({ try { U.check(ctx); if (U.available.value == null) "ai ultima versiune" else null } catch (e: Exception) { "nu am putut verifica" } ?: "" }) {
            U.status.value = it.ifEmpty { null }
        }
    }

    // ---------------------------------------------------------------- sincronizare cu PC
    private fun renderPc() {
        pcBox.removeAllViews()
        val P = ro.vigor.app.PcSync
        val on = app.repo.prefs.pcSyncOn
        val last = P.lastClient.value
        val sub = when {
            !on -> "oprită"
            last > 0 -> "ultima citire: " + java.text.SimpleDateFormat("HH:mm", RO).format(java.util.Date(last))
            else -> "vezi datele pe laptop, prin Wi-Fi-ul de acasă"
        }
        pcBox.addView(section(G.LAPTOP, "Vigor pe laptop", sub, Toggle(ctx, on, "Vigor pe laptop") {
            app.repo.prefs.pcSyncOn = !on
            if (on) P.stop() else { open.add("pc"); P.start(app) }
            renderPc()
        }, if (on) "pc" else null) { renderPc() })
        if (on && "pc" in open) {
            val ips = P.localIps()
            pcBox.add(ctx.label("Deschide Vigor pe calculator. Dacă îți cere, scrie:", 12f, C.sub), top = 8)
            pcBox.add(ctx.hbox {
                add(ctx.vbox {
                    addView(ctx.label("ADRESA", 10f, C.sub, BOLD).apply { letterSpacing = 0.08f })
                    addView(ctx.label(ips.firstOrNull() ?: "fără Wi-Fi", 15f, C.text, BOLD))
                }, 0, weight = 1f)
                add(ctx.vbox {
                    addView(ctx.label("COD", 10f, C.sub, BOLD).apply { letterSpacing = 0.08f })
                    addView(ctx.label(P.code(app).chunked(3).joinToString(" "), 15f, N.cyan, BOLD))
                })
            }, top = 8)
            val ts = P.tailscaleIp()
            if (ts != null) pcBox.add(ctx.hbox {
                add(ctx.label("TAILSCALE ", 10f, C.sub, BOLD).apply { letterSpacing = 0.08f })
                add(ctx.label(ts, 14f, C.green, BOLD))
                add(ctx.label("  · merge și când nu ești acasă", 11f, C.sub))
            }, top = 8)
            pcBox.add(ctx.label(if (ts != null) "Acasă laptopul folosește Wi-Fi-ul. În altă parte trece singur pe Tailscale (pornit pe ambele). Vigor trebuie să fie deschis sau pornit în fundal."
                else "Telefonul și laptopul trebuie să fie în aceeași rețea Wi-Fi. Ca să meargă de oriunde, instalează Tailscale pe telefon și pe laptop, cu același cont.", 11f, C.sub), top = 8)
            pcBox.add(ctx.button("Cod nou", N.cyan, filled = false) { P.newCode(app); renderPc() }, top = 12)
        }
    }

    // ---------------------------------------------------------------- import Noop / WHOOP
    private fun renderImport() {
        impBox.removeAllViews()
        val n = app.repo.importedCount
        impBox.addView(section(G.UPDATE, "Import și export",
            impStatus ?: if (n > 0) "$n zile importate" else "date din Noop sau WHOOP", null, "imp") { renderImport() })
        if ("imp" !in open) return
        impBox.add(ctx.label("În Noop: Setări → Backup & restore → Export CSV. Merge și arhiva de export primită de la WHOOP. Apoi alege aici fișierul .zip.", 12f, C.sub), top = 8)
        impBox.add(ctx.button("Alege fișierul exportat", N.cyan, filled = n == 0) {
            (ctx as? ro.vigor.app.MainActivity)?.pickFile { uri ->
                impStatus = "citesc fișierul…"; renderImport()
                app.bg({
                    try {
                        val days = ctx.contentResolver.openInputStream(uri)?.use { ro.vigor.app.data.NoopImport.read(it) } ?: emptyList()
                        if (days.isNotEmpty()) app.repo.importDays(days)
                        days
                    } catch (e: Exception) { null }
                }) { days ->
                    impStatus = null
                    val msg = when {
                        days == null -> "Fișierul nu a putut fi citit. Alege arhiva .zip exportată."
                        days.isEmpty() -> "N-am găsit zile în fișier. Alege arhiva .zip din „Export CSV”."
                        else -> {
                            val f = java.text.SimpleDateFormat("d MMM yyyy", RO)
                            "Am adus ${days.size} zile (${f.format(java.util.Date(days.first().day))} – ${f.format(java.util.Date(days.last().day))})."
                        }
                    }
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    renderImport(); app.bump()
                }
            }
        }, top = 12)
        impBox.add(ctx.label("Ca să verifice Claude cifrele de azi (puls, HRV, efort): salvează fișierul, apoi încarcă-l în conversație.", 12f, C.sub), top = 14)
        impBox.add(ctx.button("Trimite datele de azi", C.strain, filled = false) {
            val act = ctx as? ro.vigor.app.MainActivity ?: return@button
            val name = "vigor-azi-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".zip"
            act.createFile(name, "application/zip") { uri ->
                app.bg({
                    try { ctx.contentResolver.openOutputStream(uri)?.use { exportToday(it) }; true } catch (e: Exception) { false }
                }) { ok -> Toast.makeText(ctx, if (ok) "Gata: $name. Încarcă-l în conversația cu Claude." else "Nu am putut salva fișierul.", Toast.LENGTH_LONG).show() }
            }
        }, top = 8)
    }

    /** Arhivă cu datele de azi: rezumat, ferestrele de stres cu calculul lor, puls, RR și mișcare brute. */
    private fun exportToday(out: java.io.OutputStream) {
        val zip = java.util.zip.ZipOutputStream(out)
        for ((n, body) in ro.vigor.app.DataExport.texts(app)) { zip.putNextEntry(java.util.zip.ZipEntry(n)); zip.write(body.toByteArray()); zip.closeEntry() }
        zip.finish()
    }

    // ---------------------------------------------------------------- avansat
    private fun renderAdvanced() {
        advanced.removeAllViews()
        advanced.addView(section(G.TOOLS, "Avansat", "diagnostic, date demo, ștergere", null, "adv") { renderAdvanced() })
        if ("adv" !in open) return
        (diagText.parent as? android.widget.LinearLayout)?.removeView(diagText)
        advanced.add(ctx.label("Jurnal conexiune", 12f, C.sub, BOLD), top = 12)
        advanced.add(diagText, top = 4)
        advanced.add(ctx.button("Copiază jurnalul (pentru ajutor)", C.sub, filled = false) {
            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Vigor", app.hr.diag.value.joinToString("\n")))
            Toast.makeText(ctx, "Copiat", Toast.LENGTH_SHORT).show()
        }, top = 10)
        val on = ro.vigor.app.ClaudeAlert.valid(app.repo.prefs.alertUrl, app.repo.prefs.alertKey)
        advanced.add(ctx.button("Anunță-l pe Claude: " + if (on) "pornit" else "oprit", N.violet, filled = false) { alertDialog() }, top = 10)
        advanced.add(ctx.button("Încarcă date demo (14 zile)", N.cyan, filled = false) {
            AlertDialog.Builder(ctx).setTitle("Încarci date demo?")
                .setMessage("Datele demo ÎNLOCUIESC datele tale reale (se șterg). Folosește doar ca să vezi cum arată aplicația.")
                .setPositiveButton("Încarcă") { _, _ -> app.bg({ app.repo.generateDemo(); true }) { app.bump() } }
                .setNegativeButton("Renunță", null).show()
        }, top = 10)
        if (app.hr.state.value == ConnState.IDLE) advanced.add(ctx.button("Simulator (fără brățară)", C.sub, filled = false) { app.hr.startSimulation() }, top = 10)
        advanced.add(ctx.button("Șterge toate datele", C.red, filled = false) {
            AlertDialog.Builder(ctx).setTitle("Ștergi toate datele?")
                .setMessage("Pulsul, somnul și măsurările salvate se șterg definitiv. Brățara rămâne asociată.")
                .setPositiveButton("Șterge") { _, _ -> app.bg({ app.repo.clearAll(); true }) { app.bump() } }
                .setNegativeButton("Renunță", null).show()
        }, top = 10)
    }

    /** Adresa și cheia sarcinii din claude.ai; goale = oprit. Cheia salvată nu se mai arată. */
    private fun alertDialog() {
        val p = app.repo.prefs
        fun field(h: String, v: String) = android.widget.EditText(ctx).apply { hint = h; setText(v); setSingleLine() }
        val url = field("Adresa sarcinii", p.alertUrl); val key = field(if (p.alertKey.isEmpty()) "Cheia" else "Cheia e salvată", "")
        val form = ctx.vbox { setPadding(dp(22), dp(8), dp(22), 0); add(url, android.widget.LinearLayout.LayoutParams.MATCH_PARENT); add(key, android.widget.LinearLayout.LayoutParams.MATCH_PARENT, top = 8) }
        AlertDialog.Builder(ctx).setTitle("Anunță-l pe Claude")
            .setMessage("Când noaptea are date slabe, Vigor îi trimite lui Claude ziua și felul problemei. Nicio cifră de sănătate.")
            .setView(form)
            .setPositiveButton("Salvează") { _, _ ->
                val u = url.text.toString().trim(); val k = key.text.toString().trim().ifEmpty { p.alertKey }
                if (ro.vigor.app.ClaudeAlert.valid(u, k)) { p.alertUrl = u; p.alertKey = k } else Toast.makeText(ctx, "Adresa sau cheia nu e bună", Toast.LENGTH_LONG).show()
                renderAdvanced()
            }
            .setNeutralButton("Oprește") { _, _ -> p.alertUrl = ""; p.alertKey = ""; renderAdvanced() }
            .setNegativeButton("Renunță", null).show()
    }

    private val errBox = ctx.label("", 11f, C.red)
    private fun safe(name: String, f: () -> Unit) {
        try { f() } catch (e: Throwable) {
            errBox.visibility = android.view.View.VISIBLE
            errBox.text = errBox.text.toString() + "Eroare la $name: " + android.util.Log.getStackTraceString(e).take(700) + "\n\n"
            app.hr.log("Setări $name: $e")
        }
    }

    override fun onShow() {
        errBox.text = ""; errBox.visibility = android.view.View.GONE
        if (errBox.parent == null) col.addView(errBox, 1)
        safe("profil sus") { renderHead() }; safe("brățară") { renderStrap() }; safe("notificări") { renderBell() }; safe("noapte") { renderNight() }; safe("actualizări") { renderUpdate() }
        safe("profil") { renderProfile() }; safe("import") { renderImport() }; safe("pc") { renderPc() }
        root.scrollTo(0, 0)
        root.post { root.scrollTo(0, 0) }
    }
}
