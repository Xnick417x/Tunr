package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.ui.HomeOrder
import io.github.xnick417x.tunr.ui.matches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeOrderTest {
    private fun arranged(all: String, order: String) = HomeOrder.arranged(all.map { "$it" }, order.map { "$it" }) { it }.joinToString("")

    @Test
    fun `moved sections trade places and new ones stay where they came`() {
        assertEquals("abc", arranged("abc", ""))
        assertEquals("cab", arranged("abc", "cab"))
        assertEquals("cxab", arranged("axbc", "cab"))
        assertEquals("caab", arranged("abca", "cab"))
        // One that YouTube Music doesn't send today.
        assertEquals("ca", arranged("ac", "cba"))
    }

    @Test
    fun `a section that is away keeps its place`() {
        fun merged(rows: String, before: String) = HomeOrder.merged(rows.map { "$it" }, before.map { "$it" }).joinToString("")
        assertEquals("ab", merged("ab", ""))
        assertEquals("cab", merged("ca", "cab"))
        assertEquals("bca", merged("ca", "bac"))
        assertEquals("cabd", merged("ca", "abdc"))
    }

    @Test
    fun `settings are found by every word, in any order and without accents`() {
        assertTrue(matches("theme", "Themes", null))
        assertTrue(matches("size cache", "Cache limit", "The size on this phone"))
        assertTrue(matches("musica", "Fuentes de música"))
        assertFalse(matches("cache lyrics", "Cache limit"))
    }
}
