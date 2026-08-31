package com.smokylabs.macro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.speech.tts.TextToSpeech
import android.media.AudioAttributes
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class MacroExecutionService : AccessibilityService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private var lastCenterRefreshAt = 0L
    private var lastExecutedCommandId: String? = null
    private var lastContinueAcceptingAttemptAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        MacroBus.isAccessibilityHealthy.value = true
        initializeSpeech()
        serviceScope.launch {
            MacroBus.sequences.collect(::executeSequence)
        }
        PendingMacroStore.take(this)?.let { pending ->
            serviceScope.launch { executeSequence(pending) }
        }
        serviceScope.launch { runCenterRefreshLoop() }
        Log.i(TAG, "ACCESSIBILITY_CONNECTED")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        MacroBus.isAccessibilityHealthy.value = false
        return super.onUnbind(intent)
    }

    private suspend fun executeSequence(sequence: MacroSequence) {
        val steps = sequence.steps
        if (steps.isEmpty()) return
        validateSequence(sequence)?.let { reason ->
            Log.w(TAG, "COMMAND_SKIPPED commandId=${sequence.commandId} reason=$reason")
            AutoRutaLogger.log(this, "command_skipped", mapOf("commandId" to sequence.commandId, "reason" to reason))
            sendExecutionResult(sequence, false, reason)
            return
        }

        var success = true
        var failureReason: String? = null
        try {
            for ((index, step) in steps.withIndex()) {
                MacroBus.executionState.value = ExecutionState(sequence.macroName, index + 1, steps.size, step)
                if (!executeStep(step, sequence)) {
                    success = false
                    failureReason = "gesture_not_completed_step_${index + 1}"
                    break
                }
            }
        } catch (error: Throwable) {
            success = false
            failureReason = error.javaClass.simpleName
            Log.e(TAG, "COMMAND_FAILED name=${sequence.macroName}", error)
        }

        if (success) {
            lastExecutedCommandId = sequence.commandId
            sequence.confirmationText?.takeIf(String::isNotBlank)?.let(::speakConfirmation)
        }
        sendExecutionResult(sequence, success, failureReason)
        delay(500L)
        MacroBus.executionState.value = null
    }

    private fun validateSequence(sequence: MacroSequence): String? {
        val now = System.currentTimeMillis()
        DynamicCommandPolicy.validationFailure(
            nowMillis = now,
            issuedAtMillis = sequence.issuedAtMillis,
            expiresAtMillis = sequence.expiresAtMillis,
            commandId = sequence.commandId,
            lastExecutedCommandId = lastExecutedCommandId,
            foregroundPackage = rootInActiveWindow?.packageName?.toString(),
            didiPackage = DIDI_PACKAGE
        )?.let { return it }
        if (sequence.action == ACTION_CONTINUE_ACCEPTING) {
            if (now - lastContinueAcceptingAttemptAt < CONTINUE_ACCEPTING_MIN_INTERVAL_MS) {
                return "continue_accepting_recently_attempted"
            }
            if (sequence.screenContext != CONTINUE_ACCEPTING_SCREEN_CONTEXT) {
                return "invalid_continue_accepting_context"
            }
            val metrics = resources.displayMetrics
            val bounds = sequence.buttonBounds
                ?: return "missing_continue_accepting_bounds"
            if (!DynamicCommandPolicy.hasPlausibleScreenBounds(
                    bounds,
                    metrics.widthPixels,
                    metrics.heightPixels
                )
            ) {
                return "invalid_continue_accepting_bounds"
            }
            lastContinueAcceptingAttemptAt = now
        }
        return null
    }

    private suspend fun executeStep(step: MacroStep, sequence: MacroSequence): Boolean {
        val completed = when (step.type) {
            StepType.TAP -> dispatchSingleTap(step)
            StepType.LONG_PRESS -> dispatchLongPress(step)
            StepType.DELAY -> true
            StepType.DYNAMIC_TAP -> executeDynamicTap(sequence)
            StepType.SWIPE -> executeSwipe(step)
        }
        if (step.delayAfterMs > 0L) delay(step.delayAfterMs)
        return completed
    }

    private suspend fun executeDynamicTap(sequence: MacroSequence): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != DIDI_PACKAGE) return false
        val target = findDynamicTarget(root, sequence)
        val bounds = target?.bounds ?: sequence.buttonBounds
        if (bounds == null || !bounds.isValid) {
            Log.w(TAG, "DYNAMIC_TARGET_NOT_FOUND action=${sequence.action} context=${sequence.screenContext}")
            return false
        }

        val resolvedX = (bounds.left + bounds.right) / 2f
        val resolvedY = (bounds.top + bounds.bottom) / 2f
        MacroBus.executionState.value = MacroBus.executionState.value?.copy(
            currentStep = MacroStep(
                type = StepType.DYNAMIC_TAP,
                x = resolvedX,
                y = resolvedY,
                delayAfterMs = 0L
            )
        )
        Log.i(
            TAG,
            "DYNAMIC_TARGET_RESOLVED commandId=${sequence.commandId} action=${sequence.action} " +
                "x=$resolvedX y=$resolvedY bounds=$bounds source=${target?.source ?: sequence.coordinateSource}"
        )

        target?.node?.let { node ->
            val nativeCompleted = runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }.getOrDefault(false)
            Log.i(
                TAG,
                "DYNAMIC_NATIVE_CLICK_RESULT commandId=${sequence.commandId} action=${sequence.action} " +
                    "bounds=$bounds source=${target.source} completed=$nativeCompleted"
            )
            if (nativeCompleted) {
                AutoRutaLogger.log(this, "dynamic_native_click", mapOf(
                    "commandId" to sequence.commandId,
                    "offerId" to sequence.offerId,
                    "action" to sequence.action,
                    "bounds" to bounds.toString(),
                    "source" to target.source,
                    "completed" to true
                ))
                return true
            }
        }

        val metrics = resources.displayMetrics
        if (bounds.right > metrics.widthPixels || bounds.bottom > metrics.heightPixels) {
            Log.w(TAG, "DYNAMIC_TARGET_OUT_OF_SCREEN bounds=$bounds display=${metrics.widthPixels}x${metrics.heightPixels}")
            return false
        }
        val insetX = (bounds.right - bounds.left).coerceAtLeast(1) / 5
        val insetY = (bounds.bottom - bounds.top).coerceAtLeast(1) / 5
        val minX = bounds.left + insetX
        val maxX = bounds.right - insetX
        val minY = bounds.top + insetY
        val maxY = bounds.bottom - insetY
        if (minX >= maxX || minY >= maxY) return false

        val x = (((bounds.left + bounds.right) / 2) + kotlin.random.Random.nextInt(-8, 9))
            .coerceIn(minX, maxX).toFloat()
        val y = (((bounds.top + bounds.bottom) / 2) + kotlin.random.Random.nextInt(-6, 7))
            .coerceIn(minY, maxY).toFloat()
        val completed = dispatchSingleTap(
            MacroStep(
                type = StepType.TAP,
                x = x,
                y = y,
                durationMs = kotlin.random.Random.nextLong(65L, 121L),
                delayAfterMs = 0L
            )
        )
        Log.i(
            TAG,
            "DYNAMIC_TAP_RESULT commandId=${sequence.commandId} action=${sequence.action} " +
                "x=$x y=$y bounds=$bounds source=${target?.source ?: sequence.coordinateSource} completed=$completed"
        )
        AutoRutaLogger.log(this, "dynamic_tap", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "screenContext" to sequence.screenContext,
            "x" to x,
            "y" to y,
            "bounds" to bounds.toString(),
            "source" to (target?.source ?: sequence.coordinateSource),
            "completed" to completed
        ))
        return completed
    }

    private data class DynamicTarget(
        val bounds: ScreenRect,
        val source: String,
        val node: AccessibilityNodeInfo? = null
    )

    private fun findDynamicTarget(root: AccessibilityNodeInfo, sequence: MacroSequence): DynamicTarget? {
        val nodes = collectClickableNodes(root)
        val metrics = resources.displayMetrics
        if (sequence.action == "SR_ACEPTAR" || sequence.action == "PON_TU_PRECIO_P1") {
            nodes.filter { nodeText(it).containsAcceptSignal() }
                .mapNotNull { it.toTarget("accessibility_accept_text") }
                .sortedWith(compareByDescending<DynamicTarget> { it.bounds.top }.thenBy { it.bounds.left })
                .firstOrNull()
                ?.let { return it }
        }
        if ((sequence.targetIndex ?: 0) > 0) {
            sequence.offerPrice?.let { expectedPrice ->
                nodes.asSequence()
                    .filter { node -> nodePrices(node).any { kotlin.math.abs(it - expectedPrice) <= 0.01 } }
                    .mapNotNull { it.toTarget("accessibility_exact_price") }
                    .minByOrNull { target ->
                        (target.bounds.right - target.bounds.left).toLong() *
                            (target.bounds.bottom - target.bounds.top).toLong()
                    }
                    ?.let { return it }
            }
        }
        if (sequence.coordinateSource == "superruta_ocr_price") {
            sequence.buttonBounds
                ?.takeIf {
                    DynamicCommandPolicy.hasPlausibleScreenBounds(
                        it,
                        metrics.widthPixels,
                        metrics.heightPixels
                    )
                }
                ?.let { return DynamicTarget(it, "superruta_ocr_price") }
        }
        sequence.buttonBounds?.let { requested ->
            nodes.mapNotNull { it.toTarget("accessibility_near_superruta") }
                .filter { rectanglesNear(it.bounds, requested) }
                .minByOrNull { centerDistanceSquared(it.bounds, requested) }
                ?.let { return it }
        }

        sequence.targetIndex?.let { index ->
            nodes.filter { PRICE_REGEX.containsMatchIn(nodeText(it)) }
                .mapNotNull { it.toTarget("accessibility_price_option") }
                .distinctBy { listOf(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) }
                .sortedWith(compareBy<DynamicTarget> { it.bounds.top }.thenBy { it.bounds.left })
                .getOrNull(index)
                ?.let { return it }
        }
        return null
    }

    private fun collectClickableNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        val result = mutableListOf<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 300) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser && node.isClickable) result += node
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return result
    }

    private fun AccessibilityNodeInfo.toTarget(source: String): DynamicTarget? {
        val rect = Rect()
        getBoundsInScreen(rect)
        if (rect.isEmpty || !isVisibleToUser) return null
        return DynamicTarget(ScreenRect(rect.left, rect.top, rect.right, rect.bottom), source, this)
    }

    private fun nodeText(node: AccessibilityNodeInfo): String =
        "${node.text?.toString().orEmpty()} ${node.contentDescription?.toString().orEmpty()}".lowercase(Locale.ROOT)

    private fun nodePrices(node: AccessibilityNodeInfo): List<Double> =
        PRICE_REGEX.findAll(nodeText(node)).mapNotNull { match ->
            match.value.removePrefix("$").trim().replace(',', '.').toDoubleOrNull()
        }.toList()

    private fun String.containsAcceptSignal(): Boolean =
        contains("aceptar") || contains("tomar viaje") || contains("confirmar viaje")

    private fun rectanglesNear(a: ScreenRect, b: ScreenRect): Boolean {
        val overlapX = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val overlapY = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return (overlapX > 0 && overlapY > 0) || centerDistanceSquared(a, b) <= 40_000L
    }

    private fun centerDistanceSquared(a: ScreenRect, b: ScreenRect): Long {
        val dx = ((a.left + a.right) - (b.left + b.right)).toLong()
        val dy = ((a.top + a.bottom) - (b.top + b.bottom)).toLong()
        return dx * dx + dy * dy
    }

    private suspend fun dispatchSingleTap(step: MacroStep): Boolean {
        val path = Path().apply { moveTo(step.x, step.y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, step.durationMs))
            .build()
        return dispatchGestureAndAwait(gesture)
    }

    private suspend fun dispatchLongPress(step: MacroStep): Boolean {
        // Android interpreta una pulsación sostenida a partir de ~500 ms. Nunca
        // reutilizamos la duración corta de TAP para que el gesto sea real.
        val longPress = step.copy(durationMs = step.durationMs.coerceAtLeast(550L))
        return dispatchSingleTap(longPress)
    }

    private suspend fun executeSwipe(step: MacroStep): Boolean {
        val path = Path().apply {
            moveTo(step.x, step.y)
            lineTo(step.endX, step.endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, step.durationMs))
            .build()
        return dispatchGestureAndAwait(gesture)
    }

    private suspend fun runCenterRefreshLoop() {
        while (true) {
            delay(1_000L)
            val enabled = AutoRutaPreferences.isCenterRefreshEnabled(this)
            val intervalMs = AutoRutaPreferences.centerRefreshSeconds(this) * 1_000L
            val now = System.currentTimeMillis()
            if (now - lastCenterRefreshAt < intervalMs) continue

            val root = rootInActiveWindow ?: continue
            if (root.packageName?.toString() != DIDI_PACKAGE) continue
            val local = inspectDidiScreen(root)
            val shared = MacroBus.didiContext.value
            val sharedFresh = now - shared.updatedAtMillis in 0L..15_000L
            val centerConfirmed = local.centerConfirmed || (sharedFresh && shared.centerConfirmed)
            val directVisible = local.directOfferVisible || (sharedFresh && shared.directOfferVisible)
            val evaluationBusy = sharedFresh && shared.evaluationBusy
            if (!DynamicCommandPolicy.canRefreshCenter(
                    enabled = enabled,
                    executionActive = MacroBus.executionState.value != null,
                    centerConfirmed = centerConfirmed,
                    directOfferVisible = directVisible,
                    evaluationBusy = evaluationBusy
                )
            ) {
                Log.d(TAG, "CENTER_REFRESH_SKIP center=$centerConfirmed direct=$directVisible busy=$evaluationBusy")
                continue
            }

            val metrics = resources.displayMetrics
            val x = metrics.widthPixels * 0.5f
            val completed = executeSwipe(
                MacroStep(
                    type = StepType.SWIPE,
                    x = x,
                    y = metrics.heightPixels * 0.34f,
                    endX = x + kotlin.random.Random.nextInt(-10, 11),
                    endY = metrics.heightPixels * 0.68f,
                    durationMs = kotlin.random.Random.nextLong(480L, 651L),
                    delayAfterMs = 0L
                )
            )
            lastCenterRefreshAt = now
            Log.i(TAG, "CENTER_REFRESH_RESULT completed=$completed intervalMs=$intervalMs")
            AutoRutaLogger.log(this, "center_refresh", mapOf(
                "completed" to completed,
                "intervalMs" to intervalMs,
                "centerConfirmed" to centerConfirmed,
                "directOfferVisible" to directVisible
            ))
            delay(1_500L)
        }
    }

    private data class ScreenInspection(val centerConfirmed: Boolean, val directOfferVisible: Boolean)

    private fun inspectDidiScreen(root: AccessibilityNodeInfo): ScreenInspection {
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        val text = StringBuilder()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 300) {
            val node = queue.removeFirst()
            text.append(' ').append(node.text?.toString().orEmpty())
                .append(' ').append(node.contentDescription?.toString().orEmpty())
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
       val normalized = text.toString().lowercase(Locale.ROOT)
       val centerEmpty = normalized.contains("buscando solicitudes de viaje")
       val hasCenterControls = normalized.contains("elige tu viaje") ||
           normalized.contains("elige un viaje") ||
           normalized.contains("km al encuentro") ||
           centerEmpty ||
           normalized.contains("no hay más solicitudes") ||
           normalized.contains("no hay mas solicitudes")
       return ScreenInspection(
           // La pantalla BUSCANDO normal también muestra un acceso llamado
           // "Centro de viajes". Esa frase aislada no confirma que estemos dentro.
           centerConfirmed = hasCenterControls,
           directOfferVisible = normalized.contains("express nuevo") ||
               normalized.contains("nuevo viaje") ||
               (normalized.contains("solicitud de viaje") && !centerEmpty) ||
               normalized.contains("tomar viaje")
        )
    }

    private fun initializeSpeech() {
        if (textToSpeech != null) return
        textToSpeech = TextToSpeech(applicationContext) { status ->
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            val engine = textToSpeech ?: return@TextToSpeech
            val result = engine.setLanguage(Locale.forLanguageTag("es-MX"))
            ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
            engine.setSpeechRate(0.95f)
            applySpeechAudioChannel(engine)
            pendingSpeech?.takeIf { ttsReady }?.let {
                pendingSpeech = null
                speakConfirmation(it)
            }
        }
    }

    private fun speakConfirmation(text: String) {
        if (!ttsReady) {
            pendingSpeech = text
            initializeSpeech()
            return
        }
        textToSpeech?.let { engine ->
            applySpeechAudioChannel(engine)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "autoruta_${System.currentTimeMillis()}")
        }
        Log.i(TAG, "AUTO_RUTA_SPEAK text=$text")
    }

    private fun applySpeechAudioChannel(engine: TextToSpeech) {
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(
                    if (AutoRutaPreferences.usesAlarmVoiceChannel(this)) {
                        AudioAttributes.USAGE_ALARM
                    } else {
                        AudioAttributes.USAGE_MEDIA
                    }
                )
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
    }

    private fun sendExecutionResult(sequence: MacroSequence, success: Boolean, failureReason: String?) {
        val intent = Intent(ACTION_EXECUTION_RESULT).apply {
            setPackage(SUPER_RUTA_PACKAGE)
            putExtra("commandId", sequence.commandId)
            putExtra("offerId", sequence.offerId)
            putExtra("offerFingerprint", sequence.offerFingerprint)
            putExtra("action", sequence.action)
            sequence.offerPrice?.let { putExtra("price", it) }
            putExtra("success", success)
            putExtra("failureReason", failureReason)
            putExtra("speechText", sequence.confirmationText)
            putExtra("completedAt", System.currentTimeMillis())
            putExtra("screenContext", sequence.screenContext)
        }
        sendBroadcast(intent)
        Log.i(TAG, "AUTO_RUTA_RESULT_SENT commandId=${sequence.commandId} success=$success reason=$failureReason")
        AutoRutaLogger.log(this, "execution_result", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "price" to sequence.offerPrice,
            "success" to success,
            "failureReason" to failureReason
        ))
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != DIDI_PACKAGE) return
        rootInActiveWindow?.let { root ->
            val inspection = inspectDidiScreen(root)
            MacroBus.didiContext.value = MacroBus.didiContext.value.copy(
                packageName = DIDI_PACKAGE,
                centerConfirmed = inspection.centerConfirmed,
                directOfferVisible = inspection.directOfferVisible,
                updatedAtMillis = System.currentTimeMillis()
            )
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        pendingSpeech = null
        ttsReady = false
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
    }

    private companion object {
        const val TAG = "MacroExecService"
        const val DIDI_PACKAGE = "com.didiglobal.driver"
        const val ACTION_CONTINUE_ACCEPTING = "SR_REANUDAR_BUSQUEDA"
        const val CONTINUE_ACCEPTING_SCREEN_CONTEXT = "CONTINUE_ACCEPTING_DIALOG"
        const val CONTINUE_ACCEPTING_MIN_INTERVAL_MS = 20_000L
        const val SUPER_RUTA_PACKAGE = "com.smokylabs.superruta"
        const val ACTION_EXECUTION_RESULT = "com.smokylabs.superruta.AUTO_RUTA_EXECUTION_RESULT"
        val PRICE_REGEX = Regex("""\$\s*\d{1,4}([.,]\d{1,2})?""")
    }
}
