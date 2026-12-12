package com.vidvault.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vidvault.grok.GrokCapture

/**
 * Sign in to grok.com with email + password, then tap "Sync all" to pull every
 * video post on your account. Browsing your own media also captures as you go.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SyncScreen(vm: VaultViewModel) {
    var captured by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableIntStateOf(0) }
    var log by remember { mutableStateOf(listOf<String>()) }
    var showLog by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    fun addLog(s: String) { log = (log + s).takeLast(80) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("vidvault", android.content.Context.MODE_PRIVATE) }
    /** true while a full sync is paging and auto-scrolling. */
    var fullSync by remember { mutableStateOf(false) }
    var signedInSeen by remember { mutableStateOf(false) }
    val savedPage = "https://grok.com/imagine/favorites"
    fun startFullSync() {
        if (fullSync) return
        fullSync = true
        addLog("Full sync: reading all lists, then auto-scrolling your saved page")
        // Lists first; the saved page opens when the list script reports "Sync finished".
        web?.evaluateJavascript(GrokCapture.SYNC_JS, null)
    }
    // First login: when grok.com starts answering signed-in requests and this has never run, do it once.
    LaunchedEffect(signedInSeen) {
        if (signedInSeen && !prefs.getBoolean("initialSyncDone", false)) startFullSync()
    }

    Column(Modifier.fillMaxSize()) {
        Card(Modifier.fillMaxWidth().padding(8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(if (fullSync) "Full sync running: keep this tab open until it says complete."
                    else "Sign in with your Grok email and password. The first full sync starts by itself.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Your videos added: $captured · others skipped: $skipped" + (log.lastOrNull()?.let { "\n$it" } ?: ""),
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                val auto by vm.autoDownload.collectAsState()
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Switch(auto, vm::setAutoDownload)
                    Text("  Auto-download new videos (HD, with audio)", style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Button(onClick = { startFullSync() }, enabled = !fullSync) { Text(if (fullSync) "Syncing…" else "Full sync") }
                    TextButton(onClick = { addLog("Quick sync…"); web?.evaluateJavascript(GrokCapture.SYNC_JS, null) }) { Text("Quick sync") }
                    TextButton(onClick = { web?.loadUrl("https://grok.com/sign-in") }) { Text("Sign in") }
                    TextButton(onClick = { web?.loadUrl("https://grok.com/imagine/favorites") }) { Text("My media") }
                    TextButton(onClick = { web?.reload() }) { Text("Reload") }
                    TextButton(onClick = { showLog = true }) { Text("Log") }
                    TextButton(onClick = {
                        CookieManager.getInstance().removeAllCookies(null); web?.loadUrl("https://grok.com/")
                    }) { Text("Sign out") }
                }
            }
        }
        AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
            WebView(ctx).apply {
                // Without explicit MATCH_PARENT the WebView reports a 0px viewport height.
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.mediaPlaybackRequiresUserGesture = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.userAgentString = settings.userAgentString
                    .replace("; wv)", ")").replace(Regex("Version/\\d+\\.\\d+ "), "")
                webChromeClient = WebChromeClient()
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(object {
                    @JavascriptInterface fun onJson(url: String, body: String) {
                        if (!GrokCapture.isRelevant(url)) return

                        val c = GrokCapture.parse(url, body)
                        val path = url.substringAfter("grok.com").substringBefore("&pageToken").take(70)
                        post {
                            if (GrokCapture.isAssets(url)) addLog("${c.videos.size} video(s), ${c.images.size} image(s) ← $path")
                            // Real data back means you're signed in.
                            if (c.videos.isNotEmpty() || c.images.isNotEmpty() || c.posts.isNotEmpty()) signedInSeen = true
                            vm.ingest(c) { r ->
                                post {
                                    captured += r.added.size; skipped += r.skipped
                                    if (r.added.isNotEmpty()) addLog("added ${r.added.size} of your video(s)")
                                    r.note?.let { addLog(it) }
                                }
                            }
                        }
                    }
                    @JavascriptInterface fun onLog(s: String) { post {
                        addLog(s)
                        if (fullSync && s == "Sync finished") web?.loadUrl(savedPage)
                    } }
                    @JavascriptInterface fun onScrollDone(rounds: Int) { post {
                        if (fullSync) {
                            fullSync = false
                            prefs.edit().putBoolean("initialSyncDone", true).apply()
                            addLog("Full sync complete ($rounds scroll rounds). Downloads continue in the background.")
                        }
                    } }
                }, "Android")
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                        val scheme = r.url.scheme ?: return true
                        return scheme != "http" && scheme != "https"
                    }
                    override fun onPageStarted(v: WebView, url: String?, f: Bitmap?) { v.evaluateJavascript(GrokCapture.HOOK_JS, null) }
                    override fun onPageFinished(v: WebView, url: String?) {
                        v.evaluateJavascript(GrokCapture.HOOK_JS, null)
                        if (fullSync && url?.startsWith(savedPage) == true)
                            v.postDelayed({ v.evaluateJavascript(GrokCapture.AUTOSCROLL_JS, null) }, 3000)
                    }
                }
                if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
                    androidx.webkit.WebViewCompat.addDocumentStartJavaScript(this, GrokCapture.HOOK_JS, setOf("https://grok.com", "https://*.grok.com"))
                loadUrl("https://grok.com/imagine")
                web = this
            }
        })
    }

    if (showLog) AlertDialog(onDismissRequest = { showLog = false },
        confirmButton = { TextButton({ showLog = false }) { Text("Close") } },
        title = { Text("Sync log") },
        text = { Text(log.joinToString("\n").ifBlank { "Nothing yet" }, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) })
}
