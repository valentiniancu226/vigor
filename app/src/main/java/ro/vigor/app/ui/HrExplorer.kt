package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import ro.vigor.app.data.HrBucket
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Graficul de puls care se poate răsfoi: tragi stânga/dreapta ca să mergi în trecut,
 * strângi/depărtezi cu două degete ca să vezi mai mult sau mai puțin timp.
 * Atingere = valoarea din acel moment; după 5 s revine singur la „acum”, cu același zoom;
 * dublă atingere = înapoi la 10 minute.
 */
class HrExplorerView(ctx: Context) : View(ctx) {
    /** Încarcă pulsul grupat pentru [from, to) cu găleți de [bucket] ms (pe un fir separat). */
    var loader: ((from: Long, to: Long, bucket: Long) -> List<HrBucket>)? = null
    /** Cel mai vechi moment cu date (nu lăsăm să tragi mai departe). */
    var earliest: Long = 0L
    /** Anunță fereastra vizibilă și statisticile ei (min, medie, max). */
    var onWindow: ((start: Long, end: Long, live: Boolean, min: Int?, avg: Int?, max: Int?) -> Unit)? = null

    var span = savedSpan; private set
    var end = System.currentTimeMillis(); private set
    var live = true; private set

    private var data: List<HrBucket> = emptyList()
    private var dataFrom = 0L
    private var dataTo = 0L
    private var dataBucket = 0L
    private var loading = false
    private var pending = false
    private var sel: HrBucket? = null
    private var lastTick = 0L

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val band = Path()
    private val r = RectF()
    private val clearSel = Runnable { sel = null; invalidate() }
    /** După 5 secunde fără atingere revine la „acum”, dar păstrează zoom-ul. */
    private val returnNow = Runnable { if (!live) { live = true; end = System.currentTimeMillis(); sel = null; reload(true) } }

    fun backToNow() { live = true; span = DEFAULT_SPAN; savedSpan = span; end = System.currentTimeMillis(); sel = null; reload(true) }

    /** Apelat când vin bătăi noi: dacă urmărim „acum”, fereastra merge după ele. */
    fun tick() {
        if (!live) return
        val now = System.currentTimeMillis()
        if (now - lastTick < maxOf(1_000L, bucketFor(span))) return
        lastTick = now
        end = now
        reload(true)
    }

    private fun bucketFor(s: Long): Long {
        val px = (width.takeIf { it > 0 } ?: 600) / 3
        val raw = s / px.coerceAtLeast(1)
        return STEPS.firstOrNull { it >= raw } ?: raw
    }

    private fun reload(force: Boolean = false) {
        val ld = loader ?: return
        val start = end - span
        val b = bucketFor(span)
        val covered = b == dataBucket && start >= dataFrom && end <= dataTo
        if (covered && !force) { announce(); invalidate(); return }
        if (loading) { pending = true; return }
        loading = true
        val from = start - span / 2
        val to = end + span / 2
        Thread {
            val res = try { ld(from, to, b) } catch (e: Exception) { emptyList() }
            post {
                data = res; dataFrom = from; dataTo = to; dataBucket = b
                loading = false
                announce(); invalidate()
                if (pending) { pending = false; reload() }
            }
        }.start()
    }

    private fun visible(): List<HrBucket> { val s = end - span; return data.filter { it.ts + dataBucket > s && it.ts < end } }

