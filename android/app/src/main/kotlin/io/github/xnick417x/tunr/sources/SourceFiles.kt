package io.github.xnick417x.tunr.sources

import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import kotlin.math.abs

// A file a source pointed at, before any of it is played.
class SourceHead internal constructor(
    // Where it is once its redirects are followed, so they aren't for every read.
    val url: String,
    // Bytes in the whole of it.
    val size: Long,
) {
    override fun toString(): String = "SourceHead($size bytes)"
}

// Asks for the first bytes of a file at url, fromLocal when it's a local source's.
suspend fun SourceClient.head(url: String, fromLocal: Boolean): SourceHead = stoppable { stop ->
    get(url, fromLocal, listOf("Range" to "bytes=0-${HEAD - 1}", "Accept-Encoding" to "identity"), stop).use { answer ->
        served(answer)
        if (answer.code != 206) throw SourceFail(Why.Unusable)
        val (from, to, total) = contentRange(answer.header("Content-Range")) ?: throw SourceFail(Why.Unusable)
        if (total !in HEAD..MOST || from != 0L || to != HEAD - 1 || answer.body.contentLength() > HEAD) throw SourceFail(Why.Unusable)
        val start = try {
            answer.body.byteStream().readNBytesOrLess(HEAD.toInt() + 1)
        } catch (_: IOException) {
            throw SourceFail(Why.Unreachable)
        }
        if (start.size != HEAD.toInt() || isText(start)) throw SourceFail(Why.Unusable)
        SourceHead(answer.request.url.toString(), total)
    }
}

// The file at url from byte at on.
fun SourceClient.open(url: String, fromLocal: Boolean, at: Long, stop: Stop): InputStream {
    val answer = get(url, fromLocal, listOf("Range" to "bytes=$at-", "Accept-Encoding" to "identity"), stop)
    try {
        served(answer)
        if (answer.code != 206 || contentRange(answer.header("Content-Range"))?.first != at) throw SourceFail(Why.Unusable)
        return answer.body.byteStream()
    } catch (e: SourceFail) {
        answer.close()
        throw e
    }
}

// An error is its server's, or an address that ran out, and not the file's own doing.
private fun served(answer: Response) {
    if (answer.isSuccessful) return
    val after = SourceClient.retryAfter(answer.header("Retry-After"))
    throw SourceFail(if (answer.code == 429) Why.TooMany else if (answer.code >= 500) Why.Busy else Why.Gone, after)
}

// The other end wasn't reached, went quiet or said "not now": its source is left out for a while, not for this song alone.
val SourceFail.unreached: Boolean get() = why == Why.Unreachable || why == Why.Slow || why == Why.Busy || why == Why.TooMany

// It may go better another time: as against a file that's no use whenever it's asked for.
val SourceFail.mayPass: Boolean get() = unreached || why == Why.Gone

// What a "Content-Range" header says was sent, "bytes a-b/total", as three numbers, if it says all of them and they fit.
internal fun contentRange(value: String?): Triple<Long, Long, Long>? {
    val m = RANGE.matchEntire(value?.trim() ?: return null) ?: return null
    val (a, b, total) = m.destructured.toList().map { it.toLongOrNull() ?: return null }
    return Triple(a, b, total).takeIf { a <= b && b < total }
}

private val RANGE = Regex("""bytes\s+(\d+)\s*-\s*(\d+)\s*/\s*(\d+)""", RegexOption.IGNORE_CASE)

// A page, a JSON answer or a playlist where audio should be.
internal fun isText(start: ByteArray): Boolean {
    val text = String(start, Charsets.ISO_8859_1).removePrefix("\u00ef\u00bb\u00bf").trimStart()
    return text.startsWith("<") || text.startsWith("{") || text.startsWith("[") || text.startsWith("#EXTM3U")
}

// ("readNBytes" isn't there on older Androids.)
private fun InputStream.readNBytesOrLess(most: Int): ByteArray {
    val out = ByteArray(most)
    var n = 0
    while (n < most) {
        val got = read(out, n, most - n)
        if (got < 0) break
        n += got
    }
    return out.copyOf(n)
}

fun rightLength(want: Int?, said: Int?, gotMs: Long?): Boolean {
    val got = (gotMs ?: return false) / 1000.0
    if (said != null && abs(got - said) > 3) return false
    return if (want != null) abs(got - want) <= NEAR + 1 else said != null && got >= SHORTEST
}

// The bytes asked for first, and the least a file can have.
private const val HEAD = 64L

// The largest file taken.
private const val MOST = 2L * 1024 * 1024 * 1024
