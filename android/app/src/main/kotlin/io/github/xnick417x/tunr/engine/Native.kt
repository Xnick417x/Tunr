package io.github.xnick417x.tunr.engine

// The Rust engine. Both calls block, so only Engine uses them, off the main thread.
object Native {
    init {
        System.loadLibrary("tunr_android")
    }

    @JvmStatic
    external fun start(host: Host, args: String): String

    @JvmStatic
    external fun call(method: String, args: String): String
}

// What the engine asks of the app.
interface Host {
    fun turnstile(): String?

    // Encrypts and decrypts the sign-in; no answer means the keystore failed.
    fun seal(secret: ByteArray): ByteArray?

    fun unseal(sealed: ByteArray): ByteArray?
}
