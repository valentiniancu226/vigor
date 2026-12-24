package ro.vigor.app

import org.json.JSONArray
import org.json.JSONObject
import ro.vigor.app.data.DaySummary
import ro.vigor.app.data.Insights
import ro.vigor.app.data.Repository
import ro.vigor.app.data.Stage
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * „Sincronizare cu PC”: un server HTTP mic, doar în rețeaua locală, din care aplicația Vigor de pe calculator
 * citește datele deja calculate (rezumatul zilei, istoric, puls). Fără cloud: datele nu pleacă din casă.
 * Orice cerere (în afară de /vigor/hello, folosit la găsirea telefonului) cere codul de 6 cifre din Setări.
 */
object PcSync {
    const val PORT = 47321

    @Volatile private var server: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(3)
    @Volatile private var badTries = 0
    @Volatile private var lockedUntil = 0L
    val lastClient = Obs<Long>(0L)

    fun code(app: VigorApp): String {
        val p = app.repo.prefs
        if (p.pcCode.length != 6) p.pcCode = (100000 + java.security.SecureRandom().nextInt(900000)).toString()
        return p.pcCode
    }

    fun newCode(app: VigorApp) { app.repo.prefs.pcCode = ""; code(app) }

    val running get() = server?.isClosed == false

    fun start(app: VigorApp) {
        if (running) return
        code(app)
        Thread({
            try {
                val ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
                server = ss
                while (!ss.isClosed) {
                    val s = try { ss.accept() } catch (_: Exception) { break }
                    pool.execute { handle(app, s) }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }, "vigor-pcsync").apply { isDaemon = true }.start()
    }

    fun stop() { try { server?.close() } catch (_: Exception) {}; server = null }

    /** Adresele IPv4 locale ale telefonului (întâi Wi-Fi), de arătat în Setări. */
    fun localIps(): List<String> = addrs().filter { !it.second }.map { it.first }

    /** Adresa Tailscale (100.64.0.0/10 pe o interfață VPN „tun”), dacă Tailscale e pornit. */
    fun tailscaleIp(): String? = addrs().firstOrNull { it.second }?.first

    /** (adresă, e Tailscale) pentru toate interfețele active. */
    private fun addrs(): List<Pair<String, Boolean>> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().map { ni.name to (it.hostAddress ?: "") } }
            .filter { it.second.isNotEmpty() && !it.second.startsWith("127.") }
            .map { (name, ip) ->
                val p = ip.split('.').map { it.toIntOrNull() ?: 0 }
                ip to (name.startsWith("tun") && p[0] == 100 && p[1] in 64..127)
            }
    } catch (_: Exception) { emptyList() }

    private fun ipsJson() = JSONArray().apply { tailscaleIp()?.let { put(it) }; localIps().forEach { put(it) } }

    // ------------------------------------------------------------------ HTTP

    private fun handle(app: VigorApp, s: Socket) {
        s.use { sock ->
            try {
                sock.soTimeout = 10_000
                val inp = BufferedInputStream(sock.getInputStream())
                val reqLine = readLine(inp) ?: return
                val headers = HashMap<String, String>()
                while (true) {
                    val l = readLine(inp) ?: break
                    if (l.isEmpty()) break
                    val i = l.indexOf(':')
                    if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val parts = reqLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0]
                val (path, query) = parseTarget(parts[1])
                val (status, body) = if (method == "OPTIONS") 204 to "" else route(app, path, query, headers["x-vigor-code"] ?: query["code"])
                val bytes = body.toByteArray(Charsets.UTF_8)
                val out = sock.getOutputStream()
                val head = "HTTP/1.1 $status ${reason(status)}\r\n" +
                    "Content-Type: application/json; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Access-Control-Allow-Origin: *\r\n" +
                    "Access-Control-Allow-Headers: X-Vigor-Code\r\n" +
                    "Cache-Control: no-store\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(head.toByteArray(Charsets.US_ASCII)); out.write(bytes); out.flush()
            } catch (_: Exception) { }
        }
    }

