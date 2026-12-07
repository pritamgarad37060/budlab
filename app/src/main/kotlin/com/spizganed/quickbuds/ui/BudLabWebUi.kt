package com.spizganed.quickbuds.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** Bundled, offline presentation only. No remote page or arbitrary file can access the native bridge. */
@SuppressLint("SetJavaScriptEnabled")
internal class BudLabWebUi(
    private val activity: Activity,
    private val onAction: (String, String) -> Unit,
    private val onReady: () -> Unit
) {
    private var ready = false
    private var released = false
    private var initialTab = 0
    private var lastJson: String? = null
    val view = WebView(activity).apply {
        setBackgroundColor(Color.rgb(242, 242, 247))
        overScrollMode = View.OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled = false
        isVerticalScrollBarEnabled = false
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.domStorageEnabled = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val path = request.url.toString()
                if (path in ALLOWED_ASSETS) return null
                return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
        }
        addJavascriptInterface(Bridge(), "BudBridge")
    }

    private inner class Bridge {
        @JavascriptInterface fun ready() {
            activity.runOnUiThread {
                if (released || ready) return@runOnUiThread
                ready = true
                onReady()
                val tab = listOf("home", "devices", "sound", "settings")[initialTab.coerceIn(0, 3)]
                view.evaluateJavascript("window.BudLab.selectTab(" + JSONObject.quote(tab) + ")", null)
            }
        }
        @JavascriptInterface fun action(action: String, value: String) {
            if (action.length > 40 || value.length > 100 || action !in ACTIONS) return
            activity.runOnUiThread {
                if (released || !ready || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (action != "tab" && action != "exitBack") {
                    Haptics.commit(view)
                    if (activity.getSharedPreferences(ThemeRes.PREFS_NAME, android.content.Context.MODE_PRIVATE).getBoolean("budSounds", false)) view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                }
                runCatching { onAction(action, value) }.onFailure {
                    view.evaluateJavascript("window.BudLab.toast('Action unavailable. Try again.')", null)
                }
            }
        }
    }

    fun load(tab: Int) {
        initialTab = tab
        view.loadUrl(BASE + "index.html")
    }
    fun update(data: JSONObject, dark: Boolean) {
        if (released) return
        val bg = if (dark) Color.BLACK else Color.rgb(242, 242, 247)
        view.setBackgroundColor(bg)
        (view.parent as? View)?.setBackgroundColor(bg)
        WindowInsetsControllerCompat(activity.window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        if (!ready) return
        val json = data.toString()
        if (lastJson == json) return
        lastJson = json
        view.evaluateJavascript("window.BudLab.update(JSON.parse(" + JSONObject.quote(json) + "))", null)
    }
    fun back() { if (ready && !released) view.evaluateJavascript("window.BudLab.back()", null) else activity.moveTaskToBack(true) }
    fun pause() { if (!released) view.onPause() }
    fun resume() { if (!released) view.onResume() }
    fun release() {
        if (released) return
        released = true
        view.removeJavascriptInterface("BudBridge")
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.destroy()
    }
    companion object {
        private const val BASE = "file:///android_asset/budlab/"
        private val ALLOWED_ASSETS = setOf(BASE + "index.html", BASE + "app.js", BASE + "icons.js")
        private val ACTIONS = setOf("tab", "scan", "pair", "select", "permission", "systemBluetooth", "appPermissions", "connect", "disconnect", "mode", "level", "toggle", "theme", "resetAppearance", "volume", "find", "equalizer", "codec", "spatialType", "dual", "earbuds", "nativeSettings", "notifications", "widgets", "language", "knownIssues", "about", "setup", "exitBack", "overlayPermission", "locationPermission", "directions", "rename", "popupStyle", "eqPreset", "gesture", "findTone", "rememberLocation", "resetAll")
    }
}


