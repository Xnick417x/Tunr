package io.github.xnick417x.tunr.sources

import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

// Where a source may be, and where it may send the app:

// What kind of place an address is.
internal enum class Place {
    // This phone, the home network, a ".local" name.
    Local,
    Public,

    // Link-local and other addresses nothing is ever fetched from.
    Never,
}

// Why an address can't be added to the list of sources.
enum class AddError {
    // Not an address, or one of a kind that's never asked.
    BadAddress,

    // Plain "http" to somewhere on the internet.
    Insecure,

    // Nothing answered there, or not just now.
    Unreachable,

    // Something answered, but not as a source does.
    NotASource,

    // A source that can't look songs up.
    NoSearch,

    // A source that turns the app's requests away (HTTP 401 or 403).
    Declined,

    // One that's in the list.
    AlreadyAdded,
}

internal class AddFailed(val why: AddError) : Exception(why.name)

internal fun placeOf(ip: InetAddress): Place {
    val b = ip.address.map { it.toInt() and 0xff }
    // An IPv4 address written as IPv6 is the IPv4 one, wherever it comes from.
    val v4 = if (ip is Inet4Address) b else if (b.take(10).all { it == 0 } && b[10] == 0xff && b[11] == 0xff) b.drop(12) else null
    if (v4 != null) {
        val (a, c) = v4
        return when {
            // 100.64.0.0/10 too: the addresses a private network between one's own devices gives them.
            a == 127 || a == 10 || (a == 172 && c in 16..31) || (a == 192 && c == 168) || (a == 100 && c in 64..127) -> Place.Local
            (a == 169 && c == 254) || v4.all { it == 0 } || v4.all { it == 255 } || a in 224..239 -> Place.Never
            else -> Place.Public
        }
    }
    return when {
        ip.isLoopbackAddress || b[0] and 0xfe == 0xfc -> Place.Local
        ip.isAnyLocalAddress || b[0] == 0xff || (b[0] == 0xfe && b[1] and 0xc0 == 0x80) -> Place.Never
        else -> Place.Public
    }
}

// What a name's addresses make of it: local when it leads home and nowhere on the internet (addresses nothing is fetched from don't count, and are never connected to).
internal fun placeOf(addresses: List<InetAddress>): Place {
    val places = addresses.map { placeOf(it) }
    return when {
        places.isEmpty() || Place.Public in places -> Place.Public
        Place.Local in places -> Place.Local
        else -> Place.Never
    }
}

// A host as names are compared: without the dot it may end in.
internal fun tidy(host: String): String = host.lowercase().trimEnd('.')

// A host that is an address and not a name, or null.
private fun literal(host: String): InetAddress? = when {
    ':' in host -> try {
        InetAddress.getByName(host)
    } catch (_: UnknownHostException) {
        null
    }
    else -> quad(tidy(host))?.let { InetAddress.getByAddress(it) }
}

// Whether a host ends as an IPv4 address does ("127.1", "0x7f.1", "2130706433"): it's one, or none at all.
private fun numeric(host: String): Boolean {
    val last = tidy(host).substringAfterLast('.')
    return last.isNotEmpty() && (last.all { it in '0'..'9' } || part(last) != null)
}

// One part of an IPv4 address, in decimal, octal ("017") or hexadecimal ("0x1f").
private fun part(s: String): Long? = when {
    s.startsWith("0x") -> if (s.length == 2) 0 else s.substring(2).takeIf { h -> h.length <= 10 && h.all { it in '0'..'9' || it in 'a'..'f' } }?.toLong(16)
    s.isEmpty() || s.length > 12 || !s.all { it in '0'..'9' } -> null
    s.length > 1 && s[0] == '0' -> s.toLongOrNull(8)
    else -> s.toLong()
}

// The four bytes of an IPv4 address in any of the ways one can be written, as browsers read them.
private fun quad(host: String): ByteArray? {
    val parts = host.split('.').map { part(it) ?: return null }
    if (parts.size > 4 || parts.dropLast(1).any { it > 255 } || parts.last() >= 1L shl (8 * (5 - parts.size))) return null
    val whole = parts.dropLast(1).foldIndexed(parts.last()) { i, sum, p -> sum + (p shl (8 * (3 - i))) }
    return ByteArray(4) { (whole shr (8 * (3 - it))).toByte() }
}

// Reads an address, with an IPv4 one written some other way ("http://2130706433/") put plainly, so that what's checked is what's connected to.
internal fun addressOf(s: String): HttpUrl? = plain(s.toHttpUrlOrNull())

// Where to leads from from, as addressOf.
internal fun addressFrom(from: HttpUrl, to: String): HttpUrl? = plain(from.resolve(to))

