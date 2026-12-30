package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ScrollView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Trasul în jos pe prima pagină (din 3.39). O coardă luminoasă se îndoaie după deget, iar luna din ea se umple; când e plină,
 * la ridicarea degetului coarda vibrează, luna sare și se citesc datele din brățară. La final apare noaptea găsită.
 * Toată mișcarea e în [step], fără animatoare, ca un gest nou să poată prelua din mers.
 */
class PullSleep(ctx: Context, private val page: ScrollView) : FrameLayout(ctx) {
    private enum class S { IDLE, DRAG, WORK, DONE, FOLD }

    /** Pornește citirea; rezultatul vine prin [finish]. */
    var onRefresh: (() -> Unit)? = null
    /** Rezultatul venit după ce pagina s-a strâns la loc. */
    var onLate: ((String, String) -> Unit)? = null
    /** Gestul e permis (există deja o pagină de arătat). */
    var ready: () -> Boolean = { true }

    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val hold = 118 * d
    private val full = 84 * d

    private var state = S.IDLE
    /** Cât e coborâtă pagina și viteza ei. */
    private var h = 0f; private var vh = 0f
    /** Săgeata coardei și locul în care e trasă. */
    private var sag = 0f; private var vsag = 0f
    private var px = 0f
    /** 0 = coarda ținută de deget, 1 = întinsă sub lună. */
    private var flat = 0f
    private var my = 0f; private var vmy = 0f
    private var fill = 0f
    private var pop = 1f; private var vpop = 0f
    private var clock = 0f; private var inState = 0f
    private var title = ""; private var sub = ""; private var good = false
    private var result: Triple<String, String, Boolean>? = null

    init { addView(page, LayoutParams(-1, -1)); setWillNotDraw(false) }

    private fun enter(s: S) { state = s; inState = 0f; run() }

    /** Noaptea găsită ([ok]) sau motivul pentru care nu e. */
    fun finish(title: String, sub: String, ok: Boolean) {
        if (state == S.WORK) { result = Triple(title, sub, ok); run() } else onLate?.invoke(title, sub)
    }

