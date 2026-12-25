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

// Culorile comune și graficul pe care alegi ora trezirii. Cadranul și barele paginii „Azi” sunt în Dial.kt.

/** Aceleași culori ca în Vigor de pe laptop (desktop/index.html). */
object T {
    const val tile = 0xFF11151B.toInt()
    const val tileHi = 0xFF1A2029.toInt()
    const val edge = 0xFF1C232D.toInt()
    const val track = 0xFF1C232D.toInt()
    const val disc = 0xFF0C1015.toInt()
    const val label = 0xFFCFD6E2.toInt()
    const val dim = 0xFF8A94A6.toInt()
    const val orange = 0xFFFFB454.toInt()
    const val orange2 = 0xFFFF7A6B.toInt()
    const val teal = 0xFF36D6C3.toInt()
    const val blue = 0xFF4FC3F7.toInt()
}

/** Fundalul unui card: închis, cu o margine fină, ca pe laptop. */
fun Context.tileBg(on: Boolean = false, edge: Int = T.edge) = rounded(if (on) T.tileHi else T.tile, dp(18).toFloat(), dp(1), edge)

/** Amestecul a două culori: [f] = cât din [b]. */
fun blend(a: Int, b: Int, f: Float): Int {
    fun ch(sh: Int): Int { val x = a shr sh and 0xFF; val y = b shr sh and 0xFF; return (x + (y - x) * f).toInt() shl sh }
    return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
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
    var perMin: List<Float?> = emptyList(); set(v) {
        field = v
        smooth = v.indices.map { i -> if (v[i] == null) null else v.subList(maxOf(0, i - 3), minOf(v.size, i + 4)).filterNotNull().average().toFloat() }
        invalidate()
    }
    /** media pe 7 minute, doar pentru desen */
    private var smooth: List<Float?> = emptyList()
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
        p.style = Paint.Style.FILL; p.color = C.alpha(N.violet, 0.13f)
        c.drawRect(sx, top, width - dp(8).toFloat(), bottom, p)
        val ox = xOf(onset)
        if (twoHandles) c.drawRect(dp(8).toFloat(), top, ox, bottom, p)
        // linia pulsului
        path.reset(); var started = false; var lx = 0f; var ly = 0f
        smooth.forEachIndexed { i, v ->
            if (v == null) { started = false; return@forEachIndexed }
            val x = xOf(from + i * 60_000L); val yy = y(v)
            // linie fină: curbe prin mijlocul dintre valori
            if (!started) { path.moveTo(x, yy); started = true } else path.quadTo(lx, ly, (lx + x) / 2, (ly + yy) / 2)
            lx = x; ly = yy
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = N.cyan; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND
        p.shader = android.graphics.LinearGradient(0f, top, 0f, bottom, N.cyan, N.violet, android.graphics.Shader.TileMode.CLAMP)
        c.drawPath(path, p); p.shader = null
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
        p.color = C.alpha(N.violet, 0.35f); c.drawCircle(sx, top - dp(6), dp(12).toFloat(), p); p.color = N.violet; c.drawCircle(sx, top - dp(6), dp(8).toFloat(), p)
        p.color = C.text; p.textSize = dp(12).toFloat()
        val cal2 = java.util.Calendar.getInstance().apply { timeInMillis = ts }
        val label = "%02d:%02d".format(cal2.get(java.util.Calendar.HOUR_OF_DAY), cal2.get(java.util.Calendar.MINUTE))
        p.textAlign = if (sx > width * 0.8f) Paint.Align.RIGHT else Paint.Align.LEFT
        c.drawText(label, sx + if (p.textAlign == Paint.Align.LEFT) dp(12) else if (p.textAlign == Paint.Align.RIGHT) -dp(12) else 0, top - dp(2), p)
    }
}
