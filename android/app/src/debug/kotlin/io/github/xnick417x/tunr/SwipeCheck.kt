package io.github.xnick417x.tunr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Swipes back as a finger would, for tests on a phone with buttons; "let go" gives up halfway.
class SwipeCheck : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val back = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull {
            it.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)?.context as? ComponentActivity
        }?.onBackPressedDispatcher ?: return
        val hold = goAsync()
        MainScope().launch {
            fun at(part: Float) = BackEventCompat(part * 900, 1000f, part, BackEventCompat.EDGE_LEFT)
            back.dispatchOnBackStarted(at(0f))
            for (i in 1..30) {
                delay(20)
                back.dispatchOnBackProgressed(at(i / 45f))
            }
            if (intent.getBooleanExtra("stay", false)) back.dispatchOnBackCancelled() else back.onBackPressed()
            hold.finish()
        }
    }
}
