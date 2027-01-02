// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.link

// Where a computer listens.
data class LinkAddress(val host: String, val port: Int = PORT) {
    // As it is typed and shown.
    override fun toString(): String = if (port == PORT) host else "$host:$port"

    // Whether it is in the network other is in, whose addresses all begin with the same bits.
    fun within(other: String, bits: Int): Boolean {
        val a = number(host) ?: return false
        val b = number(other) ?: return false
        return bits in 1..32 && (a xor b) shr (32 - bits) == 0L
    }

    // Whether it is one that only home and office networks give out.
    val home: Boolean get() = within("10.0.0.0", 8) || within("172.16.0.0", 12) || within("192.168.0.0", 16)

    companion object {
        // The desktop's port, unless something else has it (it advertises the one it got).
        const val PORT = 26541

        // The address someone typed.
        fun parse(text: String): LinkAddress? {
            val t = text.trim()
            val host = t.substringBefore(':')
            val parts = host.split('.')
            if (parts.size != 4 || !parts.all { digits(it, 3) && it.toInt() <= 255 }) return null
            if (':' !in t) return LinkAddress(host)
            val port = t.substringAfter(':')
            return if (digits(port, 5) && port.toInt() in 1..65535) LinkAddress(host, port.toInt()) else null
        }

        // Where a computer on port is, by its advert.
        fun all(resolved: List<String>, lists: String?, port: Int): List<LinkAddress> =
            (resolved + lists.orEmpty().split(',')).mapNotNull { parse(it)?.copy(port = port) }.filter { it.home }.distinct().take(MOST)

        // all as they are to be tried.
        fun ordered(all: List<LinkAddress>, last: LinkAddress?, near: (LinkAddress) -> Boolean): List<LinkAddress> =
            all.sortedBy { if (it == last) 0 else if (near(it)) 1 else 2 }

        // The most addresses of one computer that are of use.
        const val MOST = 8

        private fun number(host: String): Long? = parse(host)?.host?.split('.')?.fold(0L) { n, part -> n * 256 + part.toInt() }

        private fun digits(s: String, most: Int): Boolean = s.length in 1..most && s.all { it in '0'..'9' }
    }
}
