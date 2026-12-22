package ro.vigor.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Legătura cu Claude: Vigor ține deschis un WebSocket spre releul lui Valentin (Cloudflare Worker „robot-releu”,
 * calea /<cheie>/telefon/vigor), exact ca robotul CRM. Claude întreabă prin releu (MCP tools/call), Vigor răspunde
 * pe loc cu datele de azi. Releul nu păstrează nimic: doar trece mesajul. Cheia se pune în Setări > Avansat
 * (nu stă în cod, fiindcă depozitul e public). Fără cheie legătura e oprită.
 */
object ClaudeLink {
    private const val HOST = "robot-releu.valentin-iancu226.workers.dev"
    private const val MAX = 900_000   // un mesaj WebSocket pe Cloudflare: sub 1 MiB
    @Volatile private var thread: Thread? = null
    @Volatile private var sock: SSLSocket? = null
    @Volatile var status = "oprită"; private set
    private val rnd = SecureRandom()

    fun restart(app: VigorApp) {
        try { sock?.close() } catch (_: Exception) {}
        if (thread?.isAlive == true) return   // bucla se reconectează singură cu cheia nouă
        start(app)
    }

    fun start(app: VigorApp) {
        if (thread?.isAlive == true) return
        thread = Thread({ loop(app) }, "ClaudeLink").apply { isDaemon = true; start() }
    }

    private fun loop(app: VigorApp) {
        var wait = 5_000L
        while (true) {
            val key = app.repo.prefs.relayKey
            if (key.isBlank()) { status = "oprită (fără cheie)"; Thread.sleep(60_000); continue }
            try {
                session(app, key); wait = 5_000L
            } catch (e: Exception) {
                status = "deconectată: ${e.message ?: e.javaClass.simpleName}".take(80)
            }
            try { sock?.close() } catch (_: Exception) {}
            Thread.sleep(wait); wait = (wait * 2).coerceAtMost(5 * 60_000L)
        }
    }

