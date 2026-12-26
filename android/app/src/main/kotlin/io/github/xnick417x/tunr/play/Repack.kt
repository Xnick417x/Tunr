package io.github.xnick417x.tunr.play

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.Base64

// Moves a song's sound, as it is, into a file that players know and that holds a cover.
object Repack {
    // An Opus song from its .webm into an .opus file.
    fun opus(from: File, to: File, about: Map<String, String>, cover: CoverTag.Picture?) {
        val x = MediaExtractor()
        try {
            x.setDataSource(from.path)
            val i = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS }
            x.selectTrack(i)
            val head = head(x.getTrackFormat(i).getByteBuffer("csd-0")!!.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } })
            val buffer = ByteBuffer.allocate(1 shl 16)
            to.outputStream().buffered().use { out ->
                val ogg = Ogg(out, head, tags(about, cover))
                while (true) {
                    val n = x.readSampleData(buffer, 0)
                    if (n < 0) break
                    ogg.add(buffer.array().copyOf(n))
                    x.advance()
                }
                ogg.end()
                if (ogg.packets == 0) throw IOException("no sound in ${from.name}")
            }
        } finally {
            x.release()
        }
    }

    private fun head(b: ByteArray): ByteArray {
        val at = (0..b.size - 19).firstOrNull { b.decodeToString(it, it + 8) == "OpusHead" } ?: throw IOException("no Opus header")
        // Only mono and stereo, whose header is always this long.
        if (b[at + 18] != 0.toByte()) throw IOException("more than two channels")
        return b.copyOfRange(at, at + 19)
    }

    fun tags(about: Map<String, String>, cover: CoverTag.Picture?): ByteArray {
        val lines = about.filterValues { it.isNotBlank() }.map { "${it.key}=${it.value}" } + listOfNotNull(cover?.let { "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(picture(it)) })
        val out = ByteArrayOutputStream()
        fun text(s: String) = s.encodeToByteArray().let {
            out.write(little(it.size.toLong(), 4))
            out.write(it)
        }
        out.write("OpusTags".encodeToByteArray())
        text("Tunr")
        out.write(little(lines.size.toLong(), 4))
        lines.forEach(::text)
        return out.toByteArray()
    }

    // A front cover without a description; its measures may be left at 0.
    private fun picture(p: CoverTag.Picture) = ByteArrayOutputStream().also { all ->
        val mime = if (p.png) "image/png" else "image/jpeg"
        DataOutputStream(all).run {
            writeInt(3)
            writeInt(mime.length)
            writeBytes(mime)
            repeat(5) { writeInt(0) }
            writeInt(p.bytes.size)
            write(p.bytes)
        }
    }.toByteArray()

    // An AAC song from its parts into one .m4a file.
    fun m4a(parts: List<File>, to: File) {
        val muxer = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            var track = -1
            var rate = 0
            var frames = 0L
            val info = MediaCodec.BufferInfo()
            for (part in parts) {
                val b = part.readBytes()
                for (f in adts(b, CoverTag.id3Length(part).toInt())) {
                    if (track < 0) {
                        rate = f.rate
                        track = muxer.addTrack(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, f.channels).apply { setByteBuffer("csd-0", ByteBuffer.wrap(f.config)) })
                        muxer.start()
                    }
                    if (f.rate != rate) throw IOException("the sound changes in ${part.name}")
                    info.set(f.from, f.size, frames++ * 1024 * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(track, ByteBuffer.wrap(b), info)
                }
            }
            if (track < 0) throw IOException("no sound")
            muxer.stop()
        } finally {
            muxer.release()
        }
    }

    class Frame(val from: Int, val size: Int, val rate: Int, val channels: Int, val config: ByteArray)

    private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    // Every frame of a part. Anything unexpected stops it, so that no sound is ever left out.
    fun adts(b: ByteArray, start: Int): List<Frame> {
        val all = mutableListOf<Frame>()
        var at = start
        while (at < b.size) {
            fun v(i: Int) = b[at + i].toInt() and 0xFF
            if (at + 7 > b.size || v(0) != 0xFF || v(1) and 0xF6 != 0xF0 || v(6) and 3 != 0) throw IOException("not plain AAC at $at")
            val head = if (v(1) and 1 == 1) 7 else 9
            val size = (v(3) and 3 shl 11) or (v(4) shl 3) or (v(5) shr 5)
            val kind = (v(2) shr 6) + 1
            val rate = v(2) shr 2 and 15
            val channels = (v(2) and 1 shl 2) or (v(3) shr 6)
            if (size <= head || at + size > b.size || rate >= RATES.size || channels == 0) throw IOException("broken AAC at $at")
            val config = byteArrayOf((kind shl 3 or (rate shr 1)).toByte(), (rate and 1 shl 7 or (channels shl 3)).toByte())
            all += Frame(at + head, size - head, RATES[rate], channels, config)
            at += size
        }
        return all
    }

    fun little(v: Long, bytes: Int) = ByteArray(bytes) { (v shr (8 * it)).toByte() }
}

