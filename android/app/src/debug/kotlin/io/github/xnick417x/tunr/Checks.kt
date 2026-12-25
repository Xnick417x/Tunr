package io.github.xnick417x.tunr

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.WebView
import android.widget.LinearLayout
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.ui.Nav
import io.github.xnick417x.tunr.ui.Page
import io.github.xnick417x.tunr.ui.ui
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// For tests, which need the DUMP permission to open it: things a phone rarely shows by itself.
class Checks : Activity() {
    private var host: AppWidgetHost? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        when (intent.getStringExtra("what")) {
            "widget" -> widgets()
            "update" -> {
                Prefs.toldUpdate = ""
                Prefs.newest = intent.getStringExtra("version").orEmpty()
                Prefs.updatesAt = System.currentTimeMillis()
                finish()
            }
            "pin" -> {
                val kind = if (intent.getStringExtra("version") == "2") SquareWidget::class else PlayerWidget::class
                AppWidgetManager.getInstance(this).requestPinAppWidget(ComponentName(this, kind.java), null, null)
            }
            "page" -> page()
            else -> finish()
        }
    }

    // Tunr's widget in both layouts, as a home screen would show it.
    private fun widgets() {
        val manager = AppWidgetManager.getInstance(this)
        val host = AppWidgetHost(this, 7).also { host = it }
        val dp = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(70, 90, 120))
            setPadding((16 * dp).toInt(), (80 * dp).toInt(), 0, 0)
        }
        for ((w, h, kind) in listOf(Triple(330, 150, PlayerWidget::class), Triple(330, 64, PlayerWidget::class), Triple(180, 64, PlayerWidget::class), Triple(160, 170, SquareWidget::class))) {
            val id = host.allocateAppWidgetId()
            if (!manager.bindAppWidgetIdIfAllowed(id, ComponentName(this, kind.java))) Log.w("TunrCheck", "not allowed to show widgets")
            val view = host.createView(applicationContext, id, manager.getAppWidgetInfo(id) ?: continue)
            view.setPadding(0, 0, 0, 0)
            view.updateAppWidgetSize(Bundle(), listOf(SizeF(w.toFloat(), h.toFloat())))
            box.addView(view, LinearLayout.LayoutParams((w * dp).toInt(), (h * dp).toInt()).apply { bottomMargin = (24 * dp).toInt() })
        }
        setContentView(box)
        host.startListening()
    }

    // The sign-in page, whose browser is then made to crash.
    private fun page() {
        Nav.player = false
        Nav.open(Page.SignIn)
        ui.launch {
            repeat(50) {
                delay(100)
                WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull(::web)?.let { return@launch it.loadUrl("chrome://crash") }
            }
            Log.w("TunrCheck", "no page came")
        }
        finish()
    }

    private fun web(v: View): WebView? = v as? WebView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { web(g.getChildAt(it)) } }

    private var asked = false

    // The launcher's question about a widget is over.
    override fun onResume() {
        super.onResume()
        if (asked) finish()
        asked = intent.getStringExtra("what") == "pin"
    }

    override fun onDestroy() {
        host?.deleteHost()
        super.onDestroy()
    }
}