private fun plain(url: HttpUrl?): HttpUrl? {
    if (url == null || ':' in url.host || !numeric(url.host)) return url
    val ip = literal(url.host)?.hostAddress ?: return null
    return if (ip == url.host) url else url.newBuilder().host(ip).build()
}

// The kind of place an address is, by what it says and nothing looked up.
internal fun placeOf(url: HttpUrl): Place {
    literal(url.host)?.let { return placeOf(it) }
    val name = tidy(url.host)
    return when {
        name.isEmpty() || ':' in name || numeric(name) -> Place.Never
        name == "localhost" || name.endsWith(".localhost") || name == "local" || name.endsWith(".local") -> Place.Local
        else -> Place.Public
    }
}

// Whether url may be fetched for a source that's local (fromLocal) or on the internet: for the source's own address, the audio it points at, and every redirect on the way.
internal fun permitted(url: HttpUrl, fromLocal: Boolean): Place {
    val place = placeOf(url)
    val ok = when (place) {
        Place.Never -> false
        Place.Local -> fromLocal
        Place.Public -> url.isHttps
    }
    if (!ok) throw SourceFail(Why.Refused)
    return place
}

// An audio address a source gave, if it's one the app may fetch.
internal fun audioAddress(s: String, fromLocal: Boolean): HttpUrl? = addressOf(s.trim())?.takeIf {
    try {
        permitted(it, fromLocal)
        true
    } catch (_: SourceFail) {
        false
    }
}

// The address a user pasted, as it's kept: without "/manifest.json" and any fragment, with its query (a token can be there as well as in the path).
internal fun normalize(pasted: String): HttpUrl {
    val s = pasted.trim()
    if (s.isEmpty() || s.any { it.isWhitespace() }) throw AddFailed(AddError.BadAddress)
    // A colon and no slashes is a host and its port, or a scheme that's none of ours: not told apart here.
    val url = addressOf(if ("://" in s) s else "https://$s") ?: throw AddFailed(AddError.BadAddress)
    val path = url.encodedPath.trimEnd('/').removeSuffix("/manifest.json").trimEnd('/')
    val base = url.newBuilder().fragment(null).encodedPath(path.ifEmpty { "/" }).build()
    when (placeOf(base)) {
        Place.Never -> throw AddFailed(AddError.BadAddress)
        Place.Public -> if (!base.isHttps) throw AddFailed(AddError.Insecure)
        Place.Local -> Unit
    }
    return base
}

// Whether what a user typed leads to the home network (and not to this phone), as far as the address itself says.
fun onHomeNetwork(pasted: String): Boolean = try {
    val url = normalize(pasted)
    placeOf(url) == Place.Local && !onThisPhone(url)
} catch (_: AddFailed) {
    false
}

// Whether a source's address leads to this phone itself, as far as the address says: on another device it would mean that one.
fun onThisPhone(address: String): Boolean = addressOf(address)?.let { onThisPhone(it) } == true

// Whether url is this phone's own, which needs no permission.
internal fun onThisPhone(url: HttpUrl): Boolean =
    tidy(url.host).let { it == "localhost" || it.endsWith(".localhost") } || literal(url.host)?.isLoopbackAddress == true

internal fun endpoint(base: HttpUrl, segments: List<String>, query: List<Pair<String, String>> = emptyList()): HttpUrl {
    val b = base.newBuilder()
    segments.forEach { b.addPathSegment(it) }
    query.forEach { (k, v) -> b.addEncodedQueryParameter(URLEncoder.encode(k, "UTF-8"), URLEncoder.encode(v, "UTF-8")) }
    return b.build()
}

// Looks names up, for no longer than connecting may take: the system's own lookup has no limit.
internal class Names(private val system: Dns, private val limitMs: Long) {
    // Blocks.
    fun lookup(host: String): List<InetAddress> {
        val job = THREADS.submit<List<InetAddress>> { system.lookup(host) }
        try {
            return job.get(limitMs, TimeUnit.MILLISECONDS)
        } catch (_: ExecutionException) {
            throw UnknownHostException("the name isn't known")
        } catch (_: TimeoutException) {
            throw UnknownHostException("no answer for the name in time")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("interrupted")
        } finally {
            job.cancel(true)
        }
    }

    private companion object {
        val THREADS = Executors.newCachedThreadPool { r -> Thread(r, "source names").apply { isDaemon = true } }
    }
}

// Looks names up and keeps only the addresses of some kinds.
internal class SourceDns(private val kinds: Set<Place>, private val names: Names) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        names.lookup(hostname).filter { placeOf(it) in kinds }.ifEmpty { throw UnknownHostException("no address a source may use") }
}
