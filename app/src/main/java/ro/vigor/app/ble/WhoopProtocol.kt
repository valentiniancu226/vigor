package ro.vigor.app.ble

import java.util.UUID
import java.util.zip.CRC32

/**
 * Comunicare directă cu brățările WHOOP 4.0 și 5.0/MG, fără aplicația producătorului.
 * Implementare proprie pe baza documentației publice de interoperabilitate a protocolului BLE.
 */
enum class Family { WHOOP4, WHOOP5, GENERIC }

object WhoopProtocol {
    val W4_SERVICE: UUID = UUID.fromString("61080001-8d6d-82b8-614a-1c8cb0f8dcc6")
    val W4_CMD: UUID = UUID.fromString("61080002-8d6d-82b8-614a-1c8cb0f8dcc6")
    val W4_NOTIFY: List<UUID> = listOf(
        UUID.fromString("61080003-8d6d-82b8-614a-1c8cb0f8dcc6"),
        UUID.fromString("61080004-8d6d-82b8-614a-1c8cb0f8dcc6"),
        UUID.fromString("61080005-8d6d-82b8-614a-1c8cb0f8dcc6"),
    )

    val W5_SERVICE: UUID = UUID.fromString("fd4b0001-cce1-4033-93ce-002d5875f58a")
    val W5_CMD: UUID = UUID.fromString("fd4b0002-cce1-4033-93ce-002d5875f58a")
    val W5_NOTIFY: List<UUID> = listOf(
        UUID.fromString("fd4b0003-cce1-4033-93ce-002d5875f58a"),
        UUID.fromString("fd4b0004-cce1-4033-93ce-002d5875f58a"),
        UUID.fromString("fd4b0005-cce1-4033-93ce-002d5875f58a"),
        UUID.fromString("fd4b0007-cce1-4033-93ce-002d5875f58a"),
    )

    const val TYPE_COMMAND = 35
    const val TYPE_RESPONSE = 36
    const val TYPE_REALTIME = 40
    const val TYPE_HISTORY = 47
    const val TYPE_EVENT = 48
    const val TYPE_META = 49
    const val CMD_HAPTICS = 79
    /** Motorașul brățării a pornit. */
    const val EVENT_HAPTICS_FIRED = 60
    const val EVENT_HAPTICS_TERMINATED = 100
    const val CMD_STOP_HAPTICS = 122
    const val META_START = 1
    const val META_END = 2
    const val META_COMPLETE = 3
    const val CMD_SEND_HISTORY = 22
    const val CMD_SET_CLOCK = 10
    const val CMD_REBOOT = 29
    const val CMD_HELLO_HARVARD = 35
    const val CMD_ENTER_HIGH_FREQ_SYNC = 96
    const val CMD_EXIT_HIGH_FREQ_SYNC = 97
    const val CMD_HISTORY_ACK = 23

    const val CMD_TOGGLE_REALTIME_HR = 3
    const val CMD_GET_BATTERY = 26
    const val CMD_GENERIC_HR_PROFILE = 14
    const val CMD_STOP_RAW_REALTIME = 63

    /** Mesajul fix de „hello” pentru WHOOP 5.0/MG. */
    /** = AA 01 08 00 00 01 E6 71 23 01 91 01 36 3E 5C 8D */
    val W5_HELLO: ByteArray get() = buildW5(145, byteArrayOf(1), 1)

    // ---------- sume de control ----------
    fun crc8(d: ByteArray, from: Int, to: Int): Int {
        var c = 0
        for (i in from until to) {
            c = c xor (d[i].toInt() and 0xFF)
            repeat(8) { c = if (c and 0x80 != 0) ((c shl 1) xor 0x07) and 0xFF else (c shl 1) and 0xFF }
        }
        return c
    }

