package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import ro.vigor.app.data.Stage

object C {
    const val bg = 0xFF0B0E11.toInt()
    const val card = 0xFF161B20.toInt()
    const val card2 = 0xFF20272D.toInt()
    const val line = 0xFF2A3239.toInt()
    const val text = 0xFFFFFFFF.toInt()
    const val sub = 0xFF8D979F.toInt()
    const val green = 0xFF2FD07A.toInt()
    const val yellow = 0xFFF2C94C.toInt()
    const val red = 0xFFFF5A5F.toInt()
    const val strain = 0xFF3E8BFF.toInt()
    const val sleep = 0xFF8C7CFF.toInt()
    const val hrv = 0xFF36D6C3.toInt()
    const val heart = 0xFFFF4D6D.toInt()
    const val deep = 0xFF5B48E8.toInt()
    const val light = 0xFF9C8CFF.toInt()
    const val rem = 0xFF4FC3F7.toInt()
    const val awake = 0xFFE6E8EC.toInt()

    fun recovery(v: Int?) = when {
        v == null -> sub
        v >= 67 -> green
        v >= 34 -> yellow
        else -> red
    }

    fun alpha(c: Int, a: Float) = Color.argb((a * 255).toInt(), Color.red(c), Color.green(c), Color.blue(c))
}

fun stageColor(s: Stage) = when (s) {
    Stage.AWAKE -> C.awake; Stage.REM -> C.rem; Stage.LIGHT -> C.light; Stage.DEEP -> C.deep
}

fun stageName(s: Stage) = when (s) {
    Stage.AWAKE -> "Treaz"; Stage.REM -> "REM"; Stage.LIGHT -> "Ușor"; Stage.DEEP -> "Profund"
}

// ---------- mic DSL pentru construirea ecranelor ----------
fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density).toInt()
fun View.dp(v: Number): Int = context.dp(v)

/**
 * Fonturile aplicației (licență OFL, incluse în assets/fonts): Onest pentru text, Barlow pentru cifre, titluri și etichete.
 * Se încarcă în VigorApp.onCreate; până atunci (sau dacă lipsește) rămâne fontul sistemului.
 */
object Fonts {
    var regular: Typeface = Typeface.DEFAULT
    var bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    var black: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    /** etichetele cu majuscule și cifrele de pe grafice */
    var num: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    /** Mărimile din cod sunt cele reale din 3.22 (1.12 era prea mare); sub [MIN] nu coboară niciun text. */
    const val SCALE = 1f
    const val MIN = 11.5f

    fun init(ctx: Context) {
        try {
            fun w(weight: Int) = Typeface.createFromAsset(ctx.assets, "fonts/Onest-$weight.ttf")
            regular = w(400); bold = w(600)
            black = Typeface.createFromAsset(ctx.assets, "fonts/Barlow-SemiBold.ttf")
            num = Typeface.createFromAsset(ctx.assets, "fonts/Barlow-Medium.ttf")
        } catch (_: Throwable) {}
    }
}

val BOLD: Typeface get() = Fonts.bold
val BLACK: Typeface get() = Fonts.black
val CONDENSED: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

fun Context.label(s: String, size: Float = 14f, color: Int = C.text, face: Typeface? = null, caps: Boolean = false) =
    TextView(this).apply {
        text = if (caps) s.uppercase() else s
        textSize = maxOf(size, Fonts.MIN) * Fonts.SCALE
        setTextColor(color)
        typeface = face ?: Fonts.regular
        if (caps) letterSpacing = 0.1f
        setLineSpacing(0f, 1.15f)
    }

/** Numele unei cifre: majuscule mici, rărite, ca pe un aparat de măsură. */
fun Context.caption(s: String, size: Float = 12.5f, color: Int = T.label) = label(s, size, color, BLACK, caps = true).apply { letterSpacing = 0.07f; maxLines = 1 }

fun Context.vbox(gravity: Int = Gravity.START, block: LinearLayout.() -> Unit = {}) =
    LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; this.gravity = gravity; block() }

