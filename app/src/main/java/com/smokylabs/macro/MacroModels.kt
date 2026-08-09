package com.smokylabs.macro

import com.google.gson.annotations.SerializedName

enum class StepType {
    @SerializedName("TAP")
    TAP,
    
    @SerializedName("LONG_PRESS")
    LONG_PRESS,
    
    @SerializedName("DELAY")
    DELAY
}

data class MacroStep(
    val type: StepType,
    val x: Float = 0f,
    val y: Float = 0f,
    val durationMs: Long = 50L,
    val delayAfterMs: Long = 100L
)

data class MacroSequence(
    val macroName: String,
    val steps: List<MacroStep>,
    val action: String? = null,
    val offerPrice: Double? = null,
    val confirmationText: String? = null,
    val commandId: String? = null,
    val offerId: String? = null,
    val offerFingerprint: String? = null
)

data class ExecutionState(
    val macroName: String,
    val stepIndex: Int,
    val totalSteps: Int,
    val currentStep: MacroStep
)
