package com.example.gapnotifier

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class DayView(ctx: Context) : View(ctx) {
    private var evs = listOf<Ev>()
    private var gaps = listOf<Pair<LocalTime, LocalTime>>()
    private var h0 = 8
    private var h1 = 20
    private val d = resources.displayMetrics.density
    private val hp = 64 * d
    private val lw = 52 * d
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun yh(h: Int) = 12 * d + (h - h0) * hp
    private fun y(t: LocalTime) = 12 * d + (t.toSecondOfDay() / 3600f - h0) * hp

    fun set(e: List<Ev>, ws: LocalTime?, we: LocalTime?) {
        evs = e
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
        p.textSize = 12 * d
        val right = width - 6 * d
        for (h in h0..h1) {
            val yy = yh(h)
            p.color = 0xFFCCCCCC.toInt(); c.drawLine(lw, yy, width.toFloat(), yy, p)
            p.color = 0xFF666666.toInt()
            c.drawText((if (h % 12 == 0) 12 else h % 12).toString() + (if (h % 24 < 12) " AM" else " PM"), 4 * d, yy + 4 * d, p)
        }
        for ((a, b) in gaps) {
            p.color = 0xFFD9F2DD.toInt(); c.drawRect(lw, y(a), right, y(b), p)
            p.color = 0xFF2E7D32.toInt()
            c.drawText("Open " + Duration.between(a, b).toMinutes() + " min", lw + 8 * d, y(a) + 16 * d, p)
        }
        for (e in evs) {
            val top = y(e.s)
            val bot = maxOf(y(e.e), top + 18 * d)
            p.color = 0xFF2F6FDE.toInt(); c.drawRoundRect(lw, top + 1, right, bot - 1, 8 * d, 8 * d, p)
            p.color = Color.WHITE
            c.save(); c.clipRect(lw, top, right, bot)
            c.drawText(e.label, lw + 8 * d, top + 15 * d, p)
            if (bot - top > 36 * d) c.drawText(e.s.format(Api.TF) + " - " + e.e.format(Api.TF), lw + 8 * d, top + 30 * d, p)
            c.restore()
        }
    }
}

class MainActivity : Activity() {
    private lateinit var sp: SharedPreferences
    private var date: LocalDate = LocalDate.now(Api.ZONE)
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        sp = getSharedPreferences("c", 0)
        showLogin()
    }

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun col(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)); v.forEach { addView(it) }
    }
    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
    private fun txt(t: String, size: Float = 16f) = TextView(this).apply { text = t; textSize = size }

    private fun showLogin() {
        val status = txt("")
        val login = Button(this).apply { text = "Log in" }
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
        setContentView(col(txt("Schedule Manager", 28f), status, login, btn("Settings") { showSettings { showLogin() } }))
    }

    private fun showSettings(back: () -> Unit) {
        val rows = listOf("slug" to "Clinic ID (retailerSlug)", "user" to "TeleHippo username", "pw" to "TeleHippo password",
            "gmail" to "Gmail address (for the email code)", "gpw" to "Gmail app password",
            "t_slug" to "Clinic ID (retailerSlug)", "t_user" to "TeleHippo username", "t_pw" to "TeleHippo password",
            "t_gmail" to "Gmail address (blank = same as main)", "t_gpw" to "Gmail app password (blank = same as main)")
        val box = col()
        val fields = rows.map { (k, h) ->
            if (k == "slug") box.addView(txt("Main account (Wed, Fri, Sat, Sun)", 18f))
            if (k == "t_slug") box.addView(txt("Tuesday account (other location)", 18f))
            EditText(this).apply { hint = h; setText(sp.getString(k, "")); if (k.endsWith("pw")) inputType = 129 }.also { box.addView(it) }
        }
        fun save() {
            val e = sp.edit()
            rows.forEachIndexed { i, (k, _) -> var v = fields[i].text.toString().trim(); if (k.endsWith("gpw")) v = v.replace(" ", ""); e.putString(k, v) }
            e.remove("ck_main").remove("ck_tue").apply()
        }
        box.addView(btn("Save and schedule 9am daily") { save(); GapWorker.schedule(this); Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show() })
        box.addView(btn("Test notification now") {
            save()
            WorkManager.getInstance(this).enqueue(OneTimeWorkRequestBuilder<GapWorker>().setInputData(workDataOf("manual" to true)).build())
            Toast.makeText(this, "Running, wait about a minute", Toast.LENGTH_LONG).show()
        })
        box.addView(btn("Back") { back() })
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun showCalendar() {
        val dayView = DayView(this)
        val status = txt("")
        val dateBtn = Button(this)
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
                    val h = Api.hours(d)
                    ui.post { if (my == gen) { dayView.set(evs, h?.first, h?.second); status.text = if (evs.isEmpty()) "Nothing booked" else "" } }
                } catch (e: Exception) { ui.post { if (my == gen) { dayView.set(listOf(), null, null); status.text = "Failed: $e" } } }
            }.start()
        }
        fun go(n: Long) { date = date.plusDays(n); load() }
        dateBtn.setOnClickListener {
            DatePickerDialog(this, { _, y, m, dd -> date = LocalDate.of(y, m + 1, dd); load() }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        val w = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        val bar = LinearLayout(this).apply { addView(btn("<") { go(-1) }); addView(dateBtn, w); addView(btn(">") { go(1) }) }
        val bar2 = LinearLayout(this).apply {
            addView(btn("Today") { date = LocalDate.now(Api.ZONE); load() }, w)
            addView(btn("Settings") { showSettings { showCalendar() } }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val root = col(bar, bar2, status)
        root.addView(ScrollView(this).apply { addView(dayView) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        load()
    }
}