fun Context.hbox(gravity: Int = Gravity.CENTER_VERTICAL, block: LinearLayout.() -> Unit = {}) =
    LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; this.gravity = gravity; block() }

fun rounded(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (stroke > 0) setStroke(stroke, strokeColor)
}

fun Context.card(title: String? = null, block: LinearLayout.() -> Unit = {}): LinearLayout = vbox {
    background = rounded(C.card, dp(R_CARD).toFloat())
    setPadding(dp(16), dp(16), dp(16), dp(16))
    if (title != null) {
        addView(label(title, 12f, C.sub, BOLD, caps = true))
        addView(space(10))
    }
    block()
}

fun Context.space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top }

/** Colțurile cardurilor și ale butoanelor (dp). */
const val R_CARD = 8
const val R_BTN = 6

/** Lățimea implicită: tot rândul într-o coloană, cât conținutul într-un rând orizontal. */
const val AUTO = -100
/** Stresul e ascuns din 3.19 (Valentin: „nu mă ajută”). true = îl readuce în ecran, jurnal și pe calculator. */
const val SHOW_STRESS = false
fun LinearLayout.add(v: View, w: Int = AUTO, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0): View {
    val ww = if (w != AUTO) w else if (orientation == LinearLayout.HORIZONTAL) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
    // un buton singur într-o coloană e cât textul lui, nu cât tot rândul
    val www = if (w == AUTO && orientation == LinearLayout.VERTICAL && v.tag == BTN) ViewGroup.LayoutParams.WRAP_CONTENT else ww
    addView(v, LinearLayout.LayoutParams(www, h, weight).apply { topMargin = v.dp(top) })
    return v
}

private const val BTN = "btn"
fun Context.button(text: String, color: Int = C.green, filled: Boolean = true, onClick: () -> Unit) = TextView(this).apply {
    this.text = text
    tag = BTN
    textSize = 13f
    typeface = BOLD
    gravity = Gravity.CENTER
    setTextColor(if (filled) brighten(color, 0.25f) else if (color == C.sub) T.label else color)
    background = if (filled) rounded(C.alpha(color, 0.18f), dp(R_BTN).toFloat()) else rounded(C.card2, dp(R_BTN).toFloat())
    minHeight = dp(36)
    setPadding(dp(14), dp(8), dp(14), dp(8))
    isClickable = true
    setOnClickListener { onClick() }
}

fun Context.pill(text: String, color: Int) = label(text, 11.5f, color, BOLD).apply {
    background = rounded(C.alpha(color, 0.15f), dp(20).toFloat())
    setPadding(dp(8), dp(3), dp(8), dp(3))
}

/** Statistică: valoare mare + unitate + etichetă. */
fun Context.stat(value: String, unit: String, labelText: String, color: Int = C.text) = vbox {
    addView(hbox(Gravity.BOTTOM) {
        addView(label(value, 24f, color, BLACK))
        if (unit.isNotEmpty()) addView(label(" $unit", 13f, C.sub).apply { setPadding(0, 0, 0, dp(3)) })
    })
    addView(label(labelText, 12f, C.sub))
}


// ---------- grafice pe care le atingi ----------
/** Selecția unui punct la atingere + balonul cu valoarea. Folosit de toate graficele. */
class Scrub(private val v: View) {
    var sel = -1
    /** Textul balonului pentru indexul i (null = nimic de arătat). */
    var tip: ((Int) -> String?)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val clear = Runnable { sel = -1; v.invalidate() }

    private var downX = 0f
    private var downY = 0f
    private var scrubbing = false

