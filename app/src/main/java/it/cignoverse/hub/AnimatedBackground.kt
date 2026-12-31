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
 * Sfondo animato elegante e leggero: cinque aloni colorati (blu, violetto,
 * oro, turchese e rosa Cignoverse) che derivano in modo ben visibile,
 * anelli luminosi che si espandono, fasce di luce in movimento e
 * stelle che scintillano. Niente immagini, solo cerchi con gradiente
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
        Orb(0.12f, 0.08f, 0.58f, Color.parseColor("#2F6FD6"), 1.35f, 0.14f),
        Orb(0.92f, 0.30f, 0.52f, Color.parseColor("#6D55E8"), 1.05f, 0.12f),
        Orb(0.50f, 0.98f, 0.48f, Color.parseColor("#B07E00"), 0.85f, 0.10f),
        Orb(0.88f, 0.82f, 0.38f, Color.parseColor("#0E7C86"), 1.55f, 0.11f),
        Orb(0.08f, 0.58f, 0.36f, Color.parseColor("#9B3D7A"), 1.20f, 0.09f)
    ) else listOf(
        Orb(0.12f, 0.08f, 0.58f, Color.parseColor("#8FB6FA"), 1.35f, 0.14f),
        Orb(0.92f, 0.30f, 0.52f, Color.parseColor("#B7A6FA"), 1.05f, 0.12f),
        Orb(0.50f, 0.98f, 0.48f, Color.parseColor("#FFD873"), 0.85f, 0.10f),
        Orb(0.88f, 0.82f, 0.38f, Color.parseColor("#7FD1D9"), 1.55f, 0.11f),
        Orb(0.08f, 0.58f, 0.36f, Color.parseColor("#F2A7CF"), 1.20f, 0.09f)
    )

    // Stelle fisse pseudo-casuali ma stabili (stessa disposizione sempre).
    private val stars = (0 until 52).map { i ->
        val a = ((i * 37 + 11) % 100) / 100f
        val b = ((i * 53 + 29) % 100) / 100f
        Star(a, b, 1.3f + (i % 4) * 0.8f, (i % 11) / 11f)
    }

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = if (dark) Color.parseColor("#A8C7FA") else Color.parseColor("#2F5FB3")
    }
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 34f
        strokeCap = Paint.Cap.ROUND
        color = if (dark) Color.parseColor("#F2C14E") else Color.parseColor("#8A6400")
    }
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
            duration = 11000L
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
            val r = orb.r * maxOf(w, h) * (1f + 0.13f * sin(t * orb.speed * 1.7f + orb.cx * 6f))
            val alpha = if (dark) 155 else 165
            val center = Color.argb(alpha, Color.red(orb.color),
                Color.green(orb.color), Color.blue(orb.color))
            val edge = Color.argb(0, Color.red(orb.color),
                Color.green(orb.color), Color.blue(orb.color))
            orbPaint.shader = RadialGradient(cx, cy, r, center, edge, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, orbPaint)
        }
        // Fasce di luce diagonali che attraversano lo schermo.
        for (i in 0 until 3) {
            val p = ((phase * (0.55f + i * 0.22f) + i * 0.37f) % 1f)
            val x = (-0.25f + p * 1.5f) * w
            bandPaint.alpha = if (dark) 26 else 20
            canvas.drawLine(x, h * 1.05f, x + w * 0.55f, -h * 0.05f, bandPaint)
        }
        // Anelli luminosi che si espandono e svaniscono.
        for (i in 0 until 3) {
            val p = ((phase * 1.4f + i / 3f) % 1f)
            val cx = (0.22f + i * 0.28f) * w
            val cy = (0.18f + i * 0.30f) * h
            ringPaint.alpha = ((1f - p) * (if (dark) 95 else 70)).toInt()
            canvas.drawCircle(cx, cy, (0.05f + p * 0.42f) * maxOf(w, h), ringPaint)
        }
        for (s in stars) {
            val twinkle = 0.15f + 0.85f * (0.5f + 0.5f * sin(t * 4f + s.tw * 6.28f))
            starPaint.alpha = ((if (dark) 215 else 130) * twinkle).toInt()
            val sy = ((s.y - phase * 0.045f) % 1f + 1f) % 1f
            canvas.drawCircle(s.x * w, sy * h, s.r * resources.displayMetrics.density, starPaint)
        }
      } catch (e: Throwable) { stop() }
    }
}
