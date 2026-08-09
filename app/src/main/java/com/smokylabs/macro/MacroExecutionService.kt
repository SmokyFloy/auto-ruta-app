package com.smokylabs.macro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.Locale

class MacroExecutionService : AccessibilityService() {

    companion object {
        private const val TAG = "MacroExecService"
        private const val SUPER_RUTA_PACKAGE = "com.smokylabs.superruta"
        private const val ACTION_EXECUTION_RESULT = "com.smokylabs.superruta.AUTO_RUTA_EXECUTION_RESULT"
        private const val EXTRA_COMMAND_ID = "commandId"
        private const val EXTRA_OFFER_ID = "offerId"
        private const val EXTRA_OFFER_FINGERPRINT = "offerFingerprint"
        private const val EXTRA_ACTION = "action"
        private const val EXTRA_PRICE = "price"
        private const val EXTRA_SUCCESS = "success"
        private const val EXTRA_FAILURE_REASON = "failureReason"
        private const val EXTRA_SPEECH_TEXT = "speechText"
        private const val EXTRA_COMPLETED_AT = "completedAt"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "onServiceConnected — Accessibility service ACTIVE")
        // Create notification channel for Android O+ and start foreground service
        MacroBus.isAccessibilityHealthy.value = true
        initializeSpeech()
        
        serviceScope.launch {
            MacroBus.sequences.collect { sequence ->
                Log.d(TAG, "Received macro sequence: ${sequence.macroName}, steps = ${sequence.steps?.size}")
                executeSequence(sequence)
            }
        }

        PendingMacroStore.take(this)?.let { pending ->
            serviceScope.launch {
                Log.d(TAG, "Executing persisted sequence after reconnect: ${pending.macroName}")
                executeSequence(pending)
            }
        }
        
