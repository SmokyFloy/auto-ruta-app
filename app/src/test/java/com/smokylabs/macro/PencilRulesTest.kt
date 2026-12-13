package com.smokylabs.macro
import org.junit.Assert.*
import org.junit.Test

class PencilRulesTest {
    @Test fun verify() {
        val prices = listOf(70.0,80.0,90.0,100.0)
        assertTrue(PencilRules.valid(prices,130.0))
        assertFalse(PencilRules.valid(prices,100.0))
        assertFalse(PencilRules.valid(prices,130.5))
        assertFalse(PencilRules.valid(prices.take(3),130.0))
        assertEquals(130.0,PencilRules.value("$130.00"))
        assertNull(PencilRules.value("130 259"))
        assertEquals(listOf(146 to 1562,671 to 1562,409 to 2095),"130".map(PencilRules::key))
        assertFalse(PencilRules.pencil { _,_->false })
        assertFalse(PencilRules.pencil { _,_->true })
    }
}
