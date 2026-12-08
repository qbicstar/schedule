package com.example.gapnotifier

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Properties
import javax.mail.Folder
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session

class Ev(val id: String, val s: LocalTime, val e: LocalTime, val label: String, val type: String, val color: Int)
class Acct(val tag: String, val slug: String, val user: String, val pw: String, val gmail: String, val gpw: String)
class Resp(val body: String, val cookies: List<String>)

object Api {
    private const val LOGIN = "https://a.telehippo.com/api/r/login"
    fun schedulerUrl(slug: String, d: LocalDate? = null): String =
        "https://a.telehippo.com/l/$slug/r/scheduler" + (if (d != null) "?date=$d" else "")
    val ZONE: ZoneId = ZoneId.of("America/Vancouver")
    private val IGNORE = Regex("db\\s*not\\s*done", RegexOption.IGNORE_CASE)
    val TF: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    private val DEF = mapOf(
        DayOfWeek.TUESDAY to "12:40-17:10", DayOfWeek.WEDNESDAY to "10:30-17:40", DayOfWeek.FRIDAY to "10:30-17:40",
        DayOfWeek.SATURDAY to "11:00-18:10", DayOfWeek.SUNDAY to "11:00-18:10")

    fun hoursFor(sp: SharedPreferences, dow: DayOfWeek): Pair<LocalTime, LocalTime>? {
        val k = "h_" + dow.name
        val v = (if (sp.contains(k)) sp.getString(k, "off") else DEF[dow]) ?: return null
        if (v == "off") return null
        val (a, b) = v.split("-")
        return LocalTime.parse(a) to LocalTime.parse(b)
    }

    fun hours(ctx: Context, d: LocalDate): Pair<LocalTime, LocalTime>? = hoursFor(ctx.getSharedPreferences("c", 0), d.dayOfWeek)

    fun acct(sp: SharedPreferences, d: LocalDate): Acct {
        val t = d.dayOfWeek == DayOfWeek.TUESDAY
        fun g(k: String) = sp.getString(k, "") ?: ""
        val p = if (t) "t_" else ""
        return Acct(if (t) "tue" else "main", g(p + "slug"), g("user"), g("pw"), g("gmail"), g("gpw"))
    }

    fun gaps(evs: List<Ev>, ws: LocalTime, we: LocalTime): List<Pair<LocalTime, LocalTime>> {
        val out = mutableListOf<Pair<LocalTime, LocalTime>>()
        var cur = ws
        fun add(a: LocalTime, b: LocalTime) { if (Duration.between(a, b).toMinutes() >= 20) out.add(a to b) }
        for (ev in evs) { add(cur, minOf(ev.s, we)); if (ev.e > cur) cur = ev.e }
        add(cur, we)
        return out
    }

    @Synchronized
    fun session(ctx: Context, a: Acct, force: Boolean = false): String {
        val sp = ctx.getSharedPreferences("c", 0)
        val ck = sp.getString("ck_" + a.tag, null)
        val at = sp.getLong("at_" + a.tag, 0L)
        if (!force && ck != null && System.currentTimeMillis() - at < 23 * 3600_000L) return ck
        if (a.slug.isBlank() || a.user.isBlank() || a.pw.isBlank() || a.gmail.isBlank() || a.gpw.isBlank())
            error("Fill in the ${a.tag} credentials in Settings first")
        val t0 = System.currentTimeMillis()
        val l1 = JSONObject().put("retailerSlug", a.slug).put("username", a.user).put("password", a.pw).put("skipPasskey", true)
        http(LOGIN, l1.toString(), null, null, a.slug)
        val code = waitForCode(a.gmail, a.gpw, t0)
        val l2 = JSONObject(l1.toString()).put("code", code).put("isResent", false)
        val r2 = http(LOGIN, l2.toString(), null, null, a.slug)
        val rawCookies = r2.cookies.map { it.substringBefore(";").trim() }.filter { it.isNotEmpty() }.distinct()
        if (rawCookies.none { it.startsWith("retailer_id_token") })
            error("Login did not return a session. Code used: $code. Response: " + r2.body.take(300))
        val c = (rawCookies + "i18next=en").distinct().joinToString("; ")
        val ud = try { JSONObject(r2.body).optJSONObject("data")?.toString() } catch (_: Exception) { null }
        val ed = sp.edit().putString("ck_" + a.tag, c).putLong("at_" + a.tag, System.currentTimeMillis())
        if (ud != null) ed.putString("ud_" + a.tag, ud)
        ed.apply()
        return c
    }

