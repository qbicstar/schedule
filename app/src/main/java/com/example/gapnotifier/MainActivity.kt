package com.example.gapnotifier

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val TEAL = 0xFF139C94.toInt()
private val TEAL_DARK = 0xFF0C6B66.toInt()
private val LIGHT = 0xFFF3F6F7.toInt()
private val INK = 0xFF1F2D3D.toInt()
private val MUTED = 0xFF7A8996.toInt()
private fun tint(c: Int): Int {
    fun m(x: Int) = (x * 0.14f + 255 * 0.86f).toInt()
    return Color.rgb(m(Color.red(c)), m(Color.green(c)), m(Color.blue(c)))
}

class DayView(ctx: Context) : View(ctx) {
    private var evs = listOf<Ev>()
    private var gaps = listOf<Pair<LocalTime, LocalTime>>()
    private var showNow = false
    private var h0 = 8
    private var h1 = 20
    private val d = resources.displayMetrics.density
    private val hp = 68 * d
    private val lw = 54 * d
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun yh(h: Int) = 12 * d + (h - h0) * hp
    private fun y(t: LocalTime) = 12 * d + (t.toSecondOfDay() / 3600f - h0) * hp
    init { setBackgroundColor(Color.WHITE) }

    fun set(e: List<Ev>, ws: LocalTime?, we: LocalTime?, now: Boolean) {
        evs = e; showNow = now
        gaps = if (ws != null && we != null) Api.gaps(e, ws, we) else listOf()
        var lo = ws ?: LocalTime.of(9, 0)
        var hi = we ?: LocalTime.of(18, 0)
        for (x in e) { if (x.s < lo) lo = x.s; if (x.e > hi) hi = x.e }
        h0 = lo.hour
        h1 = if (hi.minute > 0) hi.hour + 1 else hi.hour
        requestLayout(); invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (24 * d + (h1 - h0) * hp).toInt())

    override fun onDraw(c: Canvas) {
        val right = width - 8 * d
        p.textSize = 11 * d
        for (h in h0..h1) {
            val yy = yh(h)
            p.color = 0xFFE6EBEE.toInt(); c.drawLine(lw, yy, width.toFloat(), yy, p)
            p.color = 0xFF8A99A6.toInt()
            c.drawText((if (h % 12 == 0) 12 else h % 12).toString() + (if (h % 24 < 12) " AM" else " PM"), 6 * d, yy + 4 * d, p)
        }
        for ((a, b) in gaps) {
            p.color = 0xFFEAF6F5.toInt(); c.drawRoundRect(lw + 4 * d, y(a) + 2, right, y(b) - 2, 8 * d, 8 * d, p)
            p.color = TEAL; c.drawText("Open  " + Duration.between(a, b).toMinutes() + " min", lw + 14 * d, y(a) + 18 * d, p)
        }
        for (e in evs) {
            val top = y(e.s) + 2
            val bot = maxOf(y(e.e) - 2, top + 20 * d)
            val acc = if (e.color != 0) e.color else if (e.type.isEmpty()) 0xFF9AA7B2.toInt() else TEAL
            p.color = acc; c.drawRoundRect(lw + 4 * d, top, right, bot, 8 * d, 8 * d, p)
            p.color = tint(acc); c.drawRoundRect(lw + 9 * d, top, right, bot, 8 * d, 8 * d, p)
            c.save(); c.clipRect(lw + 9 * d, top, right, bot)
            p.color = INK; p.textSize = 13 * d; p.isFakeBoldText = true
            c.drawText(e.label, lw + 16 * d, top + 17 * d, p)
            p.isFakeBoldText = false; p.textSize = 11 * d; p.color = MUTED
            if (bot - top > 38 * d) c.drawText(e.s.format(Api.TF) + " - " + e.e.format(Api.TF), lw + 16 * d, top + 33 * d, p)
            if (bot - top > 54 * d && e.type.isNotEmpty()) c.drawText(e.type, lw + 16 * d, top + 48 * d, p)
            c.restore()
        }
        if (showNow) {
            val ny = y(LocalTime.now(Api.ZONE))
            if (ny > 0) { p.color = 0xFFE5484D.toInt(); c.drawLine(lw - 4 * d, ny, width.toFloat(), ny, p); c.drawCircle(lw - 4 * d, ny, 4 * d, p) }
        }
    }
}

