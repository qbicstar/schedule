package com.example.gapnotifier

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.text.InputType
import java.util.UUID
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import kotlin.math.hypot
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
    private val hitBoxes = mutableListOf<Pair<RectF, Ev>>()
    private var downX = 0f
    private var downY = 0f
    var onEventClick: ((Ev) -> Unit)? = null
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

    private fun layoutColumns(): List<Triple<Ev, Int, Int>> {
        if (evs.isEmpty()) return emptyList()
        val result = mutableListOf<Triple<Ev, Int, Int>>()
        var i = 0
        while (i < evs.size) {
            val cluster = mutableListOf(evs[i])
            var maxEnd = evs[i].e
            i++
            while (i < evs.size && evs[i].s < maxEnd) {
                cluster.add(evs[i])
                if (evs[i].e > maxEnd) maxEnd = evs[i].e
                i++
            }
            val colEnds = mutableListOf<LocalTime>()
            val assigned = mutableListOf<Pair<Ev, Int>>()
            for (ev in cluster) {
                var col = colEnds.indexOfFirst { it <= ev.s }
                if (col == -1) {
                    col = colEnds.size
                    colEnds.add(ev.e)
                } else {
                    colEnds[col] = ev.e
                }
                assigned.add(ev to col)
            }
            val totalCols = maxOf(1, colEnds.size)
            for ((ev, col) in assigned) result.add(Triple(ev, col, totalCols))
        }
        return result
    }

    override fun onDraw(c: Canvas) {
        val areaLeft = lw + 4 * d
        val right = width - 8 * d
        val totalW = maxOf(1f, right - areaLeft)
        p.textSize = 11 * d
        for (h in h0..h1) {
            val yy = yh(h)
            p.color = 0xFFE6EBEE.toInt(); c.drawLine(lw, yy, width.toFloat(), yy, p)
            p.color = 0xFF8A99A6.toInt()
            c.drawText((if (h % 12 == 0) 12 else h % 12).toString() + (if (h % 24 < 12) " AM" else " PM"), 6 * d, yy + 4 * d, p)
        }
        for ((a, b) in gaps) {
            p.color = 0xFFEAF6F5.toInt(); c.drawRoundRect(areaLeft, y(a) + 2, right, y(b) - 2, 8 * d, 8 * d, p)
            p.color = TEAL; c.drawText("Open  " + Duration.between(a, b).toMinutes() + " min", lw + 14 * d, y(a) + 18 * d, p)
        }
        hitBoxes.clear()
        val gapW = 4 * d
        for ((e, col, totalCols) in layoutColumns()) {
            val colW = (totalW - gapW * (totalCols - 1)) / totalCols
            val l = areaLeft + col * (colW + gapW)
            val r = l + colW
            val top = y(e.s) + 2
            val bot = maxOf(y(e.e) - 2, top + 20 * d)
            hitBoxes.add(RectF(l, top, r, bot) to e)
            val acc = if (e.color != 0) e.color else if (e.type.isEmpty()) 0xFF9AA7B2.toInt() else TEAL
            p.color = acc; c.drawRoundRect(l, top, r, bot, 8 * d, 8 * d, p)
            p.color = tint(acc); c.drawRoundRect(l + 5 * d, top, r, bot, 8 * d, 8 * d, p)
            c.save(); c.clipRect(l + 5 * d, top, r - 4 * d, bot)
            p.color = INK; p.textSize = 13 * d; p.isFakeBoldText = true
            c.drawText(e.label, l + 12 * d, top + 17 * d, p)
            p.isFakeBoldText = false; p.textSize = 11 * d; p.color = MUTED
            if (bot - top > 38 * d) c.drawText(e.s.format(Api.TF) + " - " + e.e.format(Api.TF), l + 12 * d, top + 33 * d, p)
            if (bot - top > 54 * d && e.type.isNotEmpty()) c.drawText(e.type, l + 12 * d, top + 48 * d, p)
            c.restore()
        }
        if (showNow) {
            val ny = y(LocalTime.now(Api.ZONE))
            if (ny > 0) { p.color = 0xFFE5484D.toInt(); c.drawLine(lw - 4 * d, ny, width.toFloat(), ny, p); c.drawCircle(lw - 4 * d, ny, 4 * d, p) }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) < 16 * d) {
                    val hit = hitBoxes.asReversed().firstOrNull { it.first.contains(event.x, event.y) }?.second
                    if (hit != null) {
                        performClick()
                        onEventClick?.invoke(hit)
                        return true
                    }
                }
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}

