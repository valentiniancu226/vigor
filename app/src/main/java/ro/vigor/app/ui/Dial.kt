package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

// Piesele grafice ale paginii „Azi” (din 3.23): omul cu toți parametrii în jur și comutatorul.

/**
 * Omul din mijlocul paginii „Azi” (poza lui Valentin, assets/img/figura.webp), cu toți parametrii în jur, fiecare legat de corp cu o liniuță.
 * Inima luminează în ritmul pulsului primit de la brățară. Apăsat pe un parametru cheamă [onPick] cu locul lui.
 */
class BodyFigure(ctx: Context) : View(ctx) {
    /** [y] = unde stă cifra, ca parte din înălțime; [ax], [ay] = locul de pe corp, în pixelii pozei. */
    enum class Spot(val key: String, val title: String, val left: Boolean, val y: Float, val ax: Float, val ay: Float) {
        SLEEP("sleep", "Somn", true, 0.075f, 300f, 110f),
        RECOVERY("recovery", "Recuperare", true, 0.215f, 205f, 482f),
        RHR("rhr", "Repaus", true, 0.36f, 215f, 640f),
        TEMP("temp", "Piele", true, 0.51f, 105f, 850f),
        ENERGY("stress", "Energie", true, 0.67f, 262f, 945f),
        AGE("age", "Vârsta", true, 0.93f, 235f, 1330f),
        SPO2("spo2", "SpO₂", false, 0.075f, 508f, 232f),
        RESP("resp", "Respirație", false, 0.205f, 440f, 425f),
        PULSE("pulse", "Puls", false, 0.335f, HEART_X, HEART_Y),
        HRV("hrv", "HRV", false, 0.465f, 536f, 645f),
        LOAD("load", "Cardio", false, 0.60f, 520f, 850f),
        EFFORT("effort", "Efort", false, 0.745f, 545f, 1110f),
        ACTIVE("active", "Activ", false, 0.93f, 545f, 1340f),
    }
    private class Val(var text: String, var unit: String, var color: Int)

    private val vals = Spot.values().associateWith { Val("–", "", C.sub) }
    fun set(s: Spot, text: String, unit: String, color: Int) {
        val v = vals.getValue(s); val col = if (text == "–") C.sub else color; val u = if (text == "–") "" else unit
        if (v.text == text && v.unit == u && v.color == col) return
        v.text = text; v.unit = u; v.color = col
        contentDescription = vals.entries.joinToString(", ") { (k, x) -> "${k.title} ${x.text}${x.unit}" }
        invalidate()
    }
    /** Pulsul în ritmul căruia bate inima; 0 = stinsă. */
    var bpm = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var onPick: ((Spot) -> Unit)? = null

