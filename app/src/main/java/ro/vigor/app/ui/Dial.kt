package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import ro.vigor.app.data.Readiness
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Piesele grafice ale paginii „Azi” (din 3.23): nota „pregătit de antrenament”, barele pe zile, comutatorul.

/** Nota 0–100 pe un semicerc cu cinci trepte; treapta în care ești e aprinsă, punctul alb arată locul exact. */
class ReadyGauge(ctx: Context) : View(ctx) {
    var score: Int? = null; set(v) { field = v; contentDescription = v?.let { "Pregătit de antrenament: $it din 100" }; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (radius(width) + dp(34)).toInt())
    }
    private fun radius(w: Int) = minOf(w / 2f - dp(20), dp(150).toFloat())

    override fun onDraw(c: Canvas) {
        val rad = radius(width); val cx = width / 2f; val cy = rad + dp(18)
        val s = score
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(13).toFloat()
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        for (i in 0 until STEPS.size - 1) {
            val a = STEPS[i]; val b = STEPS[i + 1]
            val on = s != null && s >= a && (s < b || b == 100)
            p.color = C.alpha(color(a), if (on) 1f else 0.3f)
            val from = 180 + a * 1.8f + if (i == 0) 0f else 1f
            c.drawArc(r, from, 180 + b * 1.8f - (if (b == 100) 0f else 1f) - from, false, p)
        }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
        if (s != null) {
            val t = Math.toRadians(180 + s * 1.8); val x = cx + rad * cos(t).toFloat(); val y = cy + rad * sin(t).toFloat()
            p.color = T.tile; c.drawCircle(x, y, dp(14).toFloat(), p)
            p.color = C.text; c.drawCircle(x, y, dp(10).toFloat(), p)
        }
        p.typeface = BLACK; p.textSize = dp(62).toFloat(); p.letterSpacing = -0.03f; p.color = if (s == null) C.sub else color(s)
        c.drawText(s?.toString() ?: "–", cx, cy - dp(26), p)
        p.typeface = Fonts.regular; p.textSize = dp(14).toFloat(); p.letterSpacing = 0f; p.color = C.sub
        c.drawText("din 100", cx, cy, p)
    }

    companion object {
        private val STEPS = intArrayOf(0, Readiness.LOW, Readiness.MID, Readiness.HIGH, Readiness.PEAK, 100)
        fun color(score: Int) = when { score >= Readiness.PEAK -> C.hrv; score >= Readiness.HIGH -> C.green; score >= Readiness.MID -> C.yellow; score >= Readiness.LOW -> T.orange; else -> C.red }
    }
}

/** Bara mică de lângă un motiv, plină după scorul lui. */
class ReasonBar(ctx: Context, private val score: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        p.color = T.track; c.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, p)
        p.color = ReadyGauge.color(score); c.drawRoundRect(0f, 0f, maxOf(h, width * score / 100f), h, h / 2, h / 2, p)
    }
}

/** Bare rotunjite pe zile, cu cea aleasă aprinsă și valoarea ei deasupra (implicit ultima). Alegerea ajunge la [onPick]. */
class TrendBars(ctx: Context) : View(ctx) {
    var values: List<Float?> = emptyList(); set(v) { field = v; if (sel !in v.indices) sel = v.size - 1; invalidate() }
    var color = C.hrv
    var onPick: ((Int) -> Unit)? = null
    var format: (Float) -> String = { "%.0f".format(it) }
    var firstLabel = ""
    /** barele pornesc de la zero, nu de la cea mai mică valoare */
    var fromZero = false
    var sel = -1; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val n = values.size; if (n == 0) return
        val g = width / n.toFloat(); val bw = minOf(dp(14).toFloat(), g * 0.56f)
        val base = height - dp(22).toFloat(); val topY = dp(24).toFloat()
        val v = values.filterNotNull()
        val lo = if (fromZero) 0f else v.minOrNull() ?: 0f; val hi = v.maxOrNull() ?: 1f
        val minH = if (fromZero) bw / 2 else dp(14).toFloat()
        for ((i, x) in values.withIndex()) {
            val cx = g * i + g / 2
            p.color = C.alpha(color, if (i == sel) 1f else 0.32f)
            if (x == null) { p.color = T.track; c.drawCircle(cx, base - bw / 4, bw / 4, p); continue }
            val h = minH + (if (hi > lo) (x - lo) / (hi - lo) else 0.4f) * (base - topY - minH)
            c.drawRoundRect(cx - bw / 2, base - h, cx + bw / 2, base, bw / 2, bw / 2, p)
        }
        p.textSize = 12f * resources.displayMetrics.scaledDensity
        p.typeface = BOLD; p.color = C.text; p.textAlign = Paint.Align.CENTER
        val t = values.getOrNull(sel)?.let(format) ?: "–"
        val half = p.measureText(t) / 2
        c.drawText(t, (g * sel + g / 2).coerceIn(half, maxOf(half, width - half)), dp(13).toFloat(), p)
        p.typeface = Fonts.regular; p.color = C.sub
        p.textAlign = Paint.Align.LEFT; c.drawText(firstLabel, (g - bw) / 2, height - dp(4).toFloat(), p)
        p.textAlign = Paint.Align.RIGHT; c.drawText("azi", width - (g - bw) / 2, height - dp(4).toFloat(), p)
    }

    // Apăsat sau tras în lateral = alegi ziua; tras în sus ori în jos rămâne derularea paginii.
    private var dx = 0f; private var dy = 0f; private var dragging = false
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dx = e.x; dy = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.x - dx) > ViewConfiguration.get(context).scaledTouchSlop && abs(e.x - dx) > abs(e.y - dy)) {
                    dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) pick(e.x)
            }
            MotionEvent.ACTION_UP -> { pick(e.x); onPick?.invoke(sel) }
            MotionEvent.ACTION_CANCEL -> if (dragging) onPick?.invoke(sel)
        }
        return true
    }
    private fun pick(x: Float) { if (values.isNotEmpty()) sel = (x / width * values.size).toInt().coerceIn(0, values.size - 1) }
}

/** Comutator pornit / oprit. */
class Toggle(ctx: Context, private val on: Boolean, name: String, onTap: () -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init {
        contentDescription = name + if (on) ", pornit" else ", oprit"
        setOnClickListener { onTap() }
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(44), dp(40))
    override fun onDraw(c: Canvas) {
        val h = dp(26).toFloat(); val top = (height - h) / 2
        p.color = if (on) C.hrv else C.line
        c.drawRoundRect(0f, top, width.toFloat(), top + h, h / 2, h / 2, p)
        p.color = C.text
        c.drawCircle(if (on) width - h / 2 else h / 2, height / 2f, h / 2 - dp(3), p)
    }
}
