package ro.vigor.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Vremea pentru antetul paginii Azi, de la Open-Meteo (gratuit, fără cheie).
 * Locul = ultima locație știută a telefonului (permisiunea de locație există deja pentru Bluetooth).
 * Răspunsul se păstrează în SharedPreferences și se reîmprospătează cel mult o dată la 30 de minute.
 */
object Weather {
    data class Hour(val ts: Long, val temp: Int, val code: Int, val day: Boolean, val rain: Int)
    data class Day(val ts: Long, val max: Int, val min: Int, val code: Int, val rain: Int)
    data class Now(
        val temp: Int, val feels: Int, val code: Int, val day: Boolean,
        val max: Int, val min: Int, val rain: Int, val wind: Int,
        val sunrise: Long, val sunset: Long,
        val hours: List<Hour>, val days: List<Day>, val place: String, val fetched: Long,
    )

    private const val REFRESH_MS = 30 * 60_000L
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var busy = false

    /** Ultima vreme salvată (fără rețea), sau null. */
    fun cached(ctx: Context): Now? {
        val sp = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)
        val raw = sp.getString("json", null) ?: return null
        return try { parse(JSONObject(raw), sp.getString("place", "") ?: "", sp.getLong("ts", 0L)) } catch (_: Exception) { null }
    }

    /** Cere vremea nouă dacă cea salvată e mai veche de 30 min; [done] primește rezultatul pe firul principal. */
    fun refresh(ctx: Context, force: Boolean = false, done: (Now?) -> Unit) {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences("weather", Context.MODE_PRIVATE)
        if (!force && System.currentTimeMillis() - sp.getLong("ts", 0L) < REFRESH_MS) return
        if (busy) return
        busy = true
        Thread {
            val r = try { fetch(app) } catch (e: Exception) { e.printStackTrace(); null }
            busy = false
            if (r != null) main.post { done(r) }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun location(ctx: Context): Pair<Double, Double>? {
        val sp = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        var best: Location? = null
        if (lm != null) for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val l = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } ?: continue
            if (best == null || l.time > best.time) best = l
        }
        if (best != null) {
            sp.edit().putFloat("lat", best.latitude.toFloat()).putFloat("lon", best.longitude.toFloat()).apply()
            return best.latitude to best.longitude
        }
        if (sp.contains("lat")) return sp.getFloat("lat", 0f).toDouble() to sp.getFloat("lon", 0f).toDouble()
        // nicio locație știută: cerem una o singură dată (rețea, apoi GPS), așteptăm cel mult 15 s
        if (lm != null) for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (!(try { lm.isProviderEnabled(p) } catch (_: Exception) { false })) continue
            val latch = java.util.concurrent.CountDownLatch(1)
            var got: Location? = null
            val l = object : android.location.LocationListener {
                override fun onLocationChanged(loc: Location) { got = loc; latch.countDown() }
                @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            try {
                @Suppress("DEPRECATION") lm.requestSingleUpdate(p, l, Looper.getMainLooper())
                latch.await(15, java.util.concurrent.TimeUnit.SECONDS)
            } catch (_: Exception) {} finally { try { lm.removeUpdates(l) } catch (_: Exception) {} }
            got?.let {
                sp.edit().putFloat("lat", it.latitude.toFloat()).putFloat("lon", it.longitude.toFloat()).apply()
                return it.latitude to it.longitude
            }
        }
        return null
    }

    private fun placeName(ctx: Context, lat: Double, lon: Double): String = try {
        @Suppress("DEPRECATION")
        android.location.Geocoder(ctx, java.util.Locale("ro", "RO")).getFromLocation(lat, lon, 1)
            ?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea } ?: ""
    } catch (_: Exception) { "" }

    private fun fetch(ctx: Context): Now? {
        val (lat, lon) = location(ctx) ?: return null
        val url = "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f".format(java.util.Locale.US, lat, lon) +
            "&current=temperature_2m,apparent_temperature,weather_code,is_day,wind_speed_10m" +
            "&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset" +
            "&timezone=auto&timeformat=unixtime&forecast_days=6"
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        val body = try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
        val json = JSONObject(body)
        val sp = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)
        val place = placeName(ctx, lat, lon).ifEmpty { sp.getString("place", "") ?: "" }
        val now = System.currentTimeMillis()
        val r = parse(json, place, now)
        sp.edit().putString("json", body).putString("place", place).putLong("ts", now).apply()
        return r
    }

    fun parse(j: JSONObject, place: String, fetched: Long): Now {
        val cur = j.getJSONObject("current")
        val h = j.getJSONObject("hourly")
        val d = j.getJSONObject("daily")
        val now = System.currentTimeMillis()
        val ht = h.getJSONArray("time")
        val hours = ArrayList<Hour>()
        for (i in 0 until ht.length()) {
            val ts = ht.getLong(i) * 1000
            if (ts < now - 30 * 60_000L) continue
            hours += Hour(ts, Math.round(h.getJSONArray("temperature_2m").optDouble(i, 0.0)).toInt(),
                h.getJSONArray("weather_code").optInt(i, 0), h.getJSONArray("is_day").optInt(i, 1) == 1,
                h.getJSONArray("precipitation_probability").optInt(i, 0))
            if (hours.size >= 24) break
        }
        val dt = d.getJSONArray("time")
        val days = ArrayList<Day>()
        for (i in 0 until dt.length()) days += Day(dt.getLong(i) * 1000,
            Math.round(d.getJSONArray("temperature_2m_max").optDouble(i, 0.0)).toInt(),
            Math.round(d.getJSONArray("temperature_2m_min").optDouble(i, 0.0)).toInt(),
            d.getJSONArray("weather_code").optInt(i, 0), d.getJSONArray("precipitation_probability_max").optInt(i, 0))
        // ziua de azi = ultima zi care a început deja
        val todayIdx = (days.indexOfLast { it.ts <= now }).coerceAtLeast(0)
        val today = days.getOrNull(todayIdx)
        return Now(
            temp = Math.round(cur.optDouble("temperature_2m", 0.0)).toInt(),
            feels = Math.round(cur.optDouble("apparent_temperature", 0.0)).toInt(),
            code = cur.optInt("weather_code", 0), day = cur.optInt("is_day", 1) == 1,
            max = today?.max ?: 0, min = today?.min ?: 0, rain = today?.rain ?: 0,
            wind = Math.round(cur.optDouble("wind_speed_10m", 0.0)).toInt(),
            sunrise = d.getJSONArray("sunrise").optLong(todayIdx, 0) * 1000,
            sunset = d.getJSONArray("sunset").optLong(todayIdx, 0) * 1000,
            hours = hours, days = days.drop(todayIdx + 1).take(5), place = place, fetched = fetched,
        )
    }

    enum class Kind { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM }

    /** Codurile WMO de la Open-Meteo -> fel de vreme + text în română. */
    fun kind(code: Int): Kind = when (code) {
        0, 1 -> Kind.CLEAR
        2 -> Kind.PARTLY
        3 -> Kind.CLOUDY
        45, 48 -> Kind.FOG
        51, 53, 55, 56, 57 -> Kind.DRIZZLE
        61, 63, 65, 66, 67, 80, 81, 82 -> Kind.RAIN
        71, 73, 75, 77, 85, 86 -> Kind.SNOW
        95, 96, 99 -> Kind.STORM
        else -> Kind.CLOUDY
    }

    fun text(code: Int, day: Boolean = true): String = when (code) {
        0 -> if (day) "Senin" else "Cer senin"
        1 -> "Mai mult senin"
        2 -> "Parțial noros"
        3 -> "Înnorat"
        45, 48 -> "Ceață"
        51, 53, 55 -> "Burniță"
        56, 57 -> "Burniță înghețată"
        61, 80 -> "Ploaie slabă"
        63, 81 -> "Ploaie"
        65, 82 -> "Ploaie torențială"
        66, 67 -> "Ploaie înghețată"
        71, 85 -> "Ninsoare slabă"
        73 -> "Ninsoare"
        75, 86 -> "Ninsoare abundentă"
        77 -> "Fulguială"
        95 -> "Furtună"
        96, 99 -> "Furtună cu grindină"
        else -> "Înnorat"
    }
}
