package ro.vigor.app.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * O notă din jurnalul de stare: ce ai spus (dictat sau scris), când, cum te simțeai (1–5, opțional), subiectele
 * găsite automat în text și o fotografie a corpului din ORELE dinainte (nu doar pulsul din clipa aceea, care poate
 * fi crescut de mișcare). Pulsul, RR-ul și mișcarea brute rămân oricum în baza de date, deci notele se pot
 * corela oricând și cu alte ferestre. Ce urmează după notă (noaptea următoare, recuperarea de a doua zi) se
 * calculează la analiză, când e cunoscut.
 */
data class JournalNote(
    val id: Long,
    /** momentul la care se referă nota (poate fi „acum 2 h”) */
    val ts: Long,
    /** când a fost salvată */
    val created: Long,
    val text: String,
    val source: String,
    /** 1 = foarte rău … 5 = foarte bine, null = neales */
    val feel: Int?,
    val tags: List<String>,
    val snap: Map<String, Double?>,
)

/** O potrivire găsită între un subiect din note și cifrele tale. */
data class JournalPattern(val tag: String, val notes: Int, val days: Int, val lines: List<String>)

object Journal {
    /** Fotografia corpului salvată cu fiecare notă. Toate sunt ferestre ÎNAINTE de momentul notei. */
    val SNAP = listOf(
        "hr_2min",      // pulsul mediu în ultimele 2 minute (doar orientativ: poate fi mișcare)
        "hr_30min",     // pulsul mediu în ultima jumătate de oră
        "hr_30min_low", // cel mai liniștit puls (medie pe 2 min) din ultima jumătate de oră
        "hr_2h",        // pulsul mediu în ultimele 2 ore
        "move_30min",   // minute din ultima jumătate de oră cu puls peste 40% din rezerva cardiacă (mișcare/efort)
        "rmssd_30min",  // HRV (RMSSD strict) în ultima jumătate de oră, gol dacă semnalul e zgomotos
        "stress_1h",    // stresul mediu 0–100 în ultima oră
        "stress_3h",    // stresul mediu în ultimele 3 ore
        "stress_day",   // stresul mediu de la trezire până la notă
        "energy",       // energia 0–100 la momentul notei
        "effort",       // efortul 1–13 adunat de dimineață până la notă
        "sleep_min",    // somnul din noaptea dinainte (minute)
        "sleep_score",  // scorul somnului din noaptea dinainte
        "hrv_night",    // HRV-ul nopții dinainte
        "rhr_night",    // pulsul în repaus al nopții dinainte
        "recovery",     // recuperarea zilei
    )

    data class Tag(val key: String, val label: String, val emoji: String, val words: List<String>)

