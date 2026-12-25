package ro.vigor.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Plăcile și fereastra care iese din simbolul celei apăsate: simbolul se redesenează singur, bate de două ori, apoi din el
 * crește fereastra până acoperă toate plăcile. La închidere se strânge înapoi în simbol.
 * Fereastra are mereu înălțimea plăcilor; dacă are mai mult de arătat, conținutul se derulează înăuntrul ei.
 */
class TileWindow(ctx: Context, private val grid: View) : FrameLayout(ctx) {
    private val content = ctx.vbox { setPadding(dp(16), dp(14), dp(16), dp(16)) }
    private val panel = ScrollView(ctx).apply {
        isFillViewport = true; overScrollMode = OVER_SCROLL_NEVER; visibility = View.GONE
        // marginile estompate arată că mai e ceva de văzut
        isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(28)); isVerticalScrollBarEnabled = false
        addView(content)
    }
    /** cât a prins viață simbolul: 0 = liniștit, 1 = redesenat tot */
    private var wake = 0f
    /** cât a crescut fereastra: 0 = doar plăcile, 1 = întreagă */
    private var f = 0f
    private var icon: GlyphIcon? = null
    private var anim: ValueAnimator? = null
    var isOpen = false; private set

    private val from = Rect()
    private val r = RectF()
    private val clip = Path()
    private val seg = Path()
    private val pm = PathMeasure()
    private val pt = FloatArray(2)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val ease = PathInterpolator(0.3f, 0f, 0.1f, 1f)

    init { addView(grid, LayoutParams(-1, -2)); addView(panel, LayoutParams(-1, -2)) }

    private var touching = false
    private var pending: (() -> Unit)? = null
    /**
     * Rulează [change] acum sau, dacă degetul e pe fereastră, imediat după ce se ridică. Conținutul nu are voie să se schimbe
     * în mijlocul unei atingeri: Android anunță graficul atins, iar acesta ar cere altă schimbare peste cea începută.
     */
    fun whenIdle(change: () -> Unit) { if (touching) pending = change else change() }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) touching = true
        val done = super.dispatchTouchEvent(e)
        // degetul pe fereastră derulează fereastra, nu pagina din spate
        if (touching && isOpen) parent?.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            touching = false
            pending?.let { pending = null; it() }
        }
        return done
    }

    /** Pune conținutul în fereastră, fără animație. */
    fun fill(build: (LinearLayout) -> Unit) { content.removeAllViews(); build(content) }
    fun toTop() = panel.scrollTo(0, 0)

    private fun inGrid(v: View): Boolean {
        var x = v.parent
        while (x is View) { if (x === grid) return true; x = x.parent }
        return false
    }

    /** Deschide fereastra din simbolul [from] sau, dacă e null, din marginea de sus. */
    fun open(from: GlyphIcon?) {
        icon?.alpha = 1f
        val start = from?.takeIf(::inGrid)
        icon = start; isOpen = true; panel.visibility = View.VISIBLE
        val f0 = f
        if (start == null) run(420L) { t -> set(0f, f0 + (1 - f0) * ease.getInterpolation(t)) }
        else run(1000L) { t -> set((t / 0.55f).coerceAtMost(1f), f0 + (1 - f0) * ease.getInterpolation(((t - 0.5f) / 0.5f).coerceIn(0f, 1f))) }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        val f0 = f
        run(340L) { t -> set(1f, f0 * (1 - ease.getInterpolation(t))) }
    }

    private fun run(ms: Long, step: (Float) -> Unit) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; interpolator = LinearInterpolator()
            addUpdateListener { step(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var stopped = false
                override fun onAnimationCancel(a: Animator) { stopped = true }
                override fun onAnimationEnd(a: Animator) {
                    if (stopped) return
                    anim = null; step(1f)
                    if (!isOpen) { wake = 0f; icon?.alpha = 1f; icon = null; panel.visibility = View.GONE; content.removeAllViews() }
                }
            })
            start()
        }
    }

    private fun set(w: Float, v: Float) {
        wake = w; f = v
        icon?.alpha = 0f   // îl desenăm noi, mai jos
        // plăcile se retrag puțin în spate cât timp fereastra le acoperă
        grid.alpha = (1f - v * 1.4f).coerceIn(0f, 1f)
        grid.scaleX = 1f - 0.05f * v; grid.scaleY = grid.scaleX
        grid.visibility = if (v == 1f) View.INVISIBLE else View.VISIBLE
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        measureChild(grid, w, any)
        if (panel.visibility != View.GONE) panel.measure(w, MeasureSpec.makeMeasureSpec(grid.measuredHeight, MeasureSpec.EXACTLY))
        setMeasuredDimension(MeasureSpec.getSize(w), grid.measuredHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, rr: Int, b: Int) {
        grid.layout(0, 0, grid.measuredWidth, grid.measuredHeight)
        if (panel.visibility != View.GONE) panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
    }

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    override fun drawChild(c: Canvas, child: View, time: Long): Boolean {
        if (child !== panel) return super.drawChild(c, child, time)
        // simbolul poate lipsi din listă (somnul are cadran) sau poate dispărea când se schimbă aspectul din Setări
        val ic = icon?.takeIf(::inGrid)
        if (ic == null) from.set(width / 4, 0, width * 3 / 4, dp(24))
        else { from.set(0, 0, ic.width, ic.height); offsetDescendantRectToMyCoords(ic, from) }
        if (f > 0f) {
            val s = dp(1) / 2f
            // pornește ca un cerc în jurul simbolului
            val g = if (ic == null) 0f else dp(8).toFloat()
            r.set(mix(from.left - g, s, f), mix(from.top - g, s, f), mix(from.right + g, width - s, f), mix(from.bottom + g, height - s, f))
            val rad = minOf(mix(r.width() / 2, dp(R_CARD).toFloat(), f), minOf(r.width(), r.height()) / 2)
            p.style = Paint.Style.FILL; p.color = T.tile; c.drawRoundRect(r, rad, rad, p)
            // conținutul apare după ce fereastra a prins formă și crește odată cu ea
            val a = ((f - 0.45f) / 0.55f).coerceIn(0f, 1f)
            if (a > 0f) {
                clip.rewind(); clip.addRoundRect(r, rad, rad, Path.Direction.CW)
                val n = if (a < 1f) c.saveLayerAlpha(r, (a * 255).roundToInt()) else c.save()
                c.clipPath(clip)
                val k = (r.width() + 2 * s) / width
                c.translate(r.left - s, r.top - s); c.scale(k, k)
                super.drawChild(c, child, time)
                c.restoreToCount(n)
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(mix(1.6f, 1f, f)).toFloat()
            p.color = blend(ic?.color ?: T.tile, T.tile, f); c.drawRoundRect(r, rad, rad, p)
        }
        if (ic != null && f < 0.6f) glyph(c, ic)
        return false
    }

    /** Simbolul viu: linia lui se trage din nou, cu un punct luminos în vârf, bate de două ori, apoi crește și se topește în fereastră. */
    private fun glyph(c: Canvas, ic: GlyphIcon) {
        val beat = if (isOpen) kotlin.math.abs(sin(wake * 2 * PI)).toFloat() * 0.35f else 0f
        val k = ic.width / 24f * (1.0f + beat) * mix(1f, 5f, f / 0.6f)
        val fade = 1f - f / 0.6f
        val cx = if (f > 0f) r.centerX() else from.exactCenterX(); val cy = if (f > 0f) r.centerY() else from.exactCenterY()
        c.save(); c.translate(cx, cy)
        // lumina din spate
        p.style = Paint.Style.FILL
        for (i in 1..4) { p.color = C.alpha(ic.color, 0.07f * fade * (0.4f + beat * 1.7f)); c.drawCircle(0f, 0f, k * (8f + 4f * i), p) }
        c.scale(k, k); c.translate(-12f, -12f)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f
        p.color = C.alpha(ic.color, 0.25f * fade); c.drawPath(ic.g.path, p)
        // cât din linie s-a tras până acum
        seg.rewind(); pm.setPath(ic.g.path, false)
        var total = 0f; do total += pm.length while (pm.nextContour())
        var left = total * wake
        pm.setPath(ic.g.path, false)
        do {
            val l = pm.length
            if (left > 0f) { pm.getSegment(0f, minOf(l, left), seg, true); pm.getPosTan(minOf(l, left), pt, null) }
            left -= l
        } while (pm.nextContour() && left > 0f)
        p.color = C.alpha(ic.color, 0.3f * fade); p.strokeWidth = 4f; c.drawPath(seg, p)
        p.color = C.alpha(ic.color, fade); p.strokeWidth = 1.8f; c.drawPath(seg, p)
        for (i in ic.g.dots.indices step 3) c.drawCircle(ic.g.dots[i], ic.g.dots[i + 1], ic.g.dots[i + 2], p)
        if (wake > 0f && wake < 1f) {
            p.style = Paint.Style.FILL
            p.color = C.alpha(ic.color, 0.45f); c.drawCircle(pt[0], pt[1], 3.4f, p)
            p.color = C.text; c.drawCircle(pt[0], pt[1], 1.5f, p)
        }
        c.restore()
    }

    // cât timp se mișcă, atingerile nu ajung nici la plăci, nici la fereastră
    override fun onInterceptTouchEvent(e: MotionEvent) = anim != null
    override fun onDetachedFromWindow() { anim?.end(); super.onDetachedFromWindow() }
}
