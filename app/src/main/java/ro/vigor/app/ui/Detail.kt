package ro.vigor.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ComposeShader
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Ecranul unui parametru (din 3.32): inel luminos sus, grafic fin mov–albastru, trei casete mici și restul detaliilor.
// Culorile sunt cele din poza aleasă de Valentin (25.12).

/** Culorile ecranelor de detaliu. */
object N {
    const val bg = 0xFF05060F.toInt()
    const val violet = 0xFF8B45F7.toInt()
    const val indigo = 0xFF4A2BD6.toInt()
    const val blue = 0xFF2F7BFF.toInt()
    const val cyan = 0xFF22CDF8.toInt()
    const val red = 0xFFFF3B52.toInt()
    const val light = 0xFF8CC4FF.toInt()
    const val sub = 0xFF9A9FB8.toInt()
    const val track = 0xFF1B1D33.toInt()
}

/** Bleumarin aproape negru, cu o lumină mov în stânga și una albastră în dreapta inelului. */
class NightBg(private val d: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var a: Shader? = null; private var b: Shader? = null
    override fun onBoundsChange(r: android.graphics.Rect) {
        fun glow(x: Float, c: Int) = RadialGradient(x, 210 * d, 250 * d, intArrayOf(C.alpha(c, 0.20f), C.alpha(c, 0.07f), C.alpha(c, 0f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        a = glow(r.width() * 0.22f, N.violet); b = glow(r.width() * 0.78f, N.blue)
    }
    override fun draw(c: Canvas) {
        c.drawColor(N.bg)
        p.shader = a; c.drawRect(bounds, p); p.shader = b; c.drawRect(bounds, p)
    }
    override fun setAlpha(x: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("cerut de Drawable") override fun getOpacity() = PixelFormat.OPAQUE
}

/** Sticlă mată: puțin mai luminoasă sus, cu marginea care prinde lumina în colțul din stânga sus. [tint] = o umbră de culoare. */
class Glass(private val d: Float, private val radius: Float = 18f, private val tint: Int = 0) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val r = RectF()
    private var fill: Shader? = null; private var edge: Shader? = null
    override fun onBoundsChange(b: android.graphics.Rect) {
        val w = b.width().toFloat(); val h = b.height().toFloat()
        r.set(b); r.inset(d / 2, d / 2)
        val t = if (tint == 0) 0xFF8A8FC0.toInt() else tint
        fill = LinearGradient(0f, 0f, 0f, h, C.alpha(t, 0.13f), C.alpha(t, 0.06f), Shader.TileMode.CLAMP)
        edge = LinearGradient(0f, 0f, w, h, intArrayOf(C.alpha(C.text, 0.26f), C.alpha(t, 0.10f), C.alpha(t, 0.22f)), null, Shader.TileMode.CLAMP)
    }
    override fun draw(c: Canvas) {
        p.style = Paint.Style.FILL; p.shader = fill; c.drawRoundRect(r, radius * d, radius * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = d; p.shader = edge; c.drawRoundRect(r, radius * d, radius * d, p)
    }
    override fun setAlpha(x: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("cerut de Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
fun Context.glass(radius: Float = 18f, tint: Int = 0) = Glass(resources.displayMetrics.density, radius, tint)

/** Inelul mare: albastru deschis de sus în jos, apoi mov, cu lumină difuză în jur. */
class GlowRing(ctx: Context) : View(ctx) {
    private var value = "–"; private var unit = ""; private var name = ""; private var pill = ""; private var side = ""
    /** Nu există nicio valoare de arătat. */
    val empty get() = value == "–"
    private var to = 0f; private var from = 0f; private var now = 0f
    private var anim: ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val r = RectF()

    /** [f] = cât e plin (0–1). */
    fun set(value: String, unit: String, name: String, pill: String, side: String, f: Float) {
        this.value = value; this.unit = unit; this.name = name; this.pill = pill; this.side = side
        contentDescription = listOf(name, value + unit, pill, side).filter { it.isNotEmpty() }.joinToString(", ")
        if (to != f.coerceIn(0f, 1f)) { to = f.coerceIn(0f, 1f); run() }
        invalidate()
    }
    /** Pornește umplerea de la zero (la deschiderea ecranului). */
    fun reset() { anim?.cancel(); to = 0f; now = 0f }
    private fun run() {
        anim?.cancel(); from = now
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000; interpolator = PathInterpolator(0.2f, 0f, 0.1f, 1f)
            addUpdateListener { now = from + (to - from) * (it.animatedValue as Float); invalidate() }
            start()
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(276))

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val rad = dp(98).toFloat(); val sw = dp(11).toFloat()
        val sp = resources.displayMetrics.scaledDensity
        val m = Matrix().apply { setRotate(-90f, cx, cy) }
        val f = now
        // lumina: un halou care se stinge lin în afară și înăuntru, cu aceeași culoare ca inelul
        val end = rad + dp(40)
        fun at(x: Float) = (x / end).coerceIn(0f, 1f)
        val mask = RadialGradient(cx, cy, end,
            intArrayOf(C.alpha(C.text, 0f), C.alpha(C.text, 0f), C.alpha(C.text, 0.16f), C.alpha(C.text, 0.42f), C.alpha(C.text, 0.15f), C.alpha(C.text, 0.05f), C.alpha(C.text, 0f)),
            floatArrayOf(0f, at(rad - dp(34)), at(rad - dp(12)), at(rad), at(rad + dp(12)), at(rad + dp(24)), 1f), Shader.TileMode.CLAMP)
        val halo = SweepGradient(cx, cy, intArrayOf(N.cyan, N.blue, N.indigo, N.violet, N.cyan), floatArrayOf(0f, 0.38f, 0.6f, 0.88f, 1f)).apply { setLocalMatrix(m) }
        p.style = Paint.Style.FILL; p.alpha = 255; p.shader = ComposeShader(halo, mask, PorterDuff.Mode.DST_IN)
        c.drawCircle(cx, cy, end, p); p.shader = null
        // discul și cercul subțire din afară
        p.color = C.alpha(N.bg, 0.55f); c.drawCircle(cx, cy, rad - sw / 2, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = C.alpha(N.light, 0.22f); c.drawCircle(cx, cy, rad + dp(24), p)
        p.strokeWidth = sw; p.color = C.alpha(0xFF3A3E6B.toInt(), 0.55f); c.drawCircle(cx, cy, rad, p)
        if (f > 0.003f) {
            r.set(cx - rad, cy - rad, cx + rad, cy + rad)
            // culorile se întind pe cât e plin, ca la capăt să fie mereu mov
            p.alpha = 255
            p.shader = SweepGradient(cx, cy, intArrayOf(N.cyan, N.cyan, N.blue, N.violet, N.violet, N.cyan),
                floatArrayOf(0f, f * 0.3f, f * 0.62f, f * 0.9f, minOf(0.985f, f + (1 - f) * 0.5f), 1f)).apply { setLocalMatrix(m) }
            p.strokeCap = Paint.Cap.BUTT; c.drawArc(r, -90f, 360f * f, false, p); p.shader = null
            // capetele rotunde, desenate separat, ca degradeul să nu se rupă la început
            p.style = Paint.Style.FILL
            fun cap(deg: Float, col: Int) { val a = Math.toRadians(deg.toDouble()); p.color = col; c.drawCircle(cx + rad * cos(a).toFloat(), cy + rad * sin(a).toFloat(), sw / 2, p) }
            cap(-90f + 360f * f, N.violet); cap(-90f, N.cyan)
        }
        // cifra, numele, eticheta
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.LEFT; p.typeface = BLACK; p.color = C.text; p.letterSpacing = -0.02f
        p.textSize = 46f * sp; val vw = p.measureText(value)
        p.textSize = 22f * sp; val uw = if (unit.isEmpty()) 0f else p.measureText(unit) + dp(2)
        val x0 = cx - (vw + uw) / 2; val base = cy - dp(2)
        c.drawText(unit, x0 + vw + dp(2), base, p)
        p.textSize = 46f * sp; c.drawText(value, x0, base, p); p.letterSpacing = 0f
        p.textAlign = Paint.Align.CENTER; p.typeface = BOLD; p.textSize = 15f * sp; c.drawText(name, cx, base + dp(24), p)
        p.textSize = 12f * sp
        val pw = if (pill.isEmpty()) 0f else p.measureText(pill) + dp(20)
        val sdw = if (side.isEmpty()) 0f else p.measureText(side)
        val gap = if (pw > 0 && sdw > 0) dp(8) else 0
        val l = cx - (pw + gap + sdw) / 2; val py = base + dp(50)
        if (pw > 0) {
            r.set(l, py - dp(12), l + pw, py + dp(12))
            p.color = C.alpha(N.violet, 0.28f); c.drawRoundRect(r, dp(12).toFloat(), dp(12).toFloat(), p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = N.violet; c.drawRoundRect(r, dp(12).toFloat(), dp(12).toFloat(), p)
            p.style = Paint.Style.FILL; p.color = C.text; c.drawText(pill, r.centerX(), py + dp(4), p)
        }
        p.textAlign = Paint.Align.LEFT; p.color = C.text; c.drawText(side, l + pw + gap, py + dp(4), p)
    }
}

/**
 * Graficul fin: o linie curbă, fără colțuri, mov jos și albastru deschis sus, cu umplere care se stinge.
 * Curba trece exact prin valorile măsurate și nu le depășește.
 */
class SmoothChart(ctx: Context) : View(ctx) {
    var values: List<Float?> = emptyList(); set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList(); set(v) { field = v; invalidate() }
    /** Linii drepte de la o valoare la alta, în loc de curbă. */
    var straight = false
    var minY: Float? = null; var maxY: Float? = null
    /** linia întreruptă a mediei */
    var baseline: Float? = null; set(v) { field = v; invalidate() }
    var format: (Float) -> String = { "%.0f".format(it) }
    /** denumirile din stânga, în locul cifrelor: (valoare, nume) */
    var levels: List<Pair<Float, String>> = emptyList()
    /** peste această valoare linia e roșie (treaz, în graficul somnului) */
    var redAbove: Float? = null
    /** câte valori lipsă la rând rupe linia */
    var maxGap = 3
    /** punctul ales; se vede mereu */
    var sel = -1; set(v) { field = v; invalidate() }
    /** apăsat pe un punct, după ce s-a ridicat degetul */
    var onPick: ((Int) -> Unit)? = null
    val scrub = Scrub(this)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val line = Path(); private val area = Path()

    private fun left() = if (levels.isNotEmpty()) dp(56).toFloat() else dp(34).toFloat()
    private fun right() = width - dp(6).toFloat()
    private fun x(i: Int) = left() + if (values.size <= 1) 0f else i * (right() - left()) / (values.size - 1)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val n = values.size
        val used = scrub.touch(e, n) { px -> ((px - left()) / (right() - left()) * (n - 1)).let { Math.round(it) } }
        if (used && e.actionMasked == MotionEvent.ACTION_UP) { val i = scrub.sel; if (i in 0 until n) onPick?.let { f -> post { f(i) } } }
        return used || super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val sp = resources.displayMetrics.scaledDensity
        val top = dp(14).toFloat(); val bottom = height - (if (labels.isEmpty()) dp(6) else dp(24)).toFloat()
        val pts = values.withIndex().filter { it.value != null }.map { it.index to it.value!! }
        p.shader = null; p.pathEffect = null
        if (pts.isEmpty()) {
            p.style = Paint.Style.FILL; p.typeface = Fonts.regular; p.textSize = 12.5f * sp; p.color = N.sub; p.textAlign = Paint.Align.CENTER
            c.drawText("Nu sunt încă date", width / 2f, height / 2f, p); return
        }
        val all = pts.map { it.second } + listOfNotNull(baseline)
        val span = (all.max() - all.min()).coerceAtLeast(0.5f)
        val lo = minY ?: (all.min() - span * 0.25f); val hi = maxY ?: (all.max() + span * 0.18f)
        fun y(v: Float) = bottom - (bottom - top) * ((v - lo) / (hi - lo).coerceAtLeast(0.001f)).coerceIn(0f, 1f)

        // scara
        p.textSize = 11f * sp; p.typeface = Fonts.regular
        val marks = levels.ifEmpty { ticks(lo, hi).map { it to format(it) } }
        for ((v, s) in marks) {
            val yy = y(v)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = C.alpha(N.light, 0.07f); c.drawLine(left(), yy, right(), yy, p)
            p.style = Paint.Style.FILL; p.color = N.sub; p.textAlign = Paint.Align.LEFT; c.drawText(s, 0f, yy + p.textSize / 3, p)
        }
        labels.forEachIndexed { i, s -> if (s.isNotEmpty()) {
            val tw = p.measureText(s) / 2; p.textAlign = Paint.Align.CENTER; p.color = N.sub
            c.drawText(s, x(i).coerceIn(left() + tw - dp(6), right() - tw + dp(6)), height - dp(4).toFloat(), p)
        } }

        // curba, pe bucăți fără goluri mari
        val runs = ArrayList<ArrayList<Pair<Int, Float>>>()
        for (q in pts) { if (runs.isEmpty() || q.first - runs.last().last().first > maxGap) runs.add(ArrayList()); runs.last().add(q) }
        val red = redAbove?.let { ((bottom - y(it)) / (bottom - top)).coerceIn(0f, 1f) }
        fun grad(a: Float, z: Float): Shader {
            fun k(col: Int, f: Float) = C.alpha(col, z + (a - z) * f)
            return if (red == null) LinearGradient(0f, bottom, 0f, top, intArrayOf(k(N.indigo, 0f), k(N.violet, 0.35f), k(N.blue, 0.75f), k(N.cyan, 1f)), floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
            else LinearGradient(0f, bottom, 0f, top, intArrayOf(k(N.indigo, 0f), k(N.violet, 0.45f), k(N.blue, 0.8f), k(N.cyan, 1f), k(N.red, 1f), k(N.red, 1f)),
                floatArrayOf(0f, red * 0.42f, red * 0.72f, red * 0.97f, minOf(1f, red * 1.1f), 1f), Shader.TileMode.CLAMP)
        }
        val fill = grad(0.62f, 0.10f); val stroke = grad(1f, 0.95f)
        for (run in runs) {
            if (run.size == 1) { p.style = Paint.Style.FILL; p.shader = stroke; c.drawCircle(x(run[0].first), y(run[0].second), dp(2.5f).toFloat(), p); p.shader = null; continue }
            curve(run.map { x(it.first) }, run.map { y(it.second) })
            area.set(line); area.lineTo(x(run.last().first), bottom); area.lineTo(x(run.first().first), bottom); area.close()
            p.style = Paint.Style.FILL; p.alpha = 255; p.shader = fill; c.drawPath(area, p)
            p.style = Paint.Style.STROKE; p.shader = stroke
            // lumina liniei: straturi tot mai late și mai slabe
            for ((w, a) in GLOW) { p.strokeWidth = dp(w).toFloat(); p.alpha = a; c.drawPath(line, p) }
            p.alpha = 255; p.strokeWidth = dp(2).toFloat(); c.drawPath(line, p); p.shader = null
        }
        baseline?.let {
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = C.alpha(C.text, 0.4f); p.pathEffect = DashPathEffect(floatArrayOf(dp(4).toFloat(), dp(5).toFloat()), 0f)
            c.drawLine(left(), y(it), right(), y(it), p); p.pathEffect = null
        }
        values.getOrNull(sel)?.let { v ->
            val px = x(sel); val py = y(v)
            p.style = Paint.Style.FILL
            p.color = C.alpha(N.cyan, 0.25f); c.drawCircle(px, py, dp(9).toFloat(), p)
            p.color = C.text; c.drawCircle(px, py, dp(4).toFloat(), p)
            p.color = N.violet; c.drawCircle(px, py, dp(2).toFloat(), p)
        }
        if (scrub.sel in values.indices) scrub.draw(c, x(scrub.sel), values[scrub.sel]?.let { y(it) }, N.violet, bottom)
    }

    /** Trepte rotunde (1, 2, 5, 10…) pentru scară. */
    private fun ticks(lo: Float, hi: Float): List<Float> {
        val raw = (hi - lo) / 4.2f
        val mag = Math.pow(10.0, kotlin.math.floor(Math.log10(raw.toDouble()))).toFloat()
        val least = if (format(0.5f).any { it == '.' || it == ',' }) 0.1f else 1f
        val step = maxOf(least, listOf(1f, 2f, 5f, 10f).first { it * mag >= raw * 0.999f } * mag)
        val first = kotlin.math.ceil(lo / step - 0.001f).toInt()
        return (0..8).map { (first + it) * step }.filter { it <= hi + step * 0.01f }
    }

    /** Curbă cubică monotonă (Fritsch–Carlson): netedă, dar fără vârfuri inventate între două valori. */
    private fun curve(xs: List<Float>, ys: List<Float>) {
        val n = xs.size
        if (straight) { line.rewind(); line.moveTo(xs[0], ys[0]); for (i in 1 until n) line.lineTo(xs[i], ys[i]); return }
        val dl = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / (xs[it + 1] - xs[it]) }
        val t = FloatArray(n) { i -> when (i) {
            0 -> dl[0]; n - 1 -> dl[n - 2]
            else -> if (dl[i - 1] * dl[i] <= 0) 0f else 2 * dl[i - 1] * dl[i] / (dl[i - 1] + dl[i])
        } }
        line.rewind(); line.moveTo(xs[0], ys[0])
        for (i in 0 until n - 1) {
            val h = (xs[i + 1] - xs[i]) / 3
            line.cubicTo(xs[i] + h, ys[i] + t[i] * h, xs[i + 1] - h, ys[i + 1] - t[i + 1] * h, xs[i + 1], ys[i + 1])
        }
    }
    private companion object { val GLOW = listOf(11 to 12, 8 to 18, 5 to 34) }
}

/** Bară subțire de progres, cu același degrade ca graficele. */
class GlowBar(ctx: Context, private val f: Float) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val h = dp(5).toFloat(); val top = (height - h) / 2; val w = width.toFloat()
        p.shader = null; p.color = N.track; c.drawRoundRect(0f, top, w, top + h, h / 2, h / 2, p)
        val x = maxOf(h, w * f.coerceIn(0f, 1f))
        p.shader = LinearGradient(0f, 0f, x, 0f, N.violet, N.cyan, Shader.TileMode.CLAMP); c.drawRoundRect(0f, top, x, top + h, h / 2, h / 2, p)
    }
}

/** Una dintre cele trei casete de sub grafic. */
fun Context.statCard(g: G, color: Int, name: String, value: String, sub: String) = vbox(Gravity.CENTER_HORIZONTAL) {
    background = glass(16f, color)
    setPadding(dp(6), dp(14), dp(6), dp(13))
    minimumHeight = dp(122)
    add(GlyphIcon(this@statCard, g, color), dp(26), dp(26))
    fun line(s: String, size: Float, col: Int, face: android.graphics.Typeface?, top: Int) =
        add(label(s, size, col, face).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, top = top)
    line(name, 12f, 0xFFC9CCE0.toInt(), null, 8); line(value, 19f, C.text, BLACK, 1); line(sub, 11.5f, N.sub, null, 1)
}

/** Ecranul de detaliu: antet fix cu ziua arătată între două săgeți, conținutul derulează. Vine lin din dreapta, peste pagina „Azi”. [onStep]: -1 = o zi în spate, +1 = o zi în față. */
class DetailScreen(ctx: Context, private val under: View, onBack: () -> Unit, onStep: (Int) -> Unit) : FrameLayout(ctx) {
    private val title = ctx.label("", 18f, C.text, BLACK).apply { gravity = Gravity.CENTER; maxLines = 1 }
    private val day = ctx.label("", 15f, C.text, BOLD).apply { gravity = Gravity.CENTER; maxLines = 1 }
    private fun arrow(g: G, name: String, step: () -> Unit) = GlyphIcon(context, g, C.text).apply {
        background = context.glass(20f, N.violet); setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = name; setOnClickListener { step() }
    }
    private val prev = arrow(G.BACK, "Ziua dinainte") { onStep(-1) }
    private val next = arrow(G.NEXT, "Ziua următoare") { onStep(1) }
    val content = ctx.vbox { setPadding(dp(16), 0, dp(16), dp(28)) }
    private val scroll = ScrollView(ctx).apply { overScrollMode = OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false; addView(content) }
    var isOpen = false; private set
    private var touching = false
    private var pending: (() -> Unit)? = null

    init {
        background = NightBg(resources.displayMetrics.density)
        isClickable = true; visibility = View.GONE
        addView(ctx.vbox {
            add(FrameLayout(ctx).apply {
                addView(title, LayoutParams(-1, -2, Gravity.CENTER))
                addView(GlyphIcon(ctx, G.BACK, C.text).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Înapoi"; setOnClickListener { onBack() } }, LayoutParams(dp(50), dp(50), Gravity.CENTER_VERTICAL or Gravity.START))
            }, h = dp(54))
            // data are lățime fixă (cât cea mai lungă dată), ca săgețile să stea lângă ea și mereu în același loc
            add(ctx.hbox(Gravity.CENTER) {
                setPadding(0, 0, 0, dp(4))
                val w = day.paint.measureText("Mie, 30 sept 2025").toInt() + dp(14)
                add(prev, dp(40), dp(40)); add(day, w); add(next, dp(40), dp(40))
            }, LinearLayout.LayoutParams.MATCH_PARENT)
            add(scroll, h = 0, weight = 1f)
        }, LayoutParams(-1, -1))
    }

    fun title(name: String) { title.text = name }
    /** Ziua dintre săgeți; săgeata fără zi mai departe e stinsă. */
    fun day(date: String, back: Boolean, forward: Boolean) {
        day.text = date
        for ((v, on) in listOf(prev to back, next to forward)) { v.isEnabled = on; v.alpha = if (on) 1f else 0.3f }
    }

    /**
     * Rulează [change] acum sau, dacă degetul e pe ecran, imediat după ce se ridică: conținutul nu are voie să se schimbe
     * în mijlocul unei atingeri (în 3.28 așa se închidea aplicația).
     */
    fun whenIdle(change: () -> Unit) { if (touching) pending = change else change() }
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) touching = true
        val done = super.dispatchTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { touching = false; pending?.let { pending = null; it() } }
        return done
    }

    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)
    fun open() {
        scroll.scrollTo(0, 0)
        if (isOpen) return
        isOpen = true; visibility = View.VISIBLE
        alpha = 0f; translationX = under.width * 0.18f
        animate().alpha(1f).translationX(0f).setDuration(280).setInterpolator(ease).withEndAction { if (isOpen) under.visibility = View.INVISIBLE }.start()
    }
    fun close() {
        if (!isOpen) return
        isOpen = false; under.visibility = View.VISIBLE; pending = null
        animate().alpha(0f).translationX(under.width * 0.18f).setDuration(200).setInterpolator(ease).withEndAction { if (!isOpen) { visibility = View.GONE; content.removeAllViews() } }.start()
    }
}

/** Inel mic, cu o singură culoare, cifra înăuntru și numele dedesubt (obiectivele din profil). */
class MiniRing(ctx: Context, private val color: Int, private val name: String) : View(ctx) {
    private var f = 0f; private var value = "–"; private var goal = ""
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val r = RectF()
    fun set(value: String, goal: String, f: Float) { this.value = value; this.goal = goal; this.f = f.coerceIn(0f, 1f); contentDescription = "$name $value, $goal"; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(126))
    override fun onDraw(c: Canvas) {
        val sp = resources.displayMetrics.scaledDensity
        val cx = width / 2f; val cy = dp(44).toFloat(); val rad = dp(34).toFloat()
        p.style = Paint.Style.FILL; p.color = color
        p.shader = RadialGradient(cx, cy, rad + dp(12), intArrayOf(C.alpha(color, 0f), C.alpha(color, 0f), C.alpha(color, 0.34f), C.alpha(color, 0f)), floatArrayOf(0f, 0.5f, rad / (rad + dp(12)), 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rad + dp(12), p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(6).toFloat(); p.strokeCap = Paint.Cap.ROUND
        p.color = C.alpha(blend(N.track, color, 0.12f), 1f); c.drawCircle(cx, cy, rad, p)
        p.color = color; r.set(cx - rad, cy - rad, cx + rad, cy + rad); if (f > 0.004f) c.drawArc(r, -90f, 360f * f, false, p)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.color = C.text; p.typeface = BLACK; p.textSize = 16f * sp; c.drawText(value, cx, cy + dp(6), p)
        p.typeface = BOLD; p.textSize = 13f * sp; c.drawText(name, cx, dp(102).toFloat(), p)
        p.typeface = Fonts.regular; p.textSize = 11.5f * sp; p.color = N.sub; c.drawText(goal, cx, dp(119).toFloat(), p)
    }
}

/** Fața din poza de pe pagina „Azi”, într-un cerc luminos. */
class Avatar(ctx: Context) : View(ctx) {
    private val face = ctx.assets.open("img/figura.webp").use { android.graphics.BitmapFactory.decodeStream(it) }.let { android.graphics.Bitmap.createBitmap(it, 210, 0, 380, 380) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val r = RectF(); private val clip = Path()
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val rad = cx - dp(5)
        p.style = Paint.Style.FILL; p.color = N.track; c.drawCircle(cx, cx, rad, p)
        clip.rewind(); clip.addCircle(cx, cx, rad, Path.Direction.CW)
        c.save(); c.clipPath(clip); r.set(cx - rad, cx - rad * 0.94f, cx + rad, cx + rad * 1.06f); c.drawBitmap(face, null, r, p); c.restore()
        p.style = Paint.Style.STROKE; p.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), N.cyan, N.violet, Shader.TileMode.CLAMP)
        for ((w, a) in listOf(9f to 28, 5f to 60, 2f to 255)) { p.strokeWidth = dp(w).toFloat(); p.alpha = a; c.drawCircle(cx, cx, rad, p) }
        p.shader = null; p.alpha = 255
    }
}

/** Un rând din „De ce?”: punct verde = ajută, galben = trage în jos, mov = informație. */
fun Context.whyLine(l: ro.vigor.app.data.Why.Line, oneLine: Boolean = false) = hbox(android.view.Gravity.CENTER_VERTICAL) {
    add(View(context).apply { background = rounded(when (l.good) { true -> C.green; false -> C.yellow; null -> N.violet }, dp(4).toFloat()) }, dp(7), dp(7))
    add(context.label(l.text, 13.5f, C.text).apply { setPadding(dp(10), 0, 0, 0); if (oneLine) { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END } }, 0, weight = 1f)
}

/** Caseta „De ce?” de pe pagina principală: câte un hint pe rând, altul la 8 secunde. Apăsat = ecranul parametrului. */
class HintCard(ctx: Context, private val open: (String) -> Unit) : android.widget.LinearLayout(ctx) {
    class Hint(val key: String, val title: String, val lines: List<ro.vigor.app.data.Why.Line>, val maybe: Boolean)
    private val title = ctx.label("", 14f, C.text, BOLD).apply { maxLines = 1 }
    private val side = ctx.label("", 12f, N.sub)
    private val rows = ctx.vbox()
    private val body = ctx.vbox { add(ctx.hbox { add(title, 0, weight = 1f); add(side) }); add(rows, LayoutParams.MATCH_PARENT) }
    private var shownKey: String? = null
    private val next = Runnable { step() }

    var items: List<Hint> = emptyList(); set(v) {
        // întâi ce trage în jos, apoi ce ajută, la urmă informațiile
        field = v.sortedBy { h -> if (h.lines.any { it.good == false }) 0 else if (h.lines.any { it.good == true }) 1 else 2 }
        visibility = if (v.isEmpty()) GONE else VISIBLE
        // la date noi rămâne hintul care se citește acum
        field.firstOrNull { it.key == shownKey }?.let(::put) ?: field.firstOrNull()?.let(::put)
        schedule()
    }

    init {
        orientation = VERTICAL
        background = ctx.glass(); setPadding(dp(14), dp(11), dp(14), dp(12))
        // loc fix pentru două rânduri, ca omul să nu își schimbe mărimea de la un hint la altul
        minimumHeight = dp(92)
        visibility = INVISIBLE   // până vin datele
        add(body, LayoutParams.MATCH_PARENT)
        setOnClickListener { shownKey?.let(open) }
    }

    private fun put(h: Hint) {
        shownKey = h.key; title.text = h.title; side.text = if (h.maybe) "cauze posibile" else ""
        rows.removeAllViews()
        h.lines.forEach { rows.add(context.whyLine(it, true), LayoutParams.MATCH_PARENT, top = 5) }
    }
    private fun step() {
        if (items.size > 1) body.animate().alpha(0f).setDuration(220).withEndAction {
            items.getOrNull((items.indexOfFirst { it.key == shownKey } + 1) % items.size.coerceAtLeast(1))?.let(::put)
            body.animate().alpha(1f).setDuration(280).start()
        }.start()
        schedule()
    }
    private fun schedule() { removeCallbacks(next); if (isAttachedToWindow && windowVisibility == VISIBLE && items.size > 1) postDelayed(next, 8_000L) }
    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); body.animate().cancel(); body.alpha = 1f; if (v == VISIBLE) schedule() else removeCallbacks(next) }
    override fun onDetachedFromWindow() { removeCallbacks(next); super.onDetachedFromWindow() }
}
