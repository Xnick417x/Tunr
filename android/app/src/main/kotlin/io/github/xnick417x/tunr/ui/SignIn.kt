package io.github.xnick417x.tunr.ui

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.engine.EngineError
import java.net.URLEncoder
import kotlinx.coroutines.launch

private const val START = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"

// The account picked from those on the phone, for the next sign-in page.
object SignInAs {
    var email: String? = null
}

// The sign-in page, with the picked address filled in.
internal fun signInPage(email: String?) = if (email.isNullOrBlank()) START else "$START&Email=${URLEncoder.encode(email, "UTF-8")}"

// Opens Android's own list of the phone's Google accounts. Null on a phone without Google. Only the picked address is told.
@Composable
fun phoneAccount(onPick: (String?) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val list = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val email = r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (r.resultCode == Activity.RESULT_OK && email != null) onPick(email)
    }
    if (!remember { AccountManager.get(context).authenticatorTypes.any { it.type == "com.google" } }) return null
    return {
        try {
            list.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null))
        } catch (e: ActivityNotFoundException) {
            onPick(null)
        }
    }
}

// Google's own page; only the session it ends with is kept, on this phone.
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SignInScreen() {
    var working by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var broken by remember { mutableStateOf(false) }
    val done = stringResource(R.string.signed_in)
    fun look(url: String?) {
        if (working || url?.startsWith("https://music.youtube.com") != true) return
        val cookie = CookieManager.getInstance().getCookie("https://music.youtube.com") ?: return
        if ("SAPISID=" !in cookie) return
        working = true
        ui.launch {
            try {
                Session.signIn(cookie)
                Toasts.show(done)
                if (Nav.page == Page.SignIn) Nav.back()
            } catch (e: EngineError) {
                Toasts.show(e)
                working = false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { web?.destroy() } }
    androidx.activity.compose.BackHandler(!working && web?.canGoBack() == true) { web?.goBack() }
    // The keyboard covers the bars, so only the taller of the two takes room.
    val room = LocalRoom.current
    val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().padding(top = room.calculateTopPadding(), bottom = maxOf(room.calculateBottomPadding(), keyboard))) {
        val pick = phoneAccount { web?.loadUrl(signInPage(it)) }
        TopLine(stringResource(R.string.login_youtube)) { if (pick != null && !working && !broken) IconButton(Glyph.CircleUser, stringResource(R.string.phone_account)) { pick() } }
        Box(Modifier.weight(1f)) {
            if (broken) Note(stringResource(R.string.nav_load_failed), action = stringResource(R.string.ui_try_again)) { broken = false }
            else AndroidView({ context ->
                WebView(context).apply {
                    web = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    // Google turns away pages that say they're inside an app.
                    settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex(" Version/\\S+"), "")
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) = look(url)

                        // Unanswered, Android closes the whole app along with the page.
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            web = null
                            broken = true
                            view.destroy()
                            return true
                        }
                    }
                    loadUrl(signInPage(SignInAs.email.also { SignInAs.email = null }))
                }
            }, Modifier.fillMaxSize())
            if (working) Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
        }
    }
}
