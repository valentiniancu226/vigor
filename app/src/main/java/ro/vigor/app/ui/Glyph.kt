package ro.vigor.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Desenele iconițelor, pe o pânză de 24×24 (aceeași scriere ca în SVG: M L H V C Z, mari sau mici). */
enum class G(val d: String, vararg val dots: Float) {
    HEART("M12 20.5C5 16 2.5 12.5 2.5 9 2.5 6.2 4.6 4.5 6.9 4.5 9 4.5 11 5.7 12 7.5 13 5.7 15 4.5 17.1 4.5 19.4 4.5 21.5 6.2 21.5 9 21.5 12.5 19 16 12 20.5Z"),
    HRV("M2 13h3l2-6 3 12 3-9 2 3h7"),
    WIND("M3 9h11c3.5 0 3.5-5 .5-5-1.2 0-2 .7-2.2 1.6M3 13.5h15c3.6 0 3.6 5.5 .3 5.5-1.3 0-2.1-.8-2.3-1.7M3 18h7"),
    DROP("M12 2.5C12 2.5 5 10 5 14.5 5 18.6 8.1 21.5 12 21.5 15.9 21.5 19 18.6 19 14.5 19 10 12 2.5 12 2.5Z"),
    TEMP("M9 13.5V5.5C9 1.5 15 1.5 15 5.5V13.5C18.5 16 17 21.5 12 21.5 7 21.5 5.5 16 9 13.5ZM12 9.5v7"),
    RUN("M8 21l3-6 3 2v4M6 12l3-4 4 1 3 4h3", 14f, 4f, 1.6f),
    AGE("M7 3h10M7 21h10M8 3v3.5L12 12l4-5.5V3M8 21v-3.5L12 12l4 5.5V21"),
    BOLT("M13 2L4 14h7l-1 8 9-12h-7z"),
    LOAD("M4 20v-5M9.5 20v-9M15 20v-6M20.5 20V4"),
    NOTE("M4 20l1-4.5L16 4.5l3.5 3.5L8.5 19zM13.5 7l3.5 3.5"),
    WATCH("M8.5 6.5h7c1.1 0 2 .9 2 2v7c0 1.1-.9 2-2 2h-7c-1.1 0-2-.9-2-2v-7c0-1.1 .9-2 2-2zM9 6.5V2.5h6v4M9 17.5v4h6v-4"),
    USER("M4.5 20.5C5.5 13.5 18.5 13.5 19.5 20.5", 12f, 7.5f, 3.6f),
    MOON("M20 14.5C13 17.5 6.5 11 9.5 4 5.5 5.5 3.5 9 3.5 12.5 3.5 17 7 20.5 11.5 20.5 15 20.5 18.5 18.5 20 14.5Z"),
    BELL("M6 16.5V11C6 2.5 18 2.5 18 11V16.5L20 18.5H4ZM10 21.2h4"),
    LAPTOP("M5 5h14v10H5zM2.5 19h19"),
    IMPORT("M12 3.5v11M7.5 10.5L12 15l4.5-4.5M4.5 20h15"),
    UPDATE("M12 20V5M6 11l6-6 6 6"),
    BACK("M15 5l-7 7 7 7"),
    NEXT("M9 5l7 7-7 7"),
    MIN("M4 6l6 7 3-3 7 8M20 12v6h-6"),
    MAX("M4 18l6-7 3 3 7-8M20 12V6h-6"),
    AVG("M3 12h3M9 12h6M18 12h3M4 5h16M4 19h16"),
    BED("M3 5v14M3 16h18v3M21 16v-3.5C21 10.5 19.5 9.5 17.5 9.5H11V16", 7f, 11.5f, 2f),
    BRAIN("M9 4.5C5.5 4 4 7 5 9 2.5 10.5 3 14.5 5.5 15 5.5 18.5 9.5 20 12 18 14.5 20 18.5 18.5 18.5 15 21 14.5 21.5 10.5 19 9 20 7 18.5 4 15 4.5 13.8 3.4 10.2 3.4 9 4.5ZM6.5 12h2.5l1.5-3 2 6 1.5-3h3.5"),
    CLOCK("M12 7v5.5l3.5 2M12 3C7 3 3 7 3 12 3 17 7 21 12 21 17 21 21 17 21 12 21 7 17 3 12 3Z"),
    TARGET("M12 3C7 3 3 7 3 12 3 17 7 21 12 21 17 21 21 17 21 12 21 7 17 3 12 3Z", 12f, 12f, 4f),
    TOOLS("M4 7h9M18 7h2M4 17h2M11 17h9", 15.5f, 7f, 2.2f, 8.5f, 17f, 2.2f);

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

/** Iconiță mică, desenată doar din linie (sau plină, cu [filled]). */
class GlyphIcon(ctx: Context, val g: G, color: Int, private val filled: Boolean = false) : View(ctx) {
    var color = color; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 1.8f }

    override fun onDraw(c: Canvas) {
        val k = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom) / 24f
        c.save(); c.translate(paddingLeft.toFloat(), paddingTop.toFloat()); c.scale(k, k)
        p.color = color
        p.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        c.drawPath(g.path, p)
        for (i in g.dots.indices step 3) c.drawCircle(g.dots[i], g.dots[i + 1], g.dots[i + 2], p)
        c.restore()
    }
}
