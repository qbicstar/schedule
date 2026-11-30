package com.example.gapnotifier

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsService.RemoteViewsFactory = Factory(applicationContext)

    class Factory(private val ctx: Context) : RemoteViewsService.RemoteViewsFactory {
        private var lines = listOf<String>()
        private fun load() {
            lines = (ctx.getSharedPreferences("c", 0).getString("w_text", null)
                ?: "No update yet. It fills in after the 9am update, or tap the refresh button.").lines()
        }
        override fun onCreate() = load()
        override fun onDataSetChanged() = load()
        override fun onDestroy() {}
        override fun getCount() = lines.size
        override fun getViewAt(i: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_item)
            val t = lines[i]
            val sp = SpannableString(if (t.isEmpty()) " " else t)
            if (t.endsWith(":")) {
                sp.setSpan(StyleSpan(Typeface.BOLD), 0, sp.length, 0)
                sp.setSpan(ForegroundColorSpan(0xFF139C94.toInt()), 0, sp.length, 0)
            }
            v.setTextViewText(R.id.w_item, sp)
            v.setOnClickFillInIntent(R.id.w_item, Intent())
            return v
        }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(i: Int) = i.toLong()
        override fun hasStableIds() = false
    }
}