    private val img = ctx.assets.open("img/figura.webp").use { android.graphics.BitmapFactory.decodeStream(it) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    private var room = Int.MAX_VALUE
    /** Cât loc are pe înălțime; true = trebuie măsurat din nou. */
    fun fitTo(h: Int): Boolean { val v = h.coerceAtLeast(dp(470)); if (v == room) return false; room = v; forceLayout(); (parent as? View)?.forceLayout(); return true }
    override fun onMeasure(w: Int, h: Int) { val width = MeasureSpec.getSize(w); setMeasuredDimension(width, minOf(dp(760), room)) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // corpul lasă pe fiecare parte loc de cifre: lățimea lui (720 din cei 800 px ai pozei) e cel mult ecranul fără 2 × 58 dp
        val k = minOf(h / img.height.toFloat(), (w - 2 * dp(58)) / 720f)
        val iw = img.width * k; val ih = img.height * k; val top = (h - ih) * 0.5f
        r.set((w - iw) / 2, top, (w + iw) / 2, top + ih)
        glow.shader = android.graphics.RadialGradient(r.left + HEART_X * k, r.top + HEART_Y * k, 105 * k,
            intArrayOf(C.alpha(C.red, 0.75f), C.alpha(C.red, 0.25f), C.alpha(C.red, 0f)), floatArrayOf(0f, 0.45f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }

    private fun baseY(s: Spot) = r.top + r.height() * s.y

    override fun onDraw(c: Canvas) {
        val k = r.height() / img.height
        c.drawBitmap(img, null, r, p)
        if (bpm > 0) {
            // o bătaie: aprindere scurtă, apoi stingere
            val t = (android.os.SystemClock.uptimeMillis() % (60_000L / bpm)) / (60_000f / bpm)
            glow.alpha = (255 * (0.15f + 0.85f * kotlin.math.exp(-t * 5f) * (t * 12f).coerceAtMost(1f))).toInt()
            c.drawCircle(r.left + HEART_X * k, r.top + HEART_Y * k, 105 * k, glow)
        }
        val sp = resources.displayMetrics.scaledDensity
        for ((s, v) in vals) {
            val y = baseY(s)
            p.shader = null
            p.textAlign = Paint.Align.LEFT; p.style = Paint.Style.FILL
            p.typeface = BLACK; p.textSize = 21f * sp; p.letterSpacing = -0.02f
            val vw = p.measureText(v.text)
            p.typeface = BOLD; p.textSize = 11.5f * sp; p.letterSpacing = 0f
            val uw = if (v.unit.isEmpty()) 0f else p.measureText(v.unit) + dp(2)
            p.typeface = Fonts.regular; p.textSize = 12.5f * sp
            val nw = p.measureText(s.title); val tw = maxOf(vw + uw, nw)
            val x = if (s.left) 0f else width - tw
            p.color = C.alpha(C.text, 0.85f); c.drawText(s.title, x, y - dp(22), p)
            p.color = v.color
            if (uw > 0) { p.typeface = BOLD; p.textSize = 11.5f * sp; c.drawText(v.unit, x + vw + dp(2), y, p) }
            p.typeface = BLACK; p.textSize = 21f * sp; p.letterSpacing = -0.02f
            c.drawText(v.text, x, y, p); p.letterSpacing = 0f
            // liniuța până la corp: pornește orizontal de lângă cifră, în culoarea parametrului
            val ax = r.left + s.ax * k; val ay = r.top + s.ay * k; val ly = y - dp(7)
            val x0 = if (s.left) vw + uw + dp(6) else x - dp(6)
            val x1 = if (s.left) x0 + dp(8) else x0 - dp(8)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.1f).toFloat()
            p.shader = android.graphics.LinearGradient(x0, ly, ax, ay, C.alpha(v.color, 0.55f), C.alpha(C.text, 0.85f), android.graphics.Shader.TileMode.CLAMP)
            c.drawLine(x0, ly, x1, ly, p); c.drawLine(x1, ly, ax, ay, p); p.shader = null
            p.style = Paint.Style.FILL
            p.color = C.alpha(v.color, 0.35f); c.drawCircle(ax, ay, dp(5).toFloat(), p)
            p.color = C.text; c.drawCircle(ax, ay, dp(2.3f).toFloat(), p)
        }
        if (bpm > 0 && isShown) postInvalidateDelayed(33)
    }

    private var tx = 0f; private var ty = 0f
    init { setOnClickListener { spotAt(tx, ty)?.let { onPick?.invoke(it) } } }
    override fun onTouchEvent(e: MotionEvent): Boolean { tx = e.x; ty = e.y; return super.onTouchEvent(e) }
    /** Cel mai apropiat parametru de pe partea apăsată, dacă e destul de aproape. */
    private fun spotAt(x: Float, y: Float): Spot? {
        val side = if (x < width * 0.27f) true else if (x > width * 0.73f) false else return null
        return Spot.values().filter { it.left == side }.minByOrNull { abs(baseY(it) - dp(14) - y) }?.takeIf { abs(baseY(it) - dp(14) - y) < dp(42) }
    }

    companion object {
        // locul inimii în poză, în pixelii ei
        private const val HEART_X = 518f
        private const val HEART_Y = 606f
    }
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
        p.color = if (on) N.violet else 0xFF2A2D45.toInt()
        c.drawRoundRect(0f, top, width.toFloat(), top + h, h / 2, h / 2, p)
        p.color = C.text
        c.drawCircle(if (on) width - h / 2 else h / 2, height / 2f, h / 2 - dp(3), p)
    }
}
