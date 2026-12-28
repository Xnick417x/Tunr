package io.github.xnick417x.tunr.sources

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.Test

// Where a source may be, and where it may send the app.
class SourceAddressTest {
    private fun ip(s: String): InetAddress = InetAddress.getByName(s)

    private fun kept(s: String): String = normalize(s).toString()

    private fun refused(s: String): AddError = assertFailsWith<AddFailed>(s) { normalize(s) }.why

    @Test fun pastedAddressesAreNormalized() {
        assertEquals("https://example.com/t0ken/abc?key=s3cret", kept(" https://example.com/t0ken/abc/manifest.json?key=s3cret#top "))
        assertEquals("https://example.com/t0ken", kept("https://example.com/t0ken/"))
        assertEquals("https://example.com/", kept("example.com/manifest.json"))
        assertEquals("http://127.0.0.1:8080/", kept("http://127.0.0.1:8080/manifest.json"))
        for (local in listOf("http://localhost:9000/x", "http://192.168.1.5/a", "http://10.1.2.3", "http://172.16.0.9", "http://nas.local/a", "http://[fd00::1]/a", "http://[::1]:9/")) kept(local)
        assertEquals(AddError.Insecure, refused("http://example.com/x"))
        assertEquals(AddError.Insecure, refused("http://172.32.0.1/x"))
        for (bad in listOf("", "not an address", "ftp://example.com/x", "file:///C:/x", "http://169.254.1.1/x", "https://169.254.1.1/x", "http://[fe80::1]/", "https://0.0.0.0/", "http://0.0.0.0/", "https://", "http://1.2.3.4.5/", "http://999.1.1.1/", "http://foo.0x/")) {
            assertEquals(AddError.BadAddress, refused(bad), bad)
        }
    }

    @Test fun endpointsKeepTheTokenAndTheQuery() {
        val base = normalize("https://example.com/t0ken/manifest.json?key=s3cret")
        assertEquals("https://example.com/t0ken/manifest.json?key=s3cret", endpoint(base, listOf("manifest.json")).toString())
        // An id is one segment, whatever is in it.
        assertEquals("https://example.com/t0ken/stream/a%2Fb%3Fc%20%23d%25?key=s3cret", endpoint(base, listOf("stream", "a/b?c #d%")).toString())
        assertEquals("https://example.com/t0ken/search?key=s3cret&q=a+b%26c", endpoint(base, listOf("search"), listOf("q" to "a b&c")).toString())
        assertEquals("http://127.0.0.1:8080/search?q=x", endpoint(normalize("http://127.0.0.1:8080"), listOf("search"), listOf("q" to "x")).toString())
        assertEquals("http://127.0.0.1:8080/search?q=%E5%A4%9C+%2B1", endpoint(normalize("http://127.0.0.1:8080"), listOf("search"), listOf("q" to "\u591c +1")).toString())
    }

    // What permitted says, null when it's refused.
    private fun may(url: String, fromLocal: Boolean): Place? = addressOf(url)?.let {
        try {
            permitted(it, fromLocal)
        } catch (e: SourceFail) {
            assertEquals(Why.Refused, e.why)
            null
        }
    }

    @Test fun whereASourceMaySendTheApp() {
        assertEquals(Place.Public, may("https://example.com/a.flac", false))
        assertEquals(Place.Public, may("https://example.com/a.flac", true))
        assertEquals(Place.Local, may("http://192.168.1.5/a.flac", true))
        assertEquals(Place.Local, may("https://nas.local/a.flac", true))
        // Plain http is for local addresses only, whoever asks.
        assertNull(may("http://example.com/a.flac", false))
        assertNull(may("http://example.com/a.flac", true))
        // A source on the internet can't point at this phone or the home network, however it's written.
        for (inside in listOf(
            "http://127.0.0.1/a", "https://127.0.0.1/a", "http://localhost/a", "https://10.0.0.1/a", "http://192.168.0.1:8096/a", "http://[::1]/a", "http://[fd00::1]/a", "http://[::ffff:127.0.0.1]/a", "http://router.local/a",
            "http://2130706433/a", "http://0x7f000001/a", "http://127.1/a", "http://0177.0.0.1/a", "http://127.0.0.1./a", "http://LOCALHOST./a", "http://192.168.257/a",
        )) {
            assertNull(may(inside, false), inside)
            assertEquals(Place.Local, may(inside, true), inside)
        }
        // Never, even for a local source.
        for (never in listOf("http://169.254.169.254/a", "https://169.254.1.1/a", "http://2852039166/a", "http://[fe80::1]/a", "http://0.0.0.0/a", "http://0/a", "ftp://example.com/a", "file:///etc/passwd", "data:text/plain,a")) {
            assertNull(may(never, true), never)
            assertNull(may(never, false), never)
        }
    }

