package com.example.gapnotifier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.work.*
import java.time.*
import java.util.concurrent.TimeUnit

class GapWorker(private val ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        val manual = inputData.getBoolean("manual", false)
        val quiet = inputData.getBoolean("quiet", false)
        if (!manual) schedule(ctx)
        val today = LocalDate.now(Api.ZONE)
        try {
            val msg = check(manual)
            if (msg != null && !quiet) show("Today's schedule", msg)
            ScheduleWidget.save(ctx, msg ?: "Day off today", today)
        } catch (e: Exception) {
            if (!quiet) show("Gap check failed", e.toString())
            ScheduleWidget.save(ctx, "Couldn't update: " + e.toString().take(120), today)
        }
        return Result.success()
    }

    private fun check(manual: Boolean): String? {
        val today = LocalDate.now(Api.ZONE)
        val (ws, we) = Api.hours(ctx, today) ?: return if (manual) "Day off today, nothing to check." else null
        val evs = Api.events(ctx, today)
        val gaps = Api.gaps(evs, ws, we).map { "${it.first.format(Api.TF)} - ${it.second.format(Api.TF)} (${Duration.between(it.first, it.second).toMinutes()} min)" }
        val booked = if (evs.isEmpty()) "Nothing booked" else evs.joinToString("\n") { "${it.s.format(Api.TF)} - ${it.e.format(Api.TF)}  ${it.label}" }
        return "Booked:\n$booked\n\nOpen (20+ min):\n" + (if (gaps.isEmpty()) "None" else gaps.joinToString("\n"))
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
            val now = ZonedDateTime.now(Api.ZONE)
            var t = now.withHour(9).withMinute(0).withSecond(0).withNano(0)
            if (!t.isAfter(now)) t = t.plusDays(1)
            val req = OneTimeWorkRequestBuilder<GapWorker>()
                .setInitialDelay(Duration.between(now, t).toMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("daily-" + t.toLocalDate(), ExistingWorkPolicy.REPLACE, req)
        }
    }
}
