package com.vidvault

import android.app.Application
import android.webkit.CookieManager
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.vidvault.data.Repo
import okhttp3.OkHttpClient

class VidVaultApp : Application(), ImageLoaderFactory {
    lateinit var repo: Repo
    override fun onCreate() { super.onCreate(); repo = Repo(this) }

    /** Thumbnails on grok.com's asset hosts need the signed-in session cookies. */
    override fun newImageLoader() = ImageLoader.Builder(this)
        .okHttpClient {
            OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                val cookie = runCatching { CookieManager.getInstance().getCookie(req.url.toString()) }.getOrNull()
                chain.proceed(req.newBuilder().apply {
                    if (!cookie.isNullOrBlank()) header("Cookie", cookie)
                    header("Referer", "https://grok.com/")
                }.build())
            }.build()
        }
        .components { add(VideoFrameDecoder.Factory()) }
        .build()
}
