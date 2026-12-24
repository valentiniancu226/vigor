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
    fun read(c: Context): String = file(c).let { if (it.exists()) it.readText() else "" }
}
