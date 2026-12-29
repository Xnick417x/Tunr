package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.ui.signInPage
import org.junit.Assert.assertEquals
import org.junit.Test

class SignInTest {
    @Test
    fun aPickedAddressIsFilledInAndStaysOneValue() {
        val page = signInPage(null)
        assertEquals("$page&Email=some.one%2Btag%40example.com", signInPage("some.one+tag@example.com"))
        assertEquals("$page&Email=a%26continue%3Dhttps%3A%2F%2Fevil.example%23", signInPage("a&continue=https://evil.example#"))
        assertEquals(page, signInPage(" "))
    }
}
