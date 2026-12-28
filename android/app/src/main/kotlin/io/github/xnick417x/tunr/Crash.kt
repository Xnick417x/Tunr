package io.github.xnick417x.tunr

import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.File

// Keeps the last crash on the phone. It only leaves it if the user sends it.
object Crash {
    private lateinit var file: File
    private const val ISSUES = "https://github.com/Xnick417x/Tunr/issues/new"
    private val address = Regex("""\b\w+://\S+""")
    private val mail = Regex("""\S+@\S+\.\w+""")

    fun init(context: Context) {
        file = context.filesDir.resolve("crash.txt")
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { file.writeText(describe(e)) }
            before?.uncaughtException(thread, e)
        }
    }

    // Whether the app is starting for the first time since it crashed.
    fun fresh(): Boolean {
        val told = file.resolveSibling("crash.told")
        if (!file.exists() || told.lastModified() >= file.lastModified()) return false
        runCatching { told.writeText("") }
        return true
    }

    fun read(): String? = runCatching { file.readText() }.getOrNull()

    fun delete() {
        file.delete()
    }

    fun about() = "Tunr ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"

    // Addresses can hold keys to a stream or an account.
    fun clean(text: String) = text.replace(address, "[address]").replace(mail, "[email]")

    private fun describe(e: Throwable) = about() + "\n\n" + clean(e.stackTraceToString()).lines().take(120).joinToString("\n")

    fun issue(crash: String?): Uri {
        val body = if (crash == null) "\n\n---\n${about()}" else "What were you doing when it closed?\n\n\n```\n${crash.take(5000)}\n```"
        return Uri.parse(ISSUES).buildUpon().appendQueryParameter("title", if (crash == null) "" else "Crash: ").appendQueryParameter("body", body).build()
    }
}
