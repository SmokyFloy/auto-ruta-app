package com.smokylabs.macro

import android.content.Context

object AutoRutaPreferences {
    private const val FILE_NAME = "auto_ruta_preferences"
    private const val KEY_CENTER_REFRESH_ENABLED = "center_refresh_enabled"
    private const val KEY_CENTER_REFRESH_SECONDS = "center_refresh_seconds"
    private const val KEY_VOICE_ALARM_CHANNEL = "voice_alarm_channel"

    fun isCenterRefreshEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_CENTER_REFRESH_ENABLED, false)

    fun setCenterRefreshEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CENTER_REFRESH_ENABLED, enabled)
            .apply()
    }

    fun centerRefreshSeconds(context: Context): Int =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_CENTER_REFRESH_SECONDS, 10)
            .coerceIn(8, 15)

    fun setCenterRefreshSeconds(context: Context, seconds: Int) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CENTER_REFRESH_SECONDS, seconds.coerceIn(8, 15))
            .apply()
    }

    fun usesAlarmVoiceChannel(context: Context): Boolean =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_VOICE_ALARM_CHANNEL, true)

    fun setUsesAlarmVoiceChannel(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VOICE_ALARM_CHANNEL, enabled)
            .apply()
    }
}
