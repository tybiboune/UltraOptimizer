package dev.zremote.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Guide des menus du Z6 III (firmware 2.00), embarqué dans l'appli : il s'ouvre sans Internet, même quand le téléphone
 * est relié au Wi-Fi du boîtier. Page HTML autonome (assets/guide-menus/index.html, copie de la page publiée en ligne).
 * Les liens externes (pages du manuel Nikon) partent dans le navigateur du téléphone.
 */
class GuideActivity : Activity() {
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            setBackgroundColor(Color.rgb(0x16, 0x17, 0x1A))
            settings.javaScriptEnabled = true      // navigation dans les menus, recherche
            settings.domStorageEnabled = true      // langue et valeurs choisies mémorisées
            settings.allowFileAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url
                    if (url.scheme == "http" || url.scheme == "https") {
                        try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: ActivityNotFoundException) {}
                        return true
                    }
                    return false
                }
            }
        }
        setContentView(web)
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) web.loadUrl(LOCAL_URL)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    companion object {
        /** Page embarquée ; ouverte par [MainActivity] quand l'appli demande cette adresse. */
        const val LOCAL_URL = "file:///android_asset/guide-menus/index.html"
        /** Même page en ligne (GitHub Pages), à partager ou ouvrir sur un ordinateur. */
        const val ONLINE_URL = "https://tybiboune.github.io/UltraOptimizer/guide-z6/"
    }
}
