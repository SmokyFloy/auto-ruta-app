package com.smokylabs.macro

import org.junit.Assert.assertEquals
import org.junit.Test

class DynamicWireProtocolTest {
    @Test
    fun `dynamic v2 names map to canonical actions`() {
        assertEquals("SR_ACEPTAR", DynamicWireProtocol.canonicalAction("SR_DYNAMIC_ACEPTAR_V2"))
        (1..4).forEach { index ->
            assertEquals(
                "PON_TU_PRECIO_P$index",
                DynamicWireProtocol.canonicalAction("SR_DYNAMIC_P${index}_V2")
            )
        }
    }

    @Test
    fun `canonical protocol retains direct accept action`() {
        assertEquals("SR_ACEPTAR", DynamicWireProtocol.canonicalAction("SR_ACEPTAR"))
    }
}
