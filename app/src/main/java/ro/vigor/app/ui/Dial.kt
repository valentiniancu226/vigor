package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

// Piesele grafice ale paginii „Azi” (din 3.23): omul cu cifrele zilei, barele pe zile, comutatorul.

/**
 * Omul din mijlocul paginii „Azi” (poza lui Valentin, assets/img/figura.webp), cu patru cifre în jur, legate de corp.
 * În jurul inimii se învârte o turbină, cu viteza dată de pulsul primit de la brățară; la fiecare bătaie prinde avânt și luminează. Apăsat pe o cifră cheamă [onPick] cu locul ei.
 */
class BodyFigure(ctx: Context) : View(ctx) {
    enum class Spot(val title: String, val left: Boolean, val top: Boolean, val ax: Float, val ay: Float) {
        RECOVERY("Recuperare", true, true, 232f, 545f),
        PULSE("Puls", false, true, HEART_X + 62f, HEART_Y - 62f),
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
    /** Pulsul în ritmul căruia bate inima și se învârte turbina; 0 = stau pe loc. */
    var bpm = 0; set(v) { if (field != v) { field = v; invalidate() } }
    /** null = apăsat pe corp, nu pe o cifră */
    var onPick: ((Spot?) -> Unit)? = null

    private fun load(name: String) = context.assets.open("img/$name").use { android.graphics.BitmapFactory.decodeStream(it) }
    private val img = load("figura.webp")
    private val heartImg = load("inima.webp")
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val r = RectF()
    private val path = android.graphics.Path()

    override fun onMeasure(w: Int, h: Int) { val width = MeasureSpec.getSize(w); setMeasuredDimension(width, minOf(width * 1.12f, dp(450).toFloat()).toInt()) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val k = h / img.height.toFloat(); val iw = img.width * k
        r.set((w - iw) / 2, 0f, (w + iw) / 2, h.toFloat())
    }

    /** Unde stă rândul cu cifra: sub nivelul umerilor, pe marginea ecranului. */
    private fun baseY(s: Spot) = height * (if (s.top) 0.27f else 0.63f)

    override fun onDraw(c: Canvas) {
        val k = r.height() / img.height
        c.drawBitmap(img, null, r, p)
        if (bpm > 0) {
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (last == 0L) 0f else (now - last).coerceIn(0, 100) / 1000f
            last = now
            phase = (phase + dt * bpm / 60f) % 1f
            // o bătaie: aprindere scurtă, apoi stingere
            beat = kotlin.math.exp(-phase * 5f) * (phase * 12f).coerceAtMost(1f)
            // cam o jumătate de tur pe bătaie, cu avânt la fiecare
            angle = (angle + dt * bpm * (1.6f + 5f * beat)) % 360f
        } else { last = 0L; beat = 0f }
        turbine(c, k)
        val sp = resources.displayMetrics.scaledDensity
        for ((s, v) in vals) {
            val y = baseY(s)
            p.textAlign = Paint.Align.LEFT; p.style = Paint.Style.FILL
            p.typeface = BLACK; p.textSize = 25f * sp; p.letterSpacing = -0.02f
            val vw = p.measureText(v.text)
            p.typeface = BOLD; p.textSize = 13f * sp; p.letterSpacing = 0f
            val uw = if (v.unit.isEmpty()) 0f else p.measureText(v.unit) + dp(3)
            p.typeface = Fonts.regular
            val tw = maxOf(vw + uw, p.measureText(s.title))
            val x = if (s.left) 0f else width - tw
            p.color = C.text; c.drawText(s.title, x, y - dp(27), p)
            p.color = v.color
            if (uw > 0) { p.typeface = BOLD; c.drawText(v.unit, x + vw + dp(3), y, p) }
            p.typeface = BLACK; p.textSize = 25f * sp; p.letterSpacing = -0.02f
            c.drawText(v.text, x, y, p); p.letterSpacing = 0f
            // linia până la corp
            val ax = r.left + s.ax * k; val ay = s.ay * k; val ly = y - dp(8)
            val x0 = if (s.left) vw + uw + dp(7) else x - dp(7)
            val x1 = if (s.left) x0 + dp(10) else x0 - dp(10)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = C.alpha(C.text, 0.75f)
            c.drawLine(x0, ly, x1, ly, p); c.drawLine(x1, ly, ax, ay, p)
            p.style = Paint.Style.FILL; p.color = C.text; c.drawCircle(ax, ay, dp(2.6f).toFloat(), p)
            if (s == Spot.PULSE) {
                val u = tw / 40f; val my = y + dp(16)
                path.rewind(); path.moveTo(x, my)
                for ((px, py) in WAVE) path.lineTo(x + px * u, my + py * dp(1))
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f).toFloat(); p.color = v.color; c.drawPath(path, p)
            }
        }
        if (bpm > 0 && isShown) postInvalidateOnAnimation()
    }

