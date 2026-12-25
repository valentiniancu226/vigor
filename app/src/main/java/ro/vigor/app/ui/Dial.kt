package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

// Piesele grafice ale paginii „Azi”: cele trei cadrane (din 3.32), omul cu cifrele zilei, barele pe zile, comutatorul.

/**
 * Omul din mijlocul paginii „Azi” (poza lui Valentin, assets/img/figura.webp), cu patru cifre în jur, legate de corp.
 * Inima luminează în ritmul pulsului primit de la brățară. Apăsat pe o cifră cheamă [onPick] cu locul ei.
 */
class BodyFigure(ctx: Context) : View(ctx) {
    enum class Spot(val title: String, val left: Boolean, val top: Boolean, val ax: Float, val ay: Float) {
        RECOVERY("Recuperare", true, true, 232f, 545f),
        PULSE("Puls", false, true, HEART_X, HEART_Y),
        ENERGY("Energie", true, false, 262f, 890f),
        EFFORT("Efort", false, false, 548f, 1130f),
    }
    private class Val(var text: String, var unit: String, var color: Int)

    private val vals = Spot.values().associateWith { Val("–", "", C.sub) }
    fun set(s: Spot, text: String, unit: String, color: Int) {
        val v = vals.getValue(s)
        if (v.text == text && v.unit == unit && v.color == color) return
        v.text = text; v.unit = unit; v.color = color
        contentDescription = vals.entries.joinToString(", ") { (k, x) -> "${k.title} ${x.text}${x.unit}" }
        invalidate()
    }
    /** Pulsul în ritmul căruia bate inima; 0 = stinsă. */
    var bpm = 0; set(v) { if (field != v) { field = v; invalidate() } }
    /** null = apăsat pe corp, nu pe o cifră */
    var onPick: ((Spot?) -> Unit)? = null

