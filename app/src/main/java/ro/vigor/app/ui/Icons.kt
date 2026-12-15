package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Pictograma brățării: verde cu „unde” = conectată, galben = se conectează, gri tăiat = deconectată. */
class StrapIcon(ctx: Context) : View(ctx) {
    enum class S { ON, BUSY, OFF }
    var state = S.OFF; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val col = when (state) { S.ON -> C.green; S.BUSY -> C.yellow; S.OFF -> C.sub }
        // fundal rotund
        p.style = Paint.Style.FILL; p.color = C.alpha(col, 0.16f)
        c.drawCircle(w / 2, h / 2, minOf(w, h) / 2, p)
        val u = minOf(w, h) / 24f
        val cx = w / 2 - u * 2; val cy = h / 2
        // cureaua
        p.color = col
        r.set(cx - u * 2.2f, cy - u * 8f, cx + u * 2.2f, cy + u * 8f); c.drawRoundRect(r, u * 2f, u * 2f, p)
        // corpul brățării
        r.set(cx - u * 4f, cy - u * 4f, cx + u * 4f, cy + u * 4f); c.drawRoundRect(r, u * 1.6f, u * 1.6f, p)
        p.color = C.card; c.drawCircle(cx, cy, u * 1.6f, p)
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = u * 1.5f; p.color = col
        if (state == S.OFF) {
            c.drawLine(cx + u * 5.5f, cy - u * 3f, cx + u * 10.5f, cy + u * 3f, p)
            c.drawLine(cx + u * 10.5f, cy - u * 3f, cx + u * 5.5f, cy + u * 3f, p)
        } else {
            for (k in 1..2) {
                val rr = u * (3.5f + 3f * k)
                if (state == S.BUSY && k == 2) p.alpha = 110
                r.set(cx - rr, cy - rr, cx + rr, cy + rr); c.drawArc(r, -38f, 76f, false, p)
                p.alpha = 255
            }
        }
    }
}

/** Baterie desenată, umplută și colorată după nivel. */
class BatteryIcon(ctx: Context) : View(ctx) {
    var level: Int? = null; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val bh = h * 0.5f; val top = (h - bh) / 2; val nub = w * 0.09f
        val lv = level
        val col = when { lv == null -> C.sub; lv <= 15 -> C.red; lv <= 35 -> C.yellow; else -> C.green }
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.6f).toFloat().coerceAtLeast(2f); p.color = C.alpha(C.text, 0.75f)
        val s = p.strokeWidth
        r.set(s, top, w - nub - s, top + bh); c.drawRoundRect(r, bh * 0.25f, bh * 0.25f, p)
        p.style = Paint.Style.FILL
        r.set(w - nub - s, top + bh * 0.3f, w - s * 0.5f, top + bh * 0.7f); c.drawRoundRect(r, nub / 2, nub / 2, p)
        if (lv != null) {
            p.color = col
            val inner = (w - nub - s * 2) - s * 2.4f
            r.set(s * 2.2f, top + s * 1.2f, s * 2.2f + inner * (lv.coerceIn(0, 100) / 100f).coerceAtLeast(0.06f), top + bh - s * 1.2f)
            c.drawRoundRect(r, bh * 0.15f, bh * 0.15f, p)
        }
    }
}

