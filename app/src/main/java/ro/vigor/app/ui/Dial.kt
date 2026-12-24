package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

// Piesele grafice ale paginii „Azi” (din 3.23): cadranul cu ultimele 12 ore, barele pe zile, comutatorul.

/**
 * Pulsul din ultimele 12 ore pe un cadran de ceas obișnuit: o rază la [STEP] (7,5 minute), cu atât mai lungă cu cât pulsul e mai mare.
 * Violet = somn, albastru = treaz, punctul alb = acum (unde ar fi acul orelor).
 * Apăsat pe raze arată pulsul de la ora aceea; apăsat în mijloc cheamă [onCenter].
 */
class DayDial(ctx: Context) : View(ctx) {
    class Slot(val ts: Long, val bpm: Float?, val asleep: Boolean, val yesterday: Boolean)

    var slots: List<Slot> = emptyList(); set(v) { field = v; byPos = v.associateBy { pos(it.ts) }; invalidate() }
    var value = "–"; set(v) { field = v; invalidate() }
    var valueColor = C.green; set(v) { field = v; invalidate() }
    var caption = "recuperare"; set(v) { field = v; invalidate() }
    var onCenter: (() -> Unit)? = null

    private var byPos: Map<Int, Slot> = emptyMap()
    private var sel = -1
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val r = RectF()
    private val cal = java.util.Calendar.getInstance()
    private val clear = Runnable { sel = -1; invalidate() }

    /** Locul pe cadran (0–95, 0 = ora 12, sus) al momentului [ts]. */
    private fun pos(ts: Long): Int { cal.timeInMillis = ts; return cal.get(java.util.Calendar.HOUR) * 8 + (cal.get(java.util.Calendar.MINUTE) * 60 + cal.get(java.util.Calendar.SECOND)) / 450 }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (unit(width) * 2 * R_MAX).toInt() + dp(4))
    }
    /** O unitate din desen, în pixeli. */
    private fun unit(w: Int) = minOf(w / (2 * R_MAX), dp(1.08f).toFloat().coerceAtLeast(1f))

    override fun onDraw(c: Canvas) {
        val u = unit(width); val cx = width / 2f; val cy = height / 2f
        fun ray(i: Int, a: Float, b: Float) {
            val t = Math.toRadians(i * 3.75 - 90); val co = cos(t).toFloat(); val si = sin(t).toFloat()
            c.drawLine(cx + a * u * co, cy + a * u * si, cx + b * u * co, cy + b * u * si, p)
        }
        val v = slots.mapNotNull { it.bpm }
        val lo = (v.minOrNull() ?: 50f) - 6f
        val hi = maxOf(v.maxOrNull() ?: 110f, lo + 65f)
        p.style = Paint.Style.STROKE
        for (i in 0 until 96) {
            val s = byPos[i] ?: continue; val bpm = s.bpm
            p.strokeWidth = (if (i == sel) 5f else 3.2f) * u
            if (bpm == null) { p.color = T.track; ray(i, 104f, 105f); continue }
            p.color = C.alpha(if (s.asleep) C.light else C.strain, when { i == sel -> 1f; sel >= 0 -> 0.35f; else -> 1f })
            ray(i, 104f, 104f + 4f + 42f * ((bpm - lo) / (hi - lo)).coerceIn(0f, 1f))
        }
        // inelul: porțiunile de somn și cele în care erai treaz
        p.strokeWidth = 4f * u
        r.set(cx - 93 * u, cy - 93 * u, cx + 93 * u, cy + 93 * u)
        var i = 0
        while (i < slots.size) {
            val s = slots[i]
            var j = i
            while (j + 1 < slots.size && slots[j + 1].asleep == s.asleep) j++
            p.color = if (s.asleep) C.sleep else C.strain
            // un mic spațiu între somn și zi, ca să nu se atingă capetele rotunde
            if (j > i) c.drawArc(r, pos(s.ts) * 3.75f - 90 + 1.5f, (j - i) * 3.75f - 0.5f, false, p)
            i = j + 1
        }
        slots.lastOrNull()?.let {
            val t = Math.toRadians(pos(it.ts) * 3.75 - 90)
            val x = cx + 93 * u * cos(t).toFloat(); val y = cy + 93 * u * sin(t).toFloat()
            p.style = Paint.Style.FILL
            p.color = T.tile; c.drawCircle(x, y, 8f * u, p)
            p.color = C.text; c.drawCircle(x, y, 5.5f * u, p)
        }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = Fonts.regular
        // orele, ca pe un ceas de perete
        p.textSize = 13f * u
        for (h in 1..12) {
            val a = Math.toRadians(h * 30.0 - 90)
            p.typeface = if (h % 3 == 0) BOLD else Fonts.regular
            p.color = C.alpha(C.text, if (h % 3 == 0) 0.95f else 0.6f)
            c.drawText("$h", cx + 77 * u * cos(a).toFloat(), cy + 77 * u * sin(a).toFloat() + 4.7f * u, p)
        }
        val s = byPos[sel]
        p.typeface = BLACK; p.textSize = 42f * u; p.letterSpacing = -0.03f
        p.color = if (s == null) valueColor else C.text
        c.drawText(if (s == null) value else s.bpm?.roundToInt()?.toString() ?: "–", cx, cy + 10 * u, p)
        p.typeface = Fonts.regular; p.textSize = 14f * u; p.letterSpacing = 0f; p.color = C.alpha(C.text, 0.8f)
        c.drawText(if (s == null) caption else "bpm, " + (if (s.yesterday) "ieri " else "") + clock(s.ts), cx, cy + 32 * u, p)
    }

    // Apăsat sau tras în lateral = alegi ora; tras în sus ori în jos rămâne derularea paginii.
    private var dx = 0f; private var dy = 0f; private var dragging = false
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dx = e.x; dy = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (!dragging && !center(dx, dy) && abs(e.x - dx) > slop && abs(e.x - dx) > abs(e.y - dy)) {
                    dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) pick(e.x, e.y)
            }
            MotionEvent.ACTION_UP -> if (!dragging) { if (center(e.x, e.y)) { sel = -1; invalidate(); performClick() } else pick(e.x, e.y) }
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); onCenter?.invoke(); return true }
    private fun center(x: Float, y: Float) = hypot(x - width / 2f, y - height / 2f) < 64 * unit(width)
    private fun pick(x: Float, y: Float) {
        val a = Math.toDegrees(atan2((y - height / 2f).toDouble(), (x - width / 2f).toDouble())) + 90
        sel = (((a / 3.75).roundToInt() + 96) % 96).takeIf { it in byPos } ?: -1
        invalidate(); removeCallbacks(clear); postDelayed(clear, 4000)
    }
    override fun onDetachedFromWindow() { removeCallbacks(clear); sel = -1; super.onDetachedFromWindow() }

    companion object {
        private const val R_MAX = 152f
        /** Cât timp acoperă o rază. */
        const val STEP = 450_000L
        /** Două raze mai puțin decât un tur întreg: golul de după punctul alb desparte „acum” de „acum 12 ore”. */
        const val COUNT = 94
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
