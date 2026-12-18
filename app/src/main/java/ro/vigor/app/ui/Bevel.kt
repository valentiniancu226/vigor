package ro.vigor.app.ui

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// Piesele grafice ale paginii „Azi” (stil 3.0): inele mari, cadranul de stres, bara de energie din liniuțe,
// bara verticală din plăcile „Monitorul sănătății”.

/** Culori pentru plăcile mai deschise din 3.0. */
object T {
    const val tile = 0xFF1D2229.toInt()
    const val tileHi = 0xFF262C35.toInt()
    const val track = 0xFF2B313A.toInt()
    const val disc = 0xFF181C22.toInt()
    const val label = 0xFFAAB3BF.toInt()
    const val dim = 0xFF7D8794.toInt()
    const val orange = 0xFFFF9F0A.toInt()
    const val orange2 = 0xFFFF375F.toInt()
    const val teal = 0xFF00E5C8.toInt()
    const val blue = 0xFF40C8FF.toInt()
}

/** Inel mare cu disc, pistă, arc în gradient cu strălucire și text în mijloc. Se umple animat. */
class ScoreRing(ctx: Context) : View(ctx) {
    var fraction = 0f; set(v) { val t = v.coerceIn(0f, 1f); if (t != field || !started) { field = t; animateTo() } }
    var c1 = C.green; set(v) { field = v; invalidate() }
    var c2 = C.green; set(v) { field = v; invalidate() }
    var value = "–"; set(v) { field = v; invalidate() }
    var sub = ""; set(v) { field = v; invalidate() }
    /** înălțimea = lățimea (inelul ocupă toată coloana, ca la Bevel) */
    var square = false

    override fun onMeasure(w: Int, h: Int) {
        if (square) { val sz = MeasureSpec.getSize(w); setMeasuredDimension(sz, sz) } else super.onMeasure(w, h)
    }

    private var shown = 0f
    private var started = false
    private var anim: android.animation.ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }   // pentru BlurMaskFilter

    private fun animateTo() {
        started = true
        anim?.cancel()
        val from = shown; val to = fraction
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1100
            interpolator = android.view.animation.DecelerateInterpolator(2.2f)
            addUpdateListener { a -> shown = from + (to - from) * (a.animatedValue as Float); invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f
        val stroke = s * 0.085f
        val outer = s / 2 - stroke * 1.1f      // loc pentru strălucire, ca să nu se taie în pătrat
        val rad = outer - stroke * 0.95f
        p.style = Paint.Style.FILL; p.shader = null; p.maskFilter = null
        p.color = T.disc; c.drawCircle(cx, cy, outer, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = stroke; p.color = T.track
        c.drawCircle(cx, cy, rad, p)
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        if (shown > 0.005f) {
            val sweep = 360f * shown
            val sg = SweepGradient(cx, cy, intArrayOf(c1, c2, c2), floatArrayOf(0f, maxOf(shown, 0.01f), 1f))
            val m = android.graphics.Matrix(); m.setRotate(-90f, cx, cy); sg.setLocalMatrix(m)
            glow.shader = sg; glow.strokeWidth = stroke * 1.3f; glow.alpha = 200
            glow.maskFilter = BlurMaskFilter(stroke * 0.9f, BlurMaskFilter.Blur.NORMAL)
            c.drawArc(r, -90f, sweep, false, glow)
            glow.maskFilter = null; glow.alpha = 255; glow.strokeWidth = stroke
            c.drawArc(r, -90f, sweep, false, glow)
            // luciu: o dungă subțire mai deschisă pe mijlocul arcului, ca să nu pară mat
            glow.shader = null; glow.color = 0x55FFFFFF; glow.strokeWidth = stroke * 0.22f
            r.inset(-stroke * 0.18f, -stroke * 0.18f)
            c.drawArc(r, -90f, sweep, false, glow)
            r.inset(stroke * 0.18f, stroke * 0.18f)
            // capătul arcului: punct luminos
            val a = Math.toRadians(-90.0 + sweep)
            p.style = Paint.Style.FILL; p.color = 0xFFFFFFFF.toInt()
            c.drawCircle(cx + rad * cos(a).toFloat(), cy + rad * sin(a).toFloat(), stroke * 0.22f, p)
        }
        p.style = Paint.Style.FILL; p.color = T.tileHi
        c.drawCircle(cx, cy, rad - stroke * 0.95f, p)
        p.color = C.text; p.textAlign = Paint.Align.CENTER; p.typeface = BLACK
        val big = s * (if (value.length > 4) 0.17f else 0.2f)
        p.textSize = big
        val hasSub = sub.isNotEmpty()
        c.drawText(value, cx, cy + big * (if (hasSub) 0.2f else 0.36f), p)
        if (hasSub) {
            p.typeface = BOLD; p.textSize = s * 0.085f; p.color = C.sub
            c.drawText(sub, cx, cy + big * 0.2f + s * 0.12f, p)
        }
    }
}

/** Cadranul de stres: liniuțe pe benzile odihnă / scăzut / mediu / ridicat, aprinse până la valoarea de azi (0–100). */
class StressDial(ctx: Context) : View(ctx) {
    var value: Double? = null; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f
        p.style = Paint.Style.FILL; p.color = T.tileHi; c.drawCircle(cx, cy, s / 2, p)
        val n = 30
        val lit = value?.let { (it / 100.0 * n).toInt().coerceIn(1, n) } ?: 0
        p.strokeWidth = s * 0.03f; p.strokeCap = Paint.Cap.ROUND
        for (i in 0 until n) {
            val a = Math.toRadians(-225.0 + i * 270.0 / (n - 1))
            val col = when (i * 4 / n) { 0 -> C.hrv; 1 -> C.green; 2 -> C.yellow; else -> C.red }
            p.color = col; p.alpha = if (i < lit) 255 else 60
            val r1 = s * 0.42f; val r2 = s * 0.34f
            c.drawLine(cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(), cx + r2 * cos(a).toFloat(), cy + r2 * sin(a).toFloat(), p)
        }
        p.alpha = 255; p.color = if (value == null) C.sub else C.text
        p.textAlign = Paint.Align.CENTER; p.typeface = BLACK; p.textSize = s * 0.22f
        c.drawText(value?.let { "%.0f".format(it) } ?: "–", cx, cy + s * 0.08f, p)
    }
}

