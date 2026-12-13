package com.smokylabs.macro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FixedDidiOfferTargetsTest {
    @Test
    fun `direct and pon tu precio actions keep calibrated fixed positions`() {
        assertEquals(FixedDidiOfferTargets.Target(540f, 2019f), FixedDidiOfferTargets.forAction("SR_ACEPTAR"))
        assertEquals(FixedDidiOfferTargets.Target(540f, 1870f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P1"))
        assertEquals(FixedDidiOfferTargets.Target(192f, 2040f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P2"))
        assertEquals(FixedDidiOfferTargets.Target(451f, 2040f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P3"))
        assertEquals(FixedDidiOfferTargets.Target(711f, 2040f), FixedDidiOfferTargets.forAction("PON_TU_PRECIO_P4"))
        assertEquals(FixedDidiOfferTargets.Target(930f, 2040f), FixedDidiOfferTargets.customOfferPencil)
        assertNull(FixedDidiOfferTargets.forAction("SR_RECHAZAR"))
    }
}
