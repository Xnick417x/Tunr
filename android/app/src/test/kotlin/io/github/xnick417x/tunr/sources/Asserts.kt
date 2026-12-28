package io.github.xnick417x.tunr.sources

import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import org.junit.Assert

// Aeri's tests have the message last.
fun <V> assertEquals(want: V, got: V, message: String? = null) = Assert.assertEquals(message, want, got)
fun <V> assertNotEquals(not: V, got: V, message: String? = null) = Assert.assertNotEquals(message, not, got)
fun assertTrue(on: Boolean, message: String? = null) = Assert.assertTrue(message, on)
fun assertFalse(on: Boolean, message: String? = null) = Assert.assertFalse(message, on)
fun assertNull(v: Any?, message: String? = null) = Assert.assertNull(message, v)
fun <V : Any> assertNotNull(v: V?, message: String? = null): V = v ?: throw AssertionError(message ?: "it is null")
inline fun <reified E : Throwable> assertFailsWith(message: String? = null, run: () -> Unit): E {
    try {
        run()
    } catch (e: Throwable) {
        if (e is E) return e
        throw e
    }
    throw AssertionError(message ?: "nothing was thrown")
}

fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)).build()
fun assertContentEquals(want: IntArray?, got: IntArray?) = Assert.assertArrayEquals(want, got)

inline fun <reified T> assertIs(v: Any?): T {
    org.junit.Assert.assertTrue("$v", v is T)
    return v as T
}
