package ro.vigor.app.data

import android.content.Context
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/**
 * Rezultate gata calculate, ținute pe disc ca pornirea să nu refacă totul din pulsul brut. Pot fi șterse oricând:
 * se recalculează din baza de date. Un fișier scris de altă versiune a aplicației nu se citește (calculele se pot schimba).
 */
class DiskCache(private val context: Context) {
    private val stamp: String by lazy {
        val p = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION") "${p.versionCode}:${p.lastUpdateTime}"
    }

    private fun file(name: String) = File(context.filesDir, name)

    @Synchronized
    fun read(name: String): Any? {
        val f = file(name)
        if (!f.exists()) return null
        return try {
            ObjectInputStream(f.inputStream().buffered()).use { if (it.readUTF() == stamp) it.readObject() else null }
        } catch (e: Exception) { e.printStackTrace(); f.delete(); null }
    }

    /** Scrie întâi alături și abia apoi înlocuiește, ca o închidere bruscă să nu lase un fișier pe jumătate. */
    @Synchronized
    fun write(name: String, value: Serializable) {
        val tmp = file("$name.tmp")
        try {
            ObjectOutputStream(tmp.outputStream().buffered()).use { it.writeUTF(stamp); it.writeObject(value) }
            if (!tmp.renameTo(file(name))) tmp.delete()
        } catch (e: Exception) { e.printStackTrace(); tmp.delete() }
    }

    @Synchronized
    fun delete(name: String) { file(name).delete() }
}

/** Pulsul de treaz al unei zile încheiate, rezumat; din [load] efortul iese exact, oricare ar fi pulsul în repaus de azi. */
data class DayStats(
    val dayStart: Long,
    /** Secundele care intră în efort, pe fiecare valoare a pulsului (vezi Metrics.loadSeconds). */
    val load: Map<Int, Double>,
    val avgHr: Int?, val maxHr: Int?, val wornMin: Int,
) : Serializable

/** Minutele active ale unei zile încheiate, cu pragurile pentru care au fost socotite. */
data class ActiveDay(val rest: Int, val maxHr: Int, val minutes: Int?) : Serializable

/** Ce se păstrează între porniri despre nopțile și zilele încheiate. */
data class SavedCalc(
    val sleeps: Map<Long, SleepResult>,
    val temps: Map<Long, Double>,
    /** respirația pe noapte; NaN = s-a încercat și nu a ieșit nimic */
    val resps: Map<Long, Double>,
    val days: Map<Long, DayStats>,
    val active: Map<Long, ActiveDay>,
) : Serializable
