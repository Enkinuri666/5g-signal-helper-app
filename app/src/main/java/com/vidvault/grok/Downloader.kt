package com.vidvault.grok

import android.content.Context
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** Downloads into app storage, organised as <files>/library/<folder>/<id>.mp4. Sends the WebView session cookies. */
object Downloader {
    private val http = OkHttpClient()

    suspend fun download(ctx: Context, url: String, id: String, folder: String): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.getExternalFilesDir(null), "library/${folder.replace(Regex("[^A-Za-z0-9_\\-:/]"), "_")}").apply { mkdirs() }
        val out = File(dir, "$id.mp4")
        if (out.exists() && out.length() > 0) return@withContext out
        val req = Request.Builder().url(url)
            .header("Cookie", CookieManager.getInstance().getCookie(url).orEmpty())
            .header("Referer", "https://grok.com/")
            .build()
        http.newCall(req).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            val tmp = File(dir, "$id.part")
            r.body!!.byteStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.renameTo(out)
        }
        out
    }
}
