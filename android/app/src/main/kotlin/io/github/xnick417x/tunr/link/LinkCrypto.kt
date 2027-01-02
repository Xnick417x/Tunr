// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.link

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

// The arithmetic both apps agree on.
object LinkCrypto {
    // The prime's length, and so a public number's when padded.
    const val PUBLIC_BYTES = 384

    private const val USER = "aeri-link"
    private const val HASH = "SHA-512"
    private const val HMAC = "HmacSHA512"

    internal val N = BigInteger(
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
            "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
            "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
            "15728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7" +
            "ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200C" +
            "BBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
        16,
    )
    internal val G: BigInteger = BigInteger.valueOf(5)

    // SRP's multiplier.
    internal val K: BigInteger by lazy { number(hash(bytes(N), pad(G))) }

    private val random = SecureRandom()

    fun random(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    // A new device id.
    fun newId(): String = hex(random(8))

    // Whether id is one.
    fun isId(id: String): Boolean = id.length == 16 && id.all { it in '0'..'9' || it in 'a'..'f' }

    internal fun hash(vararg parts: ByteArray): ByteArray {
        val d = MessageDigest.getInstance(HASH)
        parts.forEach(d::update)
        return d.digest()
    }

    internal fun number(b: ByteArray): BigInteger = BigInteger(1, b)

    // n big-endian, without the zero byte Java may put in front.
    internal fun bytes(n: BigInteger): ByteArray {
        val b = n.toByteArray()
        return if (b.size > 1 && b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
    }

    // n big-endian and as long as the prime.
    internal fun pad(n: BigInteger): ByteArray {
        val b = bytes(n)
        return ByteArray(PUBLIC_BYTES).also { b.copyInto(it, PUBLIC_BYTES - b.size) }
    }

    // SRP's verifier for the code pin under salt.
    internal fun verifier(pin: String, salt: ByteArray): BigInteger {
        val x = number(hash(salt, hash("$USER:$pin".toByteArray())))
        return G.modPow(x, N)
    }

    // The proof that the other side knows the code too.
    internal fun proof(salt: ByteArray, a: ByteArray, b: ByteArray, key: ByteArray): ByteArray {
        val hn = hash(bytes(N))
        val hg = hash(bytes(G))
        val both = ByteArray(hn.size) { (hn[it].toInt() xor hg[it].toInt()).toByte() }
        return hash(both, hash(USER.toByteArray()), salt, a, b, key)
    }

    // HKDF with SHA-512, for the 32 bytes every key here has.
    internal fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val prk = hmac(salt, ikm)
        return hmac(prk, info + 1).copyOf(32).also { prk.fill(0) }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance(HMAC).run {
            init(SecretKeySpec(key, HMAC))
            doFinal(data)
        }

    // What is kept of a pairing.
    fun pairKey(key: ByteArray, phoneId: String, desktopId: String): ByteArray =
        hkdf(key, (phoneId + desktopId).toByteArray(), "aeri-link pair".toByteArray())

    // A session's two keys.
    fun sessionKeys(pairKey: ByteArray, dh: ByteArray, phoneNonce: ByteArray, desktopNonce: ByteArray, phonePublic: ByteArray, desktopPublic: ByteArray): SessionKeys {
        val ikm = pairKey + dh
        val salt = phoneNonce + desktopNonce
        fun key(way: String) = hkdf(ikm, salt, "aeri-link $way".toByteArray() + phonePublic + desktopPublic)
        return SessionKeys(toDesktop = key("p2d"), toPhone = key("d2p")).also { ikm.fill(0) }
    }

    fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)

    // The bytes of standard base64 with its padding, or null when it is not that.
    fun unb64(s: String?): ByteArray? = try {
        s?.let(Base64.getDecoder()::decode)
    } catch (_: IllegalArgumentException) {
        null
    }

    internal fun hex(b: ByteArray): String = buildString(b.size * 2) {
        for (x in b) {
            append(Character.forDigit((x.toInt() shr 4) and 15, 16))
            append(Character.forDigit(x.toInt() and 15, 16))
        }
    }
}

// The keys of one session, one for each way.
class SessionKeys(val toDesktop: ByteArray, val toPhone: ByteArray)

// The phone's half of a pairing.
class PairServer(code: String, val salt: ByteArray = LinkCrypto.random(16), secret: ByteArray = LinkCrypto.random(32)) {
    private val b = LinkCrypto.number(secret)
    private val v = LinkCrypto.verifier(code, salt)

