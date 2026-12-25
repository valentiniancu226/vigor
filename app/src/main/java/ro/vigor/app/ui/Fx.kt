package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import ro.vigor.app.data.Stage
import kotlin.math.exp

// =====================================================================
// Monitor de puls: inimă care bate în ritmul tău + undă care curge
// =====================================================================
/**
 * Unda e o formă de puls (ca la un senzor optic), redată în ritmul pulsului real primit de la brățară.
 * Nu e o electrocardiogramă: brățara nu măsoară ECG.
 */
class PulseMonitorView(ctx: Context) : View(ctx) {
    var bpm = 0; set(v) { field = v; if (v > 0) ensureRunning() }
    var color = C.heart
    /** false = fără inimă în stânga (doar unda) */
    var showHeart = true
    /** apelat la fiecare cadru cu intensitatea bătăii (0..1), ca alte iconițe să pulseze în ritm */
    var onBeat: ((Float) -> Unit)? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heart = Path()
    private val wave = Path()
    private var phase = 0.0          // poziția în bătaia curentă (0..1)
    private var lastFrame = 0L
    private val buf = FloatArray(600)  // valorile undei, cele mai noi la final
    private var running = false

    private fun ensureRunning() {
        if (!running && isAttachedToWindow) { running = true; lastFrame = 0L; postInvalidateOnAnimation() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (bpm > 0) ensureRunning() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); running = false }

    /** Forma unei bătăi optice: urcare rapidă, coborâre, mică undă dicrotă. */
    private fun pulseShape(t: Double): Float {
        val main = exp(-((t - 0.18) * (t - 0.18)) / 0.006)
        val notch = 0.35 * exp(-((t - 0.42) * (t - 0.42)) / 0.01)
        return (main + notch).toFloat()
    }

    override fun onDraw(c: Canvas) {
        val now = android.os.SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16 else (now - lastFrame).coerceIn(1, 100)
        lastFrame = now
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f) return
        val heartArea = if (showHeart) h else 0f   // inima ocupă un pătrat în stânga
        val waveLeft = heartArea + dp(8)
        val waveW = w - waveLeft

        // avansăm unda: ~ 80 dp pe secundă
        val pxPerMs = dp(80) / 1000f
        val step = (waveW / buf.size)
        val advance = ((pxPerMs * dt) / step).toInt().coerceAtLeast(1)
        val beatMs = if (bpm > 0) 60_000.0 / bpm else 0.0
        repeat(advance) {
            System.arraycopy(buf, 1, buf, 0, buf.size - 1)
            if (beatMs > 0) {
                phase += (dt.toDouble() / advance) / beatMs
                if (phase >= 1.0) phase -= 1.0
                buf[buf.size - 1] = pulseShape(phase)
            } else buf[buf.size - 1] = 0f
        }

        // grilă discretă
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = C.alpha(C.line, 0.5f)
        val gs = dp(16).toFloat()
        var gx = waveLeft; while (gx < w) { c.drawLine(gx, 0f, gx, h, p); gx += gs }
        var gy = 0f; while (gy < h) { c.drawLine(waveLeft, gy, w, gy, p); gy += gs }

        // unda
        val top = h * 0.12f; val amp = h * 0.72f
        wave.reset()
        for (i in buf.indices) {
            val x = waveLeft + i * step
            val y = top + amp * (1f - buf[i].coerceIn(0f, 1.2f) / 1.2f)
            if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
        }
        p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        p.shader = LinearGradient(waveLeft, 0f, w, 0f, Color.TRANSPARENT, color, Shader.TileMode.CLAMP)
        p.strokeWidth = dp(6).toFloat(); p.alpha = 50; c.drawPath(wave, p)
        p.strokeWidth = dp(2.2f).toFloat(); p.alpha = 255; c.drawPath(wave, p)
        p.shader = null
        // capul undei
        val hy = top + amp * (1f - buf[buf.size - 1].coerceIn(0f, 1.2f) / 1.2f)
        p.style = Paint.Style.FILL; p.color = C.alpha(color, 0.3f); c.drawCircle(w - dp(2), hy, dp(7).toFloat(), p)
        p.color = Color.WHITE; c.drawCircle(w - dp(2), hy, dp(3).toFloat(), p)

        // inima: se mărește la fiecare bătaie
        val beat = if (bpm > 0) pulseShape(phase) else 0f
        onBeat?.invoke(beat)
        if (!showHeart) { if (running && bpm > 0) postInvalidateOnAnimation() else running = false; return }
        val scale = 0.78f + 0.16f * beat
        val cx = heartArea / 2; val cy = h / 2
        val s = heartArea * 0.42f * scale
        heart.reset()
        heart.moveTo(cx, cy + s * 0.9f)
        heart.cubicTo(cx - s * 1.5f, cy - s * 0.1f, cx - s * 0.6f, cy - s * 1.25f, cx, cy - s * 0.45f)
        heart.cubicTo(cx + s * 0.6f, cy - s * 1.25f, cx + s * 1.5f, cy - s * 0.1f, cx, cy + s * 0.9f)
        heart.close()
        p.style = Paint.Style.FILL
        p.color = C.alpha(color, 0.12f + 0.18f * beat); c.drawCircle(cx, cy, s * 1.35f, p)
        p.shader = LinearGradient(0f, cy - s, 0f, cy + s, C.alpha(color, if (bpm > 0) 1f else 0.4f), C.alpha(0xFF8B0A2A.toInt(), if (bpm > 0) 1f else 0.4f), Shader.TileMode.CLAMP)
        c.drawPath(heart, p); p.shader = null

