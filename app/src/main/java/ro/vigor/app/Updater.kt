package ro.vigor.app

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Verifică pe GitHub dacă există o versiune nouă și o instalează din aplicație. */
object Updater {
    const val MANIFEST_URL = "https://raw.githubusercontent.com/valentiniancu226/vigor/main/update.json"

    data class Info(val versionCode: Long, val versionName: String, val url: String, val notes: String)

    val available = Obs<Info?>(null)
    val status = Obs<String?>(null)

    fun currentVersion(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    fun currentName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    private fun get(url: String): HttpURLConnection {
        var u = url
        repeat(5) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("Cache-Control", "no-cache")
            val code = c.responseCode
            if (code in 300..399) { u = c.getHeaderField("Location") ?: return c; c.disconnect() } else return c
        }
        throw IllegalStateException("prea multe redirecționări")
    }

    /** Rulează pe un fir de fundal. */
    fun check(ctx: Context): Info? {
        val c = get("$MANIFEST_URL?t=${System.currentTimeMillis() / 60000}")
        if (c.responseCode != 200) throw IllegalStateException("server ${c.responseCode}")
        val j = JSONObject(c.inputStream.bufferedReader().readText())
        val info = Info(j.getLong("versionCode"), j.getString("versionName"), j.getString("url"), j.optString("notes", ""))
        val newer = if (info.versionCode > currentVersion(ctx)) info else null
        available.value = newer
        return newer
    }

    /** Descarcă și pornește instalarea (Android cere confirmarea utilizatorului). */
    fun downloadAndInstall(activity: Activity, info: Info) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(activity, "Permite instalarea din Vigor, apoi apasă din nou", Toast.LENGTH_LONG).show()
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            return
        }
        val app = VigorApp.instance
        status.value = "Se descarcă ${info.versionName}…"
        app.io.execute {
            try {
                val f = File(activity.cacheDir, "update.apk")
                val c = get(info.url)
                if (c.responseCode != 200) throw IllegalStateException("descărcare ${c.responseCode}")
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var lastPct = -1
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) { val p = (done * 100 / total).toInt(); if (p != lastPct && p % 5 == 0) { lastPct = p; status.value = "Se descarcă ${info.versionName}… $p%" } }
                        }
                    }
                }
                status.value = "Se instalează…"
                // închidem curat conexiunea cu brățara, ca să nu rămână „agățată” cât se înlocuiește aplicația
                android.os.Handler(android.os.Looper.getMainLooper()).post { app.hr.closeForUpdate() }
                Thread.sleep(1500)
                val installer = activity.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(activity.packageName)
                val id = installer.createSession(params)
                installer.openSession(id).use { s ->
                    s.openWrite("vigor.apk", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                    val pi = PendingIntent.getBroadcast(
                        activity, id, Intent(activity, InstallReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    )
                    s.commit(pi.intentSender)
                }
            } catch (e: Exception) {
                status.value = "Actualizarea a eșuat: ${e.message}"
                app.hr.resumeAfterUpdate()
            }
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.status.value = "Actualizat ✓"
            else -> {
                Updater.status.value = "Instalarea a fost anulată sau a eșuat: " +
                    (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "")
                VigorApp.instance.hr.resumeAfterUpdate()
            }
        }
    }
}

/** După o actualizare sau repornirea telefonului aplicația nu rulează; ne reconectăm singuri la brățară. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val hr = VigorApp.instance.hr
        hr.log(if (intent.action == Intent.ACTION_BOOT_COMPLETED) "telefon repornit, reiau legătura" else "aplicație actualizată, reiau legătura")
        hr.autoReconnect()
    }
}