    private fun extractRid(cookie: String): String =
        cookie.split(";").map { it.trim() }
            .firstOrNull { it.startsWith("retailer_id_token_") }
            ?.substringBefore("=")?.substringAfterLast("_")
            ?: cookie.substringBefore("=").substringAfterLast("_")

    fun webSession(ctx: Context, a: Acct): Pair<String, String> {
        val sp = ctx.getSharedPreferences("c", 0)
        var c = session(ctx, a)
        var ud = sp.getString("ud_" + a.tag, null)
        if (ud.isNullOrBlank()) {
            try {
                val r = http("https://a.telehippo.com/api/r/loginToRetailer",
                    JSONObject().put("retailerSlug", a.slug).toString(), c, extractRid(c), a.slug)
                val newUd = JSONObject(r.body).optJSONObject("data")?.toString()
                if (!newUd.isNullOrBlank()) {
                    val newCks = r.cookies.map { it.substringBefore(";").trim() }.filter { it.isNotEmpty() }.distinct()
                    if (newCks.any { it.startsWith("retailer_id_token") }) {
                        c = (newCks + "i18next=en").distinct().joinToString("; ")
                    }
                    ud = newUd
                    sp.edit().putString("ck_" + a.tag, c).putString("ud_" + a.tag, ud).putLong("at_" + a.tag, System.currentTimeMillis()).apply()
                }
            } catch (_: Exception) {}
        }
        if (ud.isNullOrBlank()) {
            c = session(ctx, a, true)
            ud = sp.getString("ud_" + a.tag, null) ?: ""
        }
        return c to ud
    }

    fun events(ctx: Context, d: LocalDate): List<Ev> {
        val a = acct(ctx.getSharedPreferences("c", 0), d)
        return try { fetch(d, a, session(ctx, a)) } catch (e: Exception) {
            if (e.message?.contains("HTTP 401") == true) fetch(d, a, session(ctx, a, true)) else throw e
        }
    }

    private fun fetch(d: LocalDate, a: Acct, cookie: String): List<Ev> {
        val df = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val s = d.atStartOfDay(ZONE).withZoneSameInstant(ZoneOffset.UTC).format(df)
        val e = d.plusDays(1).atStartOfDay(ZONE).minusSeconds(1).withZoneSameInstant(ZoneOffset.UTC).format(df)
        val q = """{ searchEvents (data:{startDate:"$s",endDate:"$e"}) { success,error, data { events { id,startTime,endTime, client { fullName }, appointmentType { name, color } } } }}"""
        val rid = extractRid(cookie)
        val r = http("https://a.telehippo.com/api/r/graphql", JSONObject().put("query", q).toString(), cookie, rid, a.slug)
        val se = JSONObject(r.body).getJSONObject("data").getJSONObject("searchEvents")
        if (!se.optBoolean("success")) error("Schedule request failed: " + se.optString("error"))
        val arr = se.getJSONObject("data").getJSONArray("events")
        val tf = DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT'Z", Locale.ENGLISH)
        fun parse(x: String) = OffsetDateTime.parse(x.substringBefore(" ("), tf).atZoneSameInstant(ZONE).toLocalDateTime()
        return (0 until arr.length()).map { arr.getJSONObject(it) }.mapNotNull { o ->
            val st = parse(o.getString("startTime")); val en = parse(o.getString("endTime"))
            if (st.toLocalDate() != d) return@mapNotNull null
            val at = o.optJSONObject("appointmentType")
            val ty = at?.optString("name")?.takeIf { it != "null" } ?: ""
            val col = try { Color.parseColor(at?.optString("color") ?: "") } catch (x: Exception) { 0 }
            val n = o.optJSONObject("client")?.optString("fullName")?.takeIf { it.isNotBlank() && it != "null" } ?: ty.ifBlank { "Booked" }
            if (IGNORE.containsMatchIn("$n $ty")) return@mapNotNull null
            val id = o.optString("id", "")
            Ev(id, st.toLocalTime(), en.toLocalTime(), n, if (n == ty) "" else ty, col)
        }.sortedBy { it.s }
    }

