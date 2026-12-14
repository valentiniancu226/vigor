package ro.vigor.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class HrSample(val ts: Long, val bpm: Int)
data class RrSample(val ts: Long, val ms: Int)

enum class SessionType { SLEEP, MORNING, WORKOUT }

data class Session(val id: Long, val type: SessionType, val start: Long, val end: Long?)

/** Stocare locală simplă în SQLite: puls, intervale RR și sesiuni (somn / măsurare dimineață / antrenament). */
class Db(context: Context) : SQLiteOpenHelper(context, "vigor.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE hr(ts INTEGER NOT NULL, bpm INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX hr_ts ON hr(ts)")
        db.execSQL("CREATE TABLE rr(ts INTEGER NOT NULL, ms INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX rr_ts ON rr(ts)")
        db.execSQL("CREATE TABLE session(id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT NOT NULL, start INTEGER NOT NULL, end_ts INTEGER)")
        createTemp(db)
    }

    private fun createTemp(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS temp(ts INTEGER NOT NULL, raw INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS temp_ts ON temp(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createTemp(db)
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
        db.execSQL("DELETE FROM hr"); db.execSQL("DELETE FROM rr"); db.execSQL("DELETE FROM session"); db.execSQL("DELETE FROM temp")
    }
}
