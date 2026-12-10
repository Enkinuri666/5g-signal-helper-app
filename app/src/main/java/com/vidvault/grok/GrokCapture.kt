package com.vidvault.grok

import org.json.JSONArray
import org.json.JSONObject

data class CapturedVideo(
    val id: String, val url: String, val thumb: String?, val prompt: String, val createdAt: Long,
)

/**
 * grok.com has no public API for a user's generations, so we observe the JSON
 * the site itself loads (fetch/XHR hook injected into the WebView) and pick out
 * any object that carries a video URL. This is deliberately schema-agnostic:
 * when xAI changes field names, adjust the key lists below.
 */
object GrokCapture {
    private val urlKeys = listOf("mediaUrl", "videoUrl", "url", "hdMediaUrl", "src")
    private val promptKeys = listOf("prompt", "originalPrompt", "caption", "text", "title")
    private val thumbKeys = listOf("thumbnailImageUrl", "thumbnailUrl", "thumbnail", "posterUrl", "previewUrl")
    private val idKeys = listOf("id", "postId", "mediaId", "videoId")
    private val timeKeys = listOf("createTime", "createdAt", "created_at", "timestamp")

    /** JS installed at document start. Posts every JSON response body to Android.onJson. */
    val HOOK_JS = """
        (function(){
          if (window.__vvHooked) return; window.__vvHooked = true;
          function send(t){ try{ if(t && t.length < 5000000 && (t[0]=='{'||t[0]=='[')) Android.onJson(t); }catch(e){} }
          const f = window.fetch;
          window.fetch = function(){ return f.apply(this, arguments).then(function(r){
            try{ var ct = r.headers.get('content-type') || '';
                 if (ct.indexOf('json') >= 0) r.clone().text().then(send).catch(function(){}); }catch(e){}
            return r; }); };
          const o = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(){
            this.addEventListener('load', function(){ try{ if(this.responseType===''||this.responseType==='text') send(this.responseText); }catch(e){} });
            return o.apply(this, arguments); };
          // Also scan <video> tags already on the page (fallback).
          setInterval(function(){
            var vs = Array.from(document.querySelectorAll('video')).map(function(v){
              return {url: v.currentSrc || v.src, thumbnail: v.poster,
                      prompt: (v.closest('[aria-label]')||{}).ariaLabel || ''}; })
              .filter(function(x){ return x.url && x.url.indexOf('blob:')!==0; });
            if (vs.length) Android.onJson(JSON.stringify({domVideos: vs}));
          }, 4000);
        })();
    """.trimIndent()

    fun parse(json: String): List<CapturedVideo> {
        val out = mutableListOf<CapturedVideo>()
        runCatching {
            val root: Any = if (json.trimStart().startsWith("[")) JSONArray(json) else JSONObject(json)
            walk(root, null, out, 0)
        }
        return out.distinctBy { it.id }
    }

    private fun walk(node: Any?, parentPrompt: String?, out: MutableList<CapturedVideo>, depth: Int) {
        if (depth > 12) return
        when (node) {
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), parentPrompt, out, depth + 1)
            is JSONObject -> {
                val prompt = first(node, promptKeys) ?: parentPrompt
                val url = first(node, urlKeys)
                if (url != null && isVideo(url, node)) {
                    out += CapturedVideo(
                        id = first(node, idKeys) ?: url.substringBefore('?').hashCode().toString(),
                        url = url,
                        thumb = first(node, thumbKeys),
                        prompt = prompt.orEmpty(),
                        createdAt = parseTime(first(node, timeKeys)),
                    )
                }
                node.keys().forEach { k -> walk(node.opt(k), prompt, out, depth + 1) }
            }
        }
    }

    private fun isVideo(url: String, o: JSONObject): Boolean {
        val type = (o.optString("mediaType") + o.optString("type") + o.optString("mimeType")).lowercase()
        return url.startsWith("http") && (".mp4" in url || ".webm" in url || "video" in type)
    }

    private fun first(o: JSONObject, keys: List<String>) =
        keys.firstNotNullOfOrNull { k -> o.optString(k).takeIf { it.isNotBlank() && it != "null" } }

    private fun parseTime(s: String?): Long {
        if (s == null) return System.currentTimeMillis()
        s.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        return runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
    }
}