    /** Atingere scurtă = selectezi ziua; glisare orizontală = parcurgi graficul; glisare verticală = derulezi pagina. */
    fun touch(e: android.view.MotionEvent, count: Int, indexAt: (Float) -> Int): Boolean {
        if (tip == null || count == 0) return false
        val slop = android.view.ViewConfiguration.get(v.context).scaledTouchSlop
        fun select(x: Float) {
            val i = indexAt(x).coerceIn(0, count - 1)
            if (i != sel) { sel = i; v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); v.invalidate() }
        }
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; scrubbing = false; v.removeCallbacks(clear) }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!scrubbing) {
                    val dx = kotlin.math.abs(e.x - downX); val dy = kotlin.math.abs(e.y - downY)
                    if (dy > slop && dy > dx) return false
                    if (dx > slop) { scrubbing = true; v.parent?.requestDisallowInterceptTouchEvent(true) }
                }
                if (scrubbing) select(e.x)
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (!scrubbing) select(e.x)
                v.parent?.requestDisallowInterceptTouchEvent(false)
                v.postDelayed(clear, 3000)
            }
            android.view.MotionEvent.ACTION_CANCEL -> { v.parent?.requestDisallowInterceptTouchEvent(false); v.postDelayed(clear, 3000) }
        }
        return true
    }

    /** Linie verticală la x și balon deasupra; y = punctul evidențiat (sau null). */
    fun draw(c: Canvas, x: Float, y: Float?, color: Int, chartH: Float) {
        if (sel < 0) return
        val text = tip?.invoke(sel) ?: return
        val d = v.resources.displayMetrics.density
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.color = C.alpha(C.text, 0.35f); p.shader = null; p.pathEffect = null
        c.drawLine(x, 0f, x, chartH, p)
        if (y != null) {
            p.style = Paint.Style.FILL
            p.color = C.alpha(color, 0.25f); c.drawCircle(x, y, 9f * d, p)
            p.color = color; c.drawCircle(x, y, 5f * d, p)
            p.color = Color.WHITE; c.drawCircle(x, y, 2.2f * d, p)
        }
        p.style = Paint.Style.FILL; p.typeface = BOLD; p.textSize = 12f * v.resources.displayMetrics.scaledDensity; p.textAlign = Paint.Align.CENTER
        val lines = text.split("\n")
        val tw = lines.maxOf { p.measureText(it) } + 20f * d
        val th = lines.size * p.textSize * 1.25f + 10f * d
        val left = (x - tw / 2).coerceIn(0f, maxOf(0f, v.width - tw))
        r.set(left, 0f, left + tw, th)
        p.color = C.card2; c.drawRoundRect(r, 8f * d, 8f * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = C.alpha(color, 0.7f); c.drawRoundRect(r, 8f * d, 8f * d, p)
        p.style = Paint.Style.FILL
        lines.forEachIndexed { k, s ->
            p.color = if (k == 0) C.text else C.sub
            c.drawText(s, r.centerX(), 5f * d + p.textSize * (k + 1) * 1.12f, p)
        }
    }
}

// ---------- vederi desenate ----------

/** Inel circular animat: se umple treptat, cu degrade, strălucire și număr care crește. */
class RingView(ctx: Context) : View(ctx) {
    /** Ținta; desenul ajunge la ea animat. */
    var fraction = 0f; set(v) { val t = v.coerceIn(0f, 1f); if (t != field || !started) { field = t; animateTo() } }
    var color = C.green; set(v) { field = v; invalidate() }
    var value = "–"; set(v) { field = v; invalidate() }
    var unit = ""; set(v) { field = v; invalidate() }
    var strokeDp = 9f
    var valueSp = 26f

    private var shown = 0f
    private var progress = 1f
    private var started = false
    private var anim: android.animation.ValueAnimator? = null

