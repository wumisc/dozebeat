package io.github.wumisc.dozebeat.uikit

import org.junit.Assert.assertEquals
import org.junit.Test

class LiquidNavControllerTest {

    @Test
    fun clampsInitialIndex() {
        assertEquals(0, LiquidNavController(3, -5).selectedIndex)
        assertEquals(2, LiquidNavController(3, 9).selectedIndex)
    }

    @Test
    fun selectClampsOutOfRange() {
        val c = LiquidNavController(3, 1)
        c.select(5)
        assertEquals(2, c.selectedIndex)
        c.select(-1)
        assertEquals(0, c.selectedIndex)
    }

    @Test
    fun nextAndPreviousStopAtEnds() {
        val c = LiquidNavController(3, 2)
        c.next()
        assertEquals(2, c.selectedIndex)
        c.previous()
        assertEquals(1, c.selectedIndex)
    }

    @Test
    fun singlePageNeverMoves() {
        val c = LiquidNavController(1, 0)
        c.next()
        assertEquals(0, c.selectedIndex)
        c.previous()
        assertEquals(0, c.selectedIndex)
    }
}