// Writes Opus packets as an Ogg file (RFC 3533 and 7845).
class Ogg(private val out: OutputStream, head: ByteArray, tags: ByteArray) {
    private val sizes = ByteArrayOutputStream()
    private val body = ByteArrayOutputStream()
    private var number = 0
    private var samples = 0L
    private var held = 0L
    private var spills = false
    private var waiting: ByteArray? = null
    var packets = 0
        private set

    init {
        put(head)
        page(0, first = true)
        put(tags)
        page(0)
    }

    fun add(packet: ByteArray) {
        waiting?.let(::sound)
        waiting = packet
        packets++
    }

    fun end() {
        waiting?.let(::sound)
        page(samples, last = true)
    }

    private fun sound(p: ByteArray) {
        // About a second to a page, so that jumping around stays exact.
        if (sizes.size() + p.size / 255 + 1 > 255 || samples - held >= 48000) page(samples)
        samples += length(p)
        put(p)
    }

    private fun put(p: ByteArray) {
        var from = 0
        while (true) {
            val n = minOf(255, p.size - from)
            // A page that ends no packet says so with -1.
            if (sizes.size() == 255) page(-1, more = from > 0)
            sizes.write(n)
            body.write(p, from, n)
            from += n
            if (n < 255) break
        }
    }

    private fun page(at: Long, first: Boolean = false, last: Boolean = false, more: Boolean = false) {
        val flags = (if (spills) 1 else 0) or (if (first) 2 else 0) or (if (last) 4 else 0)
        val b = "OggS".encodeToByteArray() + byteArrayOf(0, flags.toByte()) + Repack.little(at, 8) + Repack.little(SERIAL, 4) + Repack.little(number++.toLong(), 4) + ByteArray(4) + sizes.size().toByte() + sizes.toByteArray() + body.toByteArray()
        Repack.little(crc(b), 4).copyInto(b, 22)
        out.write(b)
        sizes.reset()
        body.reset()
        held = samples
        spills = more
    }

    companion object {
        private const val SERIAL = 0x54756E72L
        private val TABLE = IntArray(256) { i -> (0 until 8).fold(i shl 24) { r, _ -> if (r < 0) (r shl 1) xor 0x04C11DB7 else r shl 1 } }

        private fun crc(b: ByteArray) = b.fold(0) { r, x -> (r shl 8) xor TABLE[(r ushr 24) xor (x.toInt() and 0xFF)] }.toLong() and 0xFFFFFFFFL

        // How many samples a packet holds at 48 kHz, from its first byte.
        fun length(p: ByteArray): Int {
            if (p.isEmpty()) return 0
            val kind = p[0].toInt() and 0xFF
            val one = when {
                kind and 0x80 != 0 -> 120 shl (kind shr 3 and 3)
                kind and 0x60 == 0x60 -> if (kind and 8 != 0) 960 else 480
                kind shr 3 and 3 == 3 -> 2880
                else -> 480 shl (kind shr 3 and 3)
            }
            return one * when (kind and 3) {
                0 -> 1
                3 -> if (p.size > 1) p[1].toInt() and 63 else 0
                else -> 2
            }
        }
    }
}