    private fun animateTo() {
        started = true
        anim?.cancel()
        val from = shown
        val to = fraction
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1100
            interpolator = android.view.animation.DecelerateInterpolator(2.2f)
            addUpdateListener { a -> progress = a.animatedValue as Float; shown = from + (to - from) * progress; invalidate() }
            start()
        }
    }

    /** Rulează din nou umplerea de la zero (la intrarea pe ecran). */
    fun replay() { shown = 0f; animateTo() }

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = BLACK; color = C.text }
    private val unitP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = BOLD; color = C.sub }
    private val rect = RectF()
    private val m = android.graphics.Matrix()

    /** "72%" crește de la 0 la 72 odată cu inelul; textul nenumeric rămâne cum e. */
    private fun shownText(): String {
        val mt = Regex("^(-?)(\\d+)(.*)$").find(value) ?: return value
        if (progress >= 1f) return value
        val n = mt.groupValues[2].toIntOrNull() ?: return value
        return mt.groupValues[1] + (n * progress).toInt() + mt.groupValues[3]
    }

    override fun onDraw(c: Canvas) {
        val sw = dp(strokeDp).toFloat()
        val s = minOf(width, height).toFloat()
        val pad = sw * 1.6f
        val l = (width - s) / 2 + pad; val t = (height - s) / 2 + pad
        rect.set(l, t, l + s - 2 * pad, t + s - 2 * pad)
        track.strokeWidth = sw; track.color = C.alpha(C.line, 0.8f)
        c.drawArc(rect, -90f, 360f, false, track)
        val f = shown.coerceIn(0f, 1f)
        if (f > 0.002f) {
            val sweep = 360f * f
            arc.shader = null
            // strălucire: trei straturi tot mai late și mai transparente
            for ((k, a) in listOf(3.2f to 0.06f, 2.3f to 0.10f, 1.6f to 0.16f)) {
                arc.strokeWidth = sw * k; arc.color = C.alpha(color, a)
                c.drawArc(rect, -90f, sweep, false, arc)
            }
            // degrade de-a lungul inelului, de la culoarea stinsă la cea plină
            val g = android.graphics.SweepGradient(rect.centerX(), rect.centerY(),
                intArrayOf(C.alpha(color, 0.45f), color, color), floatArrayOf(0f, (f * 0.85f).coerceAtLeast(0.01f), 1f))
            m.reset(); m.postRotate(-90f, rect.centerX(), rect.centerY()); g.setLocalMatrix(m)
            arc.shader = g; arc.strokeWidth = sw; arc.color = color
            c.drawArc(rect, -90f, sweep, false, arc)
            arc.shader = null
            // punct luminos la capăt
            val ang = Math.toRadians((-90f + sweep).toDouble())
            val r = rect.width() / 2
            val ex = rect.centerX() + r * Math.cos(ang).toFloat(); val ey = rect.centerY() + r * Math.sin(ang).toFloat()
            dot.color = C.alpha(Color.WHITE, 0.85f)
            c.drawCircle(ex, ey, sw * 0.28f, dot)
        }
        txt.textSize = valueSp * resources.displayMetrics.scaledDensity
        val cy = height / 2f - (txt.descent() + txt.ascent()) / 2 - if (unit.isNotEmpty()) dp(6) else 0
        c.drawText(shownText(), width / 2f, cy, txt)
        if (unit.isNotEmpty()) {
            unitP.textSize = 11f * resources.displayMetrics.scaledDensity
            c.drawText(unit, width / 2f, cy + dp(16), unitP)
        }
    }
}

fun Context.ring(r: RingView, size: Int, caption: String) = vbox(Gravity.CENTER_HORIZONTAL) {
    add(r, dp(size), dp(size))
    add(label(caption, 11f, C.sub, BOLD, caps = true).apply { gravity = Gravity.CENTER }, top = 8)
}

