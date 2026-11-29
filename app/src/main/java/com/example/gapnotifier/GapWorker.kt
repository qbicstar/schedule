package com.example.gapnotifier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.work.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Properties
import java.util.concurrent.TimeUnit
import javax.mail.Folder
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session

class GapWorker(private val ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    private var slug = ""
    class Resp(val body: String, val cookies: List<String>)
    class Ev(val s: LocalTime, val e: LocalTime, val label: String)

    override fun doWork(): Result {
        val manual = inputData.getBoolean("manual", false)
        if (!manual) schedule(ctx)
        try {
            val msg = check(ctx.getSharedPreferences("c", 0), manual)
            if (msg != null) show("Today's schedule", msg)
        } catch (e: Exception) { show("Gap check failed", e.toString()) }
        return Result.success()
    }

    private fun check(sp: SharedPreferences, manual: Boolean): String? {
        val today = LocalDate.now(ZoneId.of("America/Vancouver"))
        val (ws, we) = when (today.dayOfWeek) {
            DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY -> LocalTime.of(10, 30) to LocalTime.of(17, 40)
            DayOfWeek.SATURDAY, DayOfWeek.SUNDAY -> LocalTime.of(11, 0) to LocalTime.of(18, 10)
            else -> return if (manual) "Day off today, nothing to check." else null
        }
        fun g(k: String) = sp.getString(k, "") ?: ""
        slug = g("slug")
        val url = "https://a.telehippo.com/api/r/login"
        val t0 = System.currentTimeMillis()
        val l1 = JSONObject().put("retailerSlug", g("slug")).put("username", g("user"))
            .put("password", g("pw")).put("skipPasskey", true)
        http(url, l1.toString(), null)
        val code = waitForCode(g("gmail"), g("gpw"), t0)
        val l2 = JSONObject(l1.toString()).put("code", code).put("isResent", false)
        val r2 = http(url, l2.toString(), null)
        val cookie = r2.cookies.firstOrNull { it.startsWith("retailer_id_token") }?.substringBefore(";")?.plus("; i18next=en")
            ?: error("Login did not return a session. Code used: $code. Response: " + r2.body.take(300))

        val rid = cookie.substringBefore("=").substringAfterLast("_")
        val df = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val s = today.atTime(7, 0, 0).format(df)
        val e = today.plusDays(1).atTime(6, 59, 59).format(df)
        val q = """{ searchEvents (data:{startDate:"$s",endDate:"$e"}) { success,error, data { events { id,startTime,endTime, client { fullName }, appointmentType { name } } } }}"""
        val r = http("https://a.telehippo.com/api/r/graphql", JSONObject().put("query", q).toString(), cookie, rid)
        val se = JSONObject(r.body).getJSONObject("data").getJSONObject("searchEvents")
        if (!se.optBoolean("success")) error("Schedule request failed: " + se.optString("error"))
        val arr = se.getJSONObject("data").getJSONArray("events")
        val tf = DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT'Z", Locale.ENGLISH)
        fun parse(x: String) = OffsetDateTime.parse(x.substringBefore(" ("), tf).withOffsetSameInstant(ZoneOffset.ofHours(-7)).toLocalDateTime()
        val evs = (0 until arr.length()).map { arr.getJSONObject(it) }.mapNotNull { o ->
            val a = parse(o.getString("startTime")); val b = parse(o.getString("endTime"))
            if (a.toLocalDate() != today) return@mapNotNull null
            val n = o.optJSONObject("client")?.optString("fullName")?.takeIf { it.isNotBlank() && it != "null" }
                ?: o.optJSONObject("appointmentType")?.optString("name") ?: "Booked"
            Ev(a.toLocalTime(), b.toLocalTime(), n)
        }.sortedBy { it.s }

        val f = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
        val gaps = mutableListOf<String>()
        var cur = ws
        fun gap(a: LocalTime, b: LocalTime) { val m = Duration.between(a, b).toMinutes(); if (m >= 20) gaps.add("${a.format(f)} - ${b.format(f)} ($m min)") }
        for (ev in evs) { gap(cur, minOf(ev.s, we)); if (ev.e > cur) cur = ev.e }
        gap(cur, we)
        val booked = if (evs.isEmpty()) "Nothing booked" else evs.joinToString("\n") { "${it.s.format(f)} - ${it.e.format(f)}  ${it.label}" }
        return "Booked:\n$booked\n\nOpen (20+ min):\n" + (if (gaps.isEmpty()) "None" else gaps.joinToString("\n"))
    }

    private fun http(url: String, body: String, cookie: String?, rid: String? = null): Resp {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20000; c.readTimeout = 30000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Origin", "https://a.telehippo.com")
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Accept-Language", "en-CA,en;q=0.9")
        c.setRequestProperty("Referer", "https://a.telehippo.com/l/$slug/r/scheduler")
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Chrome/120 Mobile")
        if (cookie != null) c.setRequestProperty("Cookie", cookie)
        if (rid != null) c.setRequestProperty("X-Ellie-Retailer", rid)
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code >= 400) error("HTTP $code from $url: " + (c.errorStream?.bufferedReader()?.readText() ?: "").take(300))
        val text = c.inputStream.bufferedReader().readText()
        val ck = c.headerFields.entries.filter { it.key?.equals("set-cookie", true) == true }.flatMap { it.value }
        return Resp(text, ck)
    }

    private fun waitForCode(user: String, pw: String, t0: Long): String {
        repeat(20) {
            Thread.sleep(4000)
            val store = Session.getInstance(Properties()).getStore("imaps")
            store.connect("imap.gmail.com", user, pw)
            try {
                val f = store.getFolder("INBOX"); f.open(Folder.READ_ONLY)
                val n = f.messageCount
                if (n > 0) for (m in f.getMessages(maxOf(1, n - 9), n).reversed()) {
                    if ((m.receivedDate?.time ?: 0L) < t0 - 30000) continue
                    Regex("verification code\\W+([A-Za-z0-9]{4,10})\\b", RegexOption.IGNORE_CASE)
                        .find(text(m).replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " "))?.let { return it.groupValues[1] }
                }
            } finally { store.close() }
        }
        error("No emailed code arrived")
    }

    private fun text(p: Part): String = when {
        p.isMimeType("multipart/*") -> (p.content as Multipart).let { m -> (0 until m.count).joinToString(" ") { text(m.getBodyPart(it)) } }
        p.isMimeType("text/*") -> p.content.toString()
        else -> ""
    }

    private fun show(title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("gap", "Daily schedule", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(1, Notification.Builder(ctx, "gap").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text.lines().first())
            .setStyle(Notification.BigTextStyle().bigText(text)).build())
    }

    companion object {
        fun schedule(ctx: Context) {
            val now = ZonedDateTime.now(ZoneId.of("America/Vancouver"))
            var t = now.withHour(9).withMinute(0).withSecond(0).withNano(0)
            if (!t.isAfter(now)) t = t.plusDays(1)
            val req = OneTimeWorkRequestBuilder<GapWorker>()
                .setInitialDelay(Duration.between(now, t).toMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("daily-" + t.toLocalDate(), ExistingWorkPolicy.REPLACE, req)
        }
    }
}
