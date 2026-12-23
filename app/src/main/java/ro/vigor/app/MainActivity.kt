package ro.vigor.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import ro.vigor.app.ui.BOLD
import ro.vigor.app.ui.C
import ro.vigor.app.ui.HomeScreen
import ro.vigor.app.ui.HrvScreen
import ro.vigor.app.ui.LiveScreen
import ro.vigor.app.ui.Screen
import ro.vigor.app.ui.SettingsScreen
import ro.vigor.app.ui.SleepScreen
import ro.vigor.app.ui.dp
import ro.vigor.app.ui.label
import ro.vigor.app.ui.vbox

class MainActivity : Activity() {
    private lateinit var screens: List<Screen>
    private lateinit var content: FrameLayout
    private val tabs = ArrayList<Pair<TabIcon, View>>()
    private var current = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = C.bg
        window.navigationBarColor = C.card

        screens = listOf(ro.vigor.app.ui.TodayScreen(this) { show(1) }, SettingsScreen(this, { requestPerms() }, { show(0) }))

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        window.navigationBarColor = C.bg
        setContentView(root)
        // fundal nuanțat discret după recuperarea de azi (verde / galben / roșu)
        unsubTint = VigorApp.instance.todayRecovery.observe { rec ->
            val tint = if (rec == null) C.bg else C.recovery(rec)
            val top = blend(C.bg, tint, if (rec == null) 0f else 0.09f)
            val mid = blend(C.bg, tint, if (rec == null) 0f else 0.025f)
            root.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, mid, C.bg, C.bg))
            window.statusBarColor = top
        }

        show(savedInstanceState?.getInt("tab")?.coerceIn(0, 1) ?: 0)
        val crash = java.io.File(filesDir, "crash.txt")
        if (crash.exists()) { val t = crash.readText(); crash.delete(); showError(t) }
        requestPerms()
        VigorApp.instance.hr.reconnectLast()
        VigorApp.instance.io.execute { try { Updater.check(this) } catch (_: Exception) {} }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", current)
    }

    private fun show(i: Int) {
        if (i == current) return
        if (current >= 0) screens[current].onHide()
        val prev = current
        current = i
        try {
            content.removeAllViews()
            (screens[i].root.parent as? ViewGroup)?.removeView(screens[i].root)
            content.addView(screens[i].root)
            screens[i].onShow()
        } catch (e: Throwable) {
            showError(android.util.Log.getStackTraceString(e))
            if (prev >= 0 && prev != i) { current = -1; content.removeAllViews(); show(prev) }
        }

    }

    private fun showError(txt: String) {
        android.app.AlertDialog.Builder(this).setTitle("A apărut o eroare")
            .setMessage("Trimite-i lui Claude o captură cu textul de mai jos (sau apasă Copiază și lipește-l în chat).\n\n" + txt.take(1500))
            .setPositiveButton("Copiază") { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Vigor eroare", txt))
            }.setNegativeButton("Închide", null).show()
    }

    @Deprecated("Activity simplă, fără AndroidX")
    override fun onBackPressed() {
        if (current == 1) show(0) else super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        VigorApp.instance.hr.autoReconnect()
        if (current >= 0) screens[current].onShow()
    }

    private var unsubTint: (() -> Unit)? = null
    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * t).toInt()
        return android.graphics.Color.rgb(ch(android.graphics.Color.red(a), android.graphics.Color.red(b)), ch(android.graphics.Color.green(a), android.graphics.Color.green(b)), ch(android.graphics.Color.blue(a), android.graphics.Color.blue(b)))
    }

    override fun onDestroy() {
        unsubTint?.invoke()
        screens.forEach { it.onHide(); it.dispose() }
        super.onDestroy()
    }

    private var onPicked: ((android.net.Uri) -> Unit)? = null

    /** Deschide alegătorul de fișiere al sistemului (pentru importul din Noop / WHOOP). */
    fun pickFile(cb: (android.net.Uri) -> Unit) {
        onPicked = cb
        val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "text/csv", "text/comma-separated-values", "application/octet-stream", "text/plain"))
        }
        try { startActivityForResult(i, 77) } catch (_: Exception) { android.widget.Toast.makeText(this, "Nu am găsit alegătorul de fișiere", android.widget.Toast.LENGTH_SHORT).show() }
    }

    private var onCreated: ((android.net.Uri) -> Unit)? = null

    /** Alegătorul de sistem pentru a salva un fișier nou (exportul datelor de azi). */
    fun createFile(name: String, mime: String, cb: (android.net.Uri) -> Unit) {
        onCreated = cb
        val i = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE); type = mime
            putExtra(android.content.Intent.EXTRA_TITLE, name)
        }
        try { startActivityForResult(i, 78) } catch (_: Exception) { android.widget.Toast.makeText(this, "Nu am găsit alegătorul de fișiere", android.widget.Toast.LENGTH_SHORT).show() }
    }

    private var onSpoken: ((String?) -> Unit)? = null

    /**
     * Dictare: deschide recunoașterea vocală a telefonului (Google) în română și întoarce textul.
     * Aplicația nu cere permisiunea de microfon: ascultă aplicația Google, Vigor primește doar textul.
     * cb(null) = nu există recunoaștere vocală pe telefon.
     */
    fun dictate(cb: (String?) -> Unit) {
        onSpoken = cb
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ro-RO")
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ro-RO")
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Spune cum te simți, ce ai mâncat, ce ai făcut…")
            putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
            putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
            putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try { startActivityForResult(i, 79) } catch (_: Exception) { onSpoken = null; cb(null) }
    }

    @Deprecated("API vechi, dar fără AndroidX e cel disponibil")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77 && resultCode == RESULT_OK) data?.data?.let { u -> onPicked?.invoke(u) }
        if (requestCode == 77) onPicked = null
        if (requestCode == 79) {
            val txt = if (resultCode == RESULT_OK) data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() else null
            val cb = onSpoken; onSpoken = null
            if (txt != null && txt.isNotBlank()) cb?.invoke(txt) else if (resultCode == RESULT_OK) cb?.invoke("")
        }
        if (requestCode == 78) { if (resultCode == RESULT_OK) data?.data?.let { u -> onCreated?.invoke(u) }; onCreated = null }
    }

    fun requestPerms() {
        val need = ArrayList<String>()
        need += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 31) {
            need += "android.permission.BLUETOOTH_SCAN"; need += "android.permission.BLUETOOTH_CONNECT"
        }
        val missing = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        VigorApp.instance.hr.reconnectLast()
    }
}