/** Grafic liniar cu umplere în degrade și linie de referință opțională. */
class LineChartView(ctx: Context) : View(ctx) {
    var values: List<Float?> = emptyList(); set(v) { field = v; invalidate() }
    var color = C.hrv
    var baseline: Float? = null; set(v) { field = v; invalidate() }
    var minY: Float? = null
    var maxY: Float? = null
    var dots = false
    var labels: List<String> = emptyList(); set(v) { field = v; invalidate() }
    /** Arată valorile pe axa verticală și marchează minimul și maximul pe grafic. */
    var yAxis = false
    var unit = ""
    /** doar linia, fără caroiaj (graficul mic dintr-o placă) */
    var bare = false
    val scrub = Scrub(this)
    private var xs = FloatArray(0)
    private var ys = arrayOfNulls<Float>(0)
    private var chartH = 0f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.num }
    private val path = Path()

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean =
        scrub.touch(e, values.size) { x -> xs.indices.minByOrNull { kotlin.math.abs(xs[it] - x) } ?: 0 } || super.onTouchEvent(e)

    override fun onDraw(c: Canvas) {
        if (width < dp(40) || height < dp(20)) return
        val pts = values.withIndex().filter { it.value != null }
        val bottomPad = if (labels.isNotEmpty()) dp(18).toFloat() else 0f
        val w = width.toFloat(); val h = height - bottomPad
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = C.alpha(C.line, 0.7f); p.pathEffect = null; p.shader = null
        if (!bare) for (k in 1..3) c.drawLine(0f, h * k / 4, w, h * k / 4, p)
        if (labels.isNotEmpty()) {
            p.style = Paint.Style.FILL; p.color = C.sub; p.textSize = 10f * resources.displayMetrics.scaledDensity
            p.textAlign = Paint.Align.CENTER
            labels.forEachIndexed { i, s ->
                if (s.isEmpty()) return@forEachIndexed
                p.textAlign = when (i) { 0 -> Paint.Align.LEFT; labels.size - 1 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                c.drawText(s, if (labels.size <= 1) 0f else i * w / (labels.size - 1), height - dp(4).toFloat(), p)
            }
        }
        if (pts.size < 2) {
            if (bare) return
            p.style = Paint.Style.FILL; p.color = C.sub; p.textSize = 12f * resources.displayMetrics.scaledDensity; p.textAlign = Paint.Align.CENTER
            c.drawText("Nu sunt încă date", w / 2, h / 2, p); return
        }
        val vs = pts.map { it.value!! } + listOfNotNull(baseline)
        val span = (vs.max() - vs.min()).coerceAtLeast(1f)
        val lo = minY ?: (vs.min() - span * 0.15f)
        val hi = maxY ?: (vs.max() + span * 0.15f)
        val pad = dp(6).toFloat()
        fun x(i: Int) = pad + if (values.size <= 1) 0f else i * (w - 2 * pad) / (values.size - 1)
        fun y(v: Float) = pad + (h - 2 * pad) * (1 - (v - lo) / (hi - lo))
        xs = FloatArray(values.size) { x(it) }
        ys = Array(values.size) { i -> values[i]?.let { y(it) } }
        chartH = h
        baseline?.let {
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f).toFloat(); p.color = C.sub
            p.pathEffect = DashPathEffect(floatArrayOf(dp(5).toFloat(), dp(5).toFloat()), 0f)
            c.drawLine(0f, y(it), w, y(it), p); p.pathEffect = null
        }
        path.reset()
        // linia se întrerupe unde lipsesc date mai mult de câteva puncte (ex. luni fără brățară)
        val segs = ArrayList<MutableList<IndexedValue<Float?>>>()
        var prevI = -100
        for (pt in pts) { if (pt.index - prevI > 3 || segs.isEmpty()) segs.add(ArrayList()); segs.last().add(pt); prevI = pt.index }
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, h, C.alpha(color, 0.16f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        for (sg in segs) {
            val sp = Path()
            sg.forEachIndexed { n, pt -> if (n == 0) sp.moveTo(x(pt.index), y(pt.value!!)) else sp.lineTo(x(pt.index), y(pt.value!!)) }
            sp.lineTo(x(sg.last().index), h); sp.lineTo(x(sg.first().index), h); sp.close()
            c.drawPath(sp, p)
            sg.forEachIndexed { n, pt -> if (n == 0) path.moveTo(x(pt.index), y(pt.value!!)) else path.lineTo(x(pt.index), y(pt.value!!)) }
        }
        p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.6f).toFloat(); p.color = color; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        c.drawPath(path, p)
        if (dots) for (pt in pts) {
            p.style = Paint.Style.FILL; p.color = color; c.drawCircle(x(pt.index), y(pt.value!!), dp(2.2f).toFloat(), p)
        }
        if (yAxis) {
            p.style = Paint.Style.FILL; p.textSize = 10f * resources.displayMetrics.scaledDensity; p.textAlign = Paint.Align.LEFT
            for (k in 1..3) {
                val v = hi - (hi - lo) * k / 4f
                val yy = h * k / 4
                p.color = C.sub; c.drawText("%.0f".format(v), dp(2).toFloat(), yy - dp(3), p)
            }
            val mn = pts.minByOrNull { it.value!! }!!; val mx = pts.maxByOrNull { it.value!! }!!
            for ((pt, up) in listOf(mx to true, mn to false)) {
                val px = x(pt.index); val py = y(pt.value!!)
                p.color = C.text; c.drawCircle(px, py, dp(2.8f).toFloat(), p)
                p.color = C.text; p.typeface = BOLD
                p.textAlign = if (px > w * 0.8f) Paint.Align.RIGHT else if (px < w * 0.2f) Paint.Align.LEFT else Paint.Align.CENTER
                val txt = "%.0f".format(pt.value!!) + if (unit.isNotEmpty()) " $unit" else ""
                c.drawText((if (up) "max " else "min ") + txt, px, if (up) (py - dp(8)).coerceAtLeast(dp(11).toFloat()) else (py + dp(16)).coerceAtMost(h - dp(2)), p)
                p.typeface = Fonts.num
            }
        }
        if (scrub.sel in xs.indices) scrub.draw(c, xs[scrub.sel], ys[scrub.sel], color, chartH)
    }
}

