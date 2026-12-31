package it.cignoverse.hub

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Registratore crash precoce (1.4.8, dopo il «Crasha» della 1.4.7):
 * installato in attachBaseContext, prima dei provider di avvio
 * (WorkManager incluso), così cattura anche i crash di inizializzazione.
 * Scrive CignoverseHub-crash.txt in Download, senza permessi speciali.
 */
class HubApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        try {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    val sw = StringWriter()
                    error.printStackTrace(PrintWriter(sw))
                    val text = "Cignoverse Hub crash\n" +
                        "thread=${thread.name}\n" +
                        "android=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL}\n\n$sw"
                    try { File(filesDir, "last-crash.txt").writeText(text) } catch (e: Throwable) { }
                    if (Build.VERSION.SDK_INT >= 29) {
                        val resolver = contentResolver
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, "CignoverseHub-crash.txt")
                            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        if (uri != null) resolver.openOutputStream(uri)?.use {
                            it.write(text.toByteArray())
                        }
                    }
                } catch (e: Throwable) { }
                previous?.uncaughtException(thread, error)
            }
        } catch (e: Throwable) { }
    }
}
