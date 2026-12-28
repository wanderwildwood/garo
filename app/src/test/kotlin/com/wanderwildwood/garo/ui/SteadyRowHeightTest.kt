package com.wanderwildwood.garo.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteadyRowHeightTest {

    private val gap = 5
    private val bar = 53

    private fun height(page: Int, rows: Int, perRow: Int = 2, above: Boolean = false, width: Int = 469) =
        steadyRowHeight(width, page, perRow, rows, gap, bar, above)

    /** What the list does with it: is there a bar once it has settled, or null when it never settles. */
    private fun settles(page: Int, rows: Int, perRow: Int, width: Int): Boolean? {
        val fixed = height(page, rows, perRow, width = width)
        var shown = false
        repeat(6) {
            val side = fixed ?: ((width - (if (shown) bar else 0) - gap * (perRow - 1)) / perRow)
            val now = side * rows + gap * (rows - 1) > page
            if (now == shown) return shown
            shown = now
        }
        return null
    }

    @Test
    fun `six pictures two to a row that fit only beside the bar fill the page without it`() {
        val h = height(page = 660, rows = 3)!!
        assertEquals((660 - 2 * gap) / 3, h)
        assertTrue(h * 3 + 2 * gap <= 660)
    }

    @Test
    fun `few pictures stay square, and so do many`() {
        assertNull(height(page = 660, rows = 2))
        assertNull(height(page = 660, rows = 9))
    }

    @Test
    fun `with folders above, the height is the same with and without the bar`() {
        assertEquals((469 - bar - gap) / 2, height(page = 660, rows = 3, above = true))
    }

    @Test
    fun `nothing to show asks for nothing`() = assertNull(height(page = 660, rows = 0))

    @Test
    fun `the bar settles on every page height, row count and width`() {
        for (page in 300..1400 step 3) for (rows in 1..12) for (perRow in 1..5) for (width in listOf(469, 471, 789, 1069)) {
            assertTrue("page $page, $rows rows of $perRow, $width wide", settles(page, rows, perRow, width) != null)
        }
    }
}
