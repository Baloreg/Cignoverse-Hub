package it.cignoverse.hub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.app.Notification
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object UpdateNotifier {
    fun notifyIfNew(ctx: Context, updates: List<Triple<String, String, Pair<String, Long>>>) {
        val prefs = ctx.getSharedPreferences("cignoverse", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("update_notifications", true)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val fresh = updates.filter { prefs.getLong("notified_${it.first}", 0L) < it.third.second }
        if (fresh.isEmpty()) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("updates", "Aggiornamenti app", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Avvisi quando esce una nuova versione delle app Cignoverse"
        })
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = fresh.joinToString { "${it.second} ${it.third.first}" }
        val notif = Notification.Builder(ctx, "updates")
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("Nuova versione disponibile")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText("$text è disponibile. Apri Cignoverse Hub per aggiornarla."))
            .setContentIntent(open).setAutoCancel(true).build()
        try { nm.notify(1001, notif) } catch (e: Exception) { return }
        prefs.edit().apply { fresh.forEach { putLong("notified_${it.first}", it.third.second) } }.apply()
    }
}

class UpdateCheckJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        thread {
            try {
                val prefs = getSharedPreferences("cignoverse", MODE_PRIVATE)
                if (prefs.getBoolean("auto_updates", true)) {
                    val conn = URL("https://www.cignoverse.it/apps.json?t=${System.currentTimeMillis()}")
                        .openConnection() as HttpURLConnection
                    conn.connectTimeout = 10000; conn.readTimeout = 15000; conn.useCaches = false
                    if (conn.responseCode in 200..299) {
                        val arr = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("apps")
                        val updates = mutableListOf<Triple<String, String, Pair<String, Long>>>()
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            if (o.optString("apkUrl").isEmpty()) continue
                            val code = o.optLong("versionCode"); if (code <= 0) continue
                            val installed = try {
                                val info = packageManager.getPackageInfo(o.optString("package"), 0)
                                if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
                                else @Suppress("DEPRECATION") info.versionCode.toLong()
                            } catch (e: Exception) { continue }
                            if (code > installed) updates.add(Triple(o.optString("id"), o.optString("name"), o.optString("versionName") to code))
                        }
                        prefs.edit().putLong("last_update_check", System.currentTimeMillis()).apply()
                        UpdateNotifier.notifyIfNew(this, updates)
                    }
                }
            } catch (e: Exception) { }
            jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters?) = true
}