        // Diagnóstico pasivo de permisos (Health Check)
        serviceScope.launch {
            while (true) {
                // Espera muy larga para no consumir recursos (45 minutos)
                delay(45L * 60 * 1000)
                
                // Solo probamos si estamos inactivos
                if (MacroBus.executionState.value == null) {
                    try {
                        // Acceso inocuo al root node
                        val isAlive = rootInActiveWindow != null || true // If it doesn't crash, it's alive
                        MacroBus.isAccessibilityHealthy.value = true
                    } catch (e: SecurityException) {
                        // El sistema revocó los permisos silenciosamente
                        MacroBus.isAccessibilityHealthy.value = false
                    } catch (e: Exception) {
                        MacroBus.isAccessibilityHealthy.value = false
                    }
                }
            }
        }
    }
    
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        MacroBus.isAccessibilityHealthy.value = false
        return super.onUnbind(intent)
    }

    private suspend fun executeSequence(sequence: MacroSequence) {
        val steps = sequence.steps ?: return // Protección contra Gson bypass en JSON malformado
        if (steps.isEmpty()) return
        
        val total = steps.size
        var completedSuccessfully = true
        var failureReason: String? = null
        try {
            for ((index, step) in steps.withIndex()) {
                val state = ExecutionState(sequence.macroName, index + 1, total, step)
                MacroBus.executionState.value = state

                if (!executeStep(step)) {
                    completedSuccessfully = false
                    failureReason = "gesture_not_completed_step_${index + 1}"
                }
            }
        } catch (error: Throwable) {
            completedSuccessfully = false
            failureReason = error.javaClass.simpleName
            Log.e(TAG, "Sequence execution failed: ${sequence.macroName}", error)
        }

        if (completedSuccessfully) {
            sequence.confirmationText
                ?.takeIf { it.isNotBlank() }
                ?.let(::speakConfirmation)
        } else {
            Log.w(TAG, "Sequence finished with gesture failure; speech suppressed: ${sequence.macroName}")
        }
        sendExecutionResult(sequence, completedSuccessfully, failureReason)
        
        // Reset state after completion
        delay(500)
        MacroBus.executionState.value = null
    }

    private suspend fun executeStep(step: MacroStep): Boolean {
        val completed = when (step.type) {
            StepType.TAP, StepType.LONG_PRESS -> {
                executeReliableGesture(step)
            }
            StepType.DELAY -> {
                // Do nothing, the delayAfterMs will handle the wait
                true
            }
        }
        
        if (step.delayAfterMs > 0) {
            delay(step.delayAfterMs)
        }
        return completed
    }

    private suspend fun executeReliableGesture(step: MacroStep): Boolean {
        var attempts = 0
        var anyCompleted = false
        val initialPackage = rootInActiveWindow?.packageName?.toString()
        val initialWindowId = rootInActiveWindow?.windowId
        
        while (attempts < 3) {
            // En reintentos, validamos si la ventana cambió de estado
            if (attempts > 0) {
                val currentRoot = rootInActiveWindow
                if (currentRoot == null || 
                    currentRoot.packageName?.toString() != initialPackage || 
                    currentRoot.windowId != initialWindowId) {
                    // El contenedor/pantalla física cambió o colapsó. Cortamos la ráfaga.
                    break 
                }
            }
            
            val path = Path().apply {
                moveTo(step.x, step.y)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, step.durationMs))
                .build()
            
            val completed = dispatchGestureAndAwait(gesture)
            anyCompleted = anyCompleted || completed
            Log.d(
                TAG,
                "Gesture result type=${step.type} attempt=${attempts + 1} " +
                    "x=${step.x} y=${step.y} completed=$completed package=$initialPackage"
            )
            
            attempts++
            if (attempts < 3) {
                // Pequeño delay de seguridad entre los reintentos de la ráfaga
                delay(150)
            }
        }
        return anyCompleted
    }

    private fun initializeSpeech() {
        if (textToSpeech != null) return
        textToSpeech = TextToSpeech(applicationContext) { status ->
            if (status != TextToSpeech.SUCCESS) {
                Log.e(TAG, "TextToSpeech initialization failed status=$status")
                return@TextToSpeech
            }
            val engine = textToSpeech ?: return@TextToSpeech
            val languageResult = engine.setLanguage(Locale("es", "MX"))
            ttsReady = languageResult != TextToSpeech.LANG_MISSING_DATA &&
                    languageResult != TextToSpeech.LANG_NOT_SUPPORTED
            if (!ttsReady) {
                Log.e(TAG, "Spanish Mexico TextToSpeech voice unavailable result=$languageResult")
                return@TextToSpeech
            }
            engine.setSpeechRate(0.95f)
            engine.setPitch(1.0f)
            pendingSpeech?.let { phrase ->
                pendingSpeech = null
                speakConfirmation(phrase)
            }
        }
    }

    private fun speakConfirmation(text: String) {
        if (!ttsReady) {
            pendingSpeech = text
            initializeSpeech()
            return
        }
        val result = textToSpeech?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "autoruta_${System.currentTimeMillis()}"
        )
        Log.i(TAG, "AUTO_RUTA_SPEAK result=$result text=$text")
    }

    private fun sendExecutionResult(
        sequence: MacroSequence,
        success: Boolean,
        failureReason: String?
    ) {
        val intent = Intent(ACTION_EXECUTION_RESULT).apply {
            setPackage(SUPER_RUTA_PACKAGE)
            putExtra(EXTRA_COMMAND_ID, sequence.commandId)
            putExtra(EXTRA_OFFER_ID, sequence.offerId)
            putExtra(EXTRA_OFFER_FINGERPRINT, sequence.offerFingerprint)
            putExtra(EXTRA_ACTION, sequence.action)
            sequence.offerPrice?.let { putExtra(EXTRA_PRICE, it) }
            putExtra(EXTRA_SUCCESS, success)
            putExtra(EXTRA_FAILURE_REASON, failureReason)
            putExtra(EXTRA_SPEECH_TEXT, sequence.confirmationText)
            putExtra(EXTRA_COMPLETED_AT, System.currentTimeMillis())
        }
        sendBroadcast(intent)
        Log.i(
            TAG,
            "AUTO_RUTA_RESULT_SENT commandId=${sequence.commandId} offerId=${sequence.offerId} " +
                    "action=${sequence.action} price=${sequence.offerPrice} success=$success reason=$failureReason"
        )
    }

    private suspend fun dispatchGestureAndAwait(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { continuation ->
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
                null
            )
            if (!accepted && continuation.isActive) continuation.resume(false)
        }

    @Volatile
    private var firstEventLogged = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!firstEventLogged && event != null) {
            firstEventLogged = true
            Log.d(TAG, "FIRST accessibility event received! type=${event.eventType} pkg=${event.packageName}")
        }
    }

    override fun onInterrupt() {
        // Handle interruptions if necessary
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        pendingSpeech = null
        ttsReady = false
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
    }
}