        if (running && bpm > 0) postInvalidateOnAnimation() else running = false
    }
}

// =====================================================================
// Inel cu fazele somnului
// =====================================================================
class StageDonutView(ctx: Context) : View(ctx) {
    var minutes: Map<Stage, Int> = emptyMap(); set(v) { field = v; start() }
    var center = "–"; set(v) { field = v; invalidate() }
    private val order = listOf(Stage.DEEP, Stage.REM, Stage.LIGHT, Stage.AWAKE)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var prog = 1f

    private fun start() {
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900; interpolator = android.view.animation.DecelerateInterpolator(2f)
            addUpdateListener { prog = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val sw = dp(14).toFloat()
        val s = minOf(width, height).toFloat()
        r.set((width - s) / 2 + sw, (height - s) / 2 + sw, (width + s) / 2 - sw, (height + s) / 2 - sw)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.strokeCap = Paint.Cap.BUTT
        p.color = C.card2; c.drawArc(r, 0f, 360f, false, p)
        val total = minutes.values.sum().coerceAtLeast(1)
        var a = -90f
        val gap = 3f
        for (st in order) {
            val m = minutes[st] ?: 0
            if (m <= 0) continue
            val sweep = 360f * m / total * prog
            p.color = C.alpha(stageColor(st), 0.25f); p.strokeWidth = sw * 1.7f
            c.drawArc(r, a + gap / 2, (sweep - gap).coerceAtLeast(0.5f), false, p)
            p.color = stageColor(st); p.strokeWidth = sw
            c.drawArc(r, a + gap / 2, (sweep - gap).coerceAtLeast(0.5f), false, p)
            a += sweep
        }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.color = C.text; p.typeface = BLACK
        p.textSize = 20f * resources.displayMetrics.scaledDensity
        c.drawText(center, width / 2f, height / 2f + p.textSize * 0.2f, p)
        p.typeface = BOLD; p.color = C.sub; p.textSize = 10f * resources.displayMetrics.scaledDensity
        c.drawText("DORMIT", width / 2f, height / 2f + dp(18), p)
    }
}

// =====================================================================
// Selector 7 zile / 30 zile / 3 luni
// =====================================================================
fun Context.segmented(options: List<String>, selected: Int, color: Int, onSelect: (Int) -> Unit): LinearLayout {
    val box = hbox(Gravity.CENTER)
    box.background = rounded(C.alpha(C.text, 0.05f), dp(12).toFloat())
    box.setPadding(dp(3), dp(3), dp(3), dp(3))
    val views = ArrayList<TextView>()
    fun paint(sel: Int) = views.forEachIndexed { i, v ->
        v.background = if (i == sel) rounded(C.alpha(color, 0.38f), dp(9).toFloat()) else null
        v.setTextColor(if (i == sel) C.text else C.sub)
    }
    options.forEachIndexed { i, o ->
        val t = label(o, 11.5f, C.sub, BOLD).apply {
            gravity = Gravity.CENTER; setPadding(dp(4), dp(6), dp(4), dp(6))
            setOnClickListener { paint(i); onSelect(i) }
        }
        views += t
        box.add(t, 0, weight = 1f)
    }
    paint(selected)
    return box
}

val RANGES = listOf("7 zile" to 7, "30 zile" to 30, "3 luni" to 90, "1 an" to 365, "Tot" to 0)

/** Etichete pentru grafice lungi (săptămâni sau luni). */
fun sparseLabelsLong(starts: List<Long>): List<String> {
    val n = starts.size
    val every = (n / 5).coerceAtLeast(1)
    val f = java.text.SimpleDateFormat("MMM yy", RO)
    return starts.mapIndexed { i, d -> if ((i % every == 0 && n - 1 - i >= every / 2 + 1) || i == n - 1) f.format(java.util.Date(d)) else "" }
}

/** Etichete rare pe axa X (cam 5–7), ca să nu se suprapună. */
fun sparseLabels(days: List<Long>): List<String> {
    val n = days.size
    if (n <= 8) return days.map { dayLabel(it) }
    val every = (n / 6).coerceAtLeast(1)
    val f = java.text.SimpleDateFormat("d.MM", RO)
    return days.mapIndexed { i, d -> if ((i % every == 0 && n - 1 - i >= every / 2 + 1) || i == n - 1) f.format(java.util.Date(d)) else "" }
}

fun tipDate(ts: Long): String = java.text.SimpleDateFormat("EEE d MMM", RO).format(java.util.Date(ts)).replaceFirstChar { it.uppercase() }

