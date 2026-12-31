package it.cignoverse.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object UpdateNotifier {
    const val CHANNEL_ID = "updates_v2"

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // Canale nuovo ad alta importanza: il vecchio "updates" era
        // IMPORTANCE_DEFAULT e, una volta creato, Android non ne lascia
        // alzare l'importanza dall'app. Con HIGH la notifica compare
        // davvero a schermo, non solo nella tendina.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Aggiornamenti app",
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avvisi quando esce una nuova versione delle app Cignoverse"
                enableVibration(true)
            })
    }

    fun canNotify(ctx: Context): Boolean {
        val prefs = ctx.getSharedPreferences("cignoverse", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("update_notifications", true)) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) return false
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        return nm.areNotificationsEnabled()
    }

    fun notifyIfNew(ctx: Context, updates: List<Triple<String, String, Pair<String, Long>>>) {
        if (!canNotify(ctx)) return
        val prefs = ctx.getSharedPreferences("cignoverse", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val fresh = updates.filter {
            prefs.getLong("notified_${it.first}", 0L) < it.third.second &&
                // «Salta» nel dialogo: niente insistenza per 24 ore.
                now - prefs.getLong("snooze_${it.first}_${it.third.second}", 0L) >=
                    24 * 60 * 60 * 1000L
        }
        if (fresh.isEmpty()) return
        ensureChannel(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val open = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // Una notifica per app, con id suo: non si sovrascrivono a vicenda.
        val done = mutableListOf<Triple<String, String, Pair<String, Long>>>()
        for (u in fresh) {
            val text = "${u.second} ${u.third.first} è disponibile. " +
                "Tocca per scaricarla e installarla, oppure salta."
            val notif = Notification.Builder(ctx, CHANNEL_ID)
                // Icona di sistema garantita: l'icona vettoriale dell'app
                // come small icon può non essere renderizzata da alcuni
                // telefoni e far sparire la notifica in silenzio.
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Nuovo aggiornamento trovato")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open).setAutoCancel(true).build()
            try {
                nm.notify(2000 + (u.first.hashCode() and 0x3FF), notif)
                done.add(u)
            } catch (e: Exception) { /* non segnata: riproverà */ }
        }
        if (done.isNotEmpty()) prefs.edit().apply {
            done.forEach { putLong("notified_${it.first}", it.third.second) }
        }.apply()
    }

    // Notifica di prova dalle Impostazioni: Luca verifica subito che
    // permesso e canale funzionano sul suo telefono.
    fun notifyTest(ctx: Context): Boolean {
        if (!canNotify(ctx)) return false
        ensureChannel(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        val open = PendingIntent.getActivity(ctx, 1,
            Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notif = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Notifiche Cignoverse attive")
            .setContentText("Così ti avviserò quando esce una nuova versione delle app.")
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open).setAutoCancel(true).build()
        return try { nm.notify(1999, notif); true } catch (e: Exception) { false }
    }
}

class UpdateCheckJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        thread {
            try {
                val prefs = getSharedPreferences("cignoverse", MODE_PRIVATE)
                // La notifica non dipende dall'interruttore download
                // automatico: ha il suo interruttore, controllato in
                // canNotify. Prima, con download automatico spento, il
                // controllo in background non partiva proprio.
                val conn = URL("https://www.cignoverse.it/apps.json?t=${System.currentTimeMillis()}")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 15000; conn.useCaches = false
                conn.setRequestProperty("Cache-Control", "no-cache")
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
                        if (code > installed) updates.add(
                            Triple(o.optString("id"), o.optString("name"),
                                o.optString("versionName") to code))
                    }
                    prefs.edit().putLong("last_update_check", System.currentTimeMillis()).apply()
                    UpdateNotifier.notifyIfNew(this, updates)
                }
            } catch (e: Exception) { }
            jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters?) = true
}
