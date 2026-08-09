package com.smokylabs.macro

import android.content.Context
import com.google.gson.Gson

/** Keeps the latest command while Android reconnects the accessibility service. */
object PendingMacroStore {
    private const val PREFS = "pending_macro_commands"
    private const val KEY_SEQUENCE = "sequence"
    private val gson = Gson()

    fun save(context: Context, sequence: MacroSequence) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SEQUENCE, gson.toJson(sequence))
            .apply()
    }

    fun take(context: Context): MacroSequence? {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = preferences.getString(KEY_SEQUENCE, null) ?: return null
        return runCatching { gson.fromJson(raw, MacroSequence::class.java) }
            .getOrNull()
            ?.also { preferences.edit().remove(KEY_SEQUENCE).apply() }
    }
}
