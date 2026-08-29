package com.smokylabs.macro

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

object AutoRutaLogger {
    private val lock = Any()
    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun log(context: Context, event: String, fields: Map<String, Any?> = emptyMap()) {
        runCatching {
            val now = System.currentTimeMillis()
            val directory = File(context.getExternalFilesDir(null), "autoruta_logs").apply { mkdirs() }
            val file = File(directory, "autoruta_${dayFormat.format(Date(now))}.jsonl")
            val json = JSONObject().apply {
                put("timestamp", now)
                put("event", event)
                fields.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
            }
            synchronized(lock) { file.appendText(json.toString() + "\n") }
        }.onFailure { Log.e("AutoRutaLogger", "LOG_WRITE_FAILED event=$event", it) }
    }

    fun directory(context: Context): File =
        File(context.getExternalFilesDir(null), "autoruta_logs")
}
