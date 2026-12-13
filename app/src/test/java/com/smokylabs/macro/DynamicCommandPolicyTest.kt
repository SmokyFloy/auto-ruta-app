package com.smokylabs.macro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicCommandPolicyTest {

    @Test
    fun `acepta caja OCR visible y rechaza caja fuera de pantalla`() {
        assertTrue(
            DynamicCommandPolicy.hasPlausibleScreenBounds(
                ScreenRect(600, 1200, 820, 1280),
                1080,
                2340
            )
        )
        assertFalse(
            DynamicCommandPolicy.hasPlausibleScreenBounds(
                ScreenRect(1000, 2300, 1200, 2400),
                1080,
                2340
            )
        )
    }
    @Test
    fun `expired or duplicate commands fail closed`() {
        assertEquals(
            "command_expired",
            DynamicCommandPolicy.validationFailure(10_000, 5_000, 9_999, "a", null, DIDI, DIDI)
        )
        assertEquals(
            "duplicate_command",
            DynamicCommandPolicy.validationFailure(10_000, 5_000, 12_000, "a", "a", DIDI, DIDI)
        )
    }

    @Test
    fun `valid fresh command requires didi foreground`() {
        assertNull(DynamicCommandPolicy.validationFailure(10_000, 9_000, 12_000, "a", null, DIDI, DIDI))
        assertEquals(
            "didi_not_foreground",
            DynamicCommandPolicy.validationFailure(10_000, 9_000, 12_000, "a", null, "android", DIDI)
        )
    }

    @Test
    fun `center refresh pauses for normal offer evaluation or execution`() {
        assertTrue(DynamicCommandPolicy.canRefreshCenter(true, false, true, false, false))
        assertFalse(DynamicCommandPolicy.canRefreshCenter(true, false, true, true, false))
        assertFalse(DynamicCommandPolicy.canRefreshCenter(true, false, true, false, true))
        assertFalse(DynamicCommandPolicy.canRefreshCenter(true, true, true, false, false))
        assertFalse(DynamicCommandPolicy.canRefreshCenter(false, false, true, false, false))
    }

    @Test
    fun `express card inside confirmed center does not pause refresh`() {
        assertFalse(DynamicCommandPolicy.directOfferBlocksCenterRefresh(true, true))
        assertTrue(DynamicCommandPolicy.directOfferBlocksCenterRefresh(false, true))
    }

    @Test
    fun `continue dialog bounds stay inside the primary action area`() {
        assertTrue(
            DynamicCommandPolicy.hasPlausibleScreenBounds(
                ScreenRect(43, 1699, 1036, 1844),
                1080,
                2340
            )
        )
    }

    private companion object {
        const val DIDI = "com.didiglobal.driver"
    }
}
