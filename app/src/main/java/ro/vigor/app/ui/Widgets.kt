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
    const val bg = 0xFF07090C.toInt()
    const val card = 0xFF11151B.toInt()
    const val card2 = 0xFF1A2029.toInt()
    const val line = 0xFF262D38.toInt()
    const val text = 0xFFFFFFFF.toInt()
    const val sub = 0xFF8A94A6.toInt()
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

val BOLD: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
val BLACK: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
val CONDENSED: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

fun Context.label(s: String, size: Float = 14f, color: Int = C.text, face: Typeface? = null, caps: Boolean = false) =
    TextView(this).apply {
        text = if (caps) s.uppercase() else s
        textSize = size
        setTextColor(color)
        if (face != null) typeface = face
        if (caps) letterSpacing = 0.1f
        setLineSpacing(0f, 1.15f)
    }

fun Context.vbox(gravity: Int = Gravity.START, block: LinearLayout.() -> Unit = {}) =
    LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; this.gravity = gravity; block() }

fun Context.hbox(gravity: Int = Gravity.CENTER_VERTICAL, block: LinearLayout.() -> Unit = {}) =
    LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; this.gravity = gravity; block() }

fun rounded(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (stroke > 0) setStroke(stroke, strokeColor)
}

fun Context.card(title: String? = null, block: LinearLayout.() -> Unit = {}): LinearLayout = vbox {
    background = rounded(C.card, dp(18).toFloat())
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

fun LinearLayout.add(v: View, w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0): View {
    addView(v, LinearLayout.LayoutParams(w, h, weight).apply { topMargin = v.dp(top) })
    return v
}

fun Context.button(text: String, color: Int = C.green, filled: Boolean = true, onClick: () -> Unit) = TextView(this).apply {
    this.text = text.uppercase()
    textSize = 14f
    typeface = BOLD
    letterSpacing = 0.08f
    gravity = Gravity.CENTER
    setTextColor(if (filled) C.bg else color)
    background = if (filled) rounded(color, dp(26).toFloat()) else rounded(Color.TRANSPARENT, dp(26).toFloat(), dp(2), color)
    setPadding(dp(18), dp(14), dp(18), dp(14))
    isClickable = true
    setOnClickListener { onClick() }
}

fun Context.pill(text: String, color: Int) = label(text, 12f, color, BOLD).apply {
    background = rounded(C.alpha(color, 0.15f), dp(20).toFloat())
    setPadding(dp(10), dp(4), dp(10), dp(4))
}

/** Statistică: valoare mare + unitate + etichetă. */
fun Context.stat(value: String, unit: String, labelText: String, color: Int = C.text) = vbox {
    addView(hbox(Gravity.BOTTOM) {
        addView(label(value, 24f, color, BLACK))
        if (unit.isNotEmpty()) addView(label(" $unit", 13f, C.sub).apply { setPadding(0, 0, 0, dp(3)) })
    })
    addView(label(labelText, 12f, C.sub))
}

// ---------- vederi desenate ----------

/** Inel circular cu capete rotunjite și strălucire. */
class RingView(ctx: Context) : View(ctx) {
    var fraction = 0f; set(v) { field = v; invalidate() }
    var color = C.green; set(v) { field = v; invalidate() }
    var value = "–"; set(v) { field = v; invalidate() }
    var unit = ""; set(v) { field = v; invalidate() }
    var strokeDp = 9f
    var valueSp = 26f

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = BLACK; color = C.text }
    private val unitP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = BOLD; color = C.sub }
    private val rect = RectF()

    override fun onDraw(c: Canvas) {
        val sw = dp(strokeDp).toFloat()
        val s = minOf(width, height).toFloat()
        val l = (width - s) / 2 + sw; val t = (height - s) / 2 + sw
        rect.set(l, t, l + s - 2 * sw, t + s - 2 * sw)
        track.strokeWidth = sw; track.color = C.line
        c.drawArc(rect, -90f, 360f, false, track)
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) {
            arc.strokeWidth = sw * 2.4f; arc.color = C.alpha(color, 0.18f)
            c.drawArc(rect, -90f, 360f * f, false, arc)
            arc.strokeWidth = sw; arc.color = color
            c.drawArc(rect, -90f, 360f * f, false, arc)
        }
        txt.textSize = valueSp * resources.displayMetrics.scaledDensity
        val cy = height / 2f - (txt.descent() + txt.ascent()) / 2 - if (unit.isNotEmpty()) dp(6) else 0
        c.drawText(value, width / 2f, cy, txt)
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

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(c: Canvas) {
        if (width < dp(40) || height < dp(20)) return
        val pts = values.withIndex().filter { it.value != null }
        val bottomPad = if (labels.isNotEmpty()) dp(18).toFloat() else 0f
        val w = width.toFloat(); val h = height - bottomPad
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = C.alpha(C.line, 0.7f); p.pathEffect = null; p.shader = null
        for (k in 1..3) c.drawLine(0f, h * k / 4, w, h * k / 4, p)
        if (labels.isNotEmpty()) {
            p.style = Paint.Style.FILL; p.color = C.sub; p.textSize = 10f * resources.displayMetrics.scaledDensity
            p.textAlign = Paint.Align.CENTER
            labels.forEachIndexed { i, s ->
                if (s.isNotEmpty()) c.drawText(s, if (labels.size <= 1) 0f else (i * w / (labels.size - 1)).coerceIn(dp(12).toFloat(), w - dp(12)), height - dp(4).toFloat(), p)
            }
        }
        if (pts.size < 2) {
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
        baseline?.let {
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f).toFloat(); p.color = C.sub
            p.pathEffect = DashPathEffect(floatArrayOf(dp(5).toFloat(), dp(5).toFloat()), 0f)
            c.drawLine(0f, y(it), w, y(it), p); p.pathEffect = null
        }
        path.reset()
        pts.forEachIndexed { n, pt -> if (n == 0) path.moveTo(x(pt.index), y(pt.value!!)) else path.lineTo(x(pt.index), y(pt.value!!)) }
        val fill = Path(path).apply { lineTo(x(pts.last().index), h); lineTo(x(pts.first().index), h); close() }
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, h, C.alpha(color, 0.35f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawPath(fill, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.2f).toFloat(); p.color = color; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        c.drawPath(path, p)
        if (dots) for (pt in pts) {
            p.style = Paint.Style.FILL; p.color = color; c.drawCircle(x(pt.index), y(pt.value!!), dp(3.5f).toFloat(), p)
            p.color = C.card; c.drawCircle(x(pt.index), y(pt.value!!), dp(1.6f).toFloat(), p)
        }
    }
}

