package com.example.gapnotifier

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class ScheduleWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx)) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == REFRESH) {
            ctx.getSharedPreferences("c", 0).edit().putBoolean("w_busy", true).apply()
            refreshAll(ctx)
            WorkManager.getInstance(ctx).enqueue(
                OneTimeWorkRequestBuilder<GapWorker>().setInputData(workDataOf("manual" to true, "quiet" to true)).build())
        }
    }

    companion object {
        private const val REFRESH = "com.example.gapnotifier.REFRESH"

        fun save(ctx: Context, text: String, date: LocalDate) {
            ctx.getSharedPreferences("c", 0).edit().putBoolean("w_busy", false)
                .putString("w_text", text).putString("w_date", date.toString()).putLong("w_at", System.currentTimeMillis()).apply()
            refreshAll(ctx)
        }

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ScheduleWidget::class.java))
            ids.forEach { mgr.updateAppWidget(it, views(ctx)) }
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.w_list)
        }

        private fun views(ctx: Context): RemoteViews {
            val sp = ctx.getSharedPreferences("c", 0)
            val ds = sp.getString("w_date", null)
            val at = sp.getLong("w_at", 0L)
            val today = LocalDate.now(Api.ZONE)
            val title = if (ds == null) "CK.app" else {
                val d = LocalDate.parse(ds)
                d.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)) + (if (d != today) " (not today)" else "")
            }
            val foot = if (sp.getBoolean("w_busy", false)) "Refreshing... (can take up to a minute)"
                else if (at == 0L) "" else "Updated " + Instant.ofEpochMilli(at).atZone(Api.ZONE).format(DateTimeFormatter.ofPattern("EEE h:mm a", Locale.ENGLISH))
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            v.setTextViewText(R.id.w_title, title)
            v.setInt(R.id.w_bg, "setImageAlpha", sp.getInt("w_alpha", 60) * 255 / 100)
            v.setTextViewText(R.id.w_foot, foot)
            v.setRemoteAdapter(R.id.w_list, Intent(ctx, WidgetService::class.java))
            val open = Intent(ctx, MainActivity::class.java)
            v.setOnClickPendingIntent(R.id.w_title, PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setPendingIntentTemplate(R.id.w_list, PendingIntent.getActivity(ctx, 1, open, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setOnClickPendingIntent(R.id.w_refresh,
                PendingIntent.getBroadcast(ctx, 2, Intent(ctx, ScheduleWidget::class.java).setAction(REFRESH), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }
    }
}
