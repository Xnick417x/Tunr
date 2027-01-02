package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.ui.Glyph
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphTest {
    // The characters a font draws, by its table of them (format 4).
    private fun drawn(f: File): Set<Int> {
        val b = ByteBuffer.wrap(f.readBytes())
        fun u(at: Int) = b.getShort(at).toInt() and 0xffff
        val map = (0 until u(4)).map { 12 + 16 * it }.first { b.getInt(it) == 0x636d6170 }.let { b.getInt(it + 8) }
        return (0 until u(map + 2)).map { map + b.getInt(map + 8 + 8 * it) }.filter { u(it) == 4 }.flatMap { t ->
            val n = u(t + 6)
            (0 until n step 2).flatMap { u(t + 16 + n + it)..u(t + 14 + it) }
        }.toSet()
    }

    @Test
    fun everyIconIsInTheFont() {
        val font = drawn(File("src/main/assets/icons.ttf"))
        val named = Glyph::class.java.declaredFields.filter { it.type == String::class.java }.associate { it.name to (it.get(null) as String) }
        assertTrue(named.size > 70)
        assertEquals(emptySet<String>(), named.filterValues { s -> s.any { it.code !in font } }.keys)
    }
}