    private fun readLine(inp: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = inp.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(c.toChar())
        }
    }

    private fun parseTarget(t: String): Pair<String, Map<String, String>> {
        val i = t.indexOf('?')
        if (i < 0) return t to emptyMap()
        val q = t.substring(i + 1).split('&').mapNotNull {
            val j = it.indexOf('=')
            if (j <= 0) null else java.net.URLDecoder.decode(it.substring(0, j), "UTF-8") to java.net.URLDecoder.decode(it.substring(j + 1), "UTF-8")
        }.toMap()
        return t.substring(0, i) to q
    }

    private fun reason(s: Int) = when (s) { 200 -> "OK"; 204 -> "No Content"; 401 -> "Unauthorized"; 404 -> "Not Found"; 429 -> "Too Many Requests"; else -> "Error" }

    private fun err(msg: String) = JSONObject().put("error", msg).toString()

    private fun route(app: VigorApp, path: String, q: Map<String, String>, code: String?): Pair<Int, String> {
        if (path == "/vigor/hello") return 200 to JSONObject()
            .put("app", "vigor").put("version", Updater.currentName(app))
            .put("device", android.os.Build.MODEL ?: "telefon").toString()
        // (adresele nu sunt trimise aici, fără cod: doar după autentificare, în /live și /today)

        val now = System.currentTimeMillis()
        if (now < lockedUntil) return 429 to err("prea multe încercări, așteaptă un minut")
        if (code == null || code != code(app)) {
            if (++badTries >= 8) { badTries = 0; lockedUntil = now + 60_000 }
            return 401 to err("cod greșit")
        }
        badTries = 0
        lastClient.value = now

        if (path == "/vigor/live") {
            val live = app.hr.live.value
            return 200 to JSONObject()
                .put("now", now).put("state", app.hr.state.value.name)
                .putN("name", app.hr.deviceName.value).putN("battery", live.battery)
                .put("bpm", live.bpm).put("bpmTs", live.ts)
                .put("ips", ipsJson())
                .put("recent", JSONArray().apply { app.hr.recent.value.takeLast(120).forEach { put(JSONArray().put(it.first).put(it.second / 33.3)) } })
                .toString()
        }

        // calculele rulează pe firul aplicației, ca restul ecranelor (baza de date nu e accesată în paralel)
        val f = app.io.submit<Pair<Int, String>> {
            when (path) {
                "/vigor/today" -> 200 to today(app).toString()
                "/vigor/history" -> 200 to history(app.repo, (q["days"]?.toIntOrNull() ?: 30).coerceIn(1, 120)).toString()
                "/vigor/long" -> 200 to long(app.repo, (q["days"]?.toIntOrNull() ?: 0).coerceIn(0, 5000)).toString()
                "/vigor/hr" -> {
                    val to = q["to"]?.toLongOrNull() ?: now
                    val from = q["from"]?.toLongOrNull() ?: (to - 10 * 60_000L)
                    val span = (to - from).coerceAtLeast(60_000L)
                    val bucket = (q["bucket"]?.toLongOrNull() ?: (span / 600)).coerceAtLeast(1000L).coerceAtLeast(span / 3000)
                    200 to hr(app.repo, from, to, bucket).toString()
                }
                else -> 404 to err("necunoscut")
            }
        }
        return try { f.get(60, TimeUnit.SECONDS) } catch (e: Exception) { 500 to err(e.toString()) }
    }

    // ------------------------------------------------------------------ JSON

    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun num(d: Double?) = d?.takeIf { !it.isNaN() && !it.isInfinite() }

    private fun stageChar(s: Stage) = when (s) { Stage.AWAKE -> 'W'; Stage.LIGHT -> 'L'; Stage.DEEP -> 'D'; Stage.REM -> 'R' }

    fun day(d: DaySummary, full: Boolean): JSONObject {
        val o = JSONObject().put("day", d.dayStart)
            .putN("recovery", d.recovery)
            .put("strain", d.strain)
            .put("effort", ro.vigor.app.data.effort13(d.strain))
            .putN("avgHr", d.avgHr).putN("maxHr", d.maxHr)
            .putN("tempDev", num(d.tempDev))
            .putN("baseHrv", num(d.baselineHrv)).putN("baseRhr", num(d.baselineRhr))
        d.hrv?.let { o.put("hrv", num(it.rmssd)).put("rhr", it.restingHr).put("hrvSource", it.source.name) }
        d.sleep?.let { s ->
            val so = JSONObject()
                .put("start", s.session.start).putN("end", s.session.end)
                .put("imported", s.session.id < 0)
                .put("inBed", s.durationMin).put("asleep", s.asleepMin).put("need", s.needMin)
                .put("performance", s.performance).put("efficiency", s.efficiency)
                .put("deep", s.stageMin(Stage.DEEP)).put("rem", s.stageMin(Stage.REM))
                .put("light", s.stageMin(Stage.LIGHT)).put("awake", s.stageMin(Stage.AWAKE))
                .put("rhr", s.restingHr).put("avgHr", s.avgHr).put("rmssd", num(s.rmssd) ?: 0.0)
            if (full) {
                so.put("hypnogram", String(s.hypnogram.map { stageChar(it) }.toCharArray()))
                so.put("hrPerMin", JSONArray(s.hrPerMinute))
            }
            o.put("sleep", so)
        }
        return o
    }

    private fun today(app: VigorApp): JSONObject {
        val repo = app.repo
        val t = Insights.today(repo)
        val live = app.hr.live.value
        val o = JSONObject()
            .put("now", System.currentTimeMillis())
            .put("version", Updater.currentName(app))
            .put("profile", JSONObject().put("age", repo.prefs.age).put("maxHr", repo.prefs.maxHr).put("sleepNeed", repo.prefs.sleepNeedMin))
            .put("strap", JSONObject()
                .put("state", app.hr.state.value.name)
                .putN("name", app.hr.deviceName.value)
                .putN("battery", live.battery)
                .put("bpm", live.bpm).put("bpmTs", live.ts)
                .put("lastSync", app.hr.lastSync.value)
                .putN("status", app.hr.syncStatus.value))
            .put("today", day(t.day, true))
            .put("history", JSONArray().apply { t.history.forEach { put(day(it, false)) } })
            .put("stressHours", JSONArray().apply { if (ro.vigor.app.ui.SHOW_STRESS) t.stressHours.forEach { put(JSONArray().put(it.first).put(it.second / 33.3)) } })
            .putN("stress", num(t.stress?.takeIf { ro.vigor.app.ui.SHOW_STRESS }?.let { it / 33.3 }))
            .putN("energyNow", t.energyNow).putN("energyStart", t.energyStart)
            .put("energySeries", JSONArray().apply { t.energySeries.forEach { put(JSONArray().put(it.first).put(it.second / 33.3)) } })
            .putN("activeMin", t.activeMin)
            .put("activeWeek", JSONArray().apply { t.activeWeek.forEach { put(it ?: JSONObject.NULL) } })
            .putN("resp", num(t.resp)).putN("respBase", num(t.respBase)).putN("restless", t.restless)
            .put("effortTarget", ro.vigor.app.data.effortTarget13(t.day.recovery)?.let { JSONArray().put(it.first).put(it.second) } ?: JSONObject.NULL)
        // diagnostic temperatură: câte valori a trimis brățara azi-noapte și câte nopți au temperatură (baza cere 3)
        try {
            val D = Repository.DAY
            val night = repo.db.sessionsEndingBetween(ro.vigor.app.data.SessionType.SLEEP, t.day.dayStart, t.day.dayStart + D).maxByOrNull { (it.end ?: 0) - it.start }
            val raw = night?.end?.let { repo.db.tempBetween(night.start, it) } ?: emptyList()
            val nights = (0..14).count { k ->
                repo.db.sessionsEndingBetween(ro.vigor.app.data.SessionType.SLEEP, t.day.dayStart - k * D, t.day.dayStart - (k - 1) * D)
                    .maxByOrNull { (it.end ?: 0) - it.start }?.let { repo.nightTemp(it) } != null
            }
            o.put("temp", JSONObject().put("samples", raw.size).putN("min", raw.minOrNull()).putN("max", raw.maxOrNull())
                .putN("median", raw.sorted().getOrNull(raw.size / 2)).put("valid", raw.count { it in 550..2040 }).put("nights", nights))
        } catch (_: Exception) { }
        t.bodyAge?.let { b ->
            o.put("bodyAge", JSONObject().put("age", b.age).put("realAge", b.realAge).put("pace", b.pace).put("days", b.days)
                .put("factors", JSONArray().apply { b.factors.forEach { put(JSONObject().put("name", it.name).put("detail", it.detail).put("years", it.years)) } }))
        }
        return o
    }

    private fun history(repo: Repository, days: Int) = JSONObject().put("days", JSONArray().apply { repo.history(days).forEach { put(day(it, false)) } })

    private fun long(repo: Repository, days: Int) = JSONObject().put("points", JSONArray().apply {
        repo.longHistory(days).forEach { p -> put(JSONObject().put("start", p.start).put("end", p.end).putN("hrv", num(p.hrv)).putN("rhr", num(p.rhr)).putN("sleep", num(p.sleepMin))) }
    })

    private fun hr(repo: Repository, from: Long, to: Long, bucket: Long) = JSONObject()
        .put("from", from).put("to", to).put("bucket", bucket)
        .put("first", repo.db.firstHrTs() ?: JSONObject.NULL)
        .put("points", JSONArray().apply { repo.db.hrBuckets(from, to, bucket).forEach { put(JSONArray().put(it.ts).put(it.min).put(Math.round(it.avg * 10) / 10.0).put(it.max)) } })
}
