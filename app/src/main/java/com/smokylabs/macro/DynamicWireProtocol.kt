package com.smokylabs.macro

object DynamicWireProtocol {
    fun canonicalAction(wireAction: String): String = when (wireAction) {
        "SR_FIXED_ACEPTAR_V3" -> "SR_ACEPTAR"
        "SR_FIXED_P1_V3" -> "PON_TU_PRECIO_P1"
        "SR_FIXED_P2_V3" -> "PON_TU_PRECIO_P2"
        "SR_FIXED_P3_V3" -> "PON_TU_PRECIO_P3"
        "SR_FIXED_P4_V3" -> "PON_TU_PRECIO_P4"
        "SR_DYNAMIC_ACEPTAR_V2" -> "SR_ACEPTAR"
        "SR_DYNAMIC_P1_V2" -> "PON_TU_PRECIO_P1"
        "SR_DYNAMIC_P2_V2" -> "PON_TU_PRECIO_P2"
        "SR_DYNAMIC_P3_V2" -> "PON_TU_PRECIO_P3"
        "SR_DYNAMIC_P4_V2" -> "PON_TU_PRECIO_P4"
        else -> wireAction
    }
}
