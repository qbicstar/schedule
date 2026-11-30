package com.example.gapnotifier

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class ScheduleWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx)) }
    }

    companion object {
        fun save(ctx: Context, text: String, date: LocalDate) {
            ctx.getSharedPreferences("c", 0).edit()
                .putString("w_text", text).putString("w_date", date.toString()).putLong("w_at", System.currentTimeMillis()).apply()
            val mgr = AppWidgetManager.getInstance(ctx)
            mgr.getAppWidgetIds(ComponentName(ctx, ScheduleWidget::class.java)).forEach { mgr.updateAppWidget(it, views(ctx)) }
        }

        private fun views(ctx: Context): RemoteViews {
            val sp = ctx.getSharedPreferences("c", 0)
            val text = sp.getString("w_text", null) ?: "No update yet. It fills in after the 9am update, or open CK.app, go to Settings and tap Test notification now."
            val ds = sp.getString("w_date", null)
            val at = sp.getLong("w_at", 0L)
            val today = LocalDate.now(Api.ZONE)
            val title = if (ds == null) "CK.app" else {
                val d = LocalDate.parse(ds)
                d.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)) + (if (d != today) " (not today)" else "")
            }
            val foot = if (at == 0L) "" else "Updated " + Instant.ofEpochMilli(at).atZone(Api.ZONE).format(DateTimeFormatter.ofPattern("EEE h:mm a", Locale.ENGLISH))
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            v.setTextViewText(R.id.w_title, title)
            v.setTextViewText(R.id.w_body, text)
            v.setTextViewText(R.id.w_foot, foot)
            v.setOnClickPendingIntent(R.id.w_root,
                PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }
    }
}