    // ------------------------------------------------------------- deget
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var id = -1; private var x0 = 0f; private var y0 = 0f; private var lastY = 0f; private var raw = 0f
    private var tick = 0; private var armed = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { id = e.getPointerId(0); x0 = e.x; y0 = e.y; lastY = e.y }
            MotionEvent.ACTION_MOVE -> return tryStart(e)
        }
        return false
    }

    private fun tryStart(e: MotionEvent): Boolean {
        if (state != S.IDLE && state != S.FOLD || page.scrollY > 0 || page.visibility != VISIBLE || !ready()) return false
        val i = e.findPointerIndex(id); if (i < 0) return false
        val dy = e.getY(i) - y0
        if (dy < slop || dy < abs(e.getX(i) - x0) * 1.2f) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        lastY = e.getY(i)
        // prinsă din mers, pagina continuă de unde e
        raw = unpull(max(h, 0f)); vh = 0f; tick = 0; armed = false; flat = 0f; result = null; pop = 1f; vpop = 0f; px = e.getX(i)
        enter(S.DRAG)
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (state != S.DRAG) { if (e.actionMasked == MotionEvent.ACTION_MOVE) tryStart(e); return true }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(id); if (i < 0) return true
                raw = (raw + e.getY(i) - lastY).coerceAtLeast(0f); lastY = e.getY(i); px = e.getX(i)
                h = pull(raw)
                val k = (h / full * 8).toInt().coerceAtMost(8)
                if (k != tick && k in 1..7) buzz(HapticFeedbackConstants.CLOCK_TICK)
                tick = k
                if (h >= full && !armed) { armed = true; vpop = 9f; buzz(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.LONG_PRESS) }
                else if (h < full * 0.92f) armed = false
                place()
            }
            MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == id) {
                val o = if (e.actionIndex == 0) 1 else 0; id = e.getPointerId(o); lastY = e.getY(o)
            }
            MotionEvent.ACTION_UP -> release(armed)
            MotionEvent.ACTION_CANCEL -> release(false)
        }
        return true
    }

    private fun release(go: Boolean) {
        vsag = 0f; vmy = if (go) -520 * d else 0f
        if (!go) { enter(S.FOLD); return }
        title = "Citesc brățara…"; sub = ""
        enter(S.WORK)
        onRefresh?.invoke()
    }

    /** Elastic: cu cât tragi mai mult, cu atât vine mai greu. */
    private fun pull(y: Float) = MAX * d * (1 - exp(-y * 0.75f / (MAX * d)))
    private fun unpull(h: Float) = -MAX * d / 0.75f * kotlin.math.ln(1 - (h / (MAX * d)).coerceAtMost(0.95f))
    private fun buzz(kind: Int) { performHapticFeedback(kind) }

    // ------------------------------------------------------------- mișcare
    private var last = 0L; private var running = false
    private val frame = object : Runnable {
        override fun run() {
            running = false
            val now = android.os.SystemClock.uptimeMillis()
            step(((now - last) / 1000f).coerceIn(0f, 0.034f)); last = now
            if (state != S.IDLE) this@PullSleep.run()
        }
    }
    private fun run() { if (running) return; running = true; if (state == S.IDLE || last == 0L || inState == 0f) last = android.os.SystemClock.uptimeMillis(); postOnAnimation(frame) }

    /** Un pas de [dt] secunde. */
    fun step(dt: Float) {
        clock += dt; inState += dt
        when (state) {
            S.WORK -> {
                val r = result
                // cel puțin o clipă de căutare, altfel rezultatul ar clipi
                if (r != null && inState > 0.9f) {
                    title = r.first; sub = r.second; good = r.third; result = null
                    if (good) { vpop = 14f; vsag = 420 * d; buzz(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS) }
                    announceForAccessibility("$title, $sub")
                    enter(S.DONE)
                } else if (r == null && inState > MAX_WORK) enter(S.FOLD)   // descărcare lungă: continuă în spate
            }
            S.DONE -> if (inState > if (good) 2.4f else 3f) enter(S.FOLD)
            S.FOLD -> if (abs(h) < 0.5f * d && abs(vh) < 8 * d) { h = 0f; vh = 0f; sag = 0f; vsag = 0f; enter(S.IDLE) }
            else -> {}
        }
        var left = dt
        while (left > 0f) { val s = minOf(left, 0.004f); left -= s; move(s) }
        place()
    }

    private fun move(s: Float) {
        val dragged = state == S.DRAG
        if (!dragged) {
            val to = if (state == S.WORK || state == S.DONE) hold else 0f
            vh += ((to - h) * 210f - vh * 2 * 0.72f * 14.5f) * s; h += vh * s
            flat += ((if (state == S.FOLD && inState < 0.02f) flat else 1f) - flat) * (s * 22f).coerceAtMost(1f)
            px += (width / 2f - px) * (s * 9f).coerceAtMost(1f)
            // coarda ciupită: ~5 oscilații pe secundă, care se sting într-o secundă
            vsag += (-sag * 1000f - vsag * 2 * 0.11f * 31.6f) * s; sag += vsag * s
            val top = if (state == S.FOLD) h * 0.36f else MOON * d
            vmy += ((top - my) * 190f - vmy * 2 * 0.5f * 13.8f) * s; my += vmy * s
        }
        val f = if (state == S.WORK || state == S.DONE) 1f else (h / full).coerceIn(0f, 1f)
        fill += (f - fill) * (s * (if (dragged) 40f else 14f)).coerceAtMost(1f)
        vpop += ((1f - pop) * 420f - vpop * 2 * 0.35f * 20.5f) * s; pop += vpop * s
    }

    private fun place() {
        if (state == S.DRAG) {
            sag = (h - 14 * d - baseY()).coerceAtLeast(0f); vsag = 0f
            my = baseY() + sag - moonR() - 3 * d; vmy = 0f
        }
        page.translationY = h
        invalidate()
    }

    private fun baseY() = h * 0.22f * (1 - flat) + (h - 10 * d) * flat
    private fun moonR() = (5f + 10f * fill) * d

    // ------------------------------------------------------------- desen
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { strokeCap = Paint.Cap.ROUND; textAlign = Paint.Align.CENTER }
    private val path = Path(); private val r = RectF()
    private var line: Shader? = null; private var lineHot: Shader? = null; private var ring: SweepGradient? = null
    private val moon = LinearGradient(-1f, -1f, 1f, 1f, 0xFFFFFFFF.toInt(), N.light, Shader.TileMode.CLAMP)
    private val halo = RadialGradient(0f, 0f, 1f, intArrayOf(C.alpha(N.violet, 0.6f), C.alpha(N.blue, 0.22f), C.alpha(N.blue, 0f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        fun grad(a: Float) = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(C.alpha(N.violet, 0f), C.alpha(N.violet, a), C.alpha(N.cyan, a), C.alpha(N.cyan, 0f)), floatArrayOf(0f, 0.25f, 0.75f, 1f), Shader.TileMode.CLAMP)
        line = grad(1f); lineHot = grad(0.22f)
        ring = SweepGradient(0f, 0f, intArrayOf(C.alpha(N.cyan, 0f), C.alpha(N.cyan, 0f), N.violet, N.cyan), floatArrayOf(0f, 0.35f, 0.8f, 1f))
        if (px == 0f) px = w / 2f
    }

    override fun dispatchDraw(c: Canvas) { if (h > 1f) sky(c); super.dispatchDraw(c) }

    private fun sky(c: Canvas) {
        val w = width.toFloat()
        val see = (h / (40 * d)).coerceIn(0f, 1f)
        c.save(); c.clipRect(0f, 0f, w, h)
        // coarda
        val b = baseY(); val low = b + sag
        path.rewind(); path.moveTo(0f, b)
        path.cubicTo(px * 0.55f, b, px - 58 * d, low, px, low)
        path.cubicTo(px + 58 * d, low, px + (w - px) * 0.45f, b, w, b)
        p.style = Paint.Style.STROKE; p.color = C.text; p.alpha = (255 * see).toInt()
        p.shader = lineHot; p.strokeWidth = 8 * d; c.drawPath(path, p)
        p.shader = line; p.strokeWidth = 2 * d; c.drawPath(path, p)
        p.shader = null
        burst(c)
        moon(c, px, my, moonR() * pop, see)
        text(c, w)
        c.restore()
        p.alpha = 255
    }

    private fun moon(c: Canvas, x: Float, y: Float, rad: Float, see: Float) {
        if (rad < 1f) return
        val dim = if (state == S.DONE && !good) 0.45f else 1f
        val glow = rad * (1.6f + 1.5f * fill + if (state == S.WORK) 0.25f * sin(clock * 5f) else 0f)
        p.style = Paint.Style.FILL
        c.save(); c.translate(x, y); c.scale(glow, glow); p.color = C.text; p.alpha = (255 * fill * see * dim).toInt(); p.shader = halo; c.drawCircle(0f, 0f, 1f, p); c.restore()
        p.shader = null; p.color = N.track; p.alpha = (255 * see).toInt(); c.drawCircle(x, y, rad, p)
        // partea luminată: de la o seceră subțire la luna plină
        c.save(); c.translate(x, y); c.scale(rad, rad)
        val k = 1 - 2 * fill.coerceIn(0.06f, 1f)
        path.rewind(); r.set(-1f, -1f, 1f, 1f); path.arcTo(r, -90f, 180f, true)
        if (abs(k) < 0.01f) path.lineTo(0f, -1f) else { r.set(-abs(k), -1f, abs(k), 1f); path.arcTo(r, 90f, if (k > 0) -180f else 180f, false) }
        path.close()
        p.color = C.text; p.shader = moon; p.alpha = (255 * see * dim).toInt(); c.drawPath(path, p); p.shader = null
        if (fill > 0.6f) {
            p.color = N.indigo; p.alpha = (46 * (fill - 0.6f) / 0.4f * dim).toInt()
            c.drawCircle(-0.3f, -0.25f, 0.2f, p); c.drawCircle(0.32f, 0.12f, 0.27f, p); c.drawCircle(-0.2f, 0.45f, 0.14f, p)
        }
        c.restore()
        // cometa care se rotește cât se citește
        if (state == S.WORK) {
            val a = (inState * 4f).coerceAtMost(1f); val o = rad + 8 * d
            c.save(); c.translate(x, y); c.rotate(inState * 400f)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * d; p.color = C.text; p.alpha = (255 * a).toInt(); p.shader = ring
            r.set(-o, -o, o, o); c.drawArc(r, 130f, 226f, false, p); p.shader = null
            p.style = Paint.Style.FILL; p.color = C.text; p.alpha = (255 * a).toInt(); c.drawCircle(o * cos(-0.07f), o * sin(-0.07f), 2.6f * d, p)
            c.restore()
        }
    }

    /** Noapte găsită: două unde și scântei care pleacă din lună. */
    private fun burst(c: Canvas) {
        if (state != S.DONE || !good) return
        for (i in 0..1) {
            val t = (inState - i * 0.13f) / 0.8f
            if (t <= 0f || t >= 1f) continue
            val e = 1 - (1 - t) * (1 - t) * (1 - t)
            p.style = Paint.Style.STROKE; p.strokeWidth = (3f - 2.4f * t) * d; p.color = if (i == 0) N.cyan else N.violet; p.alpha = (210 * (1 - t)).toInt()
            c.drawCircle(px, my, (15 + (if (i == 0) 150 else 95) * e) * d, p)
        }
        val t = inState / 1.1f
        if (t >= 1f) return
        p.style = Paint.Style.FILL
        for (i in 0 until 22) {
            val a = i * 2.39996f; val far = 42 + 46 * ((i * 37 % 22) / 22f)
            val e = 1 - (1 - t) * (1 - t) * (1 - t)
            p.color = when (i % 3) { 0 -> C.text; 1 -> N.cyan; else -> N.light }; p.alpha = (255 * sqrt(1 - t)).toInt()
            c.drawCircle(px + cos(a) * far * 1.7f * e * d, my + (sin(a) * far * 0.75f * e + 26 * t * t) * d, (1f + (i % 4) * 0.55f) * (1 - t * 0.6f) * d, p)
        }
    }

    private fun text(c: Canvas, w: Float) {
        val a = when (state) { S.WORK -> ((inState - 0.15f) * 5f).coerceIn(0f, 1f); S.DONE -> (inState * 6f).coerceIn(0f, 1f); S.FOLD -> if (title.isEmpty()) 0f else (1 - inState * 7f).coerceIn(0f, 1f); else -> 0f }
        if (a <= 0f) { if (state == S.IDLE || state == S.DRAG) { title = ""; sub = "" }; return }
        val rise = (1 - a) * 8 * d
        p.style = Paint.Style.FILL
        if (sub.isEmpty()) {
            p.typeface = BOLD; p.textSize = 13.5f * sp; p.color = N.sub; p.alpha = (255 * a).toInt(); c.drawText(title, w / 2, 88 * d + rise, p)
            return
        }
        p.typeface = BLACK; p.textSize = 18f * sp; p.color = C.text; p.alpha = (255 * a).toInt(); c.drawText(title, w / 2, 82 * d + rise, p)
        p.typeface = BOLD; p.textSize = 13f * sp; p.color = if (good) N.light else N.sub; p.alpha = (255 * a).toInt(); c.drawText(sub, w / 2, 100 * d + rise, p)
    }

    private companion object {
        /** Cel mai mult cât poate coborî pagina, în dp. */
        const val MAX = 170f
        /** Locul lunii cât timp se citește, în dp de sus. */
        const val MOON = 38f
        /** După atâtea secunde pagina se strânge, iar descărcarea continuă. */
        const val MAX_WORK = 8f
    }
}
