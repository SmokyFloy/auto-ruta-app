package com.smokylabs.macro

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser

class MacroCommandReceiver : BroadcastReceiver() {
    private val gson = Gson()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DIDI_CONTEXT) {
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
            Log.d(TAG, "DIDI_CONTEXT ${MacroBus.didiContext.value}")
            AutoRutaLogger.log(context, "didi_context", mapOf(
                "screenContext" to MacroBus.didiContext.value.screenContext,
                "centerConfirmed" to MacroBus.didiContext.value.centerConfirmed,
                "directOfferVisible" to MacroBus.didiContext.value.directOfferVisible,
                "evaluationBusy" to MacroBus.didiContext.value.evaluationBusy
            ))
            return
        }
        if (intent.action != ACTION_EXECUTE) return

        val sequenceJson = intent.getStringExtra("sequence")
        val sequence = if (sequenceJson != null) {
            parseSequence(sequenceJson)
        } else {
            val action = intent.getStringExtra("action")
            val x = intent.getFloatExtra("x", -1f)
            val y = intent.getFloatExtra("y", -1f)
            if (action == "CLICK" && x >= 0f && y >= 0f) {
                MacroSequence(
                    macroName = "Single_Tap",
                    steps = listOf(MacroStep(StepType.TAP, x, y, 50L, 0L))
                )
            } else null
        }

        sequence?.let {
            val deliveredLive = MacroBus.sequences.subscriptionCount.value > 0 &&
                MacroBus.sequences.tryEmit(it)
            if (!deliveredLive) PendingMacroStore.save(context, it)
            Log.i(TAG, "COMMAND_RECEIVED name=${it.macroName} action=${it.action} live=$deliveredLive")
            AutoRutaLogger.log(context, "command_received", mapOf(
                "commandId" to it.commandId,
                "offerId" to it.offerId,
                "action" to it.action,
                "price" to it.offerPrice,
                "screenContext" to it.screenContext,
                "expiresAtMillis" to it.expiresAtMillis,
                "deliveredLive" to deliveredLive
            ))
            acknowledgeReceipt(context, it)
        } ?: Log.w(TAG, "COMMAND_REJECTED invalid payload")
    }

    private fun acknowledgeReceipt(context: Context, sequence: MacroSequence) {
        val intent = Intent(ACTION_COMMAND_RECEIVED).apply {
            setPackage(SUPER_RUTA_PACKAGE)
            putExtra("commandId", sequence.commandId)
            putExtra("offerId", sequence.offerId)
            putExtra("action", sequence.action)
        }
        runCatching { context.sendBroadcast(intent, COMMAND_PERMISSION) }
            .onFailure { error ->
                Log.w(TAG, "COMMAND_RECEIPT_FAILED commandId=${sequence.commandId}", error)
            }
    }

    private fun parseSequence(json: String): MacroSequence? = try {
        val root = JsonParser.parseString(json).asJsonObject
        if (root.has("action") && !root.has("macroName")) {
            val action = root.get("action").asString
            val price = root.get("price")?.takeUnless { it.isJsonNull }?.asDouble
                ?.takeIf { it.isFinite() && it > 0.0 }
            val bounds = root.getAsJsonObject("buttonBounds")?.let {
                ScreenRect(
                    it.get("left")?.asInt ?: -1,
                    it.get("top")?.asInt ?: -1,
                    it.get("right")?.asInt ?: -1,
                    it.get("bottom")?.asInt ?: -1
                ).takeIf(ScreenRect::isValid)
            }
            resolveAction(
                action = action,
                price = price,
                commandId = root.stringOrNull("commandId"),
                offerId = root.stringOrNull("offerId"),
                offerFingerprint = root.stringOrNull("offerFingerprint"),
                screenContext = root.stringOrNull("screenContext"),
                buttonBounds = bounds,
                coordinateSource = root.stringOrNull("coordinateSource"),
                issuedAtMillis = root.longOrNull("issuedAtMillis"),
                expiresAtMillis = root.longOrNull("expiresAtMillis"),
                targetIndex = root.intOrNull("targetIndex")
            )
        } else {
            gson.fromJson(json, MacroSequence::class.java)
                ?.takeIf { it.macroName.isNotBlank() && it.steps.isNotEmpty() }
        }
    } catch (error: Throwable) {
        Log.e(TAG, "COMMAND_PARSE_FAILED payload=${json.take(500)}", error)
        null
    }

    private fun resolveAction(
        action: String,
        price: Double?,
        commandId: String?,
        offerId: String?,
        offerFingerprint: String?,
        screenContext: String?,
        buttonBounds: ScreenRect?,
        coordinateSource: String?,
        issuedAtMillis: Long?,
        expiresAtMillis: Long?,
        targetIndex: Int?
    ): MacroSequence? {
        val canonicalAction = DynamicWireProtocol.canonicalAction(action)
        if (canonicalAction == ACTION_CONTINUE_ACCEPTING) {
            if (screenContext != CONTINUE_ACCEPTING_SCREEN_CONTEXT || buttonBounds == null) {
                Log.w(TAG, "CONTINUE_ACCEPTING_REJECTED invalid_context=$screenContext bounds=$buttonBounds")
                return null
            }
            val centerX = (buttonBounds.left + buttonBounds.right) / 2f
            val centerY = (buttonBounds.top + buttonBounds.bottom) / 2f
            return MacroSequence(
                macroName = "Reanudar_Busqueda_DiDi",
                action = canonicalAction,
                commandId = commandId,
                screenContext = screenContext,
                buttonBounds = buttonBounds,
                coordinateSource = coordinateSource,
                issuedAtMillis = issuedAtMillis,
                expiresAtMillis = expiresAtMillis,
                steps = listOf(
                    // El diálogo de Flutter de DiDi ignora la pulsación larga;
                    // un toque breve en el centro del botón primario sí activa
                    // su acción. La seguridad viene de la firma OCR, TTL y caja.
                    MacroStep(
                        type = StepType.TAP,
                        x = centerX,
                        y = centerY,
                        durationMs = CONTINUE_ACCEPTING_TAP_MS,
                        delayAfterMs = 0L
                    )
                )
            )
        }
        if (action in ACCEPT_ACTIONS || canonicalAction in ACCEPT_ACTIONS) {
            // Modo temporal seguro: en Centro de viajes mantenemos únicamente
            // el auto-deslizamiento. El conductor acepta manualmente guiado por
            // el overlay. El motor dinámico permanece en el proyecto para
            // continuar su ajuste después.
            if (screenContext == "TRIP_CENTER_CARD") {
                Log.i(
                    TAG,
                    "CENTER_CLICK_MANUAL_ONLY action=$canonicalAction price=$price offerId=$offerId"
                )
                return null
            }
            val resolvedIndex = targetIndex ?: when (canonicalAction) {
                "PON_TU_PRECIO_P1" -> 0
                "PON_TU_PRECIO_P2" -> 1
                "PON_TU_PRECIO_P3" -> 2
                "PON_TU_PRECIO_P4" -> 3
                else -> null
            }
            // No usamos coordenadas ni esperas fijas: el servicio de accesibilidad
            // vuelve a localizar el botón vivo justo antes del toque.
            val fixedSteps = listOf(
                MacroStep(StepType.DYNAMIC_TAP, delayAfterMs = 0L)
            )
            return MacroSequence(
                macroName = if (canonicalAction == "SR_ACEPTAR") "Aceptar_Oferta" else "Tarifa_${(resolvedIndex ?: 0) + 1}",
                action = canonicalAction,
                offerPrice = price,
                confirmationText = confirmationText(canonicalAction, price),
                commandId = commandId,
                offerId = offerId,
                offerFingerprint = offerFingerprint,
                screenContext = screenContext,
                buttonBounds = buttonBounds,
                coordinateSource = coordinateSource,
                issuedAtMillis = issuedAtMillis,
                expiresAtMillis = expiresAtMillis,
                targetIndex = resolvedIndex,
                steps = fixedSteps
            )
        }
        Log.w(TAG, "Unsupported action=$action; no fixed-coordinate fallback")
        return null
    }

    private fun confirmationText(action: String, price: Double?): String {
        val prefix = when (action) {
            "SR_ACEPTAR" -> "Viaje aceptado"
            "PON_TU_PRECIO_P1" -> "Primera oferta aceptada"
            "PON_TU_PRECIO_P2" -> "Ofertando segunda oferta"
            "PON_TU_PRECIO_P3" -> "Ofertando tercera oferta"
            "PON_TU_PRECIO_P4" -> "Ofertando cuarta oferta"
            else -> return ""
        }
        if (price == null || !price.isFinite() || price <= 0.0) return prefix
        val cents = kotlin.math.round(price * 100.0).toLong()
        val pesos = cents / 100L
        val remainder = cents % 100L
        return if (remainder == 0L) "$prefix, $pesos pesos"
        else "$prefix, $pesos pesos con $remainder centavos"
    }

    private fun readBounds(intent: Intent): ScreenRect? {
        if (!intent.hasExtra("buttonLeft")) return null
        return ScreenRect(
            intent.getIntExtra("buttonLeft", -1),
            intent.getIntExtra("buttonTop", -1),
            intent.getIntExtra("buttonRight", -1),
            intent.getIntExtra("buttonBottom", -1)
        ).takeIf(ScreenRect::isValid)
    }

    private fun com.google.gson.JsonObject.stringOrNull(name: String): String? =
        get(name)?.takeUnless { it.isJsonNull }?.asString

    private fun com.google.gson.JsonObject.longOrNull(name: String): Long? =
        get(name)?.takeUnless { it.isJsonNull }?.asLong

    private fun com.google.gson.JsonObject.intOrNull(name: String): Int? =
        get(name)?.takeUnless { it.isJsonNull }?.asInt

    private companion object {
        const val TAG = "MacroCommandReceiver"
        const val ACTION_EXECUTE = "com.smokylabs.macro.EXECUTE"
        const val ACTION_DIDI_CONTEXT = "com.smokylabs.macro.DIDI_CONTEXT"
        const val ACTION_COMMAND_RECEIVED =
            "com.smokylabs.superruta.AUTO_RUTA_COMMAND_RECEIVED"
        const val SUPER_RUTA_PACKAGE = "com.smokylabs.superruta"
        const val COMMAND_PERMISSION = "com.smokylabs.macro.PERMISSION_SECURE_COMMAND"
        const val ACTION_CONTINUE_ACCEPTING = "SR_REANUDAR_BUSQUEDA"
        const val CONTINUE_ACCEPTING_SCREEN_CONTEXT = "CONTINUE_ACCEPTING_DIALOG"
        const val CONTINUE_ACCEPTING_TAP_MS = 90L
        val ACCEPT_ACTIONS = setOf(
            "SR_ACEPTAR",
            "PON_TU_PRECIO_P1",
            "PON_TU_PRECIO_P2",
            "PON_TU_PRECIO_P3",
            "PON_TU_PRECIO_P4",
            "SR_DYNAMIC_ACEPTAR_V2",
            "SR_DYNAMIC_P1_V2",
            "SR_DYNAMIC_P2_V2",
            "SR_DYNAMIC_P3_V2",
            "SR_DYNAMIC_P4_V2"
        )
    }
}
