package com.smokylabs.macro

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

object MacroBus {
    // Shared flow para secuencias completas de macros
    val sequences = MutableSharedFlow<MacroSequence>(extraBufferCapacity = 10)
    
    // State flow para reportar a la UI en qué paso va
    val executionState = MutableStateFlow<ExecutionState?>(null)
    
    // State flow pasivo para reportar la salud de los permisos de accesibilidad
    val isAccessibilityHealthy = MutableStateFlow(true)

    val didiContext = MutableStateFlow(DidiScreenContext())
}

data class DidiScreenContext(
    val packageName: String? = null,
    val screenContext: String = "UNKNOWN",
    val centerConfirmed: Boolean = false,
    val directOfferVisible: Boolean = false,
    val evaluationBusy: Boolean = false,
    val acceptButtonBounds: ScreenRect? = null,
    val updatedAtMillis: Long = 0L
)
