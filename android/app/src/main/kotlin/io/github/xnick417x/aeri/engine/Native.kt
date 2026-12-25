package io.github.xnick417x.aeri.engine

// The Rust engine. Both calls block, so only Engine uses them, off the main thread.
object Native {
    init {
        System.loadLibrary("aeri_android")
    }

    @JvmStatic
    external fun start(host: Host, args: String): String

    @JvmStatic
    external fun call(method: String, args: String): String
}

// What the engine asks of the app.
interface Host {
    fun turnstile(): String?
}