/** Bare verticale rotunjite, fiecare cu culoarea ei, plus linie-țintă opțională. */
class BarChartView(ctx: Context) : View(ctx) {
    var values: List<Float?> = emptyList(); set(v) { field = v; invalidate() }
    var colors: List<Int> = listOf(C.sleep); set(v) { field = v; invalidate() }
    var maxY: Float? = null
    var target: Float? = null; set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList(); set(v) { field = v; invalidate() }
    val scrub = Scrub(this)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.num }
    private val r = RectF()

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean =
        scrub.touch(e, values.size) { x -> (x / (width.toFloat() / values.size.coerceAtLeast(1))).toInt() } || super.onTouchEvent(e)

    override fun onDraw(c: Canvas) {
        val n = values.size
        if (n == 0) return
        val bottomPad = if (labels.isNotEmpty()) dp(18).toFloat() else 0f
        val h = height - bottomPad
        val hi = maxY ?: ((values.filterNotNull().maxOrNull() ?: 1f) * 1.1f).coerceAtLeast(0.001f)
        val slot = width.toFloat() / n
        val bw = minOf(slot * 0.5f, dp(16).toFloat())
        val rad = minOf(bw / 2, dp(2).toFloat())
        p.style = Paint.Style.FILL
        values.forEachIndexed { i, v ->
            val left = i * slot + (slot - bw) / 2
            r.set(left, 0f, left + bw, h); p.color = C.card2; c.drawRoundRect(r, rad, rad, p)
            val bh = ((v ?: 0f) / hi).coerceIn(0f, 1f) * h
            if (v != null && bh > 0f) {
                r.set(left, h - maxOf(bh, rad * 2), left + bw, h); p.color = colors.getOrElse(i) { colors.last() }
                c.drawRoundRect(r, rad, rad, p)
            }
            if (labels.isNotEmpty()) {
                p.color = C.sub; p.textSize = 10f * resources.displayMetrics.scaledDensity
                val tw = p.measureText(labels.getOrElse(i) { "" })
                p.textAlign = Paint.Align.CENTER
                c.drawText(labels.getOrElse(i) { "" }, (left + bw / 2).coerceIn(tw / 2, width - tw / 2), height - dp(4).toFloat(), p)
            }
        }
        if (scrub.sel in values.indices) {
            val v = values[scrub.sel]
            val bh = ((v ?: 0f) / hi).coerceIn(0f, 1f) * h
            scrub.draw(c, scrub.sel * slot + slot / 2, if (v != null) h - bh else null, colors.getOrElse(scrub.sel) { colors.last() }, h)
        }
        target?.let {
            val y = h - (it / hi).coerceIn(0f, 1f) * h
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f).toFloat(); p.color = C.alpha(C.text, 0.6f)
            p.pathEffect = DashPathEffect(floatArrayOf(dp(4).toFloat(), dp(4).toFloat()), 0f)
            c.drawLine(0f, y, width.toFloat(), y, p); p.pathEffect = null
        }
    }
}