    // What the computer is sent, with salt.
    val public: ByteArray = LinkCrypto.bytes((LinkCrypto.K * v + LinkCrypto.G.modPow(b, LinkCrypto.N)).mod(LinkCrypto.N))

    // answer proves to the computer that the phone has the code; key is what both now share.
    class Proven(val answer: ByteArray, val key: ByteArray)

    fun prove(a: ByteArray, m1: ByteArray): Proven? {
        if (a.isEmpty() || a.size > LinkCrypto.PUBLIC_BYTES) return null
        val n = LinkCrypto.N
        val theirs = LinkCrypto.number(a)
        if (theirs.mod(n).signum() == 0) return null
        val u = LinkCrypto.number(LinkCrypto.hash(LinkCrypto.pad(theirs), LinkCrypto.pad(LinkCrypto.number(public))))
        if (u.signum() == 0) return null
        val s = (theirs * v.modPow(u, n)).modPow(b, n)
        val key = LinkCrypto.hash(LinkCrypto.bytes(s))
        val aBytes = LinkCrypto.bytes(theirs)
        if (!MessageDigest.isEqual(LinkCrypto.proof(salt, aBytes, public, key), m1)) return null
        return Proven(LinkCrypto.hash(aBytes, m1, key), key)
    }
}

// One side of a session's one-time key exchange, over the same group.
class OneTime(secret: ByteArray = LinkCrypto.random(32)) {
    private var r: BigInteger? = LinkCrypto.number(secret)

    // What the other side is sent, padded.
    val public: ByteArray = LinkCrypto.pad(LinkCrypto.G.modPow(r!!, LinkCrypto.N))

    // The secret shared with the side that sent theirs; null for one that would make it guessable.
    fun agree(theirs: ByteArray): ByteArray? {
        val mine = r ?: return null
        r = null
        if (theirs.size != LinkCrypto.PUBLIC_BYTES) return null
        val e = LinkCrypto.number(theirs).mod(LinkCrypto.N)
        if (e.signum() == 0 || e == BigInteger.ONE || e == LinkCrypto.N - BigInteger.ONE) return null
        return LinkCrypto.pad(e.modPow(mine, LinkCrypto.N))
    }
}

// One way of the encrypted stream.
class BlockCipher(key: ByteArray) {
    private val key = SecretKeySpec(key, "ChaCha20")
    private val cipher = chacha()
    private var count = 0L

    private fun nonce(): ByteArray = ByteArray(12).also { for (i in 0 until 8) it[4 + i] = (count ushr (8 * i)).toByte() }

    // plain as blocks, ready to send.
    fun seal(plain: ByteArray): ByteArray {
        val out = ByteArray(plain.size + (plain.size + BLOCK - 1) / BLOCK * (2 + TAG))
        var at = 0
        var from = 0
        while (from < plain.size) {
            val size = minOf(BLOCK, plain.size - from)
            out[at] = size.toByte()
            out[at + 1] = (size shr 8).toByte()
            cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(nonce()))
            cipher.updateAAD(out, at, 2)
            at += 2
            at += cipher.doFinal(plain, from, size, out, at)
            count++
            from += size
        }
        return out
    }

    fun open(header: ByteArray, sealed: ByteArray): ByteArray? = try {
        cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(nonce()))
        cipher.updateAAD(header)
        cipher.doFinal(sealed).also { count++ }
    } catch (_: GeneralSecurityException) {
        null
    }

    companion object {
        const val BLOCK = 1024
        const val TAG = 16

        // Android's name for the cipher first (there from Android 9), then the JDK's.
        internal fun chacha(): Cipher = try {
            Cipher.getInstance("ChaCha20/Poly1305/NoPadding")
        } catch (_: GeneralSecurityException) {
            Cipher.getInstance("ChaCha20-Poly1305")
        }
    }
}