/** Rotița de setări colorată (gradient verde → albastru → mov). */
class GearIcon(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2; val R = minOf(w, h) / 2
        // fundal
        p.shader = null; p.style = Paint.Style.FILL; p.color = C.card2
        c.drawCircle(cx, cy, R, p)
        // roata dințată
        val outer = R * 0.72f; val inner = R * 0.54f; val teeth = 8
        path.reset()
        val steps = teeth * 4
        for (i in 0 until steps) {
            val a = Math.PI * 2 * i / steps - Math.PI / 2
            val rad = if (i % 4 == 0 || i % 4 == 1) outer else inner
            val x = cx + (rad * cos(a)).toFloat(); val y = cy + (rad * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        p.shader = LinearGradient(cx - R, cy - R, cx + R, cy + R, intArrayOf(C.green, C.strain, C.sleep), null, Shader.TileMode.CLAMP)
        c.drawPath(path, p)
        c.drawCircle(cx, cy, inner * 1.02f, p)
        p.shader = null; p.color = C.card2
        c.drawCircle(cx, cy, R * 0.22f, p)
    }
}

/**
 * Sfera verde animată a „vârstei corpului”: un inel luminos cu particule care se rotesc lent și sclipesc.
 * Varianta mică e iconița rândului; varianta mare (cu [big] = text) apare în detaliu.
 */
class AgeOrbView(ctx: Context) : View(ctx) {
    var big: String? = null; set(v) { field = v; invalidate() }
    var caption: String = ""
    var sub: String = ""
    var subColor = C.green
    var color = C.green; set(v) { field = v; glow = null; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rnd = java.util.Random(7)
    private val n = 140
    private val pr = FloatArray(n) { 0.42f + 0.58f * Math.sqrt(rnd.nextDouble()).toFloat() }
    private val pa = FloatArray(n) { (rnd.nextDouble() * Math.PI * 2).toFloat() }
    private val ps = FloatArray(n) { (0.6f + rnd.nextFloat() * 1.8f) }
    private val sp = FloatArray(n) { (0.02f + rnd.nextFloat() * 0.06f) * if (rnd.nextBoolean()) 1 else -1 }
    private val ph = FloatArray(n) { rnd.nextFloat() * 6.28f }
    private var glow: android.graphics.RadialGradient? = null
    private var glowR = 0f
    private val t0 = System.currentTimeMillis()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2; val R = minOf(w, h) / 2
        val t = (System.currentTimeMillis() - t0) / 1000f
        if (glow == null || glowR != R) {
            glowR = R
            glow = android.graphics.RadialGradient(cx, cy, R, intArrayOf(C.alpha(C.bg, 0.0f), C.alpha(color, 0.05f), C.alpha(color, 0.55f), C.alpha(color, 0.25f), C.alpha(color, 0f)),
                floatArrayOf(0f, 0.42f, 0.78f, 0.92f, 1f), Shader.TileMode.CLAMP)
        }
        p.style = Paint.Style.FILL
        p.shader = glow; c.drawCircle(cx, cy, R, p); p.shader = null
        // particule
        val unit = R / 40f
        for (i in 0 until n) {
            val a = pa[i] + sp[i] * t
            val r = pr[i] * R * 0.97f
            val tw = 0.45f + 0.55f * ((kotlin.math.sin(t * 1.7f + ph[i]) + 1f) / 2f)
            p.color = C.alpha(if (i % 5 == 0) 0xFFB8FFD6.toInt() else color, tw)
            c.drawCircle(cx + r * cos(a.toDouble()).toFloat(), cy + r * sin(a.toDouble()).toFloat(), ps[i] * unit * (if (big != null) 0.42f else 1.1f), p)
        }
        big?.let { txt ->
            p.color = C.text; p.textAlign = Paint.Align.CENTER
            p.typeface = BLACK; p.textSize = R * 0.42f
            c.drawText(txt, cx, cy + R * 0.08f, p)
            p.typeface = BOLD; p.textSize = R * 0.1f; p.color = C.alpha(C.text, 0.85f); p.letterSpacing = 0.1f
            c.drawText(caption, cx, cy + R * 0.26f, p)
            p.letterSpacing = 0f; p.color = subColor; p.textSize = R * 0.11f
            c.drawText(sub, cx, cy + R * 0.42f, p)
        }
        if (isShown) postInvalidateDelayed(if (big != null) 33L else 60L)
    }
}

/** Animații mici, continue, pentru iconițe (pornesc singure și se opresc când iconița nu mai e pe ecran). */
object IconAnim {
    fun forEmoji(e: String) = when (e) {
        "💚" -> "pulse"; "🌙" -> "sway"; "🧠" -> "breathe"; "⚡" -> "flicker"; "🔋" -> "charge"; "🏃" -> "bob"; else -> "breathe"
    }

    fun start(v: View, kind: String) {
        val list = ArrayList<android.animation.Animator>()
        fun loop(prop: String, vararg vals: Float, ms: Long, delay: Long = 0) {
            list += android.animation.ObjectAnimator.ofFloat(v, prop, *vals).apply {
                duration = ms; repeatCount = android.animation.ValueAnimator.INFINITE
                repeatMode = android.animation.ValueAnimator.REVERSE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                startDelay = delay
            }
        }
        val d = v.resources.displayMetrics.density
        when (kind) {
            "pulse" -> { loop("scaleX", 1f, 1.14f, ms = 520); loop("scaleY", 1f, 1.14f, ms = 520) }
            "sway" -> loop("rotation", -9f, 9f, ms = 2200)
            "breathe" -> { loop("scaleX", 0.94f, 1.07f, ms = 1800); loop("scaleY", 0.94f, 1.07f, ms = 1800) }
            "flicker" -> { loop("alpha", 1f, 0.5f, ms = 650); loop("rotation", -4f, 4f, ms = 1300) }
            "charge" -> loop("translationY", 1.5f * d, -1.5f * d, ms = 900)
            "bob" -> { loop("translationY", 1.5f * d, -2.5f * d, ms = 380); loop("rotation", -5f, 5f, ms = 760) }
            "spin" -> list += android.animation.ObjectAnimator.ofFloat(v, "rotation", 0f, 360f).apply {
                duration = 14_000; repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
            }
        }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) { list.forEach { if (!it.isStarted) it.start() } }
            override fun onViewDetachedFromWindow(x: View) { list.forEach { it.cancel() } }
        })
        if (v.isAttachedToWindow) list.forEach { it.start() }
    }
}