    private fun announce() {
        val v = visible()
        onWindow?.invoke(end - span, end, live,
            v.minOfOrNull { it.min }, if (v.isEmpty()) null else v.map { it.avg }.average().roundToInt(), v.maxOfOrNull { it.max })
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); reload(true) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); reload(true) }

    // ---------- gesturi ----------
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f

    private val scale = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { parent?.requestDisallowInterceptTouchEvent(true); return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val f = d.scaleFactor.takeIf { it > 0f } ?: return true
            val plot = plotW()
            val focusFrac = ((d.focusX - LEFT_PAD()) / plot).coerceIn(0f, 1f)
            val focusTs = end - span + (span * focusFrac).toLong()
            val ns = (span / f).toLong().coerceIn(MIN_SPAN, MAX_SPAN)
            var ne = focusTs + (ns * (1 - focusFrac)).toLong()
            val now = System.currentTimeMillis()
            if (ne >= now) { ne = now }
            span = ns; end = ne; savedSpan = ns
            live = live && end >= now - 2_000
            sel = null
            reload()
            return true
        }
    })

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { backToNow(); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val ts = end - span + (span * ((e.x - LEFT_PAD()) / plotW())).toLong()
            sel = visible().minByOrNull { abs(it.ts + dataBucket / 2 - ts) }
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            removeCallbacks(clearSel); postDelayed(clearSel, 4000)
            invalidate(); return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e)
        gestures.onTouchEvent(e)
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { removeCallbacks(returnNow); downX = e.x; downY = e.y; lastX = e.x; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                if (scale.isInProgress || e.pointerCount > 1) { lastX = e.x; return true }
                if (!dragging) {
                    val dx = abs(e.x - downX); val dy = abs(e.y - downY)
                    if (dy > slop && dy > dx) return false
                    if (dx > slop) { dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
                }
                if (dragging) {
                    val dt = ((e.x - lastX) / plotW() * span).toLong()
                    val now = System.currentTimeMillis()
                    val lo = (earliest.takeIf { it > 0 } ?: (now - MAX_SPAN)) + span / 4
                    end = (end - dt).coerceIn(minOf(lo, now), now)
                    live = end >= now - 2_000
                    sel = null
                    reload()
                }
                lastX = e.x
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (!live) postDelayed(returnNow, 5000) }
            MotionEvent.ACTION_POINTER_UP -> { lastX = e.getX(if (e.actionIndex == 0) 1 else 0) }
        }
        return true
    }

    // ---------- desen ----------
    private fun LEFT_PAD() = dp(30).toFloat()
    private fun plotW() = (width - LEFT_PAD() - dp(4)).coerceAtLeast(1f)

    override fun onDraw(c: Canvas) {
        val axisH = dp(18).toFloat()
        val top = dp(6).toFloat()
        val h = height - axisH - top
        val left = LEFT_PAD()
        val w = plotW()
        val start = end - span
        val vis = visible()
        val sd = resources.displayMetrics.scaledDensity

        // scara verticală
        var lo = (vis.minOfOrNull { it.min } ?: 50).toFloat()
        var hi = (vis.maxOfOrNull { it.max } ?: 100).toFloat()
        if (hi - lo < 20) { val m = (hi + lo) / 2; lo = m - 10; hi = m + 10 }
        val stepY = listOf(5, 10, 20, 25, 50).first { (hi - lo) / it <= 4 }
        lo = (kotlin.math.floor(lo / stepY) * stepY); hi = (kotlin.math.ceil(hi / stepY) * stepY)
        fun y(v: Float) = top + h - (v - lo) / (hi - lo) * h
        fun x(ts: Long) = left + (ts - start).toFloat() / span * w

        p.textSize = 10f * sd; p.typeface = null
        var g = lo
        while (g <= hi + 0.1f) {
            val yy = y(g)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = C.alpha(C.line, 0.8f)
            c.drawLine(left, yy, left + w, yy, p)
            p.style = Paint.Style.FILL; p.color = C.sub; p.textAlign = Paint.Align.RIGHT
            c.drawText(g.roundToInt().toString(), left - dp(5), yy + p.textSize / 3, p)
            g += stepY
        }

        // axa de timp
        val tick = TICKS.firstOrNull { span / it <= 4 } ?: TICKS.last()
        val cal = Calendar.getInstance().apply { timeInMillis = start }
        val tz = cal.timeZone.getOffset(start)
        var tk = ((start + tz) / tick + 1) * tick - tz
        val fmt = SimpleDateFormat(if (tick >= DAY) "d MMM" else "HH:mm", RO)
        p.textAlign = Paint.Align.CENTER; p.color = C.sub
        while (tk < end) {
            val xx = x(tk)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = C.alpha(C.line, 0.5f)
            c.drawLine(xx, top, xx, top + h, p)
            p.style = Paint.Style.FILL; p.color = C.sub
            val lbl = fmt.format(Date(tk))
            val tw = p.measureText(lbl)
            c.drawText(lbl, xx.coerceIn(left + tw / 2, left + w - tw / 2), height - dp(4).toFloat(), p)
            tk += tick
        }

        if (vis.isEmpty()) {
            p.textAlign = Paint.Align.CENTER; p.textSize = 12f * sd; p.color = C.sub
            c.drawText(if (loading) "Se încarcă…" else "Fără puls în acest interval", left + w / 2, top + h / 2, p)
            return
        }

        // banda min–max și linia medie, întrerupte unde lipsesc date
        val gapLimit = maxOf(dataBucket * 3, 30_000L)
        c.save(); c.clipRect(left, 0f, left + w, height.toFloat())
        var i = 0
        while (i < vis.size) {
            var j = i
            while (j + 1 < vis.size && vis[j + 1].ts - vis[j].ts <= gapLimit) j++
            val seg = vis.subList(i, j + 1)
            band.reset(); path.reset()
            seg.forEachIndexed { k, b -> val xx = x(b.ts + dataBucket / 2); if (k == 0) band.moveTo(xx, y(b.max.toFloat())) else band.lineTo(xx, y(b.max.toFloat())) }
            for (k in seg.indices.reversed()) { val b = seg[k]; band.lineTo(x(b.ts + dataBucket / 2), y(b.min.toFloat())) }
            band.close()
            if (dataBucket > 1000) { p.style = Paint.Style.FILL; p.shader = null; p.color = C.alpha(N.violet, 0.28f); c.drawPath(band, p) }
            // linie fină: trece lin pe la mijlocul dintre valori
            var px = 0f; var py = 0f
            seg.forEachIndexed { k, b -> val xx = x(b.ts + dataBucket / 2); val yy = y(b.avg)
                if (k == 0) path.moveTo(xx, yy) else path.quadTo(px, py, (px + xx) / 2, (py + yy) / 2)
                px = xx; py = yy }
            path.lineTo(px, py)
            band.set(path); band.lineTo(px, top + h); band.lineTo(x(seg[0].ts + dataBucket / 2), top + h); band.close()
            p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, top, 0f, top + h, C.alpha(N.blue, 0.5f), C.alpha(N.violet, 0.14f), Shader.TileMode.CLAMP)
            c.drawPath(band, p); p.shader = null
            if (seg.size == 1) { p.style = Paint.Style.FILL; p.color = N.cyan; c.drawCircle(x(seg[0].ts + dataBucket / 2), y(seg[0].avg), dp(2).toFloat(), p) }
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.strokeJoin = Paint.Join.ROUND; p.color = N.cyan
            p.shader = LinearGradient(0f, top, 0f, top + h, intArrayOf(N.cyan, N.blue, N.violet), null, Shader.TileMode.CLAMP)
            c.drawPath(path, p); p.shader = null
            i = j + 1
        }
        c.restore()

        // punct „acum”
        if (live) vis.lastOrNull()?.let { b ->
            p.style = Paint.Style.FILL; p.color = C.text
            c.drawCircle(x(b.ts + dataBucket / 2).coerceAtMost(left + w - dp(3)), y(b.avg), dp(3.5f).toFloat(), p)
        }

        // balonul pentru atingere
        sel?.let { b ->
            val xx = x(b.ts + dataBucket / 2)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = C.alpha(C.text, 0.5f)
            c.drawLine(xx, top, xx, top + h, p)
            p.style = Paint.Style.FILL; p.color = N.cyan; c.drawCircle(xx, y(b.avg), dp(4).toFloat(), p)
            val tf = SimpleDateFormat(if (span > 2 * DAY) "d MMM HH:mm" else "HH:mm", RO)
            val l1 = tf.format(Date(b.ts)) + if (dataBucket >= 60_000) "–" + SimpleDateFormat("HH:mm", RO).format(Date(b.ts + dataBucket)) else ""
            val l2 = if (b.min == b.max) "${b.avg.roundToInt()} bpm" else "${b.avg.roundToInt()} bpm · ${b.min}–${b.max}"
            p.textSize = 11f * sd; p.typeface = BOLD
            val tw = maxOf(p.measureText(l1), p.measureText(l2)) + dp(16)
            val bx = (xx - tw / 2).coerceIn(left, left + w - tw)
            r.set(bx, top, bx + tw, top + dp(38)); p.color = C.alpha(C.bg, 0.92f)
            c.drawRoundRect(r, dp(8).toFloat(), dp(8).toFloat(), p)
            p.textAlign = Paint.Align.CENTER; p.color = C.sub; p.typeface = null
            c.drawText(l1, r.centerX(), top + dp(15), p)
            p.color = C.text; p.typeface = BOLD
            c.drawText(l2, r.centerX(), top + dp(31), p)
            p.typeface = null
        }
    }

    companion object {
        const val MIN = 60_000L
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val DEFAULT_SPAN = 10 * MIN
        /** Zoom-ul ales rămâne și după ce închizi și redeschizi panoul. */
        var savedSpan = DEFAULT_SPAN
        const val MIN_SPAN = 2 * MIN
        const val MAX_SPAN = 30 * DAY
        val STEPS = listOf(1_000L, 2_000L, 5_000L, 10_000L, 15_000L, 30_000L, MIN, 2 * MIN, 5 * MIN, 10 * MIN, 15 * MIN, 30 * MIN, HOUR, 2 * HOUR, 3 * HOUR, 6 * HOUR)
        val TICKS = listOf(MIN, 2 * MIN, 5 * MIN, 10 * MIN, 15 * MIN, 30 * MIN, HOUR, 2 * HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY, 7 * DAY)
    }
}
