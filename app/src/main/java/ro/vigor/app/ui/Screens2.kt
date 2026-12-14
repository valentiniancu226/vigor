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
class SettingsScreen(ctx: Context, private val requestPerms: () -> Unit) : Screen(ctx) {
    private val conn = ctx.vbox()
    private val scanList = ctx.vbox()
    private val profile = ctx.vbox()
    private var confirmClear = false
    private val updBox = ctx.vbox()
    private val diagText = ctx.label("", 11f, C.sub).apply { typeface = android.graphics.Typeface.MONOSPACE }

    init {
        col.addView(header("Setări", "BRĂȚARĂ, PROFIL, DATE"))
        gap(14)
        col.add(ctx.card("Brățara") { addView(conn) })
        gap()
        col.add(ctx.card("Dispozitive găsite") {
            addView(ctx.label("Brățările WHOOP și senzorii de puls apar primele. Nu ai nevoie de aplicația sau abonamentul WHOOP.", 12f, C.sub))
            add(scanList, top = 8)
        })
        gap()
        col.add(ctx.card("Profil") { addView(profile) })
        gap()
        col.add(ctx.card("Date") {
            addView(ctx.label("Toate datele rămân doar pe telefon. Datele demo umplu aplicația cu 14 zile de exemple, ca să vezi cum arată.", 12f, C.sub))
            add(ctx.button("Încarcă date demo (14 zile)", C.hrv, filled = false) {
                Toast.makeText(ctx, "Generez datele…", Toast.LENGTH_SHORT).show()
                app.bg({ app.repo.generateDemo(); true }) { app.bump(); Toast.makeText(ctx, "Gata", Toast.LENGTH_SHORT).show() }
            }, top = 12)
            add(ctx.button("Șterge toate datele", C.red, filled = false) {
                AlertDialog.Builder(ctx)
                    .setTitle("Ștergi toate datele?")
                    .setMessage("Pulsul, somnul și măsurările salvate vor fi șterse definitiv.")
                    .setPositiveButton("Șterge") { _, _ -> app.bg({ app.repo.clearAll(); true }) { app.bump() } }
                    .setNegativeButton("Renunță", null).show()
            }, top = 10)
        })
        gap()
        col.add(ctx.card("Funcționare peste noapte") {
            addView(ctx.label("Ca Android să nu oprească aplicația noaptea, scoate-o din optimizarea bateriei.", 12f, C.sub))
            add(ctx.button("Dezactivează optimizarea bateriei", C.yellow, filled = false) { batteryOpt() }, top = 12)
        })
        gap()
        col.add(ctx.card("Diagnostic conexiune") {
            addView(diagText)
            add(ctx.button("Copiază diagnosticul", C.sub, filled = false) {
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Vigor", app.hr.diag.value.joinToString("\n")))
                Toast.makeText(ctx, "Copiat. Lipește-l în chat.", Toast.LENGTH_SHORT).show()
            }, top = 10)
        })
        gap()
        col.add(ctx.card("Actualizări") { addView(updBox) })
        gap()
        col.add(ctx.card("Despre") {
            addView(ctx.label(
                "Vigor se conectează direct la WHOOP 4.0 și 5.0/MG și pornește transmisia de puls și intervale RR, din care calculează HRV, somnul, recuperarea și efortul. Funcționează și cu orice centură sau brățară cu profil Bluetooth standard de puls. Datele se înregistrează doar cât timp brățara e conectată la telefon. Valorile sunt orientative și nu reprezintă sfaturi medicale. Vigor nu este afiliată cu WHOOP.",
                12f, C.sub))
        })

        watch(app.hr.state.observe { renderConn() })
        watch(app.hr.familyName.observe { renderConn() })
        watch(app.hr.live.observe { if (it.battery != null) renderConnLight() })
        watch(app.hr.devices.observe { renderScan() })
        watch(app.hr.simulating.observe { renderConn() })
        renderProfile()
        watch(app.hr.diag.observe { diagText.text = if (it.isEmpty()) "Nicio conexiune încă." else it.takeLast(12).joinToString("\n") })
        watch(ro.vigor.app.Updater.available.observe { renderUpdate() })
        watch(ro.vigor.app.Updater.status.observe { renderUpdate() })
    }

    private fun renderUpdate() {
        updBox.removeAllViews()
        val U = ro.vigor.app.Updater
        updBox.addView(ctx.label("Versiunea instalată: ${U.currentName(ctx)}", 13f, C.sub))
        U.status.value?.let { updBox.add(ctx.label(it, 13f, C.text, BOLD), top = 6) }
        val a = U.available.value
        if (a != null) {
            updBox.add(ctx.label("Versiune nouă: ${a.versionName}" + if (a.notes.isNotEmpty()) "\n${a.notes}" else "", 13f, C.green), top = 6)
            updBox.add(ctx.button("Instalează ${a.versionName}", C.green) { U.downloadAndInstall(ctx as android.app.Activity, a) }, top = 12)
        } else {
            updBox.add(ctx.button("Verifică actualizări", C.green, filled = false) {
                U.status.value = "Verific…"
                app.bg({ try { U.check(ctx); if (U.available.value == null) "Ai ultima versiune ✓" else null } catch (e: Exception) { "Nu am putut verifica: ${e.message}" } ?: "" }) {
                    U.status.value = it.ifEmpty { null }
                }
            }, top = 12)
        }
    }

    private var lastBattery: Int? = null
    private fun renderConnLight() { if (app.hr.live.value.battery != lastBattery) renderConn() }

