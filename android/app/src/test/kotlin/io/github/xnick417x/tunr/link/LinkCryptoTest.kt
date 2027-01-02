package io.github.xnick417x.tunr.link

import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The numbers both apps test against, worked out outside either of them, and the published ones. */
class LinkCryptoTest {
    private fun of(b: Int) = ByteArray(32) { b.toByte() }
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun hex(b: ByteArray) = LinkCrypto.hex(b)
    private fun sha(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b))

    private val phone = "0011223344556677"
    private val desktop = "8899aabbccddeeff"
    private val pairKey = "65fb1893de20b7f1cbc3d4d89b2bcd0f734ff969eea0aeebba23d8f51037062f"

    /** The desktop's public number and proof for the code 123456. */
    private fun client(server: PairServer, secret: ByteArray, code: String): Pair<ByteArray, ByteArray> {
        val g = BigInteger.valueOf(5)
        val n = LinkCrypto.N
        val a = BigInteger(1, secret)
        val aPub = g.modPow(a, n)
        val b = BigInteger(1, server.public)
        val u = BigInteger(1, LinkCrypto.hash(LinkCrypto.pad(aPub), LinkCrypto.pad(b)))
        val x = BigInteger(1, LinkCrypto.hash(server.salt, LinkCrypto.hash("aeri-link:$code".toByteArray())))
        val s = (b - LinkCrypto.K * g.modPow(x, n)).mod(n).modPow(a + u * x, n)
        val key = LinkCrypto.hash(LinkCrypto.bytes(s))
        return LinkCrypto.bytes(aPub) to LinkCrypto.proof(server.salt, LinkCrypto.bytes(aPub), server.public, key)
    }

    @Test
    fun theGroupIsThe3072BitOne() {
        assertEquals(3072, LinkCrypto.N.bitLength())
        assertTrue(LinkCrypto.N.isProbablePrime(20))
        assertTrue((LinkCrypto.N - BigInteger.ONE).shiftRight(1).isProbablePrime(20))
    }

    @Test
    fun aPairingComesToTheSharedNumbers() {
        val server = PairServer("123456", ByteArray(16) { it.toByte() }, of(0x22))
        assertEquals("40ac0da8f0a28cc6a3e360fee68f75a55b4ae8fdcf01531c54b3888850edd78d", sha(server.public))
        val (a, m1) = client(server, of(0x11), "123456")
        assertEquals("554d1db9c9d367c73c139993a6aec6bc5f4d7ab233f954bb85067f7fdee8c4b2", sha(a))
        assertEquals("eb4f4e5fee9e7a138610df6520672548a5aee37c293923397d6298ffff5a84a6", hex(m1).take(64))
        val proven = assertNotNull(server.prove(a, m1))
        assertEquals("7b645c2a1bcbd67265c3f6139c197d7b621092d6b1302047627694d41b6aa64a", hex(proven.key).take(64))
        assertEquals("77daea6c7a090b32481bdf7a02be37b29d5b0c8419efdff2164d10558c10863b", hex(proven.answer).take(64))
        assertEquals(pairKey, hex(LinkCrypto.pairKey(proven.key, phone, desktop)))
    }

    @Test
    fun aSessionComesToTheSharedNumbers() {
        val mine = OneTime(of(0x55))
        val theirs = OneTime(of(0x66))
        assertEquals("c7ac69fd376724c8b5be30200a591214821fcf205b32f11efd219a6b8fad658a", sha(mine.public))
        assertEquals("8fb0520db914542a1febb9e0b2d93efdd4e96777d7b90260d71cc71bb730c291", sha(theirs.public))
        val dh = assertNotNull(mine.agree(theirs.public))
        assertEquals("547672820450b3ece94457880bf94eba3e984af5956a06e582516eaa278666b1", sha(dh))
        assertContentEquals(dh, theirs.agree(mine.public))
        val keys = LinkCrypto.sessionKeys(hex(pairKey), dh, of(0x33), of(0x44), mine.public, theirs.public)
        assertEquals("2de1e1b60143289d2b32426a06a19f834a2a29271eed2560490cb06cc1040583", hex(keys.toDesktop))
        assertEquals("fcc4c927693e988b5784fdb5a16281f3ea983d2dfc995af7bead11fbd012732b", hex(keys.toPhone))

        val out = BlockCipher(keys.toDesktop)
        val ping = LinkWire.frame(LinkWire.ping)
        assertEquals("""{"t":"ping"}""", String(ping, 4, ping.size - 4))
        assertEquals("100003e0afdc1310cbc3d601a372c994e6887ce6a49cf6ec0c7311d306b930a90e15", hex(out.seal(ping)))
        assertEquals("1000822af3d1730b69232d3143d1b8f49dc0bab9a7486d660211ac9debe74c785730", hex(BlockCipher(keys.toPhone).seal(ping)))
        // Two blocks, so the counter goes on.
        val text = """{"t":"x","p":"${"a".repeat(1500)}"}""".toByteArray()
        val long = out.seal(byteArrayOf(0, 0, (text.size shr 8).toByte(), text.size.toByte()) + text)
        assertEquals(1556, long.size)
        assertEquals("476da677b2fb402ba5924d5ceb404b7945e14813cae7336a5f831dd2f8a10026", sha(long))
    }

    /** RFC 8439, 2.8.2. */
    @Test
    fun theCipherIsRfc8439s() {
        val key = ByteArray(32) { (0x80 + it).toByte() }
        val text = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
        val c = BlockCipher.chacha()
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(hex("070000004041424344454647")))
        c.updateAAD(hex("50515253c0c1c2c3c4c5c6c7"))
        val sealed = hex(c.doFinal(text.toByteArray()))
        assertTrue(sealed.startsWith("d31a8d34648e60db7b86afbc53ef7ec2"))
        assertTrue(sealed.endsWith("1ae10b594f09e26a7e902ecbd0600691"))
    }

    @Test
    fun aWrongCodeIsNotProven() {
        val server = PairServer("123456")
        val (a, m1) = client(server, LinkCrypto.random(32), "123457")
        assertNull(server.prove(a, m1))
        val (ok, proof) = client(server, LinkCrypto.random(32), "123456")
        assertNotNull(server.prove(ok, proof))
        // Another run's proof is no use, nor a changed one.
        assertNull(server.prove(a, proof))
        assertNull(server.prove(ok, proof.copyOf().also { it[0] = (it[0] + 1).toByte() }))
        assertNull(server.prove(ok, ByteArray(0)))
    }

    @Test
    fun publicNumbersThatGiveTheKeyAwayAreRefused() {
        val server = PairServer("123456")
        // With one of these the key would be SHA-512 of nothing, whatever the code.
        val key = LinkCrypto.hash(LinkCrypto.bytes(BigInteger.ZERO))
        for (bad in listOf(BigInteger.ZERO, LinkCrypto.N)) {
            val a = LinkCrypto.bytes(bad)
            assertNull(server.prove(a, LinkCrypto.proof(server.salt, a, server.public, key)))
        }
        assertNull(server.prove(ByteArray(0), ByteArray(64)))
        assertNull(server.prove(ByteArray(385) { 1 }, ByteArray(64)))
        for (bad in listOf(BigInteger.ZERO, BigInteger.ONE, LinkCrypto.N - BigInteger.ONE, LinkCrypto.N, LinkCrypto.N + BigInteger.ONE)) {
            assertNull(OneTime().agree(LinkCrypto.pad(bad)))
        }
        assertNull(OneTime().agree(ByteArray(383) { 7 }))
        val once = OneTime()
        assertNotNull(once.agree(OneTime().public))
        assertNull(once.agree(OneTime().public), "it works once")
    }

    @Test
    fun numbersAreWrittenWithoutASignByte() {
        assertEquals("ff", hex(LinkCrypto.bytes(BigInteger("ff", 16))))
        assertEquals("00".repeat(383) + "ff", hex(LinkCrypto.pad(BigInteger("ff", 16))))
        assertEquals(384, LinkCrypto.bytes(LinkCrypto.N).size)
    }

    @Test
    fun blocksOpenOnceAndInOrder() {
        val key = LinkCrypto.random(32)
        val sealed = BlockCipher(key).run { listOf(seal(byteArrayOf(1)), seal(byteArrayOf(2)), seal(byteArrayOf(3))) }
        fun BlockCipher.open(b: ByteArray) = open(b.copyOf(2), b.copyOfRange(2, b.size))
        val reads = BlockCipher(key)
        assertContentEquals(byteArrayOf(1), reads.open(sealed[0]))
        assertNull(reads.open(sealed[0]), "a repeated block")
        assertNull(reads.open(sealed[2]), "a skipped block")
        assertNull(reads.open(sealed[1].copyOf().also { it[2] = (it[2] + 1).toByte() }), "a changed block")
        assertContentEquals(byteArrayOf(2), reads.open(sealed[1]))
        assertNull(BlockCipher(LinkCrypto.random(32)).open(sealed[0]), "another key")
    }

    @Test
    fun idsAre16HexCharacters() {
        assertTrue(LinkCrypto.isId(LinkCrypto.newId()))
        assertFalse(LinkCrypto.isId("8899AABBCCDDEEFF"))
        assertFalse(LinkCrypto.isId("8899aabbccddeef"))
        assertNull(LinkCrypto.unb64("not base64!"))
        assertNull(LinkCrypto.unb64(null))
    }
}
