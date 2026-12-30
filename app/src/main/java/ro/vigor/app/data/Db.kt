package ro.vigor.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class HrSample(val ts: Long, val bpm: Int)
data class HrBucket(val ts: Long, val min: Int, val avg: Float, val max: Int)
data class RrSample(val ts: Long, val ms: Int)
/** O secundă din memoria brățării: gravitație (g), contact cu pielea, lumină brută. */
data class EnvSample(val ts: Long, val gx: Float, val gy: Float, val gz: Float, val contact: Int, val light: Int)
/** Un minut agregat: mișcare medie (g/s), secunde cu contact, lumină medie, număr de secunde. */
data class EnvMin(val minute: Long, val move: Double, val contact: Int, val light: Double, val n: Int)

enum class SessionType { SLEEP, MORNING, WORKOUT }

data class Session(val id: Long, val type: SessionType, val start: Long, val end: Long?) : java.io.Serializable

/** Stocare locală simplă în SQLite: puls, intervale RR și sesiuni (somn / măsurare dimineață / antrenament). */
class Db(context: Context) : SQLiteOpenHelper(context, "vigor.db", null, 8) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE hr(ts INTEGER NOT NULL, bpm INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX hr_ts ON hr(ts)")
        db.execSQL("CREATE TABLE rr(ts INTEGER NOT NULL, ms INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX rr_ts ON rr(ts)")
        db.execSQL("CREATE TABLE session(id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT NOT NULL, start INTEGER NOT NULL, end_ts INTEGER)")
        createTemp(db)
        createEnv(db)
        createImported(db)
        Journal.createTable(db)
        createSpo2(db)
        createAwake(db)
    }

    private val impCols = listOf("rhr", "hrv", "recovery", "strain", "temp", "resp", "onset", "wake", "asleep", "inbed", "light", "deep", "rem", "awake", "eff")

    private fun createImported(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS imported(day INTEGER PRIMARY KEY, " + impCols.joinToString(", ") { "$it REAL" } + ")")
    }

    /** Salvează zilele aduse din exportul Noop/WHOOP (înlocuiește zilele cu aceeași dată). */
    fun saveImported(days: List<ImportedDay>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("INSERT OR REPLACE INTO imported(day, " + impCols.joinToString(",") + ") VALUES(?" + ",?".repeat(impCols.size) + ")")
            for (d in days) {
                st.clearBindings()
                st.bindLong(1, d.day)
                val v = listOf<Number?>(d.rhr, d.hrv, d.recovery, d.strain, d.tempDev, d.resp, d.onset, d.wake, d.asleep, d.inBed, d.light, d.deep, d.rem, d.awake, d.eff)
                v.forEachIndexed { i, x -> if (x == null) st.bindNull(i + 2) else if (x is Long) st.bindLong(i + 2, x) else st.bindDouble(i + 2, x.toDouble()) }
                st.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun firstSessionStart(): Long? = readableDatabase.rawQuery("SELECT MIN(start) FROM session", null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun allImported(): Map<Long, ImportedDay> {
        val out = HashMap<Long, ImportedDay>()
        readableDatabase.rawQuery("SELECT day, " + impCols.joinToString(",") + " FROM imported", null).use { c ->
            while (c.moveToNext()) {
                fun d(i: Int) = if (c.isNull(i)) null else c.getDouble(i)
                fun n(i: Int) = d(i)?.toInt()
                fun l(i: Int) = if (c.isNull(i)) null else c.getLong(i)
                out[c.getLong(0)] = ImportedDay(c.getLong(0), n(1), d(2), n(3), d(4), d(5), d(6), l(7), l(8), n(9), n(10), n(11), n(12), n(13), n(14), n(15))
            }
        }
        return out
    }

    private fun createEnv(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS env(minute INTEGER PRIMARY KEY, move REAL NOT NULL, contact INTEGER NOT NULL, light REAL NOT NULL, n INTEGER NOT NULL)")
    }

    private fun createTemp(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS temp(ts INTEGER NOT NULL, raw INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS temp_ts ON temp(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createTemp(db)
        if (oldVersion < 3) createEnv(db)
        if (oldVersion < 4) createImported(db)
        if (oldVersion < 5) Journal.createTable(db)
        if (oldVersion < 7) createSpo2(db)
        if (oldVersion < 8) createAwake(db)
    }

    /** Pauzele de veghe spuse de om (ex. un drum la aeroport în toiul nopții). Ținute după oră, nu după sesiune: rămân bune și dacă noaptea se mută. */
    private fun createAwake(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS awake(start INTEGER PRIMARY KEY, end_ts INTEGER NOT NULL)")
    }

    fun awakeBetween(from: Long, to: Long): List<LongRange> {
        val out = ArrayList<LongRange>()
        readableDatabase.rawQuery("SELECT start,end_ts FROM awake WHERE start<? AND end_ts>? ORDER BY start", arrayOf(to.toString(), from.toString()))
            .use { c -> while (c.moveToNext()) out.add(c.getLong(0) until c.getLong(1)) }
        return out
    }

    /** Salvează orele unei nopți: capetele, pauzele de veghe din ea și nicio altă sesiune de somn peste ea. */
    fun saveNight(id: Long, start: Long, end: Long, awake: List<LongRange>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("session", "type=? AND id<>? AND start<? AND end_ts>?", arrayOf(SessionType.SLEEP.name, id.toString(), end.toString(), start.toString()))
            setSession(id, start, end)
            db.delete("awake", "start<? AND end_ts>?", arrayOf(end.toString(), start.toString()))
            for (w in awake) db.insert("awake", null, ContentValues().apply { put("start", w.first); put("end_ts", w.last + 1) })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Procentul de oxigen dat de brățară, doar în secundele în care măsoară. (Tabelul vechi „spo2” ținea alte valori, luate din greșeală drept lumină.) */
    private fun createSpo2(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS spo2pct(ts INTEGER PRIMARY KEY, pct INTEGER NOT NULL)")
    }

    fun importSpo2(samples: List<Spo2Sample>) {
        if (samples.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("INSERT OR REPLACE INTO spo2pct(ts,pct) VALUES(?,?)")
            for (s in samples) { st.bindLong(1, s.ts); st.bindLong(2, s.pct.toLong()); st.executeInsert() }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun spo2Between(from: Long, to: Long): List<Spo2Sample> {
        val out = ArrayList<Spo2Sample>()
        readableDatabase.rawQuery("SELECT ts,pct FROM spo2pct WHERE ts>=? AND ts<? ORDER BY ts", arrayOf(from.toString(), to.toString()))
            .use { c -> while (c.moveToNext()) out.add(Spo2Sample(c.getLong(0), c.getInt(1))) }
        return out
    }

    /** Importă înregistrări descărcate din brățară; sare peste secundele deja înregistrate live. */
    fun importHistory(recs: List<Triple<Long, Int, List<Int>>>, temps: List<Pair<Long, Int>>): Int {
        if (recs.isEmpty() && temps.isEmpty()) return 0
        val from = minOf(recs.minOfOrNull { it.first } ?: Long.MAX_VALUE, temps.minOfOrNull { it.first } ?: Long.MAX_VALUE)
        val to = maxOf(recs.maxOfOrNull { it.first } ?: 0L, temps.maxOfOrNull { it.first } ?: 0L) + 1000
        val haveHr = HashSet<Long>()
        readableDatabase.rawQuery("SELECT ts FROM hr WHERE ts>=? AND ts<?", arrayOf((from - 1000).toString(), (to + 1000).toString()))
            .use { c -> while (c.moveToNext()) haveHr.add(c.getLong(0) / 1000) }
        val haveT = HashSet<Long>()
        readableDatabase.rawQuery("SELECT ts FROM temp WHERE ts>=? AND ts<?", arrayOf(from.toString(), to.toString()))
            .use { c -> while (c.moveToNext()) haveT.add(c.getLong(0) / 1000) }
        var n = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            val h = db.compileStatement("INSERT INTO hr(ts,bpm) VALUES(?,?)")
            val r = db.compileStatement("INSERT INTO rr(ts,ms) VALUES(?,?)")
            val t = db.compileStatement("INSERT INTO temp(ts,raw) VALUES(?,?)")
            for ((ts, bpm, rrs) in recs) {
                val sec = ts / 1000
                if (sec in haveHr || (sec - 1) in haveHr || (sec + 1) in haveHr) continue
                h.bindLong(1, ts); h.bindLong(2, bpm.toLong()); h.executeInsert(); n++
                for (x in rrs) { r.bindLong(1, ts); r.bindLong(2, x.toLong()); r.executeInsert() }
            }
            for ((ts, raw) in temps) {
                if ((ts / 1000) in haveT) continue
                t.bindLong(1, ts); t.bindLong(2, raw.toLong()); t.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return n
    }

    /** Agregă pe minute mișcarea (variația vectorului de gravitație de la o secundă la alta), contactul și lumina. */
    fun importEnv(samples: List<EnvSample>) {
        if (samples.isEmpty()) return
        val sorted = samples.sortedBy { it.ts }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("INSERT OR REPLACE INTO env(minute,move,contact,light,n) VALUES(?,?,?,?,?)")
            var i = 0
            while (i < sorted.size) {
                val minute = sorted[i].ts / 60_000 * 60_000
                var j = i
                var moveSum = 0.0; var moveN = 0; var contact = 0; var light = 0.0
                while (j < sorted.size && sorted[j].ts / 60_000 * 60_000 == minute) {
                    val a = sorted[j]
                    if (a.contact > 0) contact++
                    light += a.light
                    if (j > 0) {
                        val b = sorted[j - 1]
                        if (a.ts - b.ts in 1..3000) {
                            val dx = a.gx - b.gx; val dy = a.gy - b.gy; val dz = a.gz - b.gz
                            moveSum += Math.sqrt((dx * dx + dy * dy + dz * dz).toDouble()); moveN++
                        }
                    }
                    j++
                }
                val n = j - i
                st.bindLong(1, minute); st.bindDouble(2, if (moveN > 0) moveSum / moveN else 0.0)
                st.bindLong(3, contact.toLong()); st.bindDouble(4, light / n); st.bindLong(5, n.toLong())
                st.executeInsert()
                i = j
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun insertEnvMin(list: List<EnvMin>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("INSERT OR REPLACE INTO env(minute,move,contact,light,n) VALUES(?,?,?,?,?)")
            for (e in list) { st.bindLong(1, e.minute); st.bindDouble(2, e.move); st.bindLong(3, e.contact.toLong()); st.bindDouble(4, e.light); st.bindLong(5, e.n.toLong()); st.executeInsert() }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun envBetween(from: Long, to: Long): List<EnvMin> {
        val out = ArrayList<EnvMin>()
        readableDatabase.rawQuery("SELECT minute,move,contact,light,n FROM env WHERE minute>=? AND minute<? ORDER BY minute", arrayOf(from.toString(), to.toString()))
            .use { c -> while (c.moveToNext()) out.add(EnvMin(c.getLong(0), c.getDouble(1), c.getInt(2), c.getDouble(3), c.getInt(4))) }
        return out
    }

    fun tempBetween(from: Long, to: Long): List<Int> {
        val out = ArrayList<Int>()
        readableDatabase.rawQuery("SELECT raw FROM temp WHERE ts>=? AND ts<?", arrayOf(from.toString(), to.toString()))
            .use { c -> while (c.moveToNext()) out.add(c.getInt(0)) }
        return out
    }

    fun insertHr(ts: Long, bpm: Int, rrs: List<Int>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insert("hr", null, ContentValues().apply { put("ts", ts); put("bpm", bpm) })
            for (r in rrs) db.insert("rr", null, ContentValues().apply { put("ts", ts); put("ms", r) })
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun bulkInsert(hr: List<HrSample>, rr: List<RrSample>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val h = db.compileStatement("INSERT INTO hr(ts,bpm) VALUES(?,?)")
            for (s in hr) { h.bindLong(1, s.ts); h.bindLong(2, s.bpm.toLong()); h.executeInsert() }
            val r = db.compileStatement("INSERT INTO rr(ts,ms) VALUES(?,?)")
            for (s in rr) { r.bindLong(1, s.ts); r.bindLong(2, s.ms.toLong()); r.executeInsert() }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun hrBetween(from: Long, to: Long): List<HrSample> {
        val out = ArrayList<HrSample>()
        readableDatabase.rawQuery(
            "SELECT ts,bpm FROM hr WHERE ts>=? AND ts<? ORDER BY ts",
            arrayOf(from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(HrSample(c.getLong(0), c.getInt(1))) }
        return out
    }

    /** Puls grupat pe găleți de [bucket] ms: (început găleată, min, medie, max). */
    fun hrBuckets(from: Long, to: Long, bucket: Long): List<HrBucket> {
        val b = bucket.coerceAtLeast(1000L)
        val out = ArrayList<HrBucket>()
        readableDatabase.rawQuery(
            "SELECT (ts/$b)*$b AS k, MIN(bpm), AVG(bpm), MAX(bpm) FROM hr WHERE ts>=? AND ts<? AND bpm>0 GROUP BY k ORDER BY k",
            arrayOf(from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(HrBucket(c.getLong(0), c.getInt(1), c.getFloat(2), c.getInt(3))) }
        return out
    }

    /** Ultimul puls salvat, fără valori din viitor (ceas greșit). */
    fun lastHrTs(): Long? = readableDatabase.rawQuery("SELECT MAX(ts) FROM hr WHERE ts<=?", arrayOf(System.currentTimeMillis().toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun firstHrTs(): Long? = readableDatabase.rawQuery("SELECT MIN(ts) FROM hr", null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun rrBetween(from: Long, to: Long): List<RrSample> {
        val out = ArrayList<RrSample>()
        readableDatabase.rawQuery(
            "SELECT ts,ms FROM rr WHERE ts>=? AND ts<? ORDER BY ts",
            arrayOf(from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(RrSample(c.getLong(0), c.getInt(1))) }
        return out
    }

    fun startSession(type: SessionType, start: Long): Long =
        writableDatabase.insert("session", null, ContentValues().apply {
            put("type", type.name); put("start", start)
        })

    fun addSession(type: SessionType, start: Long, end: Long): Long =
        writableDatabase.insert("session", null, ContentValues().apply {
            put("type", type.name); put("start", start); put("end_ts", end)
        })

    fun endSession(id: Long, end: Long) {
        writableDatabase.update("session", ContentValues().apply { put("end_ts", end) }, "id=?", arrayOf(id.toString()))
    }

    fun setSession(id: Long, start: Long, end: Long) {
        writableDatabase.update("session", ContentValues().apply { put("start", start); put("end_ts", end) }, "id=?", arrayOf(id.toString()))
    }

    fun session(id: Long): Session? = sessions("id=?", arrayOf(id.toString())).firstOrNull()

    fun deleteSession(id: Long) {
        writableDatabase.delete("session", "id=?", arrayOf(id.toString()))
    }

    fun openSession(type: SessionType): Session? = sessions(
        "type=? AND end_ts IS NULL", arrayOf(type.name)
    ).lastOrNull()

    fun sessionsEndingBetween(type: SessionType, from: Long, to: Long): List<Session> = sessions(
        "type=? AND end_ts>=? AND end_ts<?", arrayOf(type.name, from.toString(), to.toString())
    )

    fun sessionsOverlapping(type: SessionType, from: Long, to: Long): List<Session> = sessions(
        "type=? AND start<? AND (end_ts IS NULL OR end_ts>?)", arrayOf(type.name, to.toString(), from.toString())
    )

    private fun sessions(where: String, args: Array<String>): List<Session> {
        val out = ArrayList<Session>()
        readableDatabase.rawQuery(
            "SELECT id,type,start,end_ts FROM session WHERE $where ORDER BY start", args
        ).use { c ->
            while (c.moveToNext()) out.add(
                Session(
                    c.getLong(0), SessionType.valueOf(c.getString(1)), c.getLong(2),
                    if (c.isNull(3)) null else c.getLong(3)
                )
            )
        }
        return out
    }

    fun clearAll() {
        val db = writableDatabase
        db.execSQL("DELETE FROM hr"); db.execSQL("DELETE FROM rr"); db.execSQL("DELETE FROM session"); db.execSQL("DELETE FROM temp"); db.execSQL("DELETE FROM env"); db.execSQL("DELETE FROM spo2pct"); db.execSQL("DELETE FROM imported"); db.execSQL("DELETE FROM awake")
    }
}
