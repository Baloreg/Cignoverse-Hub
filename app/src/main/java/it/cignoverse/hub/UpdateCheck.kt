package it.cignoverse.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

object UpdateNotifier {
    const val CHANNEL_ID = "updates_v2"

    fun ensureChannel(ctx: Context) {
      try {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Aggiornamenti app",
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avvisi quando esce una nuova versione delle app Cignoverse"
                enableVibration(true)
            })
      } catch (e: Throwable) { }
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

    private fun builder(ctx: Context): Notification.Builder {
        val open = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(ctx, CHANNEL_ID)
            // Icona dedicata: silhouette bianca del cigno Cignoverse,
            // monocromatica come vuole Android per la barra di stato,
            // tinta col colore accento oro. Non più l'icona generica
            // di sistema «download completato».
            .setSmallIcon(ctx.resources.getIdentifier(
                "ic_notification_cigno", "drawable", ctx.packageName)
                .takeIf { it != 0 } ?: android.R.drawable.stat_sys_download_done)
            .setColor(Color.parseColor("#C99700"))
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open).setAutoCancel(true)
    }

    fun notifyIfNew(ctx: Context, updates: List<Triple<String, String, Pair<String, Long>>>) {
        if (!canNotify(ctx)) return
        val prefs = ctx.getSharedPreferences("cignoverse", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val fresh = updates.filter {
            prefs.getLong("notified_${it.first}", 0L) < it.third.second &&
                now - prefs.getLong("snooze_${it.first}_${it.third.second}", 0L) >=
                    24 * 60 * 60 * 1000L
        }
        if (fresh.isEmpty()) return
        ensureChannel(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val done = mutableListOf<Triple<String, String, Pair<String, Long>>>()
        for (u in fresh) {
          try {
            val text = "${u.second} ${u.third.first} è disponibile. " +
                "Tocca per scaricarla e installarla, oppure salta."
            val notif = builder(ctx)
                .setContentTitle("Nuovo aggiornamento trovato")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .build()
            nm.notify(2000 + (u.first.hashCode() and 0x3FF), notif)
            done.add(u)
          } catch (e: Throwable) { /* icona/notifica guasta: mai crash */ }
        }
        if (done.isNotEmpty()) prefs.edit().apply {
            done.forEach { putLong("notified_${it.first}", it.third.second) }
        }.apply()
    }

    fun notifyTest(ctx: Context, background: Boolean = false): Boolean {
      return try {
        if (!canNotify(ctx)) return false
        ensureChannel(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        val notif = builder(ctx)
            .setContentTitle(if (background) "Controllo in background riuscito"
                             else "Notifiche Cignoverse attive")
            .setContentText(if (background)
                "L'Hub ha controllato gli aggiornamenti senza che tu aprissi l'app. Così ti avviserò quando esce una nuova versione."
                else "Così ti avviserò quando esce una nuova versione delle app.")
            .setStyle(Notification.BigTextStyle().bigText(if (background)
                "L'Hub ha controllato gli aggiornamenti senza che tu aprissi l'app. Così ti avviserò quando esce una nuova versione."
                else "Così ti avviserò quando esce una nuova versione delle app."))
            .build()
        nm.notify(1999, notif); true
      } catch (e: Throwable) { false }
    }
}

/**
 * Controllo aggiornamenti in background con WorkManager.
 *
 * Perché prima non controllava mai senza aprire l'app: il vecchio
 * JobScheduler periodico veniva RIPROGRAMMATO a ogni apertura
 * (scheduleUpdateJob in onCreate), e riprogrammare un job periodico
 * ne azzera la finestra: con aperture frequenti il controllo veniva
 * rimandato di continuo e la notifica usciva solo all'apertura.
 * In più Samsung rimanda i job periodici delle app poco usate.
 *
 * Ora: WorkManager, lavoro periodico unico con politica KEEP (le
 * aperture successive NON azzerano il timer), vincolo solo rete
 * connessa (niente ricarica/idle/batteria piena, che su Samsung
 * rimandano all'infinito), backoff in caso di errore, sopravvive a
 * chiusura app e riavvio (WorkManager si riprogramma da solo).
 */
object UpdateScheduler {
    private const val PERIODIC_NAME = "cignoverse-update-check"
    private const val TEST_NAME = "cignoverse-update-check-test"

    fun schedule(ctx: Context) {
        try {
            // Via il vecchio job JobScheduler (id 42): lo sostituisce
            // WorkManager, che sotto usa comunque JobScheduler ma con
            // riprogrammazione dopo riavvio e gestione Samsung migliore.
            ctx.getSystemService(android.app.job.JobScheduler::class.java)?.cancel(42)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodic = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
                    1, TimeUnit.HOURS, 15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, periodic)
        } catch (e: Throwable) { }
    }

    /** Prova vera: controllo tra circa un minuto, ad app chiusa. */
    fun scheduleBackgroundTest(ctx: Context) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val test = OneTimeWorkRequestBuilder<UpdateCheckWorker>()
                .setInitialDelay(1, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setInputData(Data.Builder().putBoolean("test", true).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                TEST_NAME, ExistingWorkPolicy.REPLACE, test)
        } catch (e: Throwable) { }
    }
}

class UpdateCheckWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val test = inputData.getBoolean("test", false)
        return try {
            val prefs = applicationContext.getSharedPreferences("cignoverse", Context.MODE_PRIVATE)
            val conn = URL("https://www.cignoverse.it/apps.json?t=${System.currentTimeMillis()}")
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 10000; conn.readTimeout = 15000; conn.useCaches = false
            conn.setRequestProperty("Cache-Control", "no-cache")
            conn.setRequestProperty("User-Agent", "CignoverseHub/1.4.11 (background)")
            if (conn.responseCode !in 200..299) return Result.retry()
            val arr = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("apps")
            val updates = mutableListOf<Triple<String, String, Pair<String, Long>>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("apkUrl").isEmpty()) continue
                val code = o.optLong("versionCode"); if (code <= 0) continue
                val installed = try {
                    val info = applicationContext.packageManager
                        .getPackageInfo(o.optString("package"), 0)
                    if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
                    else @Suppress("DEPRECATION") info.versionCode.toLong()
                } catch (e: Exception) { continue }
                if (code > installed) updates.add(
                    Triple(o.optString("id"), o.optString("name"),
                        o.optString("versionName") to code))
            }
            val now = System.currentTimeMillis()
            prefs.edit()
                .putLong("last_update_check", now)
                .putLong("last_background_check", now)
                .apply()
            UpdateNotifier.notifyIfNew(applicationContext, updates)
            if (test) UpdateNotifier.notifyTest(applicationContext, background = true)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
