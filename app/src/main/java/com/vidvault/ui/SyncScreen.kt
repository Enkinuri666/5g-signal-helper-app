package com.vidvault.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vidvault.grok.GrokCapture

/**
 * Sign in to grok.com with email + password, then browse to your generated
 * media. Every video the site loads is captured into the library.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SyncScreen(vm: VaultViewModel) {
    var captured by remember { mutableIntStateOf(0) }
    var web by remember { mutableStateOf<WebView?>(null) }
    Column(Modifier.fillMaxSize()) {
        Card(Modifier.fillMaxWidth().padding(8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Sign in with your Grok email and password, then open your generated media / imagine history and scroll through it. Videos are captured automatically.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Seen this session: $captured", Modifier.padding(top = 8.dp))
                Row {
                    TextButton(onClick = { web?.loadUrl("https://grok.com/sign-in") }) { Text("Sign in") }
                    TextButton(onClick = { web?.reload() }) { Text("Reload") }
                    TextButton(onClick = { web?.loadUrl("https://grok.com/imagine") }) { Text("My media") }
                    TextButton(onClick = {
                        CookieManager.getInstance().removeAllCookies(null); web?.loadUrl("https://grok.com/")
                    }) { Text("Sign out") }
                }
            }
        }
        AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
            WebView(ctx).apply {
                // Without explicit MATCH_PARENT the WebView reports a 0px viewport height,
                // and grok.com's full-height layout collapses to nothing (only the banner shows).
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = true
                settings.databaseEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                // grok.com blanks out / pushes "Open in app" for Android WebViews.
                // Present as regular mobile Chrome: drop the "; wv" and "Version/4.0" markers.
                settings.userAgentString = settings.userAgentString
                    .replace("; wv)", ")").replace(Regex("Version/\\d+\\.\\d+ "), "")
                webChromeClient = WebChromeClient()
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(object {
                    @JavascriptInterface fun onJson(s: String) {
                        val items = GrokCapture.parse(s)
                        if (items.isNotEmpty()) post { captured += items.size; vm.ingest(items) }
                    }
                }, "Android")
                webViewClient = object : WebViewClient() {
                    // Keep web pages inside the app; never hand off to the Grok app / Play Store.
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                        val scheme = r.url.scheme ?: return true
                        return scheme != "http" && scheme != "https"
                    }
                    override fun onPageStarted(v: WebView, url: String?, f: Bitmap?) { v.evaluateJavascript(GrokCapture.HOOK_JS, null) }
                    override fun onPageFinished(v: WebView, url: String?) { v.evaluateJavascript(GrokCapture.HOOK_JS, null) }
                }
                if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
                    androidx.webkit.WebViewCompat.addDocumentStartJavaScript(this, GrokCapture.HOOK_JS, setOf("https://grok.com", "https://*.grok.com"))
                loadUrl("https://grok.com/")
                web = this
            }
        })
    }
}
