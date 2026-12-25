package io.github.xnick417x.tunr

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

// Runs the lyrics service's check page out of sight and hands its token to the engine.
object LyricsCheck {
    var activity = WeakReference<Activity>(null)
    private val main = Handler(Looper.getMainLooper())
    private var refusedAt = 0L

    fun token(): String? {
        if (System.currentTimeMillis() - refusedAt < 10 * 60_000L) return null
        val answer = CompletableFuture<String?>()
        main.post { open(answer) }
        val token = runCatching { answer.get(25, TimeUnit.SECONDS) }.getOrNull()
        main.post { close() }
        if (token == null) refusedAt = System.currentTimeMillis()
        return token
    }

    private var view: WebView? = null

    private fun close() {
        view?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
        view = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open(answer: CompletableFuture<String?>) {
        val host = activity.get()
        if (host == null || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            answer.complete(null)
            return
        }
        close()
        val web = WebView(host)
        view = web
        web.alpha = 0f
        web.importantForAccessibility = WebView.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(gone: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (gone === view) close() else gone.destroy()
                answer.complete(null)
                return true
            }
        }
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun post(message: String) {
                val m = runCatching { JSONObject(message) }.getOrNull() ?: return
                when (m.optString("type")) {
                    "turnstile-token" -> answer.complete(m.optString("token").ifEmpty { null })
                    "turnstile-error", "turnstile-timeout", "turnstile-interactive" -> answer.complete(null)
                }
            }
        }, "tunr")
        WebViewCompat.addDocumentStartJavaScript(web, BRIDGE, setOf("https://lyrics.api.dacubeking.com"))
        // Under the app's own content, where it can't be seen or touched.
        (host.window.decorView as ViewGroup).addView(web, 0, ViewGroup.LayoutParams(600, 400))
        web.loadUrl("https://lyrics.api.dacubeking.com/challenge")
    }

    private const val BRIDGE = """
window.addEventListener('message', function (e) {
  if (e.data && typeof e.data.type === 'string' && e.data.type.indexOf('turnstile-') === 0) tunr.post(JSON.stringify(e.data));
});
window.tunrInteractive = function () { tunr.post(JSON.stringify({ type: 'turnstile-interactive' })); };
document.addEventListener('DOMContentLoaded', function () {
  document.querySelectorAll('.cf-turnstile').forEach(function (el) {
    if (!el.getAttribute('data-before-interactive-callback')) el.setAttribute('data-before-interactive-callback', 'tunrInteractive');
  });
});
"""
}