/** Hipnogramă pe patru benzi, colorată, cu tranziții în degrade și ore pe axă. */
class HypnogramView(ctx: Context) : View(ctx) {
    var stages: List<Stage> = emptyList(); set(v) { field = v; invalidate() }
    var startTs = 0L
    var endTs = 0L
    private val order = listOf(Stage.AWAKE, Stage.REM, Stage.LIGHT, Stage.DEEP)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.num }
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val labelW = dp(58).toFloat()
        val axis = if (endTs > startTs) dp(16).toFloat() else 0f
        val rowH = (height - axis) / 4f
        p.textSize = 11f * resources.displayMetrics.scaledDensity
        p.textAlign = Paint.Align.LEFT
        order.forEachIndexed { k, s ->
            p.style = Paint.Style.FILL; p.color = stageColor(s); p.typeface = BOLD
            c.drawCircle(dp(4).toFloat(), rowH * k + rowH / 2, dp(3).toFloat(), p)
            p.color = C.sub; p.typeface = Fonts.num
            c.drawText(stageName(s), dp(12).toFloat(), rowH * k + rowH / 2 + p.textSize / 3, p)
            p.color = C.alpha(C.line, 0.6f); p.strokeWidth = 1f
            c.drawLine(labelW, rowH * k + rowH / 2, width.toFloat(), rowH * k + rowH / 2, p)
        }
        if (stages.isEmpty()) return
        val w = (width - labelW) / stages.size
        // segmente consecutive din aceeași etapă = un singur bloc
        var i = 0
        var prev: Pair<Float, Int>? = null
        while (i < stages.size) {
            val s = stages[i]
            var j = i
            while (j + 1 < stages.size && stages[j + 1] == s) j++
            val y = rowH * order.indexOf(s) + rowH * 0.18f
            val x0 = labelW + i * w; val x1 = labelW + (j + 1) * w
            val col = stageColor(s)
            prev?.let { (py, pc) ->
                p.color = col
                p.shader = LinearGradient(0f, py + rowH * 0.32f, 0f, y + rowH * 0.32f, pc, col, Shader.TileMode.CLAMP)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat()
                c.drawLine(x0, py + rowH * 0.32f, x0, y + rowH * 0.32f, p); p.shader = null
            }
            p.style = Paint.Style.FILL
            p.color = col   // plin: altfel transparența de mai sus stinge și degradeul
            p.shader = LinearGradient(0f, y, 0f, y + rowH * 0.64f, col, C.alpha(col, 0.85f), Shader.TileMode.CLAMP)
            r.set(x0, y, x1 + 0.5f, y + rowH * 0.64f); c.drawRoundRect(r, dp(1.5f).toFloat(), dp(1.5f).toFloat(), p); p.shader = null
            prev = y to col
            i = j + 1
        }
        if (axis > 0) {
            p.style = Paint.Style.FILL; p.color = C.sub; p.textSize = 10f * resources.displayMetrics.scaledDensity
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = startTs; set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); add(java.util.Calendar.HOUR_OF_DAY, 1) }
            val span = (endTs - startTs).toFloat()
            val stepH = if (span > 6 * 3600_000f) 2 else 1
            p.textAlign = Paint.Align.CENTER
            while (cal.timeInMillis < endTs) {
                val x = labelW + (width - labelW) * (cal.timeInMillis - startTs) / span
                c.drawText(clock(cal.timeInMillis), x.coerceIn(labelW + dp(14), width - dp(14).toFloat()), height - dp(3).toFloat(), p)
                cal.add(java.util.Calendar.HOUR_OF_DAY, stepH)
            }
        }
    }
}

/** Bară orizontală de progres (pentru etapele somnului). */
class ProgressBarView(ctx: Context) : View(ctx) {
    var fraction = 0f; set(v) { field = v; invalidate() }
    var color = C.green
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        r.set(0f, 0f, width.toFloat(), h); p.color = C.card2; c.drawRoundRect(r, h / 2, h / 2, p)
        r.set(0f, 0f, maxOf(h, width * fraction.coerceIn(0f, 1f)), h); p.color = color; c.drawRoundRect(r, h / 2, h / 2, p)
    }
}