    private fun renderConn() {
        conn.removeAllViews()
        val hr = app.hr
        lastBattery = hr.live.value.battery
        val st = hr.state.value
        val (txt, col) = when (st) {
            ConnState.CONNECTED -> "Conectat" to C.green
            ConnState.CONNECTING -> "Se conectează…" to C.yellow
            ConnState.RECONNECTING -> "Se reconectează…" to C.yellow
            ConnState.SCANNING -> "Caut dispozitive…" to C.strain
            ConnState.IDLE -> "Deconectat" to C.sub
        }
        conn.addView(ctx.hbox {
            add(ctx.vbox {
                addView(ctx.label(hr.deviceName.value ?: "Nicio brățară aleasă", 17f, C.text, BLACK))
                addView(ctx.label(listOfNotNull(hr.familyName.value, hr.live.value.battery?.let { "baterie $it%" }).joinToString(" · "), 12f, C.sub))
            }, 0, weight = 1f)
            addView(ctx.pill(txt, col))
        })
        if (!hr.bluetoothOn()) conn.add(ctx.label("Bluetooth este oprit. Pornește-l din setările telefonului.", 13f, C.yellow), top = 10)
        when (st) {
            ConnState.IDLE -> {
                conn.add(ctx.button("Caută brățara", C.green) { requestPerms(); hr.startScan() }, top = 14)
                if (hr.deviceName.value != null && app.repo.prefs.lastDeviceAddress != null)
                    conn.add(ctx.button("Reconectează ${hr.deviceName.value}", C.green, filled = false) { requestPerms(); hr.reconnectLast() }, top = 10)
                conn.add(ctx.button("Simulator (fără brățară)", C.sub, filled = false) { hr.startSimulation() }, top = 10)
            }
            ConnState.SCANNING -> conn.add(ctx.button("Oprește căutarea", C.sub, filled = false) { hr.stopScan() }, top = 14)
            else -> {
                conn.add(ctx.button("Deconectează", C.sub, filled = false) { hr.disconnect() }, top = 14)
                if (!hr.simulating.value) conn.add(ctx.button("Uită brățara", C.red, filled = false) { hr.forget() }, top = 10)
            }
        }
        renderScan()
    }

    private fun renderScan() {
        scanList.removeAllViews()
        val found = (app.hr.devices.value + app.hr.bondedDevices().filter { b -> app.hr.devices.value.none { it.address == b.address } })
        if (found.isEmpty()) {
            scanList.addView(ctx.label("Apasă „Caută brățara”. Ține WHOOP-ul aproape de telefon.", 13f, C.sub)); return
        }
        for (d in found.take(12)) scanList.add(deviceRow(d), top = 8)
    }

    private fun deviceRow(d: FoundDevice) = ctx.hbox {
        background = rounded(C.card2, dp(14).toFloat())
        setPadding(dp(14), dp(12), dp(14), dp(12))
        add(ctx.vbox {
            addView(ctx.label(d.name, 15f, C.text, BOLD))
            addView(ctx.label((if (d.rssi != 0) "semnal ${d.rssi} dBm" else "asociat cu telefonul") +
                if (d.hasHrService) " · compatibil" else "", 12f, if (d.hasHrService) C.green else C.sub))
        }, 0, weight = 1f)
        addView(ctx.label("CONECTEAZĂ", 12f, C.green, BOLD))
        isClickable = true
        setOnClickListener { requestPerms(); app.hr.connect(d.address, d.name) }
    }

    private fun renderProfile() {
        profile.removeAllViews()
        val p = app.repo.prefs
        profile.addView(stepper("Vârstă", "${p.age} ani", { p.age = (p.age - 1).coerceAtLeast(12); renderProfile() }, { p.age = (p.age + 1).coerceAtMost(99); renderProfile() }))
        profile.add(stepper("Puls maxim", "${p.maxHr} bpm" + if (p.maxHrOverride == 0) " (auto)" else "",
            { p.maxHrOverride = (p.maxHr - 1).coerceAtLeast(120); renderProfile() },
            { p.maxHrOverride = (p.maxHr + 1).coerceAtMost(230); renderProfile() }), top = 10)
        profile.add(stepper("Somn necesar", hm(p.sleepNeedMin),
            { p.sleepNeedMin = (p.sleepNeedMin - 15).coerceAtLeast(300); renderProfile(); app.bump() },
            { p.sleepNeedMin = (p.sleepNeedMin + 15).coerceAtMost(660); renderProfile(); app.bump() }), top = 10)
    }

    private fun stepper(name: String, value: String, minus: () -> Unit, plus: () -> Unit) = ctx.hbox {
        add(ctx.label(name, 14f, C.text, BOLD), 0, weight = 1f)
        addView(roundBtn("−", minus))
        add(ctx.label(value, 14f, C.text, BOLD).apply { gravity = Gravity.CENTER }, dp(110))
        addView(roundBtn("+", plus))
    }

    private fun roundBtn(t: String, f: () -> Unit) = ctx.label(t, 18f, C.text, BOLD).apply {
        gravity = Gravity.CENTER
        background = rounded(C.card2, dp(18).toFloat())
        layoutParams = android.widget.LinearLayout.LayoutParams(dp(36), dp(36))
        setOnClickListener { f() }
    }

    private fun batteryOpt() {
        val pm = ctx.getSystemService(PowerManager::class.java)
        if (pm != null && pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
            Toast.makeText(ctx, "Deja dezactivată ✓", Toast.LENGTH_SHORT).show(); return
        }
        try {
            ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        } catch (_: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    override fun onShow() { renderConn() }
}
