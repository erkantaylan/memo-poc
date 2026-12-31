package com.erkantaylan.kitaplik.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class FoldingTest {
    @Test fun `case, accents and the Turkish i do not matter`() {
        assertEquals("yasar kemal", "Yaşar Kemal".folded())
        assertEquals("istanbul", "İstanbul".folded())
        assertEquals("isik", "IŞIK".folded())
        assertEquals("isik", "ışık".folded())
        assertEquals("cafe", "Café".folded())
    }
}