/** Pictograme simple desenate pentru bara de navigare. */
class TabIcon(ctx: Context, private val kind: Int) : View(ctx) {
    var color = C.sub; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val r = RectF()
    private val path = Path()

    override fun onDraw(c: Canvas) {
        p.color = color; p.strokeWidth = width * 0.09f
        val w = width.toFloat(); val h = height.toFloat()
        path.reset()
        when (kind) {
            0 -> { r.set(w * .15f, h * .15f, w * .85f, h * .85f); c.drawArc(r, -90f, 290f, false, p) }   // inel
            1 -> {                                                                                          // undă
                path.moveTo(w * .08f, h * .55f); path.lineTo(w * .3f, h * .55f); path.lineTo(w * .4f, h * .25f)
                path.lineTo(w * .55f, h * .8f); path.lineTo(w * .65f, h * .45f); path.lineTo(w * .92f, h * .45f)
                c.drawPath(path, p)
            }
            2 -> {                                                                                          // lună
                r.set(w * .15f, h * .15f, w * .85f, h * .85f); c.drawArc(r, 60f, 250f, false, p)
                path.moveTo(w * .62f, h * .2f); path.quadTo(w * .3f, h * .5f, w * .75f, h * .76f); c.drawPath(path, p)
            }
            3 -> {                                                                                          // inimă
                path.moveTo(w * .5f, h * .82f)
                path.cubicTo(w * .05f, h * .5f, w * .15f, h * .1f, w * .5f, h * .32f)
                path.cubicTo(w * .85f, h * .1f, w * .95f, h * .5f, w * .5f, h * .82f)
                c.drawPath(path, p)
            }
            else -> {                                                                                       // setări
                c.drawCircle(w / 2, h / 2, w * .14f, p)
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0)
                    c.drawLine(w / 2 + (w * .26f * Math.cos(a)).toFloat(), h / 2 + (h * .26f * Math.sin(a)).toFloat(),
                        w / 2 + (w * .38f * Math.cos(a)).toFloat(), h / 2 + (h * .38f * Math.sin(a)).toFloat(), p)
                }
            }
        }
    }
}
