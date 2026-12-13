package com.smokylabs.macro

import com.google.gson.annotations.SerializedName

enum class StepType {
    @SerializedName("TAP")
    TAP,
    
    @SerializedName("LONG_PRESS")
    LONG_PRESS,
    
    @SerializedName("DELAY")
    DELAY,

    @SerializedName("DYNAMIC_TAP")
    DYNAMIC_TAP,

    @SerializedName("SWIPE")
    SWIPE
}

data class MacroStep(
    val type: StepType,
    val x: Float = 0f,
    val y: Float = 0f,
    val durationMs: Long = 50L,
    val delayAfterMs: Long = 100L,
    val endX: Float = x,
    val endY: Float = y
)

data class ScreenRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val isValid: Boolean get() = left >= 0 && top >= 0 && right > left && bottom > top
}

data class MacroSequence(
    val macroName: String,
    val steps: List<MacroStep>,
    val action: String? = null,
    val offerPrice: Double? = null,
    val confirmationText: String? = null,
    val commandId: String? = null,
    val offerId: String? = null,
    val offerFingerprint: String? = null,
    val screenContext: String? = null,
    val buttonBounds: ScreenRect? = null,
    val coordinateSource: String? = null,
    val issuedAtMillis: Long? = null,
    val expiresAtMillis: Long? = null,
    val offerDetectedAtMillis: Long? = null,
    val offerExpiresAtMillis: Long? = null,
    val targetIndex: Int? = null,
    val visiblePrices: List<Double>? = null
)

data class ExecutionState(
    val macroName: String,
    val stepIndex: Int,
    val totalSteps: Int,
    val currentStep: MacroStep
)
