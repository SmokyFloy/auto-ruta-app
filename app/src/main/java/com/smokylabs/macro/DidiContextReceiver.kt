package com.smokylabs.macro

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Recibe únicamente estado visual; nunca ejecuta clics ni macros. */
class DidiContextReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DIDI_CONTEXT) return

        val previous = MacroBus.didiContext.value
        MacroBus.didiContext.value = previous.copy(
            packageName = intent.getStringExtra("packageName") ?: previous.packageName,
            screenContext = intent.getStringExtra("screenContext") ?: previous.screenContext,
            centerConfirmed = intent.getBooleanExtra("centerConfirmed", previous.centerConfirmed),
            directOfferVisible = intent.getBooleanExtra("directOfferVisible", previous.directOfferVisible),
            evaluationBusy = if (intent.hasExtra("evaluationBusy")) {
                intent.getBooleanExtra("evaluationBusy", false)
            } else {
                previous.evaluationBusy
            },
            acceptButtonBounds = readBounds(intent),
            updatedAtMillis = intent.getLongExtra("updatedAtMillis", System.currentTimeMillis())
        )
        Log.i(TAG, "DIDI_CONTEXT_RECEIVED ${MacroBus.didiContext.value}")
        AutoRutaLogger.log(context, "didi_context", mapOf(
            "screenContext" to MacroBus.didiContext.value.screenContext,
            "centerConfirmed" to MacroBus.didiContext.value.centerConfirmed,
            "directOfferVisible" to MacroBus.didiContext.value.directOfferVisible,
            "evaluationBusy" to MacroBus.didiContext.value.evaluationBusy
        ))
    }

    private fun readBounds(intent: Intent): ScreenRect? {
        if (!intent.hasExtra("buttonLeft")) return null
        return ScreenRect(
            left = intent.getIntExtra("buttonLeft", -1),
            top = intent.getIntExtra("buttonTop", -1),
            right = intent.getIntExtra("buttonRight", -1),
            bottom = intent.getIntExtra("buttonBottom", -1)
        ).takeIf(ScreenRect::isValid)
    }

    private companion object {
        const val TAG = "DidiContextReceiver"
        const val ACTION_DIDI_CONTEXT = "com.smokylabs.macro.DIDI_CONTEXT"
    }
}