    /**
     * Subiectele recunoscute în text (fără diacritice, litere mici). Cuvânt cu „*” = orice formă care începe așa;
     * fără „*” = exact cuvântul; cu spațiu = expresie. Un cuvânt precedat de „nu”/„fără” nu se socotește.
     */
    val TAGS = listOf(
        Tag("alcool", "Alcool", "🍷", listOf("vin", "vinul", "vinuri", "vinului", "bere", "berea", "beri", "berici*", "alcool*", "tarie", "tarii", "whisky", "vodca", "coniac", "palinc*", "tuica", "spritz", "cocktail*", "sampanie", "prosecco", "mahmur*", "aperitiv")),
        Tag("cafea", "Cafea", "☕", listOf("cafea", "cafeaua", "cafele", "cafeluta", "espresso", "cappuccino", "latte", "energizant*", "red bull", "redbull", "cofeina")),
        Tag("mancare", "Mâncare", "🍽", listOf("mancat", "mananc", "mancare*", "cina", "cinat", "pranz*", "pizza", "burger*", "shaorma", "gratar", "paste", "prajeli", "fast food", "balonat")),
        Tag("dulce", "Dulciuri", "🍫", listOf("dulce", "dulciuri", "ciocolat*", "prajitur*", "inghetat*", "tort", "zahar")),
        Tag("sport", "Sport", "🚴", listOf("antrenament*", "sala", "alerg*", "bicicl*", "ciclism", "tura", "inot", "inotat", "fotbal", "tenis", "sport", "flotari", "concurs", "fitness", "yoga")),
        Tag("plimbare", "Plimbare", "🚶", listOf("plimbare", "plimbat", "pe jos")),
        Tag("stres", "Stres", "😤", listOf("stres*", "nervos", "nervoasa", "nervi", "enervat*", "suparat*", "anxi*", "ingrijorat*", "tensionat", "tensiune", "panica", "cearta", "certat", "frica", "agitat", "presiune", "grija", "griji")),
        Tag("oboseala", "Oboseală", "🥱", listOf("obosit*", "oboseal*", "epuizat*", "somnoros", "fara energie", "moale", "sleit", "franta", "frant")),
        Tag("energie", "Energie", "⚡", listOf("energi*", "energic", "odihnit*", "in forma", "vioi", "proaspat")),
        Tag("bine", "Bine", "😊", listOf("bine", "fericit*", "bucuros", "bucuroasa", "relaxat*", "linistit*", "calm", "multumit*", "super", "excelent", "minunat", "senin")),
        Tag("rau", "Rău", "😞", listOf("rau", "trist*", "deprimat*", "prost", "nasol", "groaznic", "jale", "abatut")),
        Tag("durere", "Durere / boală", "🤕", listOf("durere", "dureri", "doare", "migren*", "racit", "raceala", "febra", "tuse", "gat", "grip*", "bolnav*", "greata")),
        Tag("somn", "Somn", "😴", listOf("dormit", "somn*", "insomni*", "trezit", "cosmar*", "atipit", "atipesc", "pui de somn")),
        Tag("munca", "Muncă", "💼", listOf("munca", "muncit", "serviciu", "birou", "sedinta", "client*", "deadline", "lucru", "lucrat", "proiect")),
        Tag("social", "Oameni", "👥", listOf("prieten*", "familie", "familia", "petrecere", "iesit", "nunta", "botez", "musafir*", "copii", "copiii")),
        Tag("fumat", "Fumat", "🚬", listOf("tigar*", "fumat", "vape")),
        Tag("medicament", "Medicamente", "💊", listOf("pastil*", "medicament*", "ibuprofen", "paracetamol", "nurofen", "supliment*", "magneziu", "melatonin*")),
    )
    fun tag(key: String) = TAGS.firstOrNull { it.key == key }

    private val NEG = setOf("nu", "fara", "n-am", "nam", "niciun", "nicio")
    /** subiecte care contează și negate („n-am dormit” tot despre somn e) */
    private val TOPIC_ONLY = setOf("somn", "munca", "social")

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(Locale("ro")), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace('ş', 's').replace('ţ', 't')

    /** Subiectele din text, în ordinea listei. */
    fun detectTags(text: String): List<String> {
        val words = normalize(text).split(Regex("[^a-z0-9-]+")).filter { it.isNotEmpty() }
        val found = LinkedHashSet<String>()
        for (t in TAGS) {
            loop@ for (w in t.words) {
                val parts = w.split(' ')
                val n = parts.size
                for (i in 0..words.size - n) {
                    var ok = true
                    for (k in 0 until n) {
                        val p = parts[k]; val x = words[i + k]
                        if (!(if (p.endsWith("*")) x.startsWith(p.dropLast(1)) else x == p)) { ok = false; break }
                    }
                    if (!ok) continue
                    // „nu am băut”, „fără cafea”: negat dacă unul din cele 3 cuvinte dinainte e o negație
                    val neg = (1..3).any { d -> i - d >= 0 && words[i - d] in NEG } && !w.startsWith("fara") && t.key !in TOPIC_ONLY
                    if (!neg) { found += t.key; break@loop }
                }
            }
        }
        return TAGS.map { it.key }.filter { it in found }
    }

    // ------------------------------------------------------------------ stocare
    private val cols get() = SNAP