class MainActivity : Activity() {
    private lateinit var sp: SharedPreferences
    private var date: LocalDate = LocalDate.now(Api.ZONE)
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = TEAL_DARK
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        sp = getSharedPreferences("c", 0)
        showLogin()
    }

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun bg(color: Int, r: Int = 20) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun mp(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(top), 0, 0) }
    private fun txt(t: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun pill(t: String, fill: Int, fg: Int, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(fg); background = bg(fill); stateListAnimator = null
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(16), dp(10), dp(16), dp(10)); setOnClickListener { f() }
    }
    private fun col(bgc: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(bgc); setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun showLogin() {
        val status = txt("", 14f, Color.WHITE, false)
        val login = pill("Log in", Color.WHITE, TEAL) {}
        login.setOnClickListener {
            login.isEnabled = false
            status.text = "Logging in... this can take up to a minute while the email code arrives."
            Thread {
                try {
                    val today = LocalDate.now(Api.ZONE)
                    Api.session(this, Api.acct(sp, today))
                    ui.post { date = today; showCalendar() }
                } catch (e: Exception) { ui.post { login.isEnabled = true; status.text = "Login failed: $e" } }
            }.start()
        }
        val root = col(TEAL).apply { gravity = Gravity.CENTER }
        root.addView(txt("CK.app", 44f, Color.WHITE, true))
        root.addView(txt("Schedule", 18f, 0xCCFFFFFF.toInt(), false))
        root.addView(login, mp(40)); root.addView(pill("Settings", 0x33FFFFFF, Color.WHITE) { showSettings { showLogin() } }, mp(12))
        root.addView(status, mp(20))
        setContentView(root)
    }

    private fun showSettings(back: () -> Unit) {
        val rows = listOf("slug" to "Clinic ID (retailerSlug)", "user" to "TeleHippo username", "pw" to "TeleHippo password",
            "gmail" to "Gmail address (for the email code)", "gpw" to "Gmail app password",
            "t_slug" to "Tuesday clinic ID (retailerSlug)")
        val box = col(LIGHT)
        box.addView(txt("Settings", 26f, INK, true))
        var card: LinearLayout? = null
        val fields = rows.map { (k, h) ->
            if (k == "slug" || k == "t_slug") {
                card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(Color.WHITE, 12); setPadding(dp(14), dp(10), dp(14), dp(10)) }
                box.addView(card, mp(14))
                card!!.addView(txt(if (k == "slug") "Account and main location" else "Tuesday location (same login as above)", 16f, TEAL, true))
            }
            EditText(this).apply { hint = h; setText(sp.getString(k, "")); if (k.endsWith("pw")) inputType = 129 }.also { card!!.addView(it) }
        }
        val days = DayOfWeek.values()
        val on = BooleanArray(7)
        val sT = Array<LocalTime>(7) { LocalTime.of(9, 0) }
        val eT = Array<LocalTime>(7) { LocalTime.of(17, 0) }
        days.forEachIndexed { i, dw -> Api.hoursFor(sp, dw)?.let { on[i] = true; sT[i] = it.first; eT[i] = it.second } }
        val hCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(Color.WHITE, 12); setPadding(dp(14), dp(10), dp(14), dp(10)) }
        hCard.addView(txt("Work hours (used for open gaps and for which days get the 9am notification)", 14f, TEAL, true))
        days.forEachIndexed { i, dw ->
            val sBtn = pill("", 0xFFDDEFEE.toInt(), TEAL_DARK) {}
            val eBtn = pill("", 0xFFDDEFEE.toInt(), TEAL_DARK) {}
            fun draw() { sBtn.text = sT[i].format(Api.TF); eBtn.text = eT[i].format(Api.TF); sBtn.isEnabled = on[i]; eBtn.isEnabled = on[i] }
            for (bt in listOf(sBtn, eBtn)) { bt.textSize = 13f; bt.setPadding(dp(8), dp(8), dp(8), dp(8)) }
            sBtn.setOnClickListener { TimePickerDialog(this, { _, h, m -> sT[i] = LocalTime.of(h, m); draw() }, sT[i].hour, sT[i].minute, false).show() }
            eBtn.setOnClickListener { TimePickerDialog(this, { _, h, m -> eT[i] = LocalTime.of(h, m); draw() }, eT[i].hour, eT[i].minute, false).show() }
            val off = CheckBox(this).apply { text = "Off"; isChecked = !on[i]; setOnCheckedChangeListener { _, c -> on[i] = !c; draw() } }
            draw()
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0)
                addView(txt(dw.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), 14f, INK, true), LinearLayout.LayoutParams(dp(42), -2))
                addView(sBtn); addView(txt(" - ", 14f, INK, false)); addView(eBtn); addView(off)
            }
            hCard.addView(row)
        }
        box.addView(hCard, mp(14))
        val pct = sp.getInt("w_alpha", 60)
        val wCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(Color.WHITE, 12); setPadding(dp(14), dp(10), dp(14), dp(10)) }
        val lbl = txt("Widget background: $pct% (0 = clear, 100 = black)", 14f, TEAL, true)
        wCard.addView(lbl)
        wCard.addView(SeekBar(this).apply {
            max = 100; progress = pct
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) { lbl.text = "Widget background: $v% (0 = clear, 100 = black)" }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    sp.edit().putInt("w_alpha", sb?.progress ?: 60).apply(); ScheduleWidget.refreshAll(this@MainActivity)
                }
            })
        })
        box.addView(wCard, mp(14))
        fun save() {
            val e = sp.edit()
            rows.forEachIndexed { i, (k, _) -> var v = fields[i].text.toString().trim(); if (k.endsWith("gpw")) v = v.replace(" ", ""); e.putString(k, v) }
            days.forEachIndexed { i, dw ->
                e.putString("h_" + dw.name, if (on[i]) String.format(Locale.ENGLISH, "%02d:%02d-%02d:%02d", sT[i].hour, sT[i].minute, eT[i].hour, eT[i].minute) else "off")
            }
            e.remove("ck_main").remove("ck_tue").apply()
        }
        box.addView(pill("Save and schedule 9am daily", TEAL, Color.WHITE) { save(); GapWorker.schedule(this); Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show() }, mp(16))
        box.addView(pill("Test notification now", 0xFFDDEFEE.toInt(), TEAL_DARK) {
            save()
            WorkManager.getInstance(this).enqueue(OneTimeWorkRequestBuilder<GapWorker>().setInputData(workDataOf("manual" to true)).build())
            Toast.makeText(this, "Running, wait about a minute", Toast.LENGTH_LONG).show()
        }, mp(10))
        box.addView(pill("Back", 0xFFE3E8EB.toInt(), INK) { back() }, mp(10))
        setContentView(ScrollView(this).apply { setBackgroundColor(LIGHT); addView(box) })
    }

    private fun showCalendar() {
        val dayView = DayView(this)
        val status = txt("", 13f, MUTED, false).apply { setPadding(dp(16), dp(6), dp(16), dp(6)) }
        val dateBtn = txt("", 18f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        val df = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)
        var gen = 0
        fun load() {
            val d = date
            val my = ++gen
            dateBtn.text = d.format(df)
            status.text = "Loading... (a new login can take up to a minute)"
            Thread {
                try {
                    val evs = Api.events(this, d)
                    val h = Api.hours(this, d)
                    ui.post { if (my == gen) { dayView.set(evs, h?.first, h?.second, d == LocalDate.now(Api.ZONE)); status.text = if (evs.isEmpty()) "Nothing booked" else "" } }
                } catch (e: Exception) { ui.post { if (my == gen) { dayView.set(listOf(), null, null, false); status.text = "Failed: $e" } } }
            }.start()
        }
        fun go(n: Long) { date = date.plusDays(n); load() }
        dateBtn.setOnClickListener {
            DatePickerDialog(this, { _, y, m, dd -> date = LocalDate.of(y, m + 1, dd); load() }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        val glass = 0x33FFFFFF
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(txt("CK.app", 22f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("Settings", glass, Color.WHITE) { showSettings { showCalendar() } })
        }
        val nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0)
            addView(pill("‹", glass, Color.WHITE) { go(-1) })
            addView(dateBtn, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("›", glass, Color.WHITE) { go(1) })
            addView(pill("Today", Color.WHITE, TEAL) { date = LocalDate.now(Api.ZONE); load() }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(TEAL); setPadding(dp(14), dp(12), dp(14), dp(12)); addView(top); addView(nav) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(LIGHT); addView(head); addView(status) }
        root.addView(ScrollView(this).apply { addView(dayView) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        load()
    }
}
