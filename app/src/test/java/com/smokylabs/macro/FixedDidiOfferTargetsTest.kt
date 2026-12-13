package com.smokylabs.macro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FixedDidiOfferTargetsTest {
    @Test
    fun `direct and pon tu precio actions keep calibrated fixed positions`() {
        assertEquals(FixedDidiOfferTargets.Target(511f, 1644f), FixedDidiOfferTargets.forAction("SR_ACEPTAR"))
        assertEquals(FixedDidiOfferTargets.Target(511f, 1644f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P1"))
        assertEquals(FixedDidiOfferTargets.Target(204f, 2061f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P2"))
        assertEquals(FixedDidiOfferTargets.Target(500f, 2045f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P3"))
        assertEquals(FixedDidiOfferTargets.Target(780f, 2041f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P4"))
        assertNull(FixedDidiOfferTargets.forAction("SR_RECHAZAR"))
    }
}