    private fun http(url: String, body: String, cookie: String?, rid: String?, slug: String): Resp {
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

    private class Ipv4SslSocketFactory(private val base: javax.net.ssl.SSLSocketFactory) : javax.net.ssl.SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = base.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = base.supportedCipherSuites
        override fun createSocket(s: java.net.Socket, host: String, port: Int, autoClose: Boolean): java.net.Socket =
            base.createSocket(s, host, port, autoClose)
        override fun createSocket(host: String, port: Int): java.net.Socket = connectV4(host, port)
        override fun createSocket(host: String, port: Int, localHost: java.net.InetAddress, localPort: Int): java.net.Socket =
            connectV4(host, port)
        override fun createSocket(host: java.net.InetAddress, port: Int): java.net.Socket =
            base.createSocket(host, port)
        override fun createSocket(address: java.net.InetAddress, port: Int, localAddress: java.net.InetAddress, localPort: Int): java.net.Socket =
            base.createSocket(address, port, localAddress, localPort)
        override fun createSocket(): java.net.Socket = base.createSocket()

        private fun connectV4(host: String, port: Int): java.net.Socket {
            val v4 = java.net.InetAddress.getAllByName(host).firstOrNull { it is java.net.Inet4Address }
                ?: throw java.net.UnknownHostException("No IPv4 address for $host")
            val raw = java.net.Socket()
            raw.connect(java.net.InetSocketAddress(v4, port), 15000)
            return base.createSocket(raw, host, port, true)
        }
    }

    private fun connectMail(user: String, pw: String): javax.mail.Store {
        fun open(ipv4Only: Boolean): javax.mail.Store {
            val props = Properties()
            props["mail.imaps.timeout"] = "20000"
            props["mail.imaps.ssl.checkserveridentity"] = "true"
            if (ipv4Only) {
                props["mail.imaps.ssl.socketFactory"] = Ipv4SslSocketFactory(javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory)
                props["mail.imaps.ssl.socketFactory.fallback"] = "false"
            } else {
                props["mail.imaps.connectiontimeout"] = "15000"
            }
            val store = Session.getInstance(props).getStore("imaps")
            store.connect("imap.gmail.com", user, pw)
            return store
        }
        return try {
            open(false)
        } catch (e: javax.mail.AuthenticationFailedException) {
            throw e
        } catch (e: Exception) {
            // Some networks have no working IPv6 route, so retry over IPv4 while keeping TLS SNI for imap.gmail.com
            try { open(true) } catch (_: Exception) { throw e }
        }
    }

    private fun isSslError(t: Throwable?): Boolean {
        var cur = t
        while (cur != null) {
            if (cur is javax.net.ssl.SSLException || cur is java.security.cert.CertPathValidatorException) return true
            cur = cur.cause
        }
        return false
    }

    private fun waitForCode(user: String, pw: String, t0: Long): String {
        var last: Exception? = null
        var sslErrors = 0
        repeat(20) {
            Thread.sleep(4000)
            try {
                val store = connectMail(user, pw)
                try {
                    val f = store.getFolder("INBOX"); f.open(Folder.READ_ONLY)
                    val n = f.messageCount
                    if (n > 0) for (m in f.getMessages(maxOf(1, n - 9), n).reversed()) {
                        if ((m.receivedDate?.time ?: 0L) < t0 - 30000) continue
                        Regex("verification code\\W+([A-Za-z0-9]{4,10})\\b", RegexOption.IGNORE_CASE)
                            .find(text(m).replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " "))?.let { return it.groupValues[1] }
                    }
                } finally { store.close() }
            } catch (e: javax.mail.AuthenticationFailedException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (isSslError(e) && ++sslErrors >= 2) throw e
            }
        }
        error("No emailed code arrived" + (last?.let { ". Last error: $it" } ?: ""))
    }

    private fun text(p: Part): String = when {
        p.isMimeType("multipart/*") -> (p.content as Multipart).let { m -> (0 until m.count).joinToString(" ") { text(m.getBodyPart(it)) } }
        p.isMimeType("text/*") -> p.content.toString()
        else -> ""
    }
}
