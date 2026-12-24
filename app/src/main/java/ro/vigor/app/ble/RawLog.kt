package ro.vigor.app.ble

import android.content.Context
import java.io.File

/** Câteva înregistrări întregi din memoria brățării (hex), doar pe telefon; pleacă numai în exportul „Trimite datele de azi”. */
object RawLog {
    private const val MAX = 1_500_000L
    private fun file(c: Context) = File(c.filesDir, "brut.csv")

    fun add(c: Context, lines: List<String>) {
        if (lines.isEmpty()) return
        val f = file(c)
        if (f.length() > MAX) f.delete()
        f.appendText(lines.joinToString("\n", postfix = "\n"))
    }
    fun read(c: Context): String = file(c).let { if (it.exists()) it.readText() else "" }
}