    fun crc16Modbus(d: ByteArray, from: Int, to: Int): Int {
        var c = 0xFFFF
        for (i in from until to) {
            c = c xor (d[i].toInt() and 0xFF)
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xA001 else c ushr 1 }
        }
        return c
    }

    fun crc32(d: ByteArray, from: Int, to: Int): Long = CRC32().apply { update(d, from, to - from) }.value

    private fun putLe16(b: ByteArray, at: Int, v: Int) { b[at] = v.toByte(); b[at + 1] = (v shr 8).toByte() }
    private fun putLe32(b: ByteArray, at: Int, v: Long) { for (k in 0..3) b[at + k] = (v shr (8 * k)).toByte() }
    private fun le16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
    private fun f32(b: ByteArray, at: Int): Float = java.lang.Float.intBitsToFloat(le32(b, at).toInt())
    private fun le32(b: ByteArray, at: Int): Long = (0..3).fold(0L) { a, k -> a or ((b[at + k].toLong() and 0xFF) shl (8 * k)) }

    // ---------- construire comenzi ----------
    fun buildW4(cmd: Int, payload: ByteArray, seq: Int): ByteArray {
        val inner = byteArrayOf(TYPE_COMMAND.toByte(), seq.toByte(), cmd.toByte()) + payload
        val length = inner.size + 4
        val f = ByteArray(length + 4)
        f[0] = 0xAA.toByte()
        putLe16(f, 1, length)
        f[3] = crc8(f, 1, 3).toByte()
        inner.copyInto(f, 4)
        putLe32(f, length, crc32(f, 4, length))
        return f
    }

    fun buildW5(cmd: Int, payload: ByteArray, seq: Int): ByteArray {
        var body = byteArrayOf(TYPE_COMMAND.toByte(), seq.toByte(), cmd.toByte()) + payload
        if (body.size % 4 != 0) body += ByteArray(4 - body.size % 4)
        val f = ByteArray(body.size + 12)
        f[0] = 0xAA.toByte(); f[1] = 1
        putLe16(f, 2, body.size + 4)
        f[4] = 0; f[5] = 1
        putLe16(f, 6, crc16Modbus(f, 0, 6))
        body.copyInto(f, 8)
        putLe32(f, 8 + body.size, crc32(f, 8, 8 + body.size))
        return f
    }

    fun build(family: Family, cmd: Int, payload: ByteArray, seq: Int) =
        if (family == Family.WHOOP5) buildW5(cmd, payload, seq) else buildW4(cmd, payload, seq)

    // ---------- reasamblare și decodare ----------
    sealed class Parsed {
        data class Realtime(val bpm: Int, val rrMs: List<Int>) : Parsed()
        data class Battery(val percent: Int) : Parsed()
        /** Brățara anunță că a început ([on]) sau a terminat de vibrat. */
        data class Buzzed(val on: Boolean) : Parsed()
        /** Înregistrare din memoria brățării (o secundă). hr = 0 dacă formatul nu e cunoscut. */
        class History(val version: Int, val unix: Long, val hr: Int, val rr: List<Int>, val tempRaw: Int?,
            val grav: FloatArray? = null, val contact: Int? = null, val light: Int? = null,
            /** înregistrarea întreagă, pentru căutat câmpurile încă necunoscute */
            val raw: ByteArray? = null) : Parsed()
        class Meta(val kind: Int, val ack: ByteArray?) : Parsed()
    }

    /** Reasamblează cadrele fragmentate în notificări BLE. */
    class Reassembler(private val family: Family) {
        private var buf = ByteArray(0)

        fun feed(chunk: ByteArray): List<ByteArray> {
            buf += chunk
            val out = ArrayList<ByteArray>()
            while (true) {
                val sof = buf.indexOfFirst { it == 0xAA.toByte() }
                if (sof < 0) { buf = ByteArray(0); break }
                if (sof > 0) buf = buf.copyOfRange(sof, buf.size)
                val total: Int
                if (family == Family.WHOOP5) {
                    if (buf.size < 8) break
                    if (buf[1].toInt() != 1 || crc16Modbus(buf, 0, 6) != le16(buf, 6)) { buf = buf.copyOfRange(1, buf.size); continue }
                    total = le16(buf, 2) + 8
                } else {
                    if (buf.size < 4) break
                    if (crc8(buf, 1, 3) != (buf[3].toInt() and 0xFF)) { buf = buf.copyOfRange(1, buf.size); continue }
                    total = le16(buf, 1) + 4
                }
                if (total > 4096 || total < 11) { buf = buf.copyOfRange(1, buf.size); continue }
                if (buf.size < total) break
                out.add(buf.copyOfRange(0, total))
                buf = buf.copyOfRange(total, buf.size)
            }
            if (buf.size > 8192) buf = ByteArray(0)
            return out
        }
    }

    fun parse(family: Family, f: ByteArray): Parsed? {
        return if (family == Family.WHOOP5) parseW5(f) else parseW4(f)
    }

    private fun parseW4(f: ByteArray): Parsed? {
        val length = le16(f, 1)
        if (f.size < length + 4 || length < 7) return null
        if (crc32(f, 4, length) != le32(f, length)) return null
        when (f[4].toInt() and 0xFF) {
            TYPE_REALTIME -> {
                if (length < 14) return null
                val bpm = f[12].toInt() and 0xFF
                val n = f[13].toInt() and 0xFF
                val rr = ArrayList<Int>()
                for (i in 0 until n) {
                    val at = 14 + 2 * i
                    if (at + 2 > length) break
                    val v = le16(f, at); if (v > 0) rr.add(v)
                }
                return Parsed.Realtime(bpm, rr)
            }
            TYPE_RESPONSE -> {
                val cmd = f[6].toInt() and 0xFF
                if (cmd == CMD_GET_BATTERY && length >= 11 && (f[8].toInt() and 0xFF) == 1)
                    return Parsed.Battery((le16(f, 9) / 10).coerceIn(0, 100))
            }
            TYPE_HISTORY -> {
                val version = f[5].toInt() and 0xFF
                val unix = if (length >= 15) le32(f, 11) else 0L
                // v12 / v24: puls la 21, număr RR la 22, RR (ms) de la 23, temperatura pielii (ADC brut) la 72
                if ((version == 24 || version == 12) && length >= 84) {
                    val n = (f[22].toInt() and 0xFF).coerceAtMost(4)
                    val rr = ArrayList<Int>()
                    for (i in 0 until n) { val v = le16(f, 23 + 2 * i); if (v > 0) rr.add(v) }
                    // vector de gravitație (f32 la 40/44/48), contact cu pielea (55), lumină ambientală brută (74).
                    // 68 și 70 NU sunt lumina roșie și infraroșie: pe date reale 70 = 68 + 100 în fiecare secundă
                    val g = floatArrayOf(f32(f, 40), f32(f, 44), f32(f, 48))
                    val gOk = g.all { !it.isNaN() && kotlin.math.abs(it) < 8f }
                    return Parsed.History(version, unix, f[21].toInt() and 0xFF, rr, le16(f, 72),
                        if (gOk) g else null, f[55].toInt() and 0xFF, le16(f, 74), f.copyOf(length))
                }
                return Parsed.History(version, unix, 0, emptyList(), null)
            }
            TYPE_EVENT -> when (f[6].toInt() and 0xFF) { EVENT_HAPTICS_FIRED -> return Parsed.Buzzed(true); EVENT_HAPTICS_TERMINATED -> return Parsed.Buzzed(false) }
            TYPE_META -> {
                val kind = f[6].toInt() and 0xFF
                val ack = if (kind == META_END && length >= 25) f.copyOfRange(17, 25) else null
                return Parsed.Meta(kind, ack)
            }
        }
        return null
    }

    private fun parseW5(f: ByteArray): Parsed? {
        val declared = le16(f, 2)
        val end = declared + 8
        if (f.size < end || declared < 8) return null
        if (crc32(f, 8, end - 4) != le32(f, end - 4)) return null
        val limit = end - 4
        when (f[8].toInt() and 0xFF) {
            TYPE_REALTIME -> {
                if (limit < 18) return null
                val bpm = f[16].toInt() and 0xFF
                val n = f[17].toInt() and 0xFF
                val rr = ArrayList<Int>()
                for (i in 0 until n) {
                    val at = 18 + 2 * i
                    if (at + 2 > limit) break
                    val ticks = le16(f, at)
                    if (ticks > 0) rr.add(((ticks * 1000L + 512) / 1024).toInt())
                }
                return Parsed.Realtime(bpm, rr)
            }
            TYPE_RESPONSE -> {
                val cmd = f[10].toInt() and 0xFF
                if (cmd == CMD_GET_BATTERY && limit >= 17 && (f[12].toInt() and 0xFF) == 1)
                    return Parsed.Battery(le32(f, 13).toInt().coerceIn(0, 100))
            }
        }
        return null
    }
}
