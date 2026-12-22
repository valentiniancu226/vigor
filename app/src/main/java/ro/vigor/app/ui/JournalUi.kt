package ro.vigor.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import ro.vigor.app.MainActivity
import ro.vigor.app.VigorApp
import ro.vigor.app.data.Journal
import ro.vigor.app.data.JournalNote

/** Butonul rotund cu microfon (plutește lângă pastila cu pulsul). */
class MicButton(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, w, h, T.orange, T.orange2, Shader.TileMode.CLAMP)
        c.drawCircle(w / 2, h / 2, w / 2, p)
        p.shader = null
        p.color = C.text
        // capsula microfonului
        r.set(w * .40f, h * .24f, w * .60f, h * .56f); c.drawRoundRect(r, w * .1f, w * .1f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = w * .055f; p.strokeCap = Paint.Cap.ROUND
        r.set(w * .32f, h * .34f, w * .68f, h * .64f); c.drawArc(r, 0f, 180f, false, p)
        c.drawLine(w / 2, h * .64f, w / 2, h * .74f, p)
        c.drawLine(w * .40f, h * .75f, w * .60f, h * .75f, p)
    }
}

/** Jurnalul de stare: dictare, editor, lista notelor și tiparele. */
object JournalUi {
    private val app get() = VigorApp.instance
    val FEELS = listOf("😣", "🙁", "😐", "🙂", "😄")
    private val FEEL_NAMES = listOf("foarte rău", "rău", "așa și așa", "bine", "foarte bine")

    /** Butonul de microfon: ascultă direct, apoi arată nota ca s-o verifici înainte de salvare. */
    fun record(ctx: Context, onSaved: () -> Unit) {
        val act = ctx as? MainActivity ?: return
        act.dictate { txt ->
            if (txt == null) Toast.makeText(ctx, "Telefonul nu are recunoaștere vocală. Poți scrie nota.", Toast.LENGTH_LONG).show()
            editor(ctx, null, txt ?: "", onSaved)
        }
    }

    /** Nota scrisă: editorul gol, cu tastatura deschisă. */
    fun write(ctx: Context, onSaved: () -> Unit) = editor(ctx, null, "", onSaved, keyboard = true)

    fun tagLine(tags: List<String>) = tags.mapNotNull { Journal.tag(it) }.joinToString("  ") { "${it.emoji} ${it.label}" }

