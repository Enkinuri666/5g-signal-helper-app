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

    /**
     * Only responses from these endpoints are treated as *your* media. Other JSON
     * on grok.com (templates, explore feed) also contains videos that aren't yours.
     */
    val OWN_MEDIA_PATHS = listOf("/rest/media/post/list", "/rest/media/post/get")

    /** JS installed at document start. Posts JSON responses to Android.onJson(url, body). */
    val HOOK_JS = """
        (function(){
          if (window.__vvHooked) return; window.__vvHooked = true;
          function send(u, t){ try{ if(t && t.length < 8000000 && (t[0]=='{'||t[0]=='[')) Android.onJson(String(u), t); }catch(e){} }
          const f = window.fetch;
          window.fetch = function(input){
            var u = (input && input.url) ? input.url : input;
            return f.apply(this, arguments).then(function(r){
              try{ var ct = r.headers.get('content-type') || '';
                   if (ct.indexOf('json') >= 0) r.clone().text().then(function(t){ send(u, t); }).catch(function(){}); }catch(e){}
              return r; }); };
          const o = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(m, u){
            this.addEventListener('load', function(){ try{ if(this.responseType===''||this.responseType==='text') send(u, this.responseText); }catch(e){} });
            return o.apply(this, arguments); };
        })();
    """.trimIndent()

    /**
     * Pages through your media list directly, using your signed-in session.
     * Tries the saved/liked list first, then the unfiltered list.
     */
    val SYNC_JS = """
        (async function(){
          const filters = [{source:'MEDIA_POST_SOURCE_LIKED'}, {}];
          for (const flt of filters) {
            let cursor = null, pages = 0, n = 0;
            do {
              const body = {limit: 40, filter: flt}; if (cursor) body.cursor = cursor;
              let r, t;
              try {
                r = await fetch('/rest/media/post/list', {method:'POST', credentials:'include',
                  headers:{'content-type':'application/json'}, body: JSON.stringify(body)});
                t = await r.text();
              } catch(e) { Android.onLog('list failed: ' + e); break; }
              if (!r.ok) { Android.onLog('list ' + JSON.stringify(flt) + ' -> HTTP ' + r.status + ' ' + t.slice(0,120)); break; }
              let j = {}; try { j = JSON.parse(t); } catch(e) { Android.onLog('not JSON'); break; }
              n += (j.posts || []).length;
              cursor = j.nextCursor || j.cursor || null; pages++;
            } while (cursor && pages < 200);
            Android.onLog('list ' + JSON.stringify(flt) + ': ' + n + ' posts in ' + pages + ' page(s)');
          }
          Android.onLog('Sync finished');
        })();
    """.trimIndent()

    fun isOwnMedia(url: String) = OWN_MEDIA_PATHS.any { it in url }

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
                val url = first(node, urlKeys)?.let(::absolute)
                if (url != null && isVideo(url, node)) {
                    out += CapturedVideo(
                        id = first(node, idKeys) ?: url.substringBefore('?').hashCode().toString(),
                        url = url,
                        thumb = first(node, thumbKeys)?.let(::absolute),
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
        return (".mp4" in url || ".webm" in url || "video" in type)
    }

    /** Media paths in API responses can be relative to the asset host. */
    private fun absolute(u: String) = when {
        u.startsWith("http") -> u
        u.startsWith("//") -> "https:$u"
        u.startsWith("/") -> "https://assets.grok.com$u"
        else -> "https://assets.grok.com/$u"
    }

    private fun first(o: JSONObject, keys: List<String>) =
        keys.firstNotNullOfOrNull { k -> o.optString(k).takeIf { it.isNotBlank() && it != "null" } }

    private fun parseTime(s: String?): Long {
        if (s == null) return System.currentTimeMillis()
        s.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        return runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
    }
}
