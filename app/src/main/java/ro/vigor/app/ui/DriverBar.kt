package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/** Un obicei și cât mută HRV-ul: din mijloc spre stânga partea care îl coboară, spre dreapta cea care îl ridică. */
class DriverBar(
    ctx: Context, private val name: String,
    private val worseName: String, private val worse: Double,
    private val betterName: String, private val better: Double,
    /** procentul care umple toată jumătatea, același pentru toate barele */
    private val full: Double,
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = "$name: $betterName ${pct(better)}, $worseName ${pct(worse)}" }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(58))

    override fun onDraw(c: Canvas) {
        val sp = resources.displayMetrics.scaledDensity
        val mid = width / 2f
        text(c, name, mid, 13 * sp, Paint.Align.CENTER, C.text, true)
        val y = dp(27).toFloat(); val hh = dp(4).toFloat()
        p.color = T.track; c.drawRoundRect(0f, y - hh, width.toFloat(), y + hh, hh, hh, p)
        side(c, mid, y, hh, worse, C.red); side(c, mid, y, hh, better, C.green)
        p.color = C.text; c.drawRoundRect(mid - dp(1), y - dp(7), mid + dp(1), y + dp(7), dp(1).toFloat(), dp(1).toFloat(), p)
        val b = dp(50).toFloat()
        val a = text(c, pct(worse), 0f, b, Paint.Align.LEFT, C.red, true)
        text(c, worseName, a + dp(5), b, Paint.Align.LEFT, C.sub, false)
        val e = text(c, pct(better), width.toFloat(), b, Paint.Align.RIGHT, C.green, true)
        text(c, betterName, width - e - dp(5), b, Paint.Align.RIGHT, C.sub, false)
    }

    private fun side(c: Canvas, mid: Float, y: Float, hh: Float, v: Double, color: Int) {
        val len = (abs(v) / full).coerceAtMost(1.0).toFloat() * mid
        p.color = color
        if (v < 0) c.drawRoundRect(mid - len, y - hh, mid, y + hh, hh, hh, p) else c.drawRoundRect(mid, y - hh, mid + len, y + hh, hh, hh, p)
    }

    /** Scrie și întoarce lățimea scrisului. */
    private fun text(c: Canvas, s: String, x: Float, y: Float, align: Paint.Align, color: Int, bold: Boolean): Float {
        p.textSize = (if (align == Paint.Align.CENTER) 13f else 12f) * resources.displayMetrics.scaledDensity
        p.typeface = if (bold) BOLD else Fonts.regular; p.color = color; p.textAlign = align
        c.drawText(s, x, y, p)
        return p.measureText(s)
    }

    private fun pct(v: Double) = "%+d%%".format(v.roundToInt()).replace('-', '−')
}
