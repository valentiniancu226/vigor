package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** Desenele iconițelor, pe o pânză de 24×24 (aceeași scriere ca în SVG: M L H V C Z, mari sau mici). */
enum class G(val d: String, val fill: Boolean = false, vararg val dots: Float) {
    HEART("M12 20.5C5 16 2.5 12.5 2.5 9 2.5 6.2 4.6 4.5 6.9 4.5 9 4.5 11 5.7 12 7.5 13 5.7 15 4.5 17.1 4.5 19.4 4.5 21.5 6.2 21.5 9 21.5 12.5 19 16 12 20.5Z", true),
    HRV("M2 13h3l2-6 3 12 3-9 2 3h7"),
    WIND("M3 9h11c3.5 0 3.5-5 .5-5-1.2 0-2 .7-2.2 1.6M3 13.5h15c3.6 0 3.6 5.5 .3 5.5-1.3 0-2.1-.8-2.3-1.7M3 18h7"),
    DROP("M12 2.5C12 2.5 5 10 5 14.5 5 18.6 8.1 21.5 12 21.5 15.9 21.5 19 18.6 19 14.5 19 10 12 2.5 12 2.5Z", true),
    TEMP("M9 13.5V5.5C9 1.5 15 1.5 15 5.5V13.5C18.5 16 17 21.5 12 21.5 7 21.5 5.5 16 9 13.5ZM12 9.5v7"),
    RUN("M8 21l3-6 3 2v4M6 12l3-4 4 1 3 4h3", false, 14f, 4f, 1.6f),
    AGE("M7 3h10M7 21h10M8 3v3.5L12 12l4-5.5V3M8 21v-3.5L12 12l4 5.5V21"),
    BOLT("M13 2L4 14h7l-1 8 9-12h-7z", true),
    LOAD("M4 20v-5M9.5 20v-9M15 20v-6M20.5 20V4"),
    BATTERY("M5 7h12c1.1 0 2 .9 2 2v6c0 1.1-.9 2-2 2H5c-1.1 0-2-.9-2-2V9c0-1.1 .9-2 2-2zM22 10.5v3M7 10.5v3M11 10.5v3"),
    NOTE("M4 20l1-4.5L16 4.5l3.5 3.5L8.5 19zM13.5 7l3.5 3.5"),
    WATCH("M8.5 6.5h7c1.1 0 2 .9 2 2v7c0 1.1-.9 2-2 2h-7c-1.1 0-2-.9-2-2v-7c0-1.1 .9-2 2-2zM9 6.5V2.5h6v4M9 17.5v4h6v-4"),
    USER("M4.5 20.5C5.5 13.5 18.5 13.5 19.5 20.5", false, 12f, 7.5f, 3.6f),
    MOON("M20 14.5C13 17.5 6.5 11 9.5 4 5.5 5.5 3.5 9 3.5 12.5 3.5 17 7 20.5 11.5 20.5 15 20.5 18.5 18.5 20 14.5Z", true),
    LAPTOP("M5 5h14v10H5zM2.5 19h19"),
    IMPORT("M12 3.5v11M7.5 10.5L12 15l4.5-4.5M4.5 20h15"),
    UPDATE("M12 20V5M6 11l6-6 6 6"),
    TOOLS("M4 7h9M18 7h2M4 17h2M11 17h9", false, 15.5f, 7f, 2.2f, 8.5f, 17f, 2.2f);

    val path: Path by lazy { parse(d) }

    private fun parse(s: String): Path {
        val out = Path()
        val tok = Regex("[A-Za-z]|-?\\d*\\.?\\d+").findAll(s).map { it.value }.toList()
        var i = 0; var cmd = 'M'; var x = 0f; var y = 0f; var sx = 0f; var sy = 0f
        fun n() = tok[i++].toFloat()
        while (i < tok.size) {
            if (tok[i][0].isLetter()) cmd = tok[i++][0]
            val ox = if (cmd.isLowerCase()) x else 0f; val oy = if (cmd.isLowerCase()) y else 0f
            when (cmd.uppercaseChar()) {
                'M' -> { x = ox + n(); y = oy + n(); sx = x; sy = y; out.moveTo(x, y); cmd = if (cmd == 'm') 'l' else 'L' }
                'L' -> { x = ox + n(); y = oy + n(); out.lineTo(x, y) }
                'H' -> { x = ox + n(); out.lineTo(x, y) }
                'V' -> { y = oy + n(); out.lineTo(x, y) }
                'C' -> { val a = ox + n(); val b = oy + n(); val c = ox + n(); val d = oy + n(); x = ox + n(); y = oy + n(); out.cubicTo(a, b, c, d, x, y) }
                'Z' -> { out.close(); x = sx; y = sy }
                else -> i++
            }
        }
        return out
    }
}

/** Iconiță mică: desenul colorat pe un pătrat rotunjit din aceeași culoare, ca pe laptop. */
class GlyphIcon(ctx: Context, private val g: G, color: Int) : View(ctx) {
    var color = color; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 2.3f }
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        r.set((width - s) / 2, (height - s) / 2, (width + s) / 2, (height + s) / 2)
        p.style = Paint.Style.FILL; p.color = C.alpha(color, 0.15f)
        c.drawRoundRect(r, s * 0.32f, s * 0.32f, p)
        val k = s * 0.58f / 24f
        c.save(); c.translate(r.centerX() - 12 * k, r.centerY() - 12 * k); c.scale(k, k)
        p.color = color
        p.style = if (g.fill) Paint.Style.FILL else Paint.Style.STROKE
        c.drawPath(g.path, p)
        for (i in g.dots.indices step 3) c.drawCircle(g.dots[i], g.dots[i + 1], g.dots[i + 2], p)
        c.restore()
    }
}
