package ro.vigor.app.data

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("vigor", Context.MODE_PRIVATE)

    /** Numele din salutul de pe pagina Azi */
    var userName: String
        get() = sp.getString("userName", "Valentin") ?: ""
        set(v) = sp.edit().putString("userName", v).apply()

    /** Învățat din butonul „M-am trezit”: cu cât îți crește pulsul la trezire față de repausul nopții (bpm), -1 = încă nimic */
    var wakeRise: Float
        get() = sp.getFloat("wakeRise", -1f)
        set(v) = sp.edit().putFloat("wakeRise", v).apply()
    /** Oxigenul din jurnalul brut a fost adus în baza de date (o singură dată, la trecerea pe 3.31). */
    var spo2FromRaw: Boolean
        get() = sp.getBoolean("spo2FromRaw", false)
        set(v) = sp.edit().putBoolean("spo2FromRaw", v).apply()
    var wakeSamples: Int
        get() = sp.getInt("wakeSamples", 0)
        set(v) = sp.edit().putInt("wakeSamples", v).apply()
    /** ora obișnuită de trezire, în minute de la miezul nopții (medie învățată), -1 = necunoscut */
    var wakeMinute: Int
        get() = sp.getInt("wakeMinute", -1)
        set(v) = sp.edit().putInt("wakeMinute", v).apply()

    /** ultima oră de trezire aleasă de mână (ca graficul să n-o înlocuiască cu sugestia) */
    var lastOnsetPicked: Long
        get() = sp.getLong("lastOnsetPicked", 0L)
        set(v) = sp.edit().putLong("lastOnsetPicked", v).apply()
    var lastWakePicked: Long
        get() = sp.getLong("lastWakePicked", 0L)
        set(v) = sp.edit().putLong("lastWakePicked", v).apply()

    /** Nopțile ale căror ore le-a pus omul (id-urile sesiunilor): calculul automat nu le mai atinge. */
    var handNights: Set<Long>
        get() = (sp.getString("handNights", "") ?: "").split(",").mapNotNull { it.toLongOrNull() }.toSet()
        set(v) = sp.edit().putString("handNights", v.sorted().takeLast(60).joinToString(",")).apply()
    /** Noaptea calculată la trasul în jos: se mai corectează singură dacă brățara trimite date noi sau dacă adormi la loc. */
    var followNight: Long
        get() = sp.getLong("followNight", 0L)
        set(v) = sp.edit().putLong("followNight", v).apply()

    var age: Int
        get() = sp.getInt("age", 30)
        set(v) = sp.edit().putInt("age", v).apply()

    /** 0 = calculat automat din vârstă */
    var maxHrOverride: Int
        get() = sp.getInt("maxHr", 0)
        set(v) = sp.edit().putInt("maxHr", v).apply()

    var sleepNeedMin: Int
        get() = sp.getInt("sleepNeed", 480)
        set(v) = sp.edit().putInt("sleepNeed", v).apply()

    var lastDeviceAddress: String?
        get() = sp.getString("dev", null)
        set(v) = sp.edit().putString("dev", v).apply()

    var lastDeviceName: String?
        get() = sp.getString("devName", null)
        set(v) = sp.edit().putString("devName", v).apply()

    var lastSync: Long
        get() = sp.getLong("lastSync", 0L)
        set(v) = sp.edit().putLong("lastSync", v).apply()

    /** brățara vibrează la notificările telefonului (vezi StrapNotify) */
    var notifyBuzz: Boolean
        get() = sp.getBoolean("notifyBuzz", false)
        set(v) = sp.edit().putBoolean("notifyBuzz", v).apply()

    /** modelul de vibrație din brățară și de câte ori se repetă după prima */
    var buzzPattern: Pair<Int, Int>
        get() = (sp.getString("buzzPattern", null) ?: "2/0").split("/").let { it[0].toInt() to it[1].toInt() }
        set(v) = sp.edit().putString("buzzPattern", "${v.first}/${v.second}").apply()

    // ---- alarmă blândă ----
    var alarmOn: Boolean
        get() = sp.getBoolean("alarmOn", false)
        set(v) = sp.edit().putBoolean("alarmOn", v).apply()
    /** minutul din zi (ex. 7:00 = 420) */
    var alarmMin: Int
        get() = sp.getInt("alarmMin", 420)
        set(v) = sp.edit().putInt("alarmMin", v).apply()
    /** fereastra de trezire blândă înainte de oră, în minute */
    var alarmWindow: Int
        get() = sp.getInt("alarmWin", 30)
        set(v) = sp.edit().putInt("alarmWin", v).apply()
    /** zilele: bit 0 = luni … bit 6 = duminică */
    var alarmDays: Int
        get() = sp.getInt("alarmDays", 0b0011111)
        set(v) = sp.edit().putInt("alarmDays", v).apply()
    var alarmArmedFor: Long
        get() = sp.getLong("alarmArmed", 0L)
        set(v) = sp.edit().putLong("alarmArmed", v).apply()
    var alarmFiredFor: Long
        get() = sp.getLong("alarmFired", 0L)
        set(v) = sp.edit().putLong("alarmFired", v).apply()

    /** cheia releului (Cloudflare) prin care Claude citește datele de azi; goală = legătură oprită */
    var relayKey: String
        get() = sp.getString("relayKey", "") ?: ""
        set(v) = sp.edit().putString("relayKey", v).apply()
    /** adresa și cheia sarcinii din claude.ai pe care o pornește verificarea de dimineață; goale = oprit (vezi ClaudeAlert) */
    var alertUrl: String
        get() = sp.getString("alertUrl", "") ?: ""
        set(v) = sp.edit().putString("alertUrl", v).apply()
    var alertKey: String
        get() = sp.getString("alertKey", "") ?: ""
        set(v) = sp.edit().putString("alertKey", v).apply()
    /** ziua (începutul ei) pentru care verificarea nopții e gata */
    var nightChecked: Long
        get() = sp.getLong("nightChecked", 0L)
        set(v) = sp.edit().putLong("nightChecked", v).apply()
    /** codul de 6 cifre cerut de aplicația Vigor de pe calculator */
    var pcCode: String
        get() = sp.getString("pcCode", "") ?: ""
        set(v) = sp.edit().putString("pcCode", v).apply()
    /** am repornit o dată brățara ca să preia ceasul (vezi HeartRateManager.startOffload) */
    var strapClockReboot: Boolean
        get() = sp.getBoolean("strapReboot", false)
        set(v) = sp.edit().putBoolean("strapReboot", v).apply()
    var pcSyncOn: Boolean
        get() = sp.getBoolean("pcSync", true)
        set(v) = sp.edit().putBoolean("pcSync", v).apply()

    val maxHr: Int get() = if (maxHrOverride > 0) maxHrOverride else (208 - 0.7 * age).toInt()

    /** HRV-ul de zi „liniștit” (percentila 75 a ferestrelor de 3 min), câte o valoare pe zi, ultimele 30 de zile. */
    fun saveDayCalmHrv(day: Long, v: Double) = saveDaily("dayCalmHrv", day, v, "%.1f")
    fun dayCalmHrv(): Map<Long, Double> = daily("dayCalmHrv")
    /** Referința pentru stres: mediana zilelor din ultimele 14 (inclusiv azi). */
    fun dayCalmHrvRef(today: Long): Double? = dailyRef("dayCalmHrv", today)

    /** Pulsul de zi „liniștit” ca % din rezerva de puls (percentila 25 a ferestrelor de 3 min în care stai pe loc). */
    fun saveDayCalmHrr(day: Long, v: Double) = saveDaily("dayCalmHrr", day, v, "%.3f")
    fun dayCalmHrr(): Map<Long, Double> = daily("dayCalmHrr")
    fun dayCalmHrrRef(today: Long): Double? = dailyRef("dayCalmHrr", today, 1)

    private fun saveDaily(key: String, day: Long, v: Double, fmt: String) {
        val m = daily(key).toMutableMap(); m[day] = v
        val keep = m.keys.sortedDescending().take(30).toSet()
        sp.edit().putString(key, m.filterKeys { it in keep }.entries.joinToString(";") { "${it.key}:${fmt.format(java.util.Locale.US, it.value)}" }).apply()
    }

    private fun daily(key: String): Map<Long, Double> = (sp.getString(key, "") ?: "").split(";").mapNotNull {
        val p = it.split(":"); if (p.size == 2) p[0].toLongOrNull()?.let { k -> p[1].toDoubleOrNull()?.let { v -> k to v } } else null
    }.toMap()

    private fun dailyRef(key: String, today: Long, minDays: Int = 3): Double? {
        val v = daily(key).filterKeys { it <= today && it > today - 14 * 86_400_000L }.values.sorted()
        return if (v.size < minDays) null else v[v.size / 2]
    }
}