    fun createTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS journal(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, created INTEGER NOT NULL, " +
            "text TEXT NOT NULL, source TEXT NOT NULL, feel INTEGER, tags TEXT NOT NULL, " + cols.joinToString(", ") { "$it REAL" } + ")")
        db.execSQL("CREATE INDEX IF NOT EXISTS journal_ts ON journal(ts)")
    }

    private fun values(n: JournalNote) = ContentValues().apply {
        put("ts", n.ts); put("created", n.created); put("text", n.text); put("source", n.source)
        if (n.feel == null) putNull("feel") else put("feel", n.feel)
        put("tags", n.tags.joinToString(","))
        for (c in cols) { val v = n.snap[c]; if (v == null || v.isNaN()) putNull(c) else put(c, v) }
    }

    fun insert(db: Db, n: JournalNote): Long = db.writableDatabase.insert("journal", null, values(n))
    fun update(db: Db, n: JournalNote) { db.writableDatabase.update("journal", values(n), "id=?", arrayOf(n.id.toString())) }
    fun delete(db: Db, id: Long) { db.writableDatabase.delete("journal", "id=?", arrayOf(id.toString())) }
    fun count(db: Db): Int = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM journal", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun between(db: Db, from: Long, to: Long): List<JournalNote> = query(db, "ts>=? AND ts<?", arrayOf(from.toString(), to.toString()))
    fun all(db: Db): List<JournalNote> = query(db, null, null)

    private fun query(db: Db, where: String?, args: Array<String>?): List<JournalNote> {
        val out = ArrayList<JournalNote>()
        db.readableDatabase.query("journal", null, where, args, null, null, "ts").use { c ->
            val ic = cols.map { c.getColumnIndexOrThrow(it) }
            while (c.moveToNext()) {
                val snap = HashMap<String, Double?>()
                cols.forEachIndexed { k, name -> snap[name] = if (c.isNull(ic[k])) null else c.getDouble(ic[k]) }
                val fi = c.getColumnIndexOrThrow("feel")
                out += JournalNote(
                    c.getLong(c.getColumnIndexOrThrow("id")), c.getLong(c.getColumnIndexOrThrow("ts")), c.getLong(c.getColumnIndexOrThrow("created")),
                    c.getString(c.getColumnIndexOrThrow("text")), c.getString(c.getColumnIndexOrThrow("source")),
                    if (c.isNull(fi)) null else c.getInt(fi),
                    c.getString(c.getColumnIndexOrThrow("tags")).split(',').filter { it.isNotEmpty() }, snap,
                )
            }
        }
        return out
    }

    // ------------------------------------------------------------------ fotografia corpului
    /** Cifrele din orele dinaintea momentului `ts`, din datele deja salvate (merge și pentru „acum 2 ore”). */
    fun snapshot(repo: Repository, ts: Long): Map<String, Double?> {
        val m = HashMap<String, Double?>()
        val db = repo.db
        val dayStart = Repository.startOfDay(ts)
        val d = repo.daySummary(dayStart)
        val rhr = d.hrv?.restingHr ?: repo.restHr()
        val maxHr = repo.prefs.maxHr
        val hr2h = db.hrBetween(ts - 2 * 3600_000L, ts)
        fun avgSince(ms: Long) = hr2h.filter { it.ts >= ts - ms }.takeIf { it.size >= 5 }?.map { it.bpm }?.average()
        m["hr_2min"] = avgSince(2 * 60_000L)
        m["hr_30min"] = avgSince(30 * 60_000L)
        m["hr_2h"] = hr2h.takeIf { it.size >= 20 }?.map { it.bpm }?.average()
        val last30 = hr2h.filter { it.ts >= ts - 30 * 60_000L }
        val per2 = last30.groupBy { it.ts / 120_000L }.values.filter { it.size >= 5 }.map { g -> g.map { it.bpm }.average() }
        m["hr_30min_low"] = per2.minOrNull()
        if (last30.isNotEmpty()) {
            val thr = rhr + 0.4 * (maxHr - rhr)
            m["move_30min"] = last30.groupBy { it.ts / 60_000L }.values.count { g -> g.map { it.bpm }.average() >= thr }.toDouble()
        }
        m["rmssd_30min"] = Metrics.rmssdStrict(db.rrBetween(ts - 30 * 60_000L, ts).map { it.ms })

        // stres și energie: calculele paginii „Azi” (doar pentru ziua de azi; pentru zile trecute rămân goale)
        val today = Repository.startOfDay(System.currentTimeMillis())
        if (dayStart == today) {
            val t = Insights.today(repo)
            fun stressSince(ms: Long) = t.stressWin.filter { it.first in (ts - ms) until ts }.takeIf { it.isNotEmpty() }?.map { it.second }?.average()
            m["stress_1h"] = stressSince(3600_000L)
            m["stress_3h"] = stressSince(3 * 3600_000L)
            m["stress_day"] = t.stressWin.filter { it.first < ts }.takeIf { it.isNotEmpty() }?.map { it.second }?.average()
            m["energy"] = (t.energySeries.lastOrNull { it.first <= ts }?.second ?: t.energyNow)?.toDouble()
            m["sleep_score"] = t.sleepScore?.toDouble()
        }
        val wake = d.sleep?.session?.end ?: dayStart
        m["effort"] = effort13(Metrics.strain(repo.awakeHr(maxOf(dayStart, wake), ts), rhr, maxHr))
        m["sleep_min"] = d.sleep?.durationMin?.toDouble()
        m["hrv_night"] = d.hrv?.rmssd
        m["rhr_night"] = d.hrv?.restingHr?.toDouble()
        m["recovery"] = d.recovery?.toDouble()
        return m
    }

    fun save(repo: Repository, ts: Long, text: String, source: String, feel: Int?, tags: List<String>? = null): JournalNote {
        val n = JournalNote(0, ts, System.currentTimeMillis(), text.trim(), source, feel, tags ?: detectTags(text), snapshot(repo, ts))
        return n.copy(id = insert(repo.db, n))
    }

    // ------------------------------------------------------------------ ce urmează după notă
    data class NextDay(val hrv: Double?, val rhr: Int?, val recovery: Int?, val sleepMin: Int?)

    /** Noaptea de după ziua notei (somnul care se termină a doua zi dimineață). Null dacă încă n-a venit. */
    fun nextDay(repo: Repository, noteTs: Long, cache: MutableMap<Long, NextDay?> = HashMap()): NextDay? {
        val next = Repository.startOfDay(noteTs) + Repository.DAY
        if (next > System.currentTimeMillis()) return null
        return cache.getOrPut(next) {
            val d = repo.daySummary(next)
            if (d.hrv == null && d.sleep == null) null else NextDay(d.hrv?.rmssd, d.hrv?.restingHr, d.recovery, d.sleep?.durationMin)
        }
    }

    // ------------------------------------------------------------------ tipare
    const val MIN_DAYS = 3

    /**
     * Pentru fiecare subiect apărut în cel puțin MIN_DAYS zile: cum arată noaptea următoare (HRV, puls repaus,
     * recuperare, somn) față de nopțile după zilele fără acel subiect, plus stresul și starea în momentul notelor.
     * Doar potriviri, nu cauze: cu cât sunt mai multe zile, cu atât sunt mai de încredere.
     */
    fun patterns(repo: Repository, notes: List<JournalNote>): Pair<List<JournalPattern>, List<String>> {
        val general = ArrayList<String>()
        if (notes.isEmpty()) return emptyList<JournalPattern>() to general
        val cache = HashMap<Long, NextDay?>()
        val byDay = notes.groupBy { Repository.startOfDay(it.ts) }
        // toate zilele de la prima notă încoace (max 1 an) cu noaptea următoare cunoscută = grupul de comparație
        val first = byDay.keys.min()
        val today = Repository.startOfDay(System.currentTimeMillis())
        val days = generateSequence(maxOf(first, today - 365 * Repository.DAY)) { it + Repository.DAY }.takeWhile { it < today }.toList()
        val next = days.associateWith { nextDay(repo, it, cache) }

        fun pct(a: Double, b: Double) = (a - b) / b * 100
        val out = ArrayList<JournalPattern>()
        for (t in TAGS) {
            val withNotes = notes.filter { t.key in it.tags }
            val tagDays = withNotes.map { Repository.startOfDay(it.ts) }.toSet()
            if (tagDays.size < MIN_DAYS) continue
            val lines = ArrayList<String>()
            val inN = tagDays.mapNotNull { next[it] }
            val outN = days.filter { it !in tagDays }.mapNotNull { next[it] }
            fun cmp(name: String, f: (NextDay) -> Double?, unit: String, relative: Boolean, goodUp: Boolean) {
                val a = inN.mapNotNull(f); val b = outN.mapNotNull(f)
                if (a.size < MIN_DAYS || b.size < MIN_DAYS) return
                val ma = a.average(); val mb = b.average()
                val diff = if (relative) pct(ma, mb) else ma - mb
                val small = if (relative) abs(diff) < 4 else abs(diff) < (if (unit == "bpm") 1.5 else 4.0)
                val word = when { small -> "la fel"; (diff > 0) == goodUp -> "mai bine"; else -> "mai rău" }
                val v = if (relative) "%+.0f%%".format(diff) else "%+.0f %s".format(diff, unit)
                lines += "$name în noaptea următoare: $v ($word, ${a.size} nopți)"
            }
            cmp("HRV", { it.hrv }, "", true, true)
            cmp("Puls repaus", { it.rhr?.toDouble() }, "bpm", false, false)
            cmp("Recuperare", { it.recovery?.toDouble() }, "pct", false, true)
            cmp("Somn", { it.sleepMin?.toDouble() }, "min", false, true)
            val stIn = withNotes.mapNotNull { it.snap["stress_1h"] }
            val stAll = notes.filter { t.key !in it.tags }.mapNotNull { it.snap["stress_1h"] }
            if (ro.vigor.app.ui.SHOW_STRESS && stIn.size >= 3 && stAll.size >= 3) lines += "Stresul în ora dinaintea notelor: %.0f față de %.0f la celelalte note".format(stIn.average(), stAll.average())
            val fIn = withNotes.mapNotNull { it.feel }
            if (fIn.size >= 3) lines += "Cum te-ai simțit: %.1f din 5".format(fIn.average())
            if (lines.isEmpty()) lines += "Încă nu am destule nopți măsurate după aceste zile."
            out += JournalPattern(t.key, withNotes.size, tagDays.size, lines)
        }

        // starea (1–5) față de noaptea dinainte
        val withFeel = notes.filter { it.feel != null }
        fun corr(xs: List<Double>, ys: List<Double>): Double? {
            if (xs.size < 10) return null
            val mx = xs.average(); val my = ys.average()
            val sxy = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) }
            val sx = sqrt(xs.sumOf { (it - mx) * (it - mx) }); val sy = sqrt(ys.sumOf { (it - my) * (it - my) })
            return if (sx == 0.0 || sy == 0.0) null else sxy / (sx * sy)
        }
        fun feelVs(key: String, name: String) {
            val pairs = withFeel.mapNotNull { n -> n.snap[key]?.let { it to n.feel!!.toDouble() } }
            val r = corr(pairs.map { it.first }, pairs.map { it.second }) ?: return
            val how = when { abs(r) < 0.15 -> "nu se vede o legătură"; abs(r) < 0.35 -> if (r > 0) "o legătură slabă: mai mult = te simți mai bine" else "o legătură slabă: mai mult = te simți mai rău"; else -> if (r > 0) "o legătură clară: mai mult = te simți mai bine" else "o legătură clară: mai mult = te simți mai rău" }
            general += "Starea ta și $name: $how (${pairs.size} note)"
        }
        feelVs("hrv_night", "HRV-ul nopții")
        feelVs("sleep_min", "cât ai dormit")
        if (ro.vigor.app.ui.SHOW_STRESS) feelVs("stress_3h", "stresul din ultimele 3 ore")
        feelVs("effort", "efortul de peste zi")
        return out.sortedByDescending { it.days } to general
    }

    // ------------------------------------------------------------------ export
    /** Arhivă .zip: jurnal.csv (note + fotografia corpului + noaptea următoare) și zile.csv (cifrele fiecărei zile). */
    fun export(repo: Repository, out: java.io.OutputStream, appVersion: String) {
        val notes = all(repo.db)
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        fun ts(x: Long) = iso.format(java.util.Date(x))
        fun num(v: Double?) = if (v == null || v.isNaN()) "" else if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.1f".format(Locale.US, v)
        fun csv(s: String) = "\"" + s.replace("\"", "\"\"").replace('\n', ' ') + "\""
        val cache = HashMap<Long, NextDay?>()
        val zip = java.util.zip.ZipOutputStream(out)
        fun entry(n: String, body: (StringBuilder) -> Unit) {
            val sb = StringBuilder(); body(sb)
            zip.putNextEntry(java.util.zip.ZipEntry(n)); zip.write(("\uFEFF" + sb).toByteArray()); zip.closeEntry()
        }
        entry("jurnal.csv") { sb ->
            sb.append("moment,salvat,sursa,stare_1_5,subiecte,text," + SNAP.joinToString(",") + ",hrv_noaptea_urm,rhr_noaptea_urm,recuperare_urm,somn_urm_min\n")
            for (n in notes) {
                val nx = nextDay(repo, n.ts, cache)
                sb.append(ts(n.ts)).append(',').append(ts(n.created)).append(',').append(n.source).append(',').append(n.feel ?: "").append(',')
                    .append(csv(n.tags.joinToString(" "))).append(',').append(csv(n.text)).append(',')
                    .append(SNAP.joinToString(",") { num(n.snap[it]) }).append(',')
                    .append(num(nx?.hrv)).append(',').append(nx?.rhr ?: "").append(',').append(nx?.recovery ?: "").append(',').append(nx?.sleepMin ?: "").append('\n')
            }
        }
        entry("zile.csv") { sb ->
            sb.append("zi,hrv_noapte,puls_repaus,recuperare,somn_min,efort_1_13,note\n")
            val first = notes.minOfOrNull { Repository.startOfDay(it.ts) }
            if (first != null) {
                val today = Repository.startOfDay(System.currentTimeMillis())
                val byDay = notes.groupingBy { Repository.startOfDay(it.ts) }.eachCount()
                var day = maxOf(first - 7 * Repository.DAY, today - 400 * Repository.DAY)
                val f = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                while (day <= today) {
                    val d = repo.daySummary(day)
                    sb.append(f.format(java.util.Date(day))).append(',').append(num(d.hrv?.rmssd)).append(',').append(d.hrv?.restingHr ?: "").append(',')
                        .append(d.recovery ?: "").append(',').append(d.sleep?.durationMin ?: "").append(',').append(num(effort13(d.strain))).append(',').append(byDay[day] ?: 0).append('\n')
                    day += Repository.DAY
                }
            }
        }
        entry("citeste.txt") { sb ->
            sb.append("Jurnalul de stare Vigor $appVersion, exportat ${ts(System.currentTimeMillis())}, ${notes.size} note.\n\n")
            sb.append("Coloanele din jurnal.csv (toate ferestrele sunt ÎNAINTE de moment):\n")
            sb.append("hr_2min, hr_30min, hr_2h = pulsul mediu; hr_30min_low = cel mai liniștit puls pe 2 min din ultima jumătate de oră;\n")
            sb.append("move_30min = minute cu puls peste 40% din rezervă (mișcare); rmssd_30min = HRV strict; stress_* = stres 0-100;\n")
            sb.append("energy = energie 0-100; effort = efort 1-13 de dimineață; sleep_*, hrv_night, rhr_night, recovery = noaptea dinainte.\n")
            sb.append("*_urm = noaptea de după ziua notei. stare_1_5 = cum te-ai simțit (ales de tine).\n")
        }
        zip.finish()
    }
}
