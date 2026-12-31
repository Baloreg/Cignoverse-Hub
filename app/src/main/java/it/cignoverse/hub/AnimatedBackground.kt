package it.cignoverse.hub

import android.animation.ValueAnimator
import android.content.Context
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
 * Sfondo animato elegante e leggero: tre aloni colorati (blu, violetto,
 * oro Cignoverse) che derivano lentamente e piccole stelle che
 * scintillano appena. Niente immagini, solo cerchi con gradiente
 * radiale precalcolato: costo minimo, fluidità intatta.
 *
 * Rispetta l'utente e il telefono: fermo se le animazioni di sistema
 * sono spente o se è attivo il risparmio batteria; in pausa quando
 * l'app non è in primo piano (start/stop da MainActivity).
 */
class AnimatedBackgroundView(ctx: Context, private val dark: Boolean) : View(ctx) {

    private var phase = 0f
    private var animator: ValueAnimator? = null

    private data class Orb(val cx: Float, val cy: Float, val r: Float,
                           val color: Int, val speed: Float, val drift: Float)
    private data class Star(val x: Float, val y: Float, val r: Float, val tw: Float)

    private val orbs = if (dark) listOf(
        Orb(0.15f, 0.10f, 0.55f, Color.parseColor("#2F5FB3"), 1.0f, 0.05f),
        Orb(0.90f, 0.35f, 0.50f, Color.parseColor("#5B4BC4"), 0.7f, 0.04f),
        Orb(0.55f, 0.95f, 0.45f, Color.parseColor("#8A6400"), 0.5f, 0.03f)
    ) else listOf(
        Orb(0.15f, 0.10f, 0.55f, Color.parseColor("#A8C7FA"), 1.0f, 0.05f),
        Orb(0.90f, 0.35f, 0.50f, Color.parseColor("#C9BFFA"), 0.7f, 0.04f),
        Orb(0.55f, 0.95f, 0.45f, Color.parseColor("#FFE9B8"), 0.5f, 0.03f)
    )

    // Stelle fisse pseudo-casuali ma stabili (stessa disposizione sempre).
    private val stars = (0 until 26).map { i ->
        val a = ((i * 37 + 11) % 100) / 100f
        val b = ((i * 53 + 29) % 100) / 100f
        Star(a, b, 1.2f + (i % 3) * 0.7f, (i % 7) / 7f)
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
        if (animator != null) return
        if (!motionAllowed()) { invalidate(); return }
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
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
      try {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val t = phase * 2f * PI.toFloat()
        for (orb in orbs) {
            val cx = (orb.cx + sin(t * orb.speed) * orb.drift) * w
            val cy = (orb.cy + sin(t * orb.speed * 0.8f + 1.3f) * orb.drift) * h
            val r = orb.r * maxOf(w, h)
            val alpha = if (dark) 90 else 110
            val center = Color.argb(alpha, Color.red(orb.color),
                Color.green(orb.color), Color.blue(orb.color))
            val edge = Color.argb(0, Color.red(orb.color),
                Color.green(orb.color), Color.blue(orb.color))
            orbPaint.shader = RadialGradient(cx, cy, r, center, edge, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, orbPaint)
        }
        for (s in stars) {
            val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 2f + s.tw * 6.28f))
            starPaint.alpha = ((if (dark) 150 else 90) * twinkle).toInt()
            canvas.drawCircle(s.x * w, s.y * h, s.r * resources.displayMetrics.density, starPaint)
        }
      } catch (e: Throwable) { stop() }
    }
}
