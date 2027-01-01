package it.cignoverse.hub

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * Sfondo animato vivo ma elegante, in loop continuo senza salti.
 *
 * Il segreto del loop perfetto: ogni movimento compie un numero INTERO
 * di cicli dentro la durata dell'animazione (24 secondi). Quando la
 * fase riparte da 0, ogni seno vale esattamente come a fine ciclo,
 * quindi non c'è nessun riavvio visibile: gli aloni derivano avanti
 * e indietro, le stelle scintillano e tornano uguali.
 *
 * Via di mezzo chiesta da Luca: più movimento della 1.4.10 (troppo
 * statica), senza fasce e anelli della 1.4.9 (troppo animata).
 * Deriva e pulsazione più ampie, ciclo di 24 secondi, stelle che
 * scintillano e oscillano piano: tutto con cicli interi, loop perfetto.
 *
 * Rispetta l'utente e il telefono: fermo se le animazioni di sistema
 * sono spente o se è attivo il risparmio batteria; in pausa quando
 * l'app non è in primo piano (start/stop da MainActivity).
 */
class AnimatedBackgroundView(ctx: Context, private val dark: Boolean) : View(ctx) {

    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var foreground = false
    private var receiverOn = false
    // Se il risparmio batteria si accende mentre l'Hub è aperto, lo
    // sfondo si ferma subito; quando si spegne, riprende dalla stessa
    // fase (niente salto, niente consumo inutile).
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (foreground) start() else stop()
        }
    }

    // cycles: cicli interi nel loop (1 o 2) — mai valori frazionari,
    // altrimenti a fine ciclo la posizione non coincide con l'inizio.
    private data class Orb(val cx: Float, val cy: Float, val r: Float,
                           val color: Int, val cycles: Int, val drift: Float,
                           val offset: Float)
    private data class Star(val x: Float, val y: Float, val r: Float, val tw: Float)

    private val orbs = if (dark) listOf(
        Orb(0.12f, 0.08f, 0.58f, Color.parseColor("#2F6FD6"), 1, 0.105f, 0.0f),
        Orb(0.92f, 0.30f, 0.52f, Color.parseColor("#6D55E8"), 1, 0.095f, 2.1f),
        Orb(0.50f, 0.98f, 0.48f, Color.parseColor("#B07E00"), 2, 0.080f, 4.2f),
        Orb(0.88f, 0.82f, 0.38f, Color.parseColor("#0E7C86"), 1, 0.088f, 1.3f),
        Orb(0.08f, 0.58f, 0.36f, Color.parseColor("#9B3D7A"), 2, 0.075f, 3.4f)
    ) else listOf(
        Orb(0.12f, 0.08f, 0.58f, Color.parseColor("#8FB6FA"), 1, 0.105f, 0.0f),
        Orb(0.92f, 0.30f, 0.52f, Color.parseColor("#B7A6FA"), 1, 0.095f, 2.1f),
        Orb(0.50f, 0.98f, 0.48f, Color.parseColor("#FFD873"), 2, 0.080f, 4.2f),
        Orb(0.88f, 0.82f, 0.38f, Color.parseColor("#7FD1D9"), 1, 0.088f, 1.3f),
        Orb(0.08f, 0.58f, 0.36f, Color.parseColor("#F2A7CF"), 2, 0.075f, 3.4f)
    )

    // Stelle fisse pseudo-casuali ma stabili (stessa disposizione sempre).
    private val stars = (0 until 48).map { i ->
        val a = ((i * 37 + 11) % 100) / 100f
        val b = ((i * 53 + 29) % 100) / 100f
        Star(a, b, 1.1f + (i % 4) * 0.6f, (i % 11) / 11f)
    }

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) Color.parseColor("#E3E8F8") else Color.parseColor("#2F5FB3")
    }

    private fun motionAllowed(): Boolean {
        val scale = try {
            Settings.Global.getFloat(context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        } catch (e: Exception) { 1f }
        if (scale <= 0f) return false
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm?.isPowerSaveMode == true) return false
        return true
    }

    fun start() {
      try {
        foreground = true
        if (!motionAllowed()) { animator?.pause(); invalidate(); return }
        val existing = animator
        if (existing != null) {
            if (existing.isPaused) existing.resume()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 24000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
      } catch (e: Throwable) { animator = null }
    }

    fun stop() {
        // Pausa, non cancellazione: la fase resta quella, così al
        // ritorno in primo piano il loop riprende senza salto e in
        // background non gira nessun frame.
        foreground = false
        try { animator?.pause() } catch (e: Throwable) { }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            if (!receiverOn) {
                context.registerReceiver(powerReceiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
                receiverOn = true
            }
        } catch (e: Throwable) { }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) { if (foreground) start() } else try { animator?.pause() } catch (e: Throwable) { }
    }

    override fun onDetachedFromWindow() {
        stop()
        try {
            if (receiverOn) { context.unregisterReceiver(powerReceiver); receiverOn = false }
        } catch (e: Throwable) { }
        try { animator?.cancel() } catch (e: Throwable) { }
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
      try {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        // t va da 0 a 2π in 24 secondi; con cicli interi sin(t*cicli+offset)
        // vale uguale a t=0 e t=2π: il loop è continuo, senza salti.
        val t = phase * 2f * PI.toFloat()
        for (orb in orbs) {
            val a = t * orb.cycles + orb.offset
            val cx = (orb.cx + sin(a) * orb.drift) * w
            val cy = (orb.cy + sin(a + 1.3f) * orb.drift * 0.9f) * h
            val r = orb.r * maxOf(w, h) * (1f + 0.10f * sin(a * 2f + orb.cx * 6f))
            val alpha = if (dark) 145 else 150
            val center = Color.argb(alpha, Color.red(orb.color),
                Color.green(orb.color), Color.blue(orb.color))
            val edge = Color.argb(0, Color.red(orb.color),
                Color.green(orb.color), Color.blue(orb.color))
            orbPaint.shader = RadialGradient(cx, cy, r, center, edge, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, orbPaint)
        }
        for (s in stars) {
            // Scintillio e piccola oscillazione: 3 cicli interi nel loop,
            // a fine ciclo ogni stella torna esattamente al suo posto.
            val twinkle = 0.30f + 0.70f * (0.5f + 0.5f * sin(t * 3f + s.tw * 6.28f))
            starPaint.alpha = ((if (dark) 190 else 120) * twinkle).toInt()
            val sx = (s.x + 0.012f * sin(t * 3f + s.tw * 6.28f)) * w
            val sy = (s.y + 0.010f * sin(t * 3f + s.tw * 6.28f + 1.3f)) * h
            canvas.drawCircle(sx, sy, s.r * resources.displayMetrics.density, starPaint)
        }
      } catch (e: Throwable) { stop() }
    }
}