class MainActivity : Activity() {
    private lateinit var sp: SharedPreferences
    private var date: LocalDate = LocalDate.now(Api.ZONE)
    private val ui = Handler(Looper.getMainLooper())
    private var activeWebView: WebView? = null
    private var backAction: (() -> Unit)? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    override fun onDestroy() {
        activeWebView?.destroy()
        activeWebView = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val wv = activeWebView
        if (wv != null && wv.isShown && wv.canGoBack() && wv.url?.contains("/r/scheduler") != true) {
            wv.goBack()
            return
        }
        val act = backAction
        if (act != null) {
            act()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 42) {
            val cb = fileCallback
            fileCallback = null
            if (cb != null) {
                val res = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                cb.onReceiveValue(res)
            }
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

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
        val tplCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(Color.WHITE, 12); setPadding(dp(14), dp(10), dp(14), dp(12)) }
        val tplLbl = txt("", 14f, TEAL, true)
        fun updateTplCount() {
            val n = SoapTemplates.load(sp).size
            tplLbl.text = "SOAP note templates ($n saved)"
        }
        updateTplCount()
        tplCard.addView(tplLbl)
        tplCard.addView(pill("Manage SOAP templates", 0xFFDDEFEE.toInt(), TEAL_DARK) {
            showSoapTemplateManager { updateTplCount() }
        }, mp(10))
        box.addView(tplCard, mp(14))
        fun save() {
            val e = sp.edit()
            rows.forEachIndexed { i, (k, _) -> var v = fields[i].text.toString().trim(); if (k.endsWith("gpw")) v = v.replace(" ", ""); e.putString(k, v) }
            days.forEachIndexed { i, dw ->
                e.putString("h_" + dw.name, if (on[i]) String.format(Locale.ENGLISH, "%02d:%02d-%02d:%02d", sT[i].hour, sT[i].minute, eT[i].hour, eT[i].minute) else "off")
            }
            e.remove("ck_main").remove("ck_tue").remove("ud_main").remove("ud_tue").apply()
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
        activeWebView?.destroy()
        activeWebView = null
        backAction = null
        val dayView = DayView(this)
        val status = txt("", 13f, MUTED, false).apply { setPadding(dp(16), dp(6), dp(16), dp(6)) }
        val dateBtn = txt("", 18f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        val df = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)
        val fcTimeFmt = DateTimeFormatter.ofPattern("h:mma", Locale.ENGLISH)
        var gen = 0
        fun load(silent: Boolean = false) {
            val d = date
            val my = ++gen
            dateBtn.text = d.format(df)
            if (!silent) status.text = "Loading... (a new login can take up to a minute)"
            Thread {
                try {
                    val evs = Api.events(this, d)
                    val h = Api.hours(this, d)
                    ui.post { if (my == gen) { dayView.set(evs, h?.first, h?.second, d == LocalDate.now(Api.ZONE)); status.text = if (evs.isEmpty()) "Nothing booked" else "Tap an appointment for notes & client record" } }
                } catch (e: Exception) { ui.post { if (my == gen && !silent) { dayView.set(listOf(), null, null, false); status.text = "Failed: $e" } } }
            }.start()
        }

        // Warm Portal overlay layered on top of Calendar so returning never resets the calendar
        val portalTitle = txt("TeleHippo", 15f, Color.WHITE, true).apply { setPadding(dp(10), 0, dp(10), 0); maxLines = 1 }
        val portalProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        val portalStatus = txt("", 13f, MUTED, false).apply { setPadding(dp(14), dp(6), dp(14), dp(6)); visibility = View.GONE }
        val loadingMsg = txt("Opening...", 15f, INK, true).apply { setPadding(0, dp(12), 0, 0) }
        val loadingOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF2FFFFFF.toInt())
            visibility = View.GONE
            addView(ProgressBar(this@MainActivity))
            addView(loadingMsg)
        }
        val wv = WebView(this)
        activeWebView = wv
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            userAgentString = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        }

        var portalSlug: String? = null
        var portalDate: LocalDate? = null
        var portalReady = false
        var pendingUserData: String? = null
        var pendingSlug = ""
        var pendingTargetUrl = ""
        var pendingFocusEv: Ev? = null
        var injected = false
        var openGen = 0

        fun hideOverlay(myGen: Int) {
            if (myGen == openGen) loadingOverlay.visibility = View.GONE
        }

        fun autoClickEvent(d: LocalDate, ev: Ev, myGen: Int) {
            val dStr = org.json.JSONObject.quote(d.toString())
            val startStr = org.json.JSONObject.quote(ev.s.format(fcTimeFmt).lowercase(Locale.ENGLISH))
            val endStr = org.json.JSONObject.quote(ev.e.format(fcTimeFmt).lowercase(Locale.ENGLISH))
            val nameStr = org.json.JSONObject.quote(ev.label.lowercase(Locale.ENGLISH))
            val typeStr = org.json.JSONObject.quote(ev.type.lowercase(Locale.ENGLISH))
            val js = """
                (function(){
                  if (window.__ckTimer) { clearInterval(window.__ckTimer); window.__ckTimer = null; }
                  document.querySelectorAll('.ant-modal-close').forEach(function(b){ try{b.click();}catch(e){} });
                  var dateStr=$dStr, st=$startStr, en=$endStr, nm=$nameStr, ty=$typeStr;
                  var tries=0, clicked=false;
                  function norm(x){ return (x||'').toLowerCase().replace(/\s+/g,' ').trim(); }
                  function findBest(){
                    var root = document.querySelector('td[data-date="'+dateStr+'"]') || document;
                    var els = Array.prototype.slice.call(root.querySelectorAll('.fc-event'));
                    if (!els.length) els = Array.prototype.slice.call(document.querySelectorAll('.fc-event'));
                    var best=null, bestScore=-1;
                    els.forEach(function(el){
                      var t = norm(el.innerText || el.textContent);
                      var sc = 0;
                      if (nm && t.indexOf(nm) >= 0) sc += 10;
                      else if (nm && t.indexOf(nm.split(' ')[0]) >= 0) sc += 4;
                      if (st && t.indexOf(st) >= 0) sc += 8;
                      if (en && t.indexOf(en) >= 0) sc += 3;
                      if (ty && t.indexOf(ty.slice(0,12)) >= 0) sc += 4;
                      if (sc > bestScore) { bestScore = sc; best = el; }
                    });
                    return bestScore >= 8 ? best : null;
                  }
                  window.__ckTimer = setInterval(function(){
                    tries++;
                    if (clicked) {
                      if (document.querySelector('.ant-modal-content') || tries > 28) {
                        clearInterval(window.__ckTimer); window.__ckTimer = null;
                      }
                      return;
                    }
                    var el = findBest();
                    if (el) {
                      clicked = true;
                      try { el.scrollIntoView({block:'center'}); } catch(e){}
                      try { el.click(); } catch(e){}
                    } else if (tries > 24) {
                      clearInterval(window.__ckTimer); window.__ckTimer = null;
                    }
                  }, 250);
                })();
            """.trimIndent()
            wv.evaluateJavascript(js, null)
            // Poll for modal visibility so overlay disappears right when the appointment modal appears
            var checks = 0
            fun pollModal() {
                if (myGen != openGen) return
                wv.evaluateJavascript("(function(){return !!document.querySelector('.ant-modal-content');})()") { res ->
                    if (myGen != openGen) return@evaluateJavascript
                    if (res == "true" || ++checks >= 20) {
                        hideOverlay(myGen)
                    } else {
                        ui.postDelayed({ pollModal() }, 250)
                    }
                }
            }
            ui.postDelayed({ pollModal() }, 350)
        }

        val portalLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
        }

        fun closePortal() {
            portalLayer.visibility = View.GONE
            loadingOverlay.visibility = View.GONE
            backAction = null
            load(silent = true)
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val host = request.url.host ?: ""
                if (host.endsWith("telehippo.com")) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                return true
            }
            override fun onPageFinished(view: WebView, url: String?) {
                val ud = pendingUserData
                if (!injected && ud != null && ud.isNotBlank() && url != null && url.startsWith("https://a.telehippo.com")) {
                    injected = true
                    val uq = org.json.JSONObject.quote(ud)
                    val sq = org.json.JSONObject.quote(pendingSlug)
                    val js = "(function(){try{localStorage.setItem('user',$uq);localStorage.setItem('user_'+$sq,$uq);sessionStorage.setItem('user',$uq);return 'ok';}catch(e){return 'err:'+e;}})()"
                    view.evaluateJavascript(js) { view.loadUrl(pendingTargetUrl) }
                    return
                }
                portalProgress.visibility = View.GONE
                if (url != null && url.contains("/login")) {
                    portalReady = false
                    loadingOverlay.visibility = View.GONE
                    portalStatus.visibility = View.VISIBLE
                    portalStatus.text = "Login needed — tap ⟳ to retry"
                } else if (url != null && url.contains("/r/scheduler")) {
                    portalReady = true
                    portalStatus.visibility = View.GONE
                    val ev = pendingFocusEv
                    val d = portalDate
                    pendingFocusEv = null
                    if (ev != null && d != null) {
                        autoClickEvent(d, ev, openGen)
                    } else {
                        hideOverlay(openGen)
                    }
                } else {
                    hideOverlay(openGen)
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                portalProgress.progress = newProgress
                portalProgress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).setType("*/*"), 42)
                    true
                } catch (_: Exception) {
                    fileCallback = null
                    false
                }
            }
        }

        val glass = 0x33FFFFFF
        val portalTop = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(TEAL)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(pill("← Back", glass, Color.WHITE) { closePortal() })
            addView(portalTitle, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("SOAP", glass, Color.WHITE) { showSoapTemplatePicker(wv) }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(6), 0) })
            addView(pill("⟳", glass, Color.WHITE) { wv.reload() })
        }
        val portalBody = FrameLayout(this).apply {
            addView(wv, FrameLayout.LayoutParams(-1, -1))
            addView(loadingOverlay, FrameLayout.LayoutParams(-1, -1))
        }
        portalLayer.addView(portalTop)
        portalLayer.addView(portalProgress, LinearLayout.LayoutParams(-1, dp(3)))
        portalLayer.addView(portalStatus)
        portalLayer.addView(portalBody, LinearLayout.LayoutParams(-1, 0, 1f))

        fun openPortal(d: LocalDate, focusEv: Ev?) {
            val myGen = ++openGen
            val acct = Api.acct(sp, d)
            portalTitle.text = if (focusEv != null) "${focusEv.label} · ${focusEv.s.format(Api.TF)}" else "TeleHippo · ${d.format(df)}"
            portalStatus.visibility = View.GONE
            portalLayer.visibility = View.VISIBLE
            loadingMsg.text = if (focusEv != null) "Opening ${focusEv.label}..." else "Opening TeleHippo..."
            loadingOverlay.visibility = View.VISIBLE
            backAction = { closePortal() }

            // Fast path: WebView is already warm on this clinic & date
            if (portalReady && portalSlug == acct.slug && portalDate == d) {
                if (focusEv != null) {
                    autoClickEvent(d, focusEv, myGen)
                } else {
                    wv.evaluateJavascript("document.querySelectorAll('.ant-modal-close').forEach(function(b){try{b.click();}catch(e){}});", null)
                    hideOverlay(myGen)
                }
                return
            }

            portalReady = false
            pendingFocusEv = focusEv
            Thread {
                try {
                    val (cookie, userData) = Api.webSession(this, acct)
                    val udObj = try { org.json.JSONObject(userData) } catch (_: Exception) { null }
                    val realSlug = udObj?.optJSONObject("retailer")?.optString("slug")?.takeIf { it.isNotBlank() } ?: acct.slug
                    val targetUrl = Api.schedulerUrl(realSlug, d)
                    val pairs = cookie.split(";").map { it.trim() }.filter { it.contains("=") && !it.endsWith("=") }
                    ui.post {
                        if (myGen != openGen || activeWebView !== wv) return@post
                        portalSlug = acct.slug
                        portalDate = d
                        pendingUserData = userData
                        pendingSlug = realSlug
                        pendingTargetUrl = targetUrl
                        injected = false
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(wv, true)
                        cm.removeAllCookies {
                            var left = pairs.size
                            fun doneOne() {
                                if (--left <= 0) {
                                    cm.flush()
                                    wv.loadUrl("https://a.telehippo.com/r/login")
                                }
                            }
                            if (pairs.isEmpty()) wv.loadUrl("https://a.telehippo.com/r/login")
                            else pairs.forEach { pair -> cm.setCookie("https://a.telehippo.com", "$pair; Path=/; Secure") { doneOne() } }
                        }
                    }
                } catch (e: Exception) {
                    ui.post {
                        if (myGen != openGen) return@post
                        loadingOverlay.visibility = View.GONE
                        portalStatus.visibility = View.VISIBLE
                        portalStatus.text = "Failed to open TeleHippo: $e"
                    }
                }
            }.start()
        }

        dayView.onEventClick = { ev -> openPortal(date, ev) }
        fun go(n: Long) { date = date.plusDays(n); load() }
        dateBtn.setOnClickListener {
            DatePickerDialog(this, { _, y, m, dd -> date = LocalDate.of(y, m + 1, dd); load() }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(txt("CK.app", 22f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("Portal", glass, Color.WHITE) { openPortal(date, null) }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(8), 0) })
            addView(pill("Settings", glass, Color.WHITE) { backAction = { showCalendar() }; showSettings { showCalendar() } })
        }
        val nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0)
            addView(pill("‹", glass, Color.WHITE) { go(-1) })
            addView(dateBtn, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("›", glass, Color.WHITE) { go(1) })
            addView(pill("Today", Color.WHITE, TEAL) { date = LocalDate.now(Api.ZONE); load() }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(TEAL); setPadding(dp(14), dp(12), dp(14), dp(12)); addView(top); addView(nav) }
        val calRoot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(LIGHT); addView(head); addView(status) }
        calRoot.addView(ScrollView(this).apply { addView(dayView) }, LinearLayout.LayoutParams(-1, 0, 1f))

        val container = FrameLayout(this).apply {
            addView(calRoot, FrameLayout.LayoutParams(-1, -1))
            addView(portalLayer, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(container)
        load()
    }

    private fun applySoapTemplateToWebView(wv: WebView, tpl: SoapTemplate, append: Boolean) {
        wv.evaluateJavascript(SoapTemplates.buildFillScript(tpl, append)) { raw ->
            var filledNames = listOf<String>()
            var totalEditors = -1
            var errMsg = ""
            try {
                if (!raw.isNullOrBlank() && raw != "null") {
                    val decoded = org.json.JSONTokener(raw).nextValue()
                    val jsonStr = decoded as? String ?: raw
                    val obj = org.json.JSONObject(jsonStr)
                    totalEditors = obj.optInt("totalEditors", -1)
                    errMsg = obj.optString("error", "")
                    val arr = obj.optJSONArray("filled")
                    if (arr != null) {
                        filledNames = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                    }
                }
            } catch (e: Exception) {
                errMsg = e.message ?: "parse error"
            }
            if (filledNames.isNotEmpty()) {
                Toast.makeText(this, "Filled ${filledNames.size} fields: ${filledNames.joinToString(", ")}", Toast.LENGTH_SHORT).show()
            } else {
                SoapTemplates.copyToClipboard(this, tpl)
                val info = if (errMsg.isNotBlank()) " ($errMsg)" else if (totalEditors >= 0) " (editors: $totalEditors)" else ""
                Toast.makeText(this, "No SOAP fields found$info — copied to clipboard", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showSoapTemplatePicker(wv: WebView) {
        val templates = SoapTemplates.load(sp)
        val dialogBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(4))
        }
        val appendCb = CheckBox(this).apply {
            text = "Append to existing text"
            setTextColor(INK)
            textSize = 14f
        }
        dialogBox.addView(appendCb)

        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        dialogBox.addView(ScrollView(this).apply { addView(listBox) }, LinearLayout.LayoutParams(-1, -2))

        lateinit var dlg: AlertDialog
        if (templates.isEmpty()) {
            listBox.addView(txt("No templates yet. Tap \"+ New\" to create one.", 14f, MUTED, false).apply {
                setPadding(dp(4), dp(12), dp(4), dp(12))
            })
        } else {
            for (tpl in templates) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = bg(LIGHT, 10)
                    setPadding(dp(12), dp(10), dp(10), dp(10))
                }
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(txt(tpl.name, 15f, INK, true))
                    addView(txt(tpl.filledBadges(), 12f, MUTED, false))
                }
                row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                val copyBtn = pill("Copy", 0xFFDDEFEE.toInt(), TEAL_DARK) {
                    SoapTemplates.copyToClipboard(this, tpl)
                    Toast.makeText(this, "Copied \"${tpl.name}\"", Toast.LENGTH_SHORT).show()
                    dlg.dismiss()
                }.apply {
                    textSize = 12f
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                }
                row.addView(copyBtn, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
                row.setOnClickListener {
                    dlg.dismiss()
                    applySoapTemplateToWebView(wv, tpl, appendCb.isChecked)
                }
                listBox.addView(row, mp(8))
            }
        }

        dlg = AlertDialog.Builder(this)
            .setTitle("Insert SOAP Template")
            .setView(dialogBox)
            .setPositiveButton("+ New") { _, _ ->
                showSoapTemplateEditor(null) { showSoapTemplatePicker(wv) }
            }
            .setNeutralButton("Manage") { _, _ ->
                showSoapTemplateManager { showSoapTemplatePicker(wv) }
            }
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
    }

    private fun showSoapTemplateManager(onDone: (() -> Unit)? = null) {
        val dlg = Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LIGHT)
        }
        val glass = 0x33FFFFFF
        val listBox = col(LIGHT)

        fun render() {
            listBox.removeAllViews()
            val templates = SoapTemplates.load(sp)
            if (templates.isEmpty()) {
                listBox.addView(txt("No SOAP templates yet. Tap \"+ New\" to add one.", 14f, MUTED, false).apply {
                    setPadding(dp(4), dp(16), dp(4), dp(16))
                })
                return
            }
            for (tpl in templates) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = bg(Color.WHITE, 12)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
                card.addView(txt(tpl.name, 16f, INK, true))
                card.addView(txt("Sections: ${tpl.filledBadges()}", 12f, MUTED, false).apply { setPadding(0, dp(2), 0, dp(8)) })
                val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                val editBtn = pill("Edit", 0xFFDDEFEE.toInt(), TEAL_DARK) {
                    showSoapTemplateEditor(tpl) { render() }
                }.apply { textSize = 13f; setPadding(dp(12), dp(6), dp(12), dp(6)) }
                val copyBtn = pill("Copy", 0xFFE3E8EB.toInt(), INK) {
                    SoapTemplates.copyToClipboard(this, tpl)
                    Toast.makeText(this, "Copied \"${tpl.name}\"", Toast.LENGTH_SHORT).show()
                }.apply { textSize = 13f; setPadding(dp(12), dp(6), dp(12), dp(6)) }
                val delBtn = pill("Delete", 0xFFFDE8E8.toInt(), 0xFFB91C1C.toInt()) {
                    AlertDialog.Builder(this)
                        .setTitle("Delete template?")
                        .setMessage("Delete \"${tpl.name}\"?")
                        .setPositiveButton("Delete") { _, _ ->
                            SoapTemplates.delete(sp, tpl.id)
                            render()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }.apply { textSize = 13f; setPadding(dp(12), dp(6), dp(12), dp(6)) }
                actions.addView(editBtn)
                actions.addView(copyBtn, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
                actions.addView(delBtn, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
                card.addView(actions)
                listBox.addView(card, mp(10))
            }
        }

        val topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(TEAL)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(pill("← Back", glass, Color.WHITE) { dlg.dismiss() })
            addView(txt("SOAP Templates", 17f, Color.WHITE, true).apply { setPadding(dp(12), 0, dp(12), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("+ New", Color.WHITE, TEAL) {
                showSoapTemplateEditor(null) { render() }
            })
        }
        root.addView(topBar)
        root.addView(ScrollView(this).apply { setBackgroundColor(LIGHT); addView(listBox) }, LinearLayout.LayoutParams(-1, 0, 1f))
        render()
        dlg.setContentView(root)
        dlg.setOnDismissListener { onDone?.invoke() }
        dlg.show()
    }

    private fun showSoapTemplateEditor(existing: SoapTemplate?, onSaved: () -> Unit) {
        val dlg = Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LIGHT)
        }
        val glass = 0x33FFFFFF
        val form = col(LIGHT)

        fun fieldCard(label: String, hintText: String, initial: String, singleLine: Boolean = false): EditText {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = bg(Color.WHITE, 12)
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            card.addView(txt(label, 14f, TEAL, true))
            val et = EditText(this).apply {
                hint = hintText
                setText(initial)
                if (singleLine) {
                    isSingleLine = true
                } else {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    minLines = 3
                    gravity = Gravity.TOP or Gravity.START
                }
            }
            card.addView(et)
            form.addView(card, mp(10))
            return et
        }

        val nameEt = fieldCard("Template Name", "e.g., Follow-up, Neck & Shoulder", existing?.name ?: "", singleLine = true)
        val subjEt = fieldCard("Subjective", "Client's reported symptoms / history", existing?.subjective ?: "")
        val objEt = fieldCard("Objective", "Observations, ROM, palpation findings", existing?.objective ?: "")
        val assessEt = fieldCard("Assessment / Action", "Clinical assessment or treatment performed", existing?.assessment ?: "")
        val planEt = fieldCard("Plan", "Home care, stretches, follow-up plan", existing?.plan ?: "")
        val goalEt = fieldCard("Functional Goal", "Target functional outcome", existing?.functionalGoal ?: "")
        form.addView(txt("Leave any section blank to skip filling that field. Functional Limitation is skipped automatically.", 12f, MUTED, false).apply {
            setPadding(dp(4), dp(10), dp(4), dp(16))
        })

        fun doSave() {
            val name = nameEt.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(this, "Please enter a template name", Toast.LENGTH_SHORT).show()
                return
            }
            val tpl = SoapTemplate(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name,
                subjective = subjEt.text.toString().trim(),
                objective = objEt.text.toString().trim(),
                assessment = assessEt.text.toString().trim(),
                plan = planEt.text.toString().trim(),
                functionalGoal = goalEt.text.toString().trim()
            )
            SoapTemplates.upsert(sp, tpl)
            Toast.makeText(this, "Saved \"$name\"", Toast.LENGTH_SHORT).show()
            dlg.dismiss()
            onSaved()
        }

        val topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(TEAL)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(pill("Cancel", glass, Color.WHITE) { dlg.dismiss() })
            addView(txt(if (existing == null) "New Template" else "Edit Template", 17f, Color.WHITE, true).apply { setPadding(dp(12), 0, dp(12), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("Save", Color.WHITE, TEAL) { doSave() })
        }
        root.addView(topBar)
        root.addView(ScrollView(this).apply { setBackgroundColor(LIGHT); addView(form) }, LinearLayout.LayoutParams(-1, 0, 1f))
        dlg.setContentView(root)
        dlg.show()
    }
}