    @Test fun namesResolveOnlyToAddressesOfTheirKind() {
        assertEquals(Place.Public, placeOf(ip("93.184.216.34")))
        assertEquals(Place.Public, placeOf(ip("2001:db8::1")))
        for (local in listOf("127.0.0.1", "10.0.0.1", "172.31.255.255", "192.168.1.1", "::1", "fd12::1", "::ffff:10.0.0.1", "100.64.0.1", "100.100.20.3", "100.127.255.255", "::ffff:100.64.0.1")) {
            assertEquals(Place.Local, placeOf(ip(local)), local)
        }
        // Either side of 100.64.0.0/10 is the internet.
        assertEquals(listOf(Place.Public, Place.Public), listOf("100.63.255.255", "100.128.0.0").map { placeOf(ip(it)) })
        for (never in listOf("169.254.169.254", "fe80::1", "0.0.0.0", "::", "224.0.0.1", "255.255.255.255", "ff02::1", "::ffff:169.254.1.1")) {
            assertEquals(Place.Never, placeOf(ip(never)), never)
        }
    }

    @Test fun aNameOfTheUsersOwnThatLeadsHomeIsLocal() {
        fun leads(vararg to: String) = placeOf(to.map(::ip))
        assertEquals(Place.Local, leads("192.168.1.5"))
        assertEquals(Place.Local, leads("127.0.0.1", "::1"))
        assertEquals(Place.Local, leads("100.101.102.103"))
        // Its link-local address beside the one it's reached at, as a computer's own name gives.
        assertEquals(Place.Local, leads("fe80::1", "10.0.0.7"))
        // On the internet too: that's where it is, and nothing at home is connected to.
        assertEquals(Place.Public, leads("93.184.216.34", "192.168.1.5"))
        assertEquals(Place.Public, leads("2001:db8::1"))
        assertEquals(Place.Public, leads())
        // Link-local alone stays refused.
        assertEquals(Place.Never, leads("169.254.169.254"))
        assertEquals(Place.Never, leads("fe80::1", "169.254.1.1"))
    }

    @Test fun aNameIsLookedUpOnceAndOnlyWhenItSaysNothing() {
        val asked = ArrayList<String>()
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                asked += hostname
                return if (hostname == "music.example.com") listOf(ip("192.168.1.5")) else throw UnknownHostException(hostname)
            }
        }
        val client = SourceClient(okhttp3.OkHttpClient(), "1", dns = dns)
        fun where(url: String) = client.whereIs(assertNotNull(addressOf(url)))
        repeat(2) { assertEquals(Place.Local, where("https://music.example.com/t0ken")) }
        assertEquals(listOf("music.example.com"), asked)
        // Not found: said by the request that follows.
        assertEquals(Place.Public, where("https://nowhere.example.com/"))
        asked.clear()
        // What says where it is isn't looked up, and plain http never is.
        assertEquals(Place.Local, where("https://192.168.1.5/a"))
        assertEquals(Place.Public, where("https://8.8.8.8/a"))
        assertEquals(Place.Never, where("https://169.254.1.1/a"))
        assertEquals(Place.Public, where("http://music.example.com/a"))
        assertTrue(asked.isEmpty())
    }

    // What's looked up for one client never gives it an address of the other kind, whatever the name answers now.
    @Test fun theLookupLeavesOutAddressesOfTheOtherKind() {
        val both = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(ip("169.254.1.1"), ip("192.168.1.5"), ip("93.184.216.34"))
        }
        val names = Names(both, 1000)
        assertEquals(listOf(ip("93.184.216.34")), SourceDns(setOf(Place.Public), names).lookup("example.com"))
        assertEquals(listOf(ip("192.168.1.5")), SourceDns(setOf(Place.Local), names).lookup("example.com"))
        val home = Names(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(ip("10.0.0.1"))
        }, 1000)
        val e = assertFailsWith<UnknownHostException> { SourceDns(setOf(Place.Public), home).lookup("secret.example.com") }
        assertFalse("secret" in e.toString())
        // A lookup that never ends is given up on.
        val stuck = Names(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = emptyList<InetAddress>().also { Thread.sleep(10_000) }
        }, 100)
        assertFailsWith<UnknownHostException> { stuck.lookup("example.com") }
    }

    @Test fun theHomeNetworkIsToldFromThisPhone() {
        for (home in listOf("http://192.168.1.5:8080/x", "10.0.0.2", "http://nas.local/a", "http://[fd00::1]/a")) assertTrue(onHomeNetwork(home), home)
        for (not in listOf("http://127.0.0.1:8080/", "http://localhost:9/", "http://[::1]/", "https://example.com", "nothing at all", "http://169.254.1.1/")) assertFalse(onHomeNetwork(not), not)
        for (own in listOf("http://127.0.0.1:8080/key", "http://localhost:9/", "http://a.localhost/", "http://[::1]/", "http://2130706433/")) assertTrue(onThisPhone(own), own)
        for (not in listOf("http://192.168.1.5:8080/x", "http://nas.local/a", "https://example.com/", "nothing at all")) assertFalse(onThisPhone(not), not)
    }
}