/** Bară din liniuțe verticale (energia): cele aprinse au culoarea dată, restul sunt stinse. */
class TickBar(ctx: Context) : View(ctx) {
    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    var fraction = 0f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var color = T.orange
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = dp(3).toFloat(); val gap = dp(4).toFloat()
        val n = ((width + gap) / (w + gap)).toInt()
        val lit = (n * fraction).toInt()
        for (i in 0 until n) {
            p.color = color; p.alpha = if (i < lit) 255 else 45
            if (i < lit) p.setShadowLayer(w * 1.2f, 0f, 0f, C.alpha(color, 0.7f)) else p.clearShadowLayer()
            val x = i * (w + gap)
            c.drawRoundRect(x, 0f, x + w, height.toFloat(), w / 2, w / 2, p)
        }
    }
}

/** Bara verticală din dreapta unei plăci: cât de „plin” e indicatorul (0–1). */
class VBar(ctx: Context) : View(ctx) {
    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    var fraction: Float? = null; set(v) { field = v?.coerceIn(0f, 1f); invalidate() }
    var color = C.green; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = T.track; c.drawRoundRect(0f, 0f, w, h, w / 2, w / 2, p)
        val f = fraction ?: return
        val top = minOf(h * (1 - f), h - w)
        p.shader = android.graphics.LinearGradient(0f, top, 0f, h, brighten(color), color, android.graphics.Shader.TileMode.CLAMP)
        p.setShadowLayer(w * 0.9f, 0f, 0f, C.alpha(color, 0.8f))
        c.drawRoundRect(0f, top, w, h, w / 2, w / 2, p)
        p.shader = null; p.clearShadowLayer()
    }
}

/** Aceeași culoare, mai deschisă (pentru capătul de sus al gradientelor). */
fun brighten(c: Int, f: Float = 0.35f): Int {
    val r = (c shr 16 and 0xFF); val g = (c shr 8 and 0xFF); val b = (c and 0xFF)
    fun m(v: Int) = (v + (255 - v) * f).toInt()
    return (c.toLong() and 0xFF000000).toInt() or (m(r) shl 16) or (m(g) shl 8) or m(b)
}

/**
 * Graficul nopții cu un mâner: tragi cu degetul pe orar ca să alegi ora la care te-ai trezit.
 * Partea de după mâner (treaz) e colorată, ca să vezi unde pulsul a început să urce.
 */
