package ro.vigor.app

import org.json.JSONObject
import ro.vigor.app.data.NightCheck
import java.net.HttpURLConnection
import java.net.URL

/**
 * Îl cheamă pe Claude când verificarea de dimineață găsește ceva: pornește o sarcină din claude.ai, prin adresa și cheia ei
 * (Setări > Avansat; cheia stă doar în telefon, depozitul e public, și poate porni numai sarcina aceea). Fără ele e oprit.
 * Pleacă doar felul problemei și data. Nicio cifră de sănătate.
 */
object ClaudeAlert {
    private val ADDRESS = Regex("https://api\\.anthropic\\.com/v1/claude_code/routines/[A-Za-z0-9_-]+/fire")
    fun valid(url: String, key: String) = ADDRESS.matches(url) && key.isNotBlank() && key.none { it.isWhitespace() }

    fun body(day: Long, problems: List<NightCheck.Problem>): String {
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(day))
        return JSONObject().put("text", "Vigor, noaptea $date: " + problems.joinToString("; ") { it.text }).toString()
    }

    /** Codul răspunsului; aruncă excepție fără internet. Se cheamă de pe un fir de fundal. */
    fun send(url: String, key: String, body: String): Int {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 15_000; c.readTimeout = 30_000; c.doOutput = true; c.instanceFollowRedirects = false
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("anthropic-beta", "experimental-cc-routine-2026-04-01")
            c.setRequestProperty("anthropic-version", "2023-06-01")
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            return c.responseCode
        } finally { c.disconnect() }
    }
}