/** Bare colorate pentru recuperare (0–100) + linie pentru HRV, pe aceeași axă X. */
class ComboChartView(ctx: Context) : View(ctx) {
    var bars: List<Int?> = emptyList(); set(v) { field = v; invalidate() }
    var line: List<Float?> = emptyList(); set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList(); set(v) { field = v; invalidate() }
    val scrub = Scrub(this)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean =
        scrub.touch(e, bars.size) { x -> (x / (width.toFloat() / bars.size.coerceAtLeast(1))).toInt() } || super.onTouchEvent(e)

    override fun onDraw(c: Canvas) {
        val n = bars.size
        if (n == 0 || width < dp(40)) return
        val bottomPad = dp(18).toFloat()
        val h = height - bottomPad
        val slot = width.toFloat() / n
        val bw = slot * 0.5f
        p.style = Paint.Style.FILL
        bars.forEachIndexed { i, v ->
            val left = i * slot + (slot - bw) / 2
            r.set(left, 0f, left + bw, h); p.color = C.card2; c.drawRoundRect(r, dp(6).toFloat(), dp(6).toFloat(), p)
            if (v != null) {
                val bh = (v / 100f).coerceIn(0.04f, 1f) * h
                r.set(left, h - bh, left + bw, h); p.color = C.alpha(C.recovery(v), 0.85f)
                c.drawRoundRect(r, dp(6).toFloat(), dp(6).toFloat(), p)
                p.color = C.text; p.textSize = 10f * resources.displayMetrics.scaledDensity; p.textAlign = Paint.Align.CENTER
                if (bh > dp(18)) c.drawText("$v", left + bw / 2, h - bh + dp(13), p)
            }
            p.color = C.sub; p.textSize = 10f * resources.displayMetrics.scaledDensity; p.textAlign = Paint.Align.CENTER
            c.drawText(labels.getOrElse(i) { "" }, left + bw / 2, height - dp(4).toFloat(), p)
        }
        val pts = line.withIndex().filter { it.value != null }
        if (pts.size >= 2) {
            val lo = pts.minOf { it.value!! } * 0.85f; val hi = pts.maxOf { it.value!! } * 1.1f + 0.01f
            fun y(v: Float) = dp(8) + (h * 0.75f) * (1 - (v - lo) / (hi - lo))
            path.reset()
            pts.forEachIndexed { k, pt -> val x = pt.index * slot + slot / 2; if (k == 0) path.moveTo(x, y(pt.value!!)) else path.lineTo(x, y(pt.value!!)) }
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.2f).toFloat(); p.color = C.hrv; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
            c.drawPath(path, p)
            p.style = Paint.Style.FILL
            for (pt in pts) { val x = pt.index * slot + slot / 2; p.color = C.hrv; c.drawCircle(x, y(pt.value!!), dp(3.5f).toFloat(), p); p.color = C.card; c.drawCircle(x, y(pt.value!!), dp(1.6f).toFloat(), p) }
        }
        if (scrub.sel in bars.indices) scrub.draw(c, scrub.sel * slot + slot / 2, null, C.recovery(bars[scrub.sel]), h)
    }
}

/** Bandă orizontală cu etapele somnului, colorate. */
class StageStripView(ctx: Context) : View(ctx) {
    var stages: List<Stage> = emptyList(); set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        r.set(0f, 0f, width.toFloat(), h); p.color = C.card2; c.drawRoundRect(r, h / 2, h / 2, p)
        if (stages.isEmpty()) return
        val w = width.toFloat() / stages.size
        c.save()
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), h), h / 2, h / 2, Path.Direction.CW) }
        c.clipPath(clip)
        stages.forEachIndexed { i, s -> p.color = stageColor(s); c.drawRect(i * w, 0f, (i + 1) * w + 0.5f, h, p) }
        c.restore()
    }
}
