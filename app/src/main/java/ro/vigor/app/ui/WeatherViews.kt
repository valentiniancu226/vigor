package ro.vigor.app.ui

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import ro.vigor.app.data.Weather
import kotlin.math.cos
import kotlin.math.sin

/** Iconița vremii desenată în stilul aplicației (gradiente vii, strălucire), nu imagini de împrumut. */
class WeatherIcon(ctx: Context) : View(ctx) {
    var code = -1; set(v) { field = v; invalidate() }
    var day = true; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val r = RectF()

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }  // pentru BlurMaskFilter

    override fun onDraw(c: Canvas) {
        if (code < 0) return
        val s = minOf(width, height).toFloat()
        val ox = (width - s) / 2; val oy = (height - s) / 2
        c.save(); c.translate(ox, oy)
        val k = Weather.kind(code)
        val cloudy = k != Weather.Kind.CLEAR
        val bigCloud = k == Weather.Kind.CLOUDY || k == Weather.Kind.FOG || k == Weather.Kind.DRIZZLE || k == Weather.Kind.RAIN || k == Weather.Kind.SNOW || k == Weather.Kind.STORM
        // soarele / luna: mare și centrat dacă e senin, mic sus-stânga când e și nor
        if (k == Weather.Kind.CLEAR || k == Weather.Kind.PARTLY) {
            val cx = if (cloudy) s * 0.36f else s * 0.5f
            val cy = if (cloudy) s * 0.36f else s * 0.5f
            val rad = if (cloudy) s * 0.2f else s * 0.25f
            if (day) sun(c, cx, cy, rad, s) else moon(c, cx, cy, rad)
        }
        if (cloudy) {
            val top = if (bigCloud) s * 0.18f else s * 0.34f
            val bottom = if (k == Weather.Kind.CLOUDY || k == Weather.Kind.FOG) s * 0.72f else s * 0.62f
            cloud(c, s * (if (bigCloud) 0.1f else 0.2f), top, s * 0.92f, bottom, k == Weather.Kind.STORM)
        }
        when (k) {
            Weather.Kind.DRIZZLE, Weather.Kind.RAIN -> {
                p.shader = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
                p.strokeWidth = s * (if (k == Weather.Kind.RAIN) 0.07f else 0.05f); p.color = T.blue
                val n = if (k == Weather.Kind.RAIN) 3 else 2
                for (i in 0 until n) {
                    val x = s * (if (n == 3) 0.32f + i * 0.2f else 0.4f + i * 0.2f)
                    c.drawLine(x, s * 0.72f, x - s * 0.06f, s * 0.88f, p)
                }
                p.style = Paint.Style.FILL
            }
            Weather.Kind.SNOW -> {
                p.shader = null; p.style = Paint.Style.FILL; p.color = 0xFFE8F4FF.toInt()
                for ((x, y) in listOf(0.32f to 0.78f, 0.52f to 0.86f, 0.72f to 0.78f)) c.drawCircle(s * x, s * y, s * 0.055f, p)
            }
            Weather.Kind.STORM -> {
                path.reset()
                path.moveTo(s * 0.56f, s * 0.58f); path.lineTo(s * 0.4f, s * 0.8f); path.lineTo(s * 0.52f, s * 0.8f)
                path.lineTo(s * 0.44f, s * 0.98f); path.lineTo(s * 0.68f, s * 0.72f); path.lineTo(s * 0.55f, s * 0.72f); path.close()
                p.shader = LinearGradient(0f, s * 0.58f, 0f, s, C.yellow, T.orange, Shader.TileMode.CLAMP)
                p.style = Paint.Style.FILL; c.drawPath(path, p); p.shader = null
            }
            Weather.Kind.FOG -> {
                p.shader = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = s * 0.06f
                p.color = 0xCCB8C4D2.toInt()
                c.drawLine(s * 0.18f, s * 0.82f, s * 0.82f, s * 0.82f, p)
                c.drawLine(s * 0.3f, s * 0.94f, s * 0.7f, s * 0.94f, p)
                p.style = Paint.Style.FILL
            }
            else -> {}
        }
        c.restore()
    }

    private fun sun(c: Canvas, cx: Float, cy: Float, rad: Float, s: Float) {
        glow.color = C.alpha(T.orange, 0.55f); glow.maskFilter = BlurMaskFilter(rad * 0.7f, BlurMaskFilter.Blur.NORMAL)
        c.drawCircle(cx, cy, rad * 1.05f, glow)
        // raze scurte
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = s * 0.045f; p.color = C.yellow
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            c.drawLine(cx + cos(a).toFloat() * rad * 1.35f, cy + sin(a).toFloat() * rad * 1.35f,
                cx + cos(a).toFloat() * rad * 1.7f, cy + sin(a).toFloat() * rad * 1.7f, p)
        }
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(cx - rad * 0.3f, cy - rad * 0.3f, rad * 1.4f, intArrayOf(0xFFFFF3A0.toInt(), C.yellow, T.orange), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rad, p); p.shader = null
    }

    private fun moon(c: Canvas, cx: Float, cy: Float, rad: Float) {
        glow.color = C.alpha(C.sleep, 0.5f); glow.maskFilter = BlurMaskFilter(rad * 0.7f, BlurMaskFilter.Blur.NORMAL)
        c.drawCircle(cx, cy, rad, glow)
        path.reset()
        path.addCircle(cx, cy, rad, Path.Direction.CW)
        val cut = Path().apply { addCircle(cx + rad * 0.55f, cy - rad * 0.35f, rad * 0.85f, Path.Direction.CW) }
        path.op(cut, Path.Op.DIFFERENCE)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(cx - rad, cy - rad, cx + rad, cy + rad, 0xFFE6E0FF.toInt(), C.light, Shader.TileMode.CLAMP)
        c.drawPath(path, p); p.shader = null
    }

    private fun cloud(c: Canvas, l: Float, t: Float, rr: Float, b: Float, dark: Boolean) {
        val w = rr - l; val h = b - t
        path.reset()
        r.set(l, t + h * 0.45f, rr, b); path.addRoundRect(r, h * 0.28f, h * 0.28f, Path.Direction.CW)
        path.addCircle(l + w * 0.34f, t + h * 0.5f, h * 0.36f, Path.Direction.CW)
        path.addCircle(l + w * 0.62f, t + h * 0.38f, h * 0.42f, Path.Direction.CW)
        p.style = Paint.Style.FILL
        p.shader = if (dark) LinearGradient(0f, t, 0f, b, 0xFFB0B8C6.toInt(), 0xFF6A7382.toInt(), Shader.TileMode.CLAMP)
        else LinearGradient(0f, t, 0f, b, 0xFFFFFFFF.toInt(), 0xFFC4CEDB.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(path, p); p.shader = null
    }
}

/** Bara min–max a unei zile pe scara întregii săptămâni (albastru rece -> portocaliu cald). */
class TempRange(ctx: Context, private val lo: Int, private val hi: Int, private val min: Int, private val max: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.shader = null; p.color = T.track
        r.set(0f, 0f, w, h); c.drawRoundRect(r, h / 2, h / 2, p)
        val span = (hi - lo).coerceAtLeast(1).toFloat()
        val a = (min - lo) / span * w; val b = ((max - lo) / span * w).coerceAtLeast(a + h)
        // culorile după temperatura reală: sub 0 albastru, 10 verde-turcoaz, 20+ portocaliu
        fun col(t: Int) = when { t <= 0 -> T.blue; t <= 10 -> T.teal; t <= 20 -> C.yellow; else -> T.orange }
        p.shader = LinearGradient(a, 0f, b, 0f, col(min), col(max), Shader.TileMode.CLAMP)
        r.set(a, 0f, b, h); c.drawRoundRect(r, h / 2, h / 2, p)
        p.shader = null
    }
}