    /** Editorul unei note (nouă sau existentă). */
    fun editor(ctx: Context, existing: JournalNote?, text: String, onSaved: () -> Unit, keyboard: Boolean = false) {
        val dlg = Dialog(ctx)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        var feel: Int? = existing?.feel
        var minutesAgo = 0
        val now = System.currentTimeMillis()
        var source = existing?.source ?: if (text.isNotEmpty()) "voce" else "scris"

        val edit = EditText(ctx).apply {
            setText(existing?.text ?: text)
            textSize = 17f * Fonts.SCALE; typeface = Fonts.regular
            setTextColor(C.text); setHintTextColor(C.sub)
            hint = "Cum te simți? Ce ai mâncat, băut, făcut?"
            minLines = 3; maxLines = 8; gravity = Gravity.TOP or Gravity.START
            background = rounded(T.disc, ctx.dp(14).toFloat(), ctx.dp(1), C.line)
            setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(12))
            setSelection(this.text.length)
        }
        val tagsView = ctx.label("", 13f, T.label, BOLD)
        fun refreshTags() {
            val t = Journal.detectTags(edit.text.toString())
            tagsView.text = if (t.isEmpty()) "Subiecte: niciunul recunoscut încă (nota se salvează oricum)" else "Subiecte: " + tagLine(t)
        }
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = refreshTags()
        })
        refreshTags()

        val body = ctx.vbox {
            background = rounded(T.tile, dp(24).toFloat())
            setPadding(dp(18), dp(18), dp(18), dp(16))
            add(ctx.label(if (existing == null) "🎙  Notă nouă" else "🎙  Nota de la ${clock(existing.ts)}", 20f, C.text, BLACK))
            add(edit, top = 12)
            add(ctx.button(if (edit.text.isEmpty()) "🎤  Spune în loc să scrii" else "🎤  Mai spune ceva", T.orange, filled = false) {
                (ctx as? MainActivity)?.dictate { more ->
                    if (!more.isNullOrBlank()) {
                        val cur = edit.text.toString().trimEnd()
                        edit.setText(if (cur.isEmpty()) more else "$cur. $more"); edit.setSelection(edit.text.length)
                        if (source == "scris") source = "voce+scris"
                    }
                }
            }, top = 10)
            add(tagsView, top = 10)

            // când: acum sau puțin în urmă (pentru „am băut un pahar de vin acum o oră”)
            if (existing == null) {
                add(ctx.label("Când?", 14f, C.sub, BOLD), top = 14)
                val opts = listOf("Acum" to 0, "−30 min" to 30, "−1 h" to 60, "−2 h" to 120, "−3 h" to 180)
                val chips = ArrayList<android.widget.TextView>()
                fun paint() = chips.forEachIndexed { i, v ->
                    val on = opts[i].second == minutesAgo
                    v.background = rounded(if (on) C.alpha(T.orange, 0.25f) else T.track, dp(16).toFloat(), if (on) dp(1) else 0, T.orange)
                    v.setTextColor(if (on) C.text else C.sub)
                }
                add(ctx.hbox {
                    for ((n, m) in opts) {
                        val v = ctx.label(n, 13f, C.sub, BOLD).apply {
                            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8))
                            setOnClickListener { minutesAgo = m; paint() }
                        }
                        chips += v
                        add(v, 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).setMargins(dp(2), 0, dp(2), 0) }
                    }
                }, top = 6)
                paint()
            }

            // cum te simți (opțional, dar ajută mult la tipare)
            add(ctx.label("Cum te simți? (opțional)", 14f, C.sub, BOLD), top = 14)
            val feelName = ctx.label("", 12f, T.dim)
            val faces = ArrayList<android.widget.TextView>()
            fun paintFeel() {
                faces.forEachIndexed { i, v ->
                    val on = feel == i + 1
                    v.background = if (on) rounded(C.alpha(C.green, 0.22f), dp(22).toFloat(), dp(1), C.green) else null
                    v.alpha = if (feel == null || on) 1f else 0.45f
                }
                feelName.text = feel?.let { FEEL_NAMES[it - 1] } ?: ""
            }
            add(ctx.hbox {
                FEELS.forEachIndexed { i, e ->
                    val v = ctx.label(e, 26f).apply {
                        gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6))
                        setOnClickListener { feel = if (feel == i + 1) null else i + 1; paintFeel() }
                    }
                    faces += v
                    add(v, 0, weight = 1f)
                }
            }, top = 4)
            add(feelName.apply { gravity = Gravity.CENTER })
            paintFeel()

            add(ctx.hbox {
                if (existing != null) add(ctx.button("Șterge", C.red, filled = false) {
                    android.app.AlertDialog.Builder(ctx).setTitle("Ștergi nota?").setMessage(existing.text.take(120))
                        .setPositiveButton("Șterge") { _, _ -> app.bg({ Journal.delete(app.repo.db, existing.id) }) { dlg.dismiss(); onSaved() } }
                        .setNegativeButton("Renunță", null).show()
                }, 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8) }
                add(ctx.button("Renunță", C.sub, filled = false) { dlg.dismiss() }, 0, weight = 1f)
                add(ctx.button("Salvează", C.green) {
                    val txt = edit.text.toString().trim()
                    if (txt.isEmpty() && feel == null) { Toast.makeText(ctx, "Nota e goală", Toast.LENGTH_SHORT).show(); return@button }
                    app.bg({
                        if (existing == null) Journal.save(app.repo, now - minutesAgo * 60_000L, txt, source, feel)
                        else { val n = existing.copy(text = txt, feel = feel, tags = Journal.detectTags(txt)); Journal.update(app.repo.db, n); n }
                    }) { n ->
                        dlg.dismiss()
                        val hr = n.snap["hr_30min"]?.let { " · puls 30 min %.0f".format(it) } ?: ""
                        Toast.makeText(ctx, "Notă salvată la ${clock(n.ts)}$hr", Toast.LENGTH_SHORT).show()
                        onSaved()
                    }
                }, 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8) }
            }, top = 16)
        }
        val sc = android.widget.ScrollView(ctx).apply { addView(body) }
        dlg.setContentView(sc)
        dlg.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            setLayout((ctx.resources.displayMetrics.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                (if (keyboard) android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE else 0))
        }
        if (keyboard) edit.requestFocus()
        dlg.show()
    }

    /** Un rând din listă: ora, starea, textul, subiectele și cifrele din jurul notei. */
    fun noteRow(ctx: Context, n: JournalNote, showDay: Boolean, onChanged: () -> Unit): View = ctx.vbox {
        setPadding(0, dp(10), 0, dp(10))
        add(ctx.hbox {
            add(ctx.label((if (showDay) tipDate(n.ts) + " · " else "") + clock(n.ts), 13f, T.orange, BOLD), 0, weight = 1f)
            n.feel?.let { add(ctx.label(FEELS[it - 1], 17f)) }
        })
        if (n.text.isNotEmpty()) add(ctx.label(n.text, 15f, C.text), top = 2)
        val nums = listOfNotNull(
            n.snap["hr_30min"]?.let { "puls 30 min %.0f".format(it) },
            n.snap["stress_1h"]?.takeIf { SHOW_STRESS }?.let { "stres 1 h %.0f".format(it) },
            n.snap["energy"]?.let { "energie %.0f".format(it) },
            n.snap["effort"]?.let { "efort %.1f".format(it) },
        )
        val tags = tagLine(n.tags)
        if (tags.isNotEmpty()) add(ctx.label(tags, 12f, T.label, BOLD), top = 4)
        if (nums.isNotEmpty()) add(ctx.label(nums.joinToString(" · "), 12f, T.dim), top = 2)
        setOnClickListener { editor(ctx, n, n.text, onChanged) }
    }
}