    // ---- turbina ----
    private var last = 0L
    private var phase = 0f
    private var beat = 0f
    private var angle = 0f
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    /** O paletă curbată, îngustă la butuc și lată la vârf, cu centrul turbinei în origine. */
    private val blade = android.graphics.Path().apply {
        moveTo(0f, -62f); cubicTo(6f, -74f, 16f, -88f, 36f, -95f)
        cubicTo(26f, -100f, 14f, -101.5f, 4f, -101f); cubicTo(-5f, -90f, -6f, -76f, 0f, -62f); close()
    }
    private fun radial(r: Float, cols: IntArray, at: FloatArray) = android.graphics.RadialGradient(0f, 0f, r, cols, at, android.graphics.Shader.TileMode.CLAMP)
    private val well = radial(106f, intArrayOf(0xFF2A0609.toInt(), 0xFF10080B.toInt(), 0xFF060A0E.toInt()), floatArrayOf(0f, 0.6f, 1f))
    private val bladeFill = radial(102f, intArrayOf(0xFF0E3A44.toInt(), 0xFF1E8FA3.toInt(), ICE), floatArrayOf(0.6f, 0.78f, 1f))
    private val heartGlow = radial(100f, intArrayOf(C.alpha(C.red, 0.9f), C.alpha(C.red, 0.35f), C.alpha(C.red, 0f)), floatArrayOf(0f, 0.5f, 1f))
    private val comet = android.graphics.SweepGradient(0f, 0f, intArrayOf(C.alpha(ICE, 0f), C.alpha(ICE, 0f), C.alpha(ICE, 0.9f), C.text, C.alpha(ICE, 0f)), floatArrayOf(0f, 0.5f, 0.95f, 0.995f, 1f))

    /** Turbina din piept, ca la un motor cu reacție: carcasa întunecată, paletele care se învârt și inima în mijloc. */
    private fun turbine(c: Canvas, k: Float) {
        val on = if (bpm > 0) 0.8f + 0.2f * beat else 0.4f
        c.save(); c.translate(r.left + HEART_X * k, HEART_Y * k); c.scale(k * SIZE, k * SIZE)
        // carcasa
        tp.alpha = 255; tp.style = Paint.Style.FILL; tp.shader = well; c.drawCircle(0f, 0f, 106f, tp)
        // paletele, cu muchia din față luminată
        c.save(); c.rotate(angle)
        for (i in 0 until BLADES) {
            tp.style = Paint.Style.FILL; tp.shader = bladeFill; tp.alpha = (255 * on).toInt(); c.drawPath(blade, tp)
            tp.style = Paint.Style.STROKE; tp.shader = null; tp.color = C.alpha(C.text, 0.35f * on); tp.strokeWidth = 1f; c.drawPath(blade, tp)
            c.rotate(360f / BLADES)
        }
        c.restore()
        // lumina inimii cade pe palete la fiecare bătaie
        tp.style = Paint.Style.FILL; tp.shader = heartGlow; tp.alpha = if (bpm > 0) (255 * (0.3f + 0.7f * beat)).toInt() else 40
        c.drawCircle(0f, 0f, 100f, tp)
        // inelele
        tp.shader = null; tp.style = Paint.Style.STROKE
        tp.color = C.alpha(ICE, 0.22f * on); tp.strokeWidth = 10f; c.drawCircle(0f, 0f, 106f, tp)
        tp.color = C.alpha(ICE, on); tp.strokeWidth = 2.5f; c.drawCircle(0f, 0f, 106f, tp)
        tp.color = C.alpha(C.red, 0.8f * on); tp.strokeWidth = 1.8f; c.drawCircle(0f, 0f, 63f, tp)
        // dâra de lumină de pe margine
        if (bpm > 0) { c.save(); c.rotate(angle * 2f); tp.shader = comet; tp.alpha = 255; tp.strokeWidth = 5f; c.drawCircle(0f, 0f, 106f, tp); c.restore() }
        tp.shader = null; tp.alpha = 255
        // inima, care se umflă puțin la bătaie
        val h = 0.9f * (1f + 0.09f * beat); c.scale(h, h)
        c.drawBitmap(heartImg, -heartImg.width / 2f, -heartImg.height / 2f, p)
        c.restore()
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
        private const val HEART_X = 522f
        private const val HEART_Y = 602f
        /** cât din mărimea ei desenată are turbina în poză */
        private const val SIZE = 0.84f
        private const val BLADES = 12
        private const val ICE = 0xFF6FF3FF.toInt()
        private val WAVE = listOf(9f to 0f, 11f to -3f, 13f to 0f, 15f to 0f, 17f to -9f, 20f to 7f, 22f to 0f, 26f to 0f, 28f to -3f, 30f to 0f, 40f to 0f)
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
