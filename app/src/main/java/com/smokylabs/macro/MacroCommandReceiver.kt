package com.smokylabs.macro

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser

class MacroCommandReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "MacroCommandReceiver"
    }

    private val gson = Gson()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.smokylabs.macro.EXECUTE") return

        val sequenceJson = intent.getStringExtra("sequence")
        Log.d(TAG, "Received EXECUTE intent. sequenceJson=${sequenceJson?.take(500)}")

        val sequenceToEmit = if (sequenceJson != null) {
            parseSequence(sequenceJson)
        } else {
            // Fallback for simple direct commands via intent extras
            val action = intent.getStringExtra("action")
            val x = intent.getFloatExtra("x", -1f)
            val y = intent.getFloatExtra("y", -1f)
            Log.d(TAG, "Fallback extras mode: action=$action x=$x y=$y")

            if (action == "CLICK" && x >= 0f && y >= 0f) {
                MacroSequence(
                    macroName = "Single_Tap",
                    steps = listOf(MacroStep(type = StepType.TAP, x = x, y = y, durationMs = 50, delayAfterMs = 0))
                )
            } else null
        }

        sequenceToEmit?.let {
            val deliveredLive = MacroBus.sequences.subscriptionCount.value > 0 &&
                MacroBus.sequences.tryEmit(it)
            if (deliveredLive) {
                Log.d(TAG, "Sequence delivered live: ${it.macroName} with ${it.steps.size} steps")
            } else {
                PendingMacroStore.save(context, it)
                Log.w(TAG, "Accessibility disconnected; sequence persisted: ${it.macroName}")
            }
        } ?: Log.w(TAG, "Nothing to emit — could not parse intent")
    }

    private fun parseSequence(json: String): MacroSequence? {
        return try {
            val root = JsonParser.parseString(json).asJsonObject

            // Format 1: Legacy action from superruta  { "action": "SR_ACEPTAR" }
            if (root.has("action") && !root.has("macroName")) {
                val action = root.get("action").asString
                val price = root.get("price")
                    ?.takeUnless { it.isJsonNull }
                    ?.asDouble
                    ?.takeIf { it.isFinite() && it > 0.0 }
                val commandId = root.get("commandId")?.takeUnless { it.isJsonNull }?.asString
                val offerId = root.get("offerId")?.takeUnless { it.isJsonNull }?.asString
                val fingerprint = root.get("offerFingerprint")?.takeUnless { it.isJsonNull }?.asString
                Log.d(TAG, "Action format detected: action=$action price=$price commandId=$commandId offerId=$offerId")
                return resolveAction(action, price, commandId, offerId, fingerprint)
            }

            // Format 2: Full macro sequence { "macroName": "...", "steps": [...] }
            val parsed = gson.fromJson(json, MacroSequence::class.java)
            if (parsed.macroName != null && parsed.steps.isNotEmpty()) {
                Log.d(TAG, "Full sequence format: name=${parsed.macroName}, steps=${parsed.steps.size}")
                parsed
            } else {
                Log.w(TAG, "Parsed but fields are null/empty: name=${parsed.macroName}")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing sequence JSON: $json", e)
            null
        }
    }

    /**
     * Maps high-level actions from superruta to concrete tap sequences.
     * Coordinates are for DiDi driver app on 1080x2340 screen.
     */
    private fun resolveAction(
        action: String,
        price: Double? = null,
        commandId: String? = null,
        offerId: String? = null,
        offerFingerprint: String? = null
    ): MacroSequence? {
        return when (action) {
            "SR_ACEPTAR", "PON_TU_PRECIO_P1" -> MacroSequence(
                macroName = if (action == "SR_ACEPTAR") "Aceptar_Oferta" else "Tarifa_1",
                action = action,
                offerPrice = price,
                confirmationText = confirmationText(action, price),
                commandId = commandId,
                offerId = offerId,
                offerFingerprint = offerFingerprint,
                steps = listOf(
                    MacroStep(type = StepType.TAP, x = 511f, y = 1644f, durationMs = 50, delayAfterMs = 150),
                    MacroStep(type = StepType.TAP, x = 511f, y = 1644f, durationMs = 50, delayAfterMs = 150),
                    MacroStep(type = StepType.TAP, x = 511f, y = 1644f, durationMs = 50, delayAfterMs = 0)
                )
            )
            "PON_TU_PRECIO_P2" -> MacroSequence(
                macroName = "Tarifa_2",
                action = action,
                offerPrice = price,
                confirmationText = confirmationText(action, price),
                commandId = commandId,
                offerId = offerId,
                offerFingerprint = offerFingerprint,
                steps = listOf(
                    // Esperar 6 segundos de cortesía + 200 ms
                    MacroStep(type = StepType.DELAY, delayAfterMs = 6200L),
                    // Toque simple
                    MacroStep(type = StepType.TAP, x = 204f, y = 2061f, durationMs = 50, delayAfterMs = 150L),
                    // Clic largo
                    MacroStep(type = StepType.LONG_PRESS, x = 200f, y = 2050f, durationMs = 800, delayAfterMs = 0)
                )
            )
            "PON_TU_PRECIO_P3" -> MacroSequence(
                macroName = "Tarifa_3",
                action = action,
                offerPrice = price,
                confirmationText = confirmationText(action, price),
                commandId = commandId,
                offerId = offerId,
                offerFingerprint = offerFingerprint,
                steps = listOf(
                    // Esperar 6 segundos de cortesía + 400 ms
                    MacroStep(type = StepType.DELAY, delayAfterMs = 6400L),
                    // Toque simple
                    MacroStep(type = StepType.TAP, x = 500f, y = 2045f, durationMs = 50, delayAfterMs = 150L),
                    // Clic largo
                    MacroStep(type = StepType.LONG_PRESS, x = 502f, y = 2040f, durationMs = 800, delayAfterMs = 0)
                )
            )
            "PON_TU_PRECIO_P4" -> MacroSequence(
                macroName = "Tarifa_4",
                action = action,
                offerPrice = price,
                confirmationText = confirmationText(action, price),
                commandId = commandId,
                offerId = offerId,
                offerFingerprint = offerFingerprint,
                steps = listOf(
                    // Esperar 6 segundos de cortesía + 600 ms
                    MacroStep(type = StepType.DELAY, delayAfterMs = 6600L),
                    // Clic largo
                    MacroStep(type = StepType.LONG_PRESS, x = 780f, y = 2041f, durationMs = 800, delayAfterMs = 150L),
                    // Segundo clic largo
                    MacroStep(type = StepType.LONG_PRESS, x = 784f, y = 2039f, durationMs = 800, delayAfterMs = 0)
                )
            )
            "SR_RECHAZAR_BOTON" -> MacroSequence(
                macroName = "Rechazar_Oferta",
                steps = listOf(
                    // Tap en el botón "Rechazar" (arriba o esquina, usamos el valor anterior)
                    MacroStep(type = StepType.TAP, x = 540f, y = 400f, durationMs = 50, delayAfterMs = 0)
                )
            )
            "SR_MODO_AVION" -> {
                Log.w(TAG, "Action SR_MODO_AVION is not fully implemented with coordinates yet.")
                null // O implementar la secuencia de swipes para abrir el menú y tocar avión
            }
            else -> {
                Log.w(TAG, "Unknown action: $action")
                null
            }
        }
    }

    private fun confirmationText(action: String, price: Double?): String {
        val prefix = when (action) {
            "SR_ACEPTAR" -> "Viaje aceptado"
            "PON_TU_PRECIO_P1" -> "Primera opción aceptada"
            "PON_TU_PRECIO_P2" -> "Segunda oferta enviada"
            "PON_TU_PRECIO_P3" -> "Tercera oferta enviada"
            "PON_TU_PRECIO_P4" -> "Cuarta oferta enviada"
            else -> return ""
        }
        return prefix + formatPriceForSpeech(price)
    }

    private fun formatPriceForSpeech(price: Double?): String {
        if (price == null || !price.isFinite() || price <= 0.0) return ""
        val totalCents = kotlin.math.round(price * 100.0).toLong()
        val pesos = totalCents / 100L
        val cents = totalCents % 100L
        return if (cents == 0L) {
            ", $pesos pesos"
        } else {
            ", $pesos pesos con $cents centavos"
        }
    }
}