/** Bare verticale rotunjite, fiecare cu culoarea ei, plus linie-țintă opțională. */
class BarChartView(ctx: Context) : View(ctx) {
    var values: List<Float?> = emptyList(); set(v) { field = v; invalidate() }
    var colors: List<Int> = listOf(C.sleep); set(v) { field = v; invalidate() }
    var maxY: Float? = null
    var target: Float? = null; set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList(); set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val n = values.size
        if (n == 0) return
        val bottomPad = if (labels.isNotEmpty()) dp(18).toFloat() else 0f
        val h = height - bottomPad
        val hi = maxY ?: ((values.filterNotNull().maxOrNull() ?: 1f) * 1.1f).coerceAtLeast(0.001f)
        val slot = width.toFloat() / n
        val bw = slot * 0.6f
        p.style = Paint.Style.FILL
        values.forEachIndexed { i, v ->
            val left = i * slot + (slot - bw) / 2
            r.set(left, 0f, left + bw, h); p.color = C.card2; c.drawRoundRect(r, bw / 2, bw / 2, p)
            val bh = ((v ?: 0f) / hi).coerceIn(0f, 1f) * h
            if (v != null && bh > 0f) {
                r.set(left, h - maxOf(bh, bw), left + bw, h); p.color = colors.getOrElse(i) { colors.last() }
                c.drawRoundRect(r, bw / 2, bw / 2, p)
            }
            if (labels.isNotEmpty()) {
                p.color = C.sub; p.textSize = 10f * resources.displayMetrics.scaledDensity; p.textAlign = Paint.Align.CENTER
                c.drawText(labels.getOrElse(i) { "" }, left + bw / 2, height - dp(4).toFloat(), p)
            }
        }
        target?.let {
            val y = h - (it / hi).coerceIn(0f, 1f) * h
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f).toFloat(); p.color = C.alpha(C.text, 0.6f)
            p.pathEffect = DashPathEffect(floatArrayOf(dp(4).toFloat(), dp(4).toFloat()), 0f)
            c.drawLine(0f, y, width.toFloat(), y, p); p.pathEffect = null
        }
    }
}

/** Hipnogramă pe patru benzi. */
class HypnogramView(ctx: Context) : View(ctx) {
    var stages: List<Stage> = emptyList(); set(v) { field = v; invalidate() }
    private val order = listOf(Stage.AWAKE, Stage.REM, Stage.LIGHT, Stage.DEEP)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val labelW = dp(58).toFloat()
        val rowH = height / 4f
        p.textSize = 11f * resources.displayMetrics.scaledDensity
        p.textAlign = Paint.Align.LEFT
        order.forEachIndexed { k, s ->
            p.style = Paint.Style.FILL; p.color = C.sub
            c.drawText(stageName(s), 0f, rowH * k + rowH / 2 + p.textSize / 3, p)
            p.color = C.alpha(C.line, 0.6f); p.strokeWidth = 1f
            c.drawLine(labelW, rowH * k + rowH / 2, width.toFloat(), rowH * k + rowH / 2, p)
        }
        if (stages.isEmpty()) return
        val w = (width - labelW) / stages.size
        var prevY = -1f
        stages.forEachIndexed { i, s ->
            val y = rowH * order.indexOf(s) + rowH * 0.2f
            p.style = Paint.Style.FILL; p.color = stageColor(s)
            r.set(labelW + i * w, y, labelW + (i + 1) * w + 0.5f, y + rowH * 0.6f)
            c.drawRoundRect(r, dp(3).toFloat(), dp(3).toFloat(), p)
            if (prevY >= 0 && prevY != y) {
                p.color = C.alpha(C.sub, 0.5f); p.strokeWidth = dp(1).toFloat()
                c.drawLine(labelW + i * w, prevY + rowH * 0.3f, labelW + i * w, y + rowH * 0.3f, p)
            }
            prevY = y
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
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()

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
