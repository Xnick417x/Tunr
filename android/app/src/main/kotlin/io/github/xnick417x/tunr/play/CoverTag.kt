package io.github.xnick417x.tunr.play

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

// Puts a cover into a song's file: an ID3 tag before .aac, an atom in .m4a. The sound stays.
object CoverTag {
    class Picture(val bytes: ByteArray, val png: Boolean)

    // The saved cover as a JPEG or PNG, the two kinds that players read.
    fun picture(file: File): Picture? {
        if (!file.exists()) return null
        val b = file.readBytes()
        if (b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) return Picture(b, false)
        if (b.size > 8 && b.decodeToString(1, 4) == "PNG") return Picture(b, true)
        val bitmap = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return null
        return Picture(ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray(), false)
    }

    fun id3(p: Picture): ByteArray {
        val mime = if (p.png) "image/png" else "image/jpeg"
        // Text in Latin letters, a front cover, no description.
        val body = byteArrayOf(0) + mime.encodeToByteArray() + byteArrayOf(0, 3, 0) + p.bytes
        val frame = "APIC".encodeToByteArray() + int(body.size) + byteArrayOf(0, 0) + body
        val size = ByteArray(4) { (frame.size shr (7 * (3 - it)) and 0x7F).toByte() }
        return "ID3".encodeToByteArray() + byteArrayOf(3, 0, 0) + size + frame
    }

    // How long the ID3 tag in front of a file is, 0 without one.
    fun id3Length(file: File): Long {
        val b = ByteArray(10)
        val n = file.inputStream().use { it.read(b) }
        return if (n < 10) 0 else tag(b).toLong().coerceAtMost(file.length())
    }

    fun id3Length(b: ByteArray): Int = if (b.size < 10) 0 else tag(b).coerceAtMost(b.size)

    private fun tag(b: ByteArray) = if (b.decodeToString(0, 3) != "ID3") 0 else 10 + (6..9).fold(0) { n, i -> (n shl 7) or (b[i].toInt() and 0x7F) }

    // Null when the file is built in a way this can't safely add to.
    fun m4a(file: File, p: Picture): List<Piece>? = RandomAccessFile(file, "r").use { f ->
        var moov: LongRange? = null
        var at = 0L
        while (at + 8 <= f.length()) {
            f.seek(at)
            val short = f.readInt().toLong() and 0xFFFFFFFFL
            val name = ByteArray(4).also(f::readFully).decodeToString()
            val size = if (short == 1L) f.readLong() else if (short == 0L) f.length() - at else short
            if (size < 8 || at + size > f.length()) return null
            if (name == "moov" && short > 8) moov = at until at + size
            // Its places are counted from the start of the file, for seeking only by players of streams.
            if (name == "mfra" || name == "moof" && absolute(f, at, size)) return null
            at += size
        }
        val m = moov ?: return null
        if (m.last - m.first > 16 shl 20) return null
        val old = ByteArray((m.last - m.first + 1).toInt()).also {
            f.seek(m.first)
            f.readFully(it)
        }
        val inner = boxes(old, 8, old.size) ?: return null
        val udta = inner.find { it.name == "udta" }
        val about = udta?.let { boxes(old, it.from + 8, it.to) }.orEmpty()
        val kept = about.filter { it.name != "meta" }.map { it.of(old) } + box("meta", int(0) + handler() + box("ilst", items(old, about) + cover(p)))
        val rest = inner.filter { it.name != "udta" }.map { it.of(old) }
        val made = box("moov", (rest + box("udta", kept.sum())).sum())
        // What lies behind it moves by as much as it grew.
        if (!shift(made, 8, made.size, m.last, made.size - old.size)) return null
        listOf(Piece(file, 0, m.first), Piece(made), Piece(file, m.last + 1)).filter { it.size > 0 }
    }

    private class Box(val name: String, val from: Int, val to: Int) {
        fun of(b: ByteArray) = b.copyOfRange(from, to)
    }

    private fun boxes(b: ByteArray, from: Int, to: Int): List<Box>? {
        val all = mutableListOf<Box>()
        var at = from
        while (at + 8 <= to) {
            val size = ByteBuffer.wrap(b).getInt(at)
            if (size < 8 || size > to - at) return null
            all += Box(b.decodeToString(at + 4, at + 8), at, at + size)
            at += size
        }
        return all
    }

    // What a file tells about its song already, but for a cover.
    private fun items(b: ByteArray, about: List<Box>): ByteArray {
        val meta = about.find { it.name == "meta" } ?: return ByteArray(0)
        val list = boxes(b, meta.from + 12, meta.to)?.find { it.name == "ilst" } ?: return ByteArray(0)
        return boxes(b, list.from + 8, list.to).orEmpty().filter { it.name != "covr" }.map { it.of(b) }.sum()
    }

    private fun cover(p: Picture) = box("covr", box("data", int(if (p.png) 14 else 13) + int(0) + p.bytes))

    private fun handler() = box("hdlr", int(0) + int(0) + "mdirappl".encodeToByteArray() + int(0) + int(0) + byteArrayOf(0))

    private fun shift(b: ByteArray, from: Int, to: Int, after: Long, by: Int): Boolean {
        val all = ByteBuffer.wrap(b)
        for (x in boxes(b, from, to) ?: return false) when (x.name) {
            "trak", "mdia", "minf", "stbl" -> if (!shift(b, x.from + 8, x.to, after, by)) return false
            "stco" -> for (i in 0 until all.getInt(x.from + 12)) {
                val at = x.from + 16 + i * 4
                val v = all.getInt(at).toLong() and 0xFFFFFFFFL
                if (v > after) all.putInt(at, (v + by).toInt())
            }
            "co64" -> for (i in 0 until all.getInt(x.from + 12)) {
                val at = x.from + 16 + i * 8
                val v = all.getLong(at)
                if (v > after) all.putLong(at, v + by)
            }
        }
        return true
    }

    // Whether a fragment says where its sound is by its place in the whole file.
    private fun absolute(f: RandomAccessFile, at: Long, size: Long): Boolean {
        if (size > 4 shl 20) return true
        val b = ByteArray(size.toInt())
        f.seek(at)
        f.readFully(b)
        return boxes(b, 8, b.size).orEmpty().filter { it.name == "traf" }.any { t ->
            boxes(b, t.from + 8, t.to).orEmpty().any { it.name == "tfhd" && b[it.from + 11].toInt() and 1 == 1 }
        }
    }

    private fun box(name: String, body: ByteArray) = int(body.size + 8) + name.encodeToByteArray() + body

    private fun int(v: Int): ByteArray = ByteBuffer.allocate(4).putInt(v).array()

    private fun List<ByteArray>.sum() = ByteArray(sumOf { it.size }).also { all -> fold(0) { at, b -> b.copyInto(all, at); at + b.size } }
}
