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
}