    private fun session(app: VigorApp, key: String) {
        val raw = java.net.Socket().apply { connect(InetSocketAddress(HOST, 443), 15_000); soTimeout = 15_000 }
        val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, HOST, 443, true) as SSLSocket
        sock = s
        s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }   // verifică numele din certificat
        s.startHandshake()
        val out = s.outputStream
        val inp = DataInputStream(s.inputStream.buffered())
        val nonce = android.util.Base64.encodeToString(ByteArray(16).also { rnd.nextBytes(it) }, android.util.Base64.NO_WRAP)
        out.write(("GET /$key/telefon/vigor HTTP/1.1\r\nHost: $HOST\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $nonce\r\nSec-WebSocket-Version: 13\r\nUser-Agent: Vigor\r\n\r\n").toByteArray())
        out.flush()
        val first = readLine(inp)
        if (!first.contains(" 101")) throw Exception("releu: $first")
        while (readLine(inp).isNotEmpty()) {}
        status = "conectată"
        app.hr.log("Legătura Claude conectată")
        s.soTimeout = 45_000
        var lastPing = System.currentTimeMillis()
        while (true) {
            if (System.currentTimeMillis() - lastPing > 30_000) { send(out, 1, "{\"tip\":\"ping\"}"); lastPing = System.currentTimeMillis() }
            s.soTimeout = 30_000
            val (op, data) = try { readFrame(inp) } catch (e: java.net.SocketTimeoutException) { send(out, 1, "{\"tip\":\"ping\"}"); lastPing = System.currentTimeMillis(); continue }
            when (op) {
                8 -> throw Exception("închisă de releu")
                9 -> send(out, 10, String(data))
                1 -> {
                    val msg = try { JSONObject(String(data)) } catch (_: Exception) { continue }
                    val rid = msg.optString("rid"); if (rid.isEmpty()) continue
                    val req = msg.optJSONObject("cerere") ?: continue
                    val resp = handle(app, req)
                    send(out, 1, JSONObject().put("rid", rid).put("raspuns", resp).toString())
                }
            }
        }
    }

    private fun handle(app: VigorApp, req: JSONObject): JSONObject {
        val id = req.opt("id") ?: 1
        val r = JSONObject().put("jsonrpc", "2.0").put("id", id)
        return when (req.optString("method")) {
            "tools/list" -> r.put("result", JSONObject().put("tools", JSONArray().put(JSONObject()
                .put("name", "date_vigor")
                .put("description", "Datele Vigor de azi de pe telefonul lui Valentin: rezumat.txt (somn, puls repaus, HRV, stres, efort), " +
                    "stres.csv (fiecare fereastră de 3 min: stres, RMSSD strict, % rezervă puls), puls.csv, rr.csv, miscare.csv (ts în ms). " +
                    "Implicit rezumat + stres. Fișierele mari (puls/rr) se pot cere pe un interval.")
                .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("fisiere", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string").put("enum", JSONArray(DataExport.FILES))))
                    .put("de_la", JSONObject().put("type", "number").put("description", "început interval, ms epoch (implicit începutul nopții)"))
                    .put("pana_la", JSONObject().put("type", "number").put("description", "sfârșit interval, ms epoch (implicit acum)")))))))
            "tools/call" -> {
                val args = req.optJSONObject("params")?.optJSONObject("arguments") ?: JSONObject()
                val files = args.optJSONArray("fisiere")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: setOf("rezumat.txt", "stres.csv")
                val from = if (args.has("de_la")) args.getLong("de_la") else null
                val to = if (args.has("pana_la")) args.getLong("pana_la") else null
                val text = try {
                    // același fir ca restul aplicației, ca baza de date să nu fie citită în paralel
                    app.io.submit<String> {
                        DataExport.texts(app, files, from, to).entries.joinToString("\n") { (n, b) -> "=== $n ===\n$b" }
                    }.get(40, TimeUnit.SECONDS)
                } catch (e: Exception) { "Eroare: $e" }
                val body = if (text.length > MAX) text.take(MAX) + "\n[TĂIAT: cere un interval mai mic cu de_la/pana_la]" else text
                r.put("result", JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", body))))
            }
            else -> r.put("error", JSONObject().put("code", -32601).put("message", "necunoscut"))
        }
    }

    private fun readLine(inp: DataInputStream): String {
        val sb = StringBuilder()
        while (true) {
            val c = inp.read(); if (c < 0) throw Exception("închis")
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    private fun readFrame(inp: DataInputStream): Pair<Int, ByteArray> {
        var opcode = -1
        val buf = java.io.ByteArrayOutputStream()
        while (true) {
            val b0 = inp.readUnsignedByte(); val b1 = inp.readUnsignedByte()
            val fin = b0 and 0x80 != 0
            val op = b0 and 0x0F
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) len = inp.readUnsignedShort().toLong() else if (len == 127L) len = inp.readLong()
            val mask = if (b1 and 0x80 != 0) ByteArray(4).also { inp.readFully(it) } else null
            val data = ByteArray(len.toInt()); inp.readFully(data)
            if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
            if (op >= 8) return op to data          // cadrele de control nu sunt fragmentate
            if (op != 0) opcode = op
            buf.write(data)
            if (fin) return opcode to buf.toByteArray()
        }
    }

    @Synchronized private fun send(out: OutputStream, op: Int, text: String) {
        val data = text.toByteArray()
        val h = java.io.ByteArrayOutputStream()
        h.write(0x80 or op)
        when {
            data.size < 126 -> h.write(0x80 or data.size)
            data.size < 65536 -> { h.write(0x80 or 126); h.write(data.size shr 8); h.write(data.size and 0xFF) }
            else -> { h.write(0x80 or 127); for (i in 7 downTo 0) h.write(((data.size.toLong() shr (8 * i)) and 0xFF).toInt()) }
        }
        val mask = ByteArray(4).also { rnd.nextBytes(it) }
        h.write(mask)
        for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
        h.write(data)
        out.write(h.toByteArray()); out.flush()
    }
}
