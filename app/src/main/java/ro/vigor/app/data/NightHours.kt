package ro.vigor.app.data

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Orele unei nopți scrise ca text („22:34”, „8:00”, „2:30-4:00, 5:10-5:30”), puse pe zilele potrivite. */
data class NightHours(val start: Long, val end: Long, val awake: List<LongRange>) {
    companion object {
        /** [oldStart], [oldEnd]: noaptea cum e salvată acum; orele noi sunt cele mai apropiate de ele. Null dacă ceva nu se potrivește. */
        fun parse(oldStart: Long, oldEnd: Long, on: String, off: String, awake: String, zone: ZoneId = ZoneId.systemDefault()): NightHours? {
            fun near(ref: Long, s: String): Long? {
                val m = Regex("""(\d{1,2})[:.](\d{2})""").matchEntire(s.trim()) ?: return null
                val (h, mi) = m.destructured
                if (h.toInt() > 23 || mi.toInt() > 59) return null
                // ora neschimbată păstrează și secundele de dinainte
                val r = Instant.ofEpochMilli(ref).atZone(zone); val t = LocalTime.of(h.toInt(), mi.toInt())
                if (r.hour == t.hour && r.minute == t.minute) return ref
                return (-1L..1L).map { r.toLocalDate().plusDays(it).atTime(t).atZone(zone).toInstant().toEpochMilli() }.minByOrNull { kotlin.math.abs(it - ref) }
            }
            val a = near(oldStart, on) ?: return null
            val b = near(oldEnd, off) ?: return null
            if (b - a !in 30 * 60_000L..18 * 3600_000L) return null
            val mid = a + (b - a) / 2
            val out = ArrayList<LongRange>()
            for (p in awake.split(',', ';').filter { it.isNotBlank() }) {
                val e = p.split('-', '–').takeIf { it.size == 2 } ?: return null
                val x = near(mid, e[0]) ?: return null
                val y = near(mid, e[1]) ?: return null
                if (x < a || y > b || y <= x) return null
                out += x until y
            }
            out.sortBy { it.first }
            for (i in 1 until out.size) if (out[i].first <= out[i - 1].last) return null
            if (out.sumOf { it.last + 1 - it.first } >= b - a) return null
            return NightHours(a, b, out)
        }
    }
}
