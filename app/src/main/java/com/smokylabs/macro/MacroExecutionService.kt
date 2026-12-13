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
    private val banner by lazy { OfferBanner(this) }
    private var pendingPencil: String? = null
    private val attemptedOffers = linkedSetOf<String>()
    private var lastPencilOffer: String? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private var lastCenterRefreshAt = 0L
    private var lastExecutedCommandId: String? = null
    private var lastContinueAcceptingAttemptAt = 0L
    private var dynamicTapFailureReason: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        CoordinatePointer.connect(this)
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
        AutoRutaLogger.log(this, "accessibility_connected", mapOf(
            "service" to javaClass.name,
            "enabled" to true
        ))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        MacroBus.isAccessibilityHealthy.value = false
        AutoRutaLogger.log(this, "accessibility_unbound", mapOf(
            "service" to javaClass.name,
            "enabled" to false
        ))
        return super.onUnbind(intent)
    }

    private suspend fun executeSequence(sequence: MacroSequence) {
        if (pendingPencil != null) {
            sendExecutionResult(sequence,false,"pencil_busy")
            return
        }
        val steps = sequence.steps
        if (steps.isEmpty()) return
        val startedAt = System.currentTimeMillis()
        dynamicTapFailureReason = null
        AutoRutaLogger.log(this, "execution_started", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "price" to sequence.offerPrice,
            "screenContext" to sequence.screenContext,
            "buttonBounds" to sequence.buttonBounds?.toString(),
            "coordinateSource" to sequence.coordinateSource,
            "offerAgeMs" to sequence.offerDetectedAtMillis?.let {
                (startedAt - it).coerceAtLeast(0L)
            },
            "offerWindowRemainingMs" to sequence.offerExpiresAtMillis?.let {
                (it - startedAt).coerceAtLeast(0L)
            },
            "foregroundPackage" to rootInActiveWindow?.packageName?.toString()
        ))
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
                    failureReason = dynamicTapFailureReason
                        ?: "gesture_not_completed_step_${index + 1}"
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
        AutoRutaLogger.log(this, "execution_finished", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "success" to success,
            "failureReason" to failureReason,
            "elapsedMs" to (System.currentTimeMillis() - startedAt),
            "offerWindowRemainingMs" to sequence.offerExpiresAtMillis?.let {
                (it - System.currentTimeMillis()).coerceAtLeast(0L)
            },
            "foregroundPackage" to rootInActiveWindow?.packageName?.toString()
        ))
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

    private suspend fun executePencil(s: MacroSequence): Boolean {
        fun stop(reason:String):Boolean {
            banner.show("Sin envío · $reason",true)
            return failOfferTap(s,reason)
        }
        if (android.os.Build.VERSION.SDK_INT < 30) return stop("requiere Android 11")
        val prices = s.visiblePrices ?: return stop("faltan precios")
        val amount = s.offerPrice ?: return stop("sin importe")
        val id = s.offerId ?: return stop("sin viaje")
        val issued = s.issuedAtMillis ?: return stop("sin hora")
        val expiry = minOf(s.expiresAtMillis ?: return stop("sin vigencia"),
            s.offerExpiresAtMillis ?: return stop("sin vencimiento"),issued + 7500L)
        if (s.commandId.isNullOrBlank() || s.offerFingerprint.isNullOrBlank() ||
            id.isBlank() || id == lastPencilOffer || s.screenContext != "NORMAL_OFFER" ||
            !PencilRules.valid(prices,amount)) return stop("orden inválida")
        val window = rootInActiveWindow?.windowId ?: return stop("sin tarjeta")
        var phaseWindow: Int? = window
        fun live():Boolean {
            val root = rootInActiveWindow ?: return false
            return root.packageName?.toString() == DIDI_PACKAGE && (phaseWindow == null || root.windowId == phaseWindow) &&
                System.currentTimeMillis() in (issued-500L)..(expiry-200L) &&
                !CoordinatePointer.visible.value && !MacroBus.didiContext.value.centerConfirmed
        }
        if (!live()) return stop("cierra la mira o revisa la tarjeta")
        lastPencilOffer = id
        pendingPencil = id
        return try {
            banner.show("Propuesta Smart · $" + amount.toInt())
            val error = PencilRunner(this,::live) { x,y ->
                dispatchSingleTap(MacroStep(StepType.TAP,x.toFloat(),y.toFloat(),52L,0L))
            }.run(prices,amount.toInt(), { phaseWindow = null }, { phaseWindow = rootInActiveWindow?.windowId ?: -1 })
            if (error != null) stop(error) else {
                banner.show("DiDi respondió · $" + amount.toInt())
                true
            }
        } finally { pendingPencil = null }
    }

    private suspend fun executeStep(step: MacroStep, sequence: MacroSequence): Boolean {
        if (sequence.action == "SR_PENCIL_V1") return executePencil(sequence)
        val completed = when (step.type) {
            StepType.TAP -> if (FixedDidiOfferTargets.forAction(sequence.action) != null) {
                executeFixedOfferTap(step, sequence)
            } else {
                dispatchSingleTap(step)
            }
            StepType.LONG_PRESS -> dispatchLongPress(step)
            StepType.DELAY -> true
            StepType.DYNAMIC_TAP -> executeDynamicTap(sequence)
            StepType.SWIPE -> executeSwipe(step)
        }
        if (step.delayAfterMs > 0L) delay(step.delayAfterMs)
        return completed
    }

    private suspend fun executeDynamicTap(sequence: MacroSequence): Boolean {
        val root = rootInActiveWindow
        val foregroundPackage = root?.packageName?.toString()
        AutoRutaLogger.log(this, "dynamic_tap_started", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "price" to sequence.offerPrice,
            "foregroundPackage" to foregroundPackage,
            "buttonBounds" to sequence.buttonBounds?.toString(),
            "coordinateSource" to sequence.coordinateSource,
            "targetIndex" to sequence.targetIndex,
            "offerWindowRemainingMs" to sequence.offerExpiresAtMillis?.let {
                (it - System.currentTimeMillis()).coerceAtLeast(0L)
            }
        ))
        if (root == null) {
            return failOfferTap(sequence, "dynamic_root_unavailable")
        }
        if (foregroundPackage != DIDI_PACKAGE) {
            return failOfferTap(
                sequence,
                "dynamic_didi_not_foreground",
                mapOf("foregroundPackage" to foregroundPackage)
            )
        }
        val uiFingerprintBeforeTap = accessibilityUiFingerprint(root)
        val target = findDynamicTarget(root, sequence)
        val bounds = target?.bounds ?: sequence.buttonBounds
        if (bounds == null || !bounds.isValid) {
            Log.w(TAG, "DYNAMIC_TARGET_NOT_FOUND action=${sequence.action} context=${sequence.screenContext}")
            return failOfferTap(sequence, "dynamic_target_not_found")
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
            AutoRutaLogger.log(this, "dynamic_native_click", mapOf(
                "commandId" to sequence.commandId,
                "offerId" to sequence.offerId,
                "action" to sequence.action,
                "bounds" to bounds.toString(),
                "source" to target.source,
                "completed" to nativeCompleted
            ))
            if (nativeCompleted) {
                logPostTapObservation(sequence, uiFingerprintBeforeTap, target.source)
                return true
            }
        }

        val metrics = resources.displayMetrics
        if (bounds.right > metrics.widthPixels || bounds.bottom > metrics.heightPixels) {
            Log.w(TAG, "DYNAMIC_TARGET_OUT_OF_SCREEN bounds=$bounds display=${metrics.widthPixels}x${metrics.heightPixels}")
            return failOfferTap(
                sequence,
                "dynamic_target_out_of_screen",
                mapOf("bounds" to bounds.toString(), "display" to "${metrics.widthPixels}x${metrics.heightPixels}")
            )
        }
        val insetX = (bounds.right - bounds.left).coerceAtLeast(1) / 5
        val insetY = (bounds.bottom - bounds.top).coerceAtLeast(1) / 5
        val minX = bounds.left + insetX
        val maxX = bounds.right - insetX
        val minY = bounds.top + insetY
        val maxY = bounds.bottom - insetY
        if (minX >= maxX || minY >= maxY) {
            return failOfferTap(
                sequence,
                "dynamic_target_too_small",
                mapOf("bounds" to bounds.toString())
            )
        }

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
        if (completed) {
            logPostTapObservation(
                sequence,
                uiFingerprintBeforeTap,
                target?.source ?: sequence.coordinateSource
            )
        } else {
            dynamicTapFailureReason = "dynamic_gesture_cancelled_or_rejected"
        }
        return completed
    }

    private suspend fun executeFixedOfferTap(step: MacroStep, sequence: MacroSequence): Boolean {
        val root = rootInActiveWindow
        val foregroundPackage = root?.packageName?.toString()
        if (root == null) return failOfferTap(sequence, "fixed_root_unavailable")
        if (foregroundPackage != DIDI_PACKAGE) {
            return failOfferTap(
                sequence,
                "fixed_didi_not_foreground",
                mapOf("foregroundPackage" to foregroundPackage)
            )
        }
        val metrics = resources.displayMetrics
        if (metrics.widthPixels != FixedDidiOfferTargets.REFERENCE_WIDTH ||
            metrics.heightPixels != FixedDidiOfferTargets.REFERENCE_HEIGHT
        ) {
            return failOfferTap(
                sequence,
                "fixed_layout_size_mismatch",
                mapOf("display" to "${metrics.widthPixels}x${metrics.heightPixels}")
            )
        }

        val uiFingerprintBeforeTap = accessibilityUiFingerprint(root)
        AutoRutaLogger.log(this, "fixed_tap_started", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "price" to sequence.offerPrice,
            "x" to step.x,
            "y" to step.y,
            "durationMs" to step.durationMs,
            "display" to "${metrics.widthPixels}x${metrics.heightPixels}",
            "offerWindowRemainingMs" to sequence.offerExpiresAtMillis?.let {
                (it - System.currentTimeMillis()).coerceAtLeast(0L)
            }
        ))
        if (android.os.Build.VERSION.SDK_INT < 30) return failOfferTap(sequence,"visual_check_unavailable")
        val key = sequence.offerId ?: return failOfferTap(sequence,"missing_offer_id")
        if (key.isBlank() || key in attemptedOffers) return failOfferTap(sequence,"duplicate_offer")
        fun live() = rootInActiveWindow?.packageName?.toString() == DIDI_PACKAGE &&
            !CoordinatePointer.visible.value && !MacroBus.didiContext.value.centerConfirmed &&
            System.currentTimeMillis() < minOf(sequence.expiresAtMillis ?: 0L,sequence.offerExpiresAtMillis ?: 0L)
        val failure = PencilRunner(this,::live) { x,y ->
            dispatchSingleTap(step.copy(x=x.toFloat(),y=y.toFloat()))
        }.fixed(sequence,step) {
            attemptedOffers.add(key)
            if (attemptedOffers.size > 128) attemptedOffers.remove(attemptedOffers.first())
        }
        val completed = failure == null
        if (completed) banner.show("DiDi respondió · $" + sequence.offerPrice)
        else banner.show(if (failure == "didi_unconfirmed") "Sin confirmar · revisa DiDi" else "Sin ejecutar · revisa DiDi",true)
        AutoRutaLogger.log(this, "fixed_tap_result", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "price" to sequence.offerPrice,
            "x" to step.x,
            "y" to step.y,
            "completed" to completed
        ))
        if (completed) {
            logPostTapObservation(sequence, uiFingerprintBeforeTap, "autoruta_fixed_layout")
        } else {
            return failOfferTap(sequence, failure ?: "unconfirmed")
        }
        return completed
    }

    private suspend fun logPostTapObservation(
        sequence: MacroSequence,
        uiFingerprintBeforeTap: Int,
        source: String?
    ) {
        delay(450L)
        val currentRoot = rootInActiveWindow
        val foregroundPackage = currentRoot?.packageName?.toString()
        val uiFingerprintAfterTap = currentRoot?.let(::accessibilityUiFingerprint)
        val inspection = currentRoot
            ?.takeIf { foregroundPackage == DIDI_PACKAGE }
            ?.let(::inspectDidiScreen)
        AutoRutaLogger.log(this, "post_tap_observation", mapOf(
            "commandId" to sequence.commandId,
            "offerId" to sequence.offerId,
            "action" to sequence.action,
            "source" to source,
            "foregroundPackage" to foregroundPackage,
            "rootAvailable" to (currentRoot != null),
            "uiChanged" to (uiFingerprintAfterTap != null && uiFingerprintAfterTap != uiFingerprintBeforeTap),
            "directOfferVisible" to inspection?.directOfferVisible,
            "centerConfirmed" to inspection?.centerConfirmed,
            "sharedScreenContext" to MacroBus.didiContext.value.screenContext,
            "offerWindowRemainingMs" to sequence.offerExpiresAtMillis?.let {
                (it - System.currentTimeMillis()).coerceAtLeast(0L)
            }
        ))
    }

    private fun accessibilityUiFingerprint(root: AccessibilityNodeInfo): Int {
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        val signature = StringBuilder(root.packageName?.toString().orEmpty())
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 300) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                signature.append('|')
                    .append(node.className?.toString().orEmpty())
                    .append(':').append(node.text?.toString().orEmpty())
                    .append(':').append(node.contentDescription?.toString().orEmpty())
                    .append(':').append(bounds.flattenToString())
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return signature.toString().hashCode()
    }

    private fun failOfferTap(
        sequence: MacroSequence,
        reason: String,
        extra: Map<String, Any?> = emptyMap()
    ): Boolean {
        dynamicTapFailureReason = reason
        Log.w(
            TAG,
            "OFFER_TAP_FAILED commandId=${sequence.commandId} action=${sequence.action} reason=$reason"
        )
        AutoRutaLogger.log(
            this,
            "offer_tap_failed",
            mapOf(
                "commandId" to sequence.commandId,
                "offerId" to sequence.offerId,
                "action" to sequence.action,
                "price" to sequence.offerPrice,
                "reason" to reason,
                "screenContext" to sequence.screenContext,
                "buttonBounds" to sequence.buttonBounds?.toString(),
                "coordinateSource" to sequence.coordinateSource
            ) + extra
        )
        return false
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
            // El Centro es autoridad sobre sus tarjetas: "Express Nuevo" puede
            // aparecer dentro de la lista y no debe pausar el jalón periódico.
            // Sólo una oferta directa real fuera del Centro lo bloquea.
            val directVisible = DynamicCommandPolicy.directOfferBlocksCenterRefresh(
                centerConfirmed = centerConfirmed,
                directOfferVisible = local.directOfferVisible || (sharedFresh && shared.directOfferVisible)
            )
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
           directOfferVisible = !hasCenterControls && (
               normalized.contains("express nuevo") ||
               normalized.contains("nuevo viaje") ||
               (normalized.contains("solicitud de viaje") && !centerEmpty) ||
               normalized.contains("tomar viaje")
           )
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
        sendVerifiedResult(intent)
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

    override fun onInterrupt() {
        AutoRutaLogger.log(this, "accessibility_interrupted")
    }

    override fun onDestroy() {
        AutoRutaLogger.log(this, "accessibility_destroyed")
        banner.hide()
        CoordinatePointer.disconnect()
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
        // Allow the next SuperRuta retry (8 s cooldown) when the first tap misses.
        const val CONTINUE_ACCEPTING_MIN_INTERVAL_MS = 7_000L
        const val SUPER_RUTA_PACKAGE = "com.smokylabs.superruta"
        const val ACTION_EXECUTION_RESULT = "com.smokylabs.superruta.AUTO_RUTA_EXECUTION_RESULT"
        val PRICE_REGEX = Regex("""\$\s*\d{1,4}([.,]\d{1,2})?""")
    }
}