    private val img = ctx.assets.open("img/figura.webp").use { android.graphics.BitmapFactory.decodeStream(it) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    private var room = Int.MAX_VALUE
    /** Cât loc are pe înălțime; true = trebuie măsurat din nou. */
    fun fitTo(h: Int): Boolean { val v = h.coerceAtLeast(dp(300)); if (v == room) return false; room = v; forceLayout(); (parent as? View)?.forceLayout(); return true }
    override fun onMeasure(w: Int, h: Int) { val width = MeasureSpec.getSize(w); setMeasuredDimension(width, minOf(width * 1.18f, dp(470).toFloat(), room.toFloat()).toInt()) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val k = h / img.height.toFloat(); val iw = img.width * k
        r.set((w - iw) / 2, 0f, (w + iw) / 2, h.toFloat())
        glow.shader = android.graphics.RadialGradient(r.left + HEART_X * k, HEART_Y * k, 105 * k,
            intArrayOf(C.alpha(C.red, 0.75f), C.alpha(C.red, 0.25f), C.alpha(C.red, 0f)), floatArrayOf(0f, 0.45f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }

    /** Unde stă rândul cu cifra: sub nivelul umerilor, pe marginea ecranului. */
    private fun baseY(s: Spot) = height * (if (s.top) 0.27f else 0.63f)

    override fun onDraw(c: Canvas) {
        val k = r.height() / img.height
        c.drawBitmap(img, null, r, p)
        if (bpm > 0) {
            // o bătaie: aprindere scurtă, apoi stingere
            val t = (android.os.SystemClock.uptimeMillis() % (60_000L / bpm)) / (60_000f / bpm)
            glow.alpha = (255 * (0.15f + 0.85f * kotlin.math.exp(-t * 5f) * (t * 12f).coerceAtMost(1f))).toInt()
            c.drawCircle(r.left + HEART_X * k, HEART_Y * k, 105 * k, glow)
        }
        val sp = resources.displayMetrics.scaledDensity
        for ((s, v) in vals) {
            val y = baseY(s)
            p.textAlign = Paint.Align.LEFT; p.style = Paint.Style.FILL
            p.typeface = BLACK; p.textSize = 28f * sp; p.letterSpacing = 0f
            val vw = p.measureText(v.text)
            p.typeface = BOLD; p.textSize = 13f * sp; p.letterSpacing = 0f
            val uw = if (v.unit.isEmpty()) 0f else p.measureText(v.unit) + dp(3)
            p.typeface = BLACK; p.textSize = 12f * sp; p.letterSpacing = 0.07f
            val name = s.title.uppercase(RO)
            val tw = maxOf(vw + uw, p.measureText(name))
            val x = if (s.left) 0f else width - tw
            p.color = T.label; c.drawText(name, x, y - dp(27), p)
            p.color = v.color; p.textSize = 13f * sp; p.letterSpacing = 0f
            if (uw > 0) { p.typeface = BOLD; c.drawText(v.unit, x + vw + dp(3), y, p) }
            p.typeface = BLACK; p.textSize = 28f * sp; p.letterSpacing = 0f
            c.drawText(v.text, x, y, p); p.letterSpacing = 0f
            // linia până la corp
            val ax = r.left + s.ax * k; val ay = s.ay * k; val ly = y - dp(8)
            val x0 = if (s.left) vw + uw + dp(7) else x - dp(7)
            val x1 = if (s.left) x0 + dp(10) else x0 - dp(10)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = C.alpha(C.text, 0.35f)
            c.drawLine(x0, ly, x1, ly, p); c.drawLine(x1, ly, ax, ay, p)
            p.style = Paint.Style.FILL; p.color = C.text; c.drawCircle(ax, ay, dp(2f).toFloat(), p)
        }
        if (bpm > 0 && isShown) postInvalidateDelayed(33)
    }

    private var tx = 0f; private var ty = 0f
    init { setOnClickListener { onPick?.invoke(spotAt(tx, ty)) } }
    override fun onTouchEvent(e: MotionEvent): Boolean { tx = e.x; ty = e.y; return super.onTouchEvent(e) }
    private fun spotAt(x: Float, y: Float) = Spot.values().firstOrNull { s ->
        val b = baseY(s)
        y > b - dp(48) && y < b + dp(30) && if (s.left) x < width * 0.25f else x > width * 0.75f
    }

    companion object {
        // locul inimii în poză, în pixelii ei
        private const val HEART_X = 518f
        private const val HEART_Y = 606f
    }
}

/** Bare pe zile, cu cea aleasă aprinsă și valoarea ei deasupra (implicit ultima). Alegerea ajunge la [onPick]. */
class TrendBars(ctx: Context) : View(ctx) {
    var values: List<Float?> = emptyList(); set(v) { field = v; if (sel !in v.indices) sel = v.size - 1; invalidate() }
    var color = C.hrv
    var onPick: ((Int) -> Unit)? = null
    var format: (Float) -> String = { "%.0f".format(it) }
    var firstLabel = ""
    /** barele pornesc de la zero, nu de la cea mai mică valoare */
    var fromZero = false
    /** scara minimă, ca diferențele mici să nu pară mari (ex. 90–100 la oxigen) */
    var scale: ClosedFloatingPointRange<Float>? = null
    var sel = -1; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val n = values.size; if (n == 0) return
        val g = width / n.toFloat(); val bw = minOf(dp(12).toFloat(), g * 0.46f)
        val base = height - dp(22).toFloat(); val topY = dp(24).toFloat()
        val v = values.filterNotNull()
        val sc = scale
        val lo = if (fromZero) 0f else minOf(v.minOrNull() ?: 0f, sc?.start ?: Float.MAX_VALUE); val hi = maxOf(v.maxOrNull() ?: 1f, sc?.endInclusive ?: -Float.MAX_VALUE)
        val minH = if (fromZero) bw / 2 else dp(14).toFloat()
        for ((i, x) in values.withIndex()) {
            val cx = g * i + g / 2
            p.color = if (i == sel) color else IDLE
            if (x == null) { p.color = T.track; c.drawRect(cx - bw / 2, base - dp(2), cx + bw / 2, base, p); continue }
            val h = minH + (if (hi > lo) (x - lo) / (hi - lo) else 0.4f) * (base - topY - minH)
            c.drawRoundRect(cx - bw / 2, base - h, cx + bw / 2, base, dp(2).toFloat(), dp(2).toFloat(), p)
        }
        p.textSize = 12f * resources.displayMetrics.scaledDensity
        p.typeface = BLACK; p.textSize = 14f * resources.displayMetrics.scaledDensity; p.color = C.text; p.textAlign = Paint.Align.CENTER
        val t = values.getOrNull(sel)?.let(format) ?: "–"
        val half = p.measureText(t) / 2
        c.drawText(t, (g * sel + g / 2).coerceIn(half, maxOf(half, width - half)), dp(13).toFloat(), p)
        p.typeface = Fonts.num; p.textSize = 12f * resources.displayMetrics.scaledDensity; p.color = C.sub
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
            MotionEvent.ACTION_UP -> { dragging = false; pick(e.x); onPick?.invoke(sel) }
            // vine și când graficul e scos din fereastră cu degetul pe el: nu mai alege nimic (în 3.28 aici se închidea aplicația)
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }
    private companion object { const val IDLE = 0xFF3B454D.toInt() }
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

/**
 * Cadranele de sus: somnul, recuperarea (mai mare, la mijloc) și efortul. Inel subțire, cifra înăuntru, numele dedesubt.
 * Se umplu o singură dată, la prima afișare, apoi doar când se schimbă o valoare. Apăsat pe unul cheamă [onPick].
 */
class ScoreDials(ctx: Context) : View(ctx) {
    enum class D(val title: String) { SLEEP("Somn"), RECOVERY("Recuperare"), EFFORT("Efort") }
    private class V { var text = "–"; var unit = ""; var to = 0f; var from = 0f; var now = 0f; var color = C.sub }

    private val vals = D.values().associateWith { V() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var anim: android.animation.ValueAnimator? = null
    var onPick: ((D) -> Unit)? = null

    fun set(d: D, text: String, unit: String, fraction: Float, color: Int) {
        val v = vals.getValue(d); val f = fraction.coerceIn(0f, 1f)
        val moved = v.to != f
        v.text = text; v.unit = unit; v.color = color; v.to = f
        contentDescription = vals.entries.joinToString(", ") { (k, x) -> "${k.title} ${x.text}${x.unit}" }
        if (moved) run() else invalidate()
    }

    private fun run() {
        anim?.cancel()
        vals.values.forEach { it.from = it.now }
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900; interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0.1f, 1f)
            addUpdateListener { a -> val t = a.animatedValue as Float; vals.values.forEach { it.now = it.from + (it.to - it.from) * t }; invalidate() }
            start()
        }
    }
    override fun onDetachedFromWindow() { anim?.end(); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), big() + dp(30))
    private fun big() = dp(148)
    private fun small() = dp(108)
    private fun cx(d: D) = when (d) { D.SLEEP -> small() / 2f + dp(2); D.RECOVERY -> width / 2f; D.EFFORT -> width - small() / 2f - dp(2) }

    override fun onDraw(c: Canvas) {
        val sp = resources.displayMetrics.scaledDensity
        for ((d, v) in vals) {
            val mid = d == D.RECOVERY
            val size = if (mid) big() else small(); val sw = dp(if (mid) 7 else 5.5f).toFloat()
            val x = cx(d); val y = big() / 2f; val rad = (size - sw) / 2
            r.set(x - rad, y - rad, x + rad, y + rad)
            p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.strokeCap = Paint.Cap.BUTT; p.color = T.track
            c.drawCircle(x, y, rad, p)
            if (v.now > 0.002f) { p.color = v.color; p.strokeCap = Paint.Cap.ROUND; c.drawArc(r, -90f, 360f * v.now, false, p) }
            // cifra și unitatea, centrate împreună
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.LEFT; p.typeface = BLACK; p.letterSpacing = 0f
            val big = (if (mid) 47f else 31f) * sp; val little = (if (mid) 22f else 14f) * sp
            p.textSize = little; val uw = if (v.unit.isEmpty()) 0f else p.measureText(v.unit) + dp(1)
            p.textSize = big; val vw = p.measureText(v.text)
            val left = x - (vw + uw) / 2; val base = y - (p.ascent() + p.descent()) / 2
            p.color = if (v.text == "–") C.sub else C.text; c.drawText(v.text, left, base, p)
            p.textSize = little; p.color = C.sub; c.drawText(v.unit, left + vw + dp(1), base, p)
            p.textAlign = Paint.Align.CENTER; p.textSize = 12.5f * sp; p.letterSpacing = 0.07f; p.color = T.label
            c.drawText(d.title.uppercase(RO), x, big() + dp(20).toFloat(), p)
        }
    }

    private var tx = 0f
    init { setOnClickListener { onPick?.invoke(D.values().minByOrNull { abs(cx(it) - tx) }!!) } }
    override fun onTouchEvent(e: MotionEvent): Boolean { tx = e.x; return super.onTouchEvent(e) }
}

/** Punctul roșu de lângă puls: se stinge și se aprinde în ritmul lui. */
class LiveDot(ctx: Context) : View(ctx) {
    var bpm = 0; set(v) { if (field != v) { field = v; invalidate() } }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val t = if (bpm > 0) (android.os.SystemClock.uptimeMillis() % (60_000L / bpm)) / (60_000f / bpm) else 1f
        p.color = if (bpm > 0) C.alpha(C.red, 0.35f + 0.65f * kotlin.math.exp(-t * 4f)) else T.track
        c.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f, p)
        if (bpm > 0 && isShown) postInvalidateDelayed(40)
    }
}

/** Săgeata de lângă o cifră: peste sau sub media ta. 0 = ca de obicei, atunci nu se desenează nimic. */
class TrendMark(ctx: Context) : View(ctx) {
    private var dir = 0; private var color = C.sub
    fun set(dir: Int, color: Int) { this.dir = dir; this.color = color; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val path = android.graphics.Path()
    override fun onDraw(c: Canvas) {
        if (dir == 0) return
        val w = width.toFloat(); val h = w * 0.72f; val top = (height - h) / 2
        path.rewind()
        if (dir > 0) { path.moveTo(0f, top + h); path.lineTo(w, top + h); path.lineTo(w / 2, top) }
        else { path.moveTo(0f, top); path.lineTo(w, top); path.lineTo(w / 2, top + h) }
        path.close(); p.color = color; c.drawPath(path, p)
    }
}
