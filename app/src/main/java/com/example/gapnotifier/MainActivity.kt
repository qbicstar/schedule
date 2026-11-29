package com.example.gapnotifier

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val sp = getSharedPreferences("c", 0)
        val keys = listOf("slug" to "TeleHippo clinic ID (retailerSlug)", "user" to "TeleHippo username",
            "pw" to "TeleHippo password", "gmail" to "Gmail address", "gpw" to "Gmail app password")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        val fields = keys.map { (k, h) ->
            EditText(this).apply { hint = h; setText(sp.getString(k, "")); if (k.endsWith("pw")) inputType = 129 }.also { box.addView(it) }
        }
        fun save() = keys.forEachIndexed { i, (k, _) ->
            var v = fields[i].text.toString().trim(); if (k == "gpw") v = v.replace(" ", "")
            sp.edit().putString(k, v).apply()
        }
        box.addView(Button(this).apply {
            text = "Save and schedule 9am daily"
            setOnClickListener { save(); GapWorker.schedule(context); Toast.makeText(context, "Scheduled", Toast.LENGTH_SHORT).show() }
        })
        box.addView(Button(this).apply {
            text = "Test now"
            setOnClickListener {
                save()
                WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<GapWorker>().setInputData(workDataOf("manual" to true)).build())
                Toast.makeText(context, "Running, wait about a minute", Toast.LENGTH_LONG).show()
            }
        })
        setContentView(ScrollView(this).apply { addView(box) })
    }
}
