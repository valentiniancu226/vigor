package ro.vigor.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.widget.RemoteViews
import ro.vigor.app.ui.BLACK
import ro.vigor.app.ui.BOLD
import ro.vigor.app.ui.C
import ro.vigor.app.ui.hm
import kotlin.math.roundToInt

/** Widget pe ecranul telefonului: inelul de recuperare + HRV, somn și efort de azi. */
class VigorWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = updateAll(ctx)

    companion object {
        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, VigorWidget::class.java))
            if (ids.isEmpty()) return
            val app = VigorApp.instance
            app.io.execute {
                try {
                    val d = app.repo.history(7).last()
                    fun id(n: String) = ctx.resources.getIdentifier(n, "id", ctx.packageName)
                    val rv = RemoteViews(ctx.packageName, ctx.resources.getIdentifier("widget_vigor", "layout", ctx.packageName))
                    rv.setImageViewBitmap(id("w_ring"), ring(ctx, d.recovery))
                    rv.setTextViewText(id("w_hrv"), "HRV " + (d.hrv?.rmssd?.roundToInt()?.let { "$it ms" } ?: "–"))
                    rv.setTextViewText(id("w_sleep"), "Somn " + (d.sleep?.let { hm(it.asleepMin) } ?: "–"))
                    rv.setTextViewText(id("w_strain"), "Efort " + "%.1f".format(d.strain))
                    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    rv.setOnClickPendingIntent(id("w_root"), open)
                    mgr.updateAppWidget(ids, rv)
                } catch (e: Exception) { e.printStackTrace() }
            }
        }

        private fun ring(ctx: Context, rec: Int?): Bitmap {
            val size = (84 * ctx.resources.displayMetrics.density).toInt().coerceAtMost(320)
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val sw = size * 0.09f
            val r = RectF(sw * 1.5f, sw * 1.5f, size - sw * 1.5f, size - sw * 1.5f)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = sw; strokeCap = Paint.Cap.ROUND }
            p.color = C.line; c.drawArc(r, 0f, 360f, false, p)
            val col = C.recovery(rec)
            val f = (rec ?: 0) / 100f
            if (f > 0) {
                p.strokeWidth = sw * 2f; p.color = C.alpha(col, 0.15f); c.drawArc(r, -90f, 360f * f, false, p)
                p.strokeWidth = sw
                p.shader = SweepGradient(size / 2f, size / 2f, intArrayOf(C.alpha(col, 0.5f), col), null).also {
                    val m = android.graphics.Matrix(); m.postRotate(-90f, size / 2f, size / 2f); it.setLocalMatrix(m)
                }
                c.drawArc(r, -90f, 360f * f, false, p); p.shader = null
            }
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = C.text; typeface = BLACK; textSize = size * 0.27f }
            c.drawText(rec?.let { "$it%" } ?: "–", size / 2f, size / 2f + t.textSize * 0.35f, t)
            t.typeface = BOLD; t.textSize = size * 0.09f; t.color = C.sub
            c.drawText("RECUPERARE", size / 2f, size / 2f + size * 0.22f, t)
            return b
        }
    }
}
