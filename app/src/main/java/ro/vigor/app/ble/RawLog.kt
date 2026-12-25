package ro.vigor.app.ble

import android.content.Context
import java.io.File

/** Sfârșitul fiecărei înregistrări din memoria brățării (hex), doar pe telefon; pleacă numai în exportul „Trimite datele de azi”. */
object RawLog {
    /** Cam trei nopți; la depășire se păstrează jumătatea mai nouă. */
    private const val MAX = 8_000_000L
    private fun file(c: Context) = File(c.filesDir, "brut.csv")

    fun add(c: Context, lines: List<String>) {
        if (lines.isEmpty()) return
        val f = file(c)
        if (f.length() > MAX) { val all = f.readLines(); f.writeText(all.drop(all.size / 2).joinToString("\n", postfix = "\n")) }
        f.appendText(lines.joinToString("\n", postfix = "\n"))
    }
    /** Procentele de oxigen din ce s-a strâns deja (3.26–3.30), ca nopțile acelea să se vadă și ele. */
    fun spo2(c: Context): List<ro.vigor.app.data.Spo2Sample> {
        val f = file(c); if (!f.exists()) return emptyList()
        return f.useLines { ls -> ls.mapNotNull { l ->
            val i = l.indexOf(','); if (i < 0) return@mapNotNull null
            val ts = l.substring(0, i).toLongOrNull() ?: return@mapNotNull null
            val tail = try { l.substring(i + 1).trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray() } catch (_: NumberFormatException) { return@mapNotNull null }
            ro.vigor.app.data.Spo2.fromTail(tail)?.let { ro.vigor.app.data.Spo2Sample(ts * 1000, it) }
        }.toList() }
    }
    fun read(c: Context): String = file(c).let { if (it.exists()) it.readText() else "" }
}