class WakePickerView(ctx: Context) : View(ctx) {
    var from = 0L; var to = 0L
    /** pulsul mediu pe fiecare minut, de la [from] */
    var perMin: List<Float?> = emptyList(); set(v) { field = v; invalidate() }
    var selected = 0L; set(v) { field = v.coerceIn(if (twoHandles) onset + 30 * 60_000L else from, to); invalidate(); onChange?.invoke(field) }
    /** al doilea mâner, ora adormirii (doar când [twoHandles]) */
    var twoHandles = false
    var onset = 0L; set(v) { field = v.coerceIn(from, if (selected > from) selected - 30 * 60_000L else to); invalidate(); onChange?.invoke(selected) }
    private var dragOnset = false
    var onChange: ((Long) -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()

    private fun xOf(ts: Long) = dp(8) + (width - dp(16)) * ((ts - from).toFloat() / (to - from).coerceAtLeast(1))
    private fun tsOf(x: Float) = from + ((x - dp(8)) / (width - dp(16)).coerceAtLeast(1) * (to - from)).toLong()

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                // se mișcă mânerul cel mai apropiat de deget
                dragOnset = twoHandles && kotlin.math.abs(e.x - xOf(onset)) < kotlin.math.abs(e.x - xOf(selected))
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        // mânerul se mișcă din minut în minut
        val ts = tsOf(e.x) / 60_000L * 60_000L
        if (dragOnset) onset = ts else selected = ts
        return true
    }

    override fun onDraw(c: Canvas) {
        if (to <= from) return
        val top = dp(22).toFloat(); val bottom = height - dp(20).toFloat()
        val vals = perMin.filterNotNull()
        if (vals.isEmpty()) return
        val lo = vals.min() - 3; val hi = vals.max() + 3
        fun y(v: Float) = bottom - (bottom - top) * ((v - lo) / (hi - lo).coerceAtLeast(1f))
        // zona „treaz” după mâner
        val sx = xOf(selected)
        p.style = Paint.Style.FILL; p.color = C.alpha(C.yellow, 0.12f)
        c.drawRect(sx, top, width - dp(8).toFloat(), bottom, p)
        val ox = xOf(onset)
        if (twoHandles) c.drawRect(dp(8).toFloat(), top, ox, bottom, p)
        // linia pulsului
        path.reset(); var started = false
        perMin.forEachIndexed { i, v ->
            if (v == null) { started = false; return@forEachIndexed }
            val x = xOf(from + i * 60_000L); val yy = y(v)
            if (!started) { path.moveTo(x, yy); started = true } else path.lineTo(x, yy)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = C.heart
        c.drawPath(path, p)
        // ore pe axă
        p.style = Paint.Style.FILL; p.color = C.sub; p.typeface = BOLD; p.textSize = dp(11).toFloat(); p.textAlign = Paint.Align.CENTER
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = from; set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); add(java.util.Calendar.HOUR_OF_DAY, 1) }
        val step = if (to - from > 8 * 3600_000L) 2 else 1
        while (cal.timeInMillis < to) {
            val h = cal.get(java.util.Calendar.HOUR_OF_DAY)
            if (h % step == 0) c.drawText("%02d".format(h), xOf(cal.timeInMillis), height - dp(4).toFloat(), p)
            cal.add(java.util.Calendar.HOUR_OF_DAY, 1)
        }
        // mânerele
        if (twoHandles) handle(c, ox, onset, top)
        handle(c, sx, selected, top)
    }

    private fun handle(c: Canvas, sx: Float, ts: Long, top: Float) {
        val bottom = height - dp(20).toFloat()
        p.style = Paint.Style.FILL
        p.color = C.text; c.drawRect(sx - dp(1), top - dp(4), sx + dp(1), bottom, p)
        p.color = C.sleep; c.drawCircle(sx, top - dp(6), dp(9).toFloat(), p)
        p.color = C.text; p.textSize = dp(12).toFloat()
        val cal2 = java.util.Calendar.getInstance().apply { timeInMillis = ts }
        val label = "%02d:%02d".format(cal2.get(java.util.Calendar.HOUR_OF_DAY), cal2.get(java.util.Calendar.MINUTE))
        p.textAlign = if (sx > width * 0.8f) Paint.Align.RIGHT else if (sx < width * 0.2f) Paint.Align.LEFT else Paint.Align.CENTER
        c.drawText(label, sx + if (p.textAlign == Paint.Align.LEFT) dp(12) else if (p.textAlign == Paint.Align.RIGHT) -dp(12) else 0, top - dp(2) + dp(14), p)
    }
}
