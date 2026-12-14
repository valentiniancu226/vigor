package ro.vigor.app.data

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("vigor", Context.MODE_PRIVATE)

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

    val maxHr: Int get() = if (maxHrOverride > 0) maxHrOverride else (208 - 0.7 * age).toInt()
}
