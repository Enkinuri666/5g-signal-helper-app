package com.vidvault.grok

import org.json.JSONArray
import org.json.JSONObject

/** One of your own generated videos, from grok.com's asset list. */
data class CapturedVideo(
    val id: String,
    val url: String,
    val thumb: String?,
    val prompt: String,
    val createdAt: Long,
    val enhancedPrompt: String? = null,
    val refImageUrl: String? = null,
    val refAssetId: String? = null,
    val raw: String? = null,
)

/** Prompt / reference image details found in a media post, used only to enrich videos you already own. */
/** A video found in a media post. Only kept if its owner is you (see Repo.ingest). */
data class PostInfo(
    val ids: Set<String>,
    val mediaUrl: String?,
    val prompt: String?,
    val enhancedPrompt: String?,
    val refImageUrl: String?,
    val id: String? = null,
    val thumb: String? = null,
    val createdAt: Long = 0,
    /** userId fields and the users/<id>/ path segment of the media URL. */
    val owners: Set<String> = emptySet(),
    val raw: String? = null,
)

data class Captured(
    val videos: List<CapturedVideo> = emptyList(),
    /** Your own image assets: asset id -> URL. Used to resolve reference images. */
    val images: Map<String, String> = emptyMap(),
    val posts: List<PostInfo> = emptyList(),
    /** Account ids seen on your own (uploaded) assets — identifies you. */
    val myIds: Set<String> = emptySet(),
)

/**
 * grok.com has no public API for a user's generations. Sources, as observed:
 *  - /rest/assets?mimeTypes=video/mp4  — your own generated files (the History page). Source of truth.
 *  - /rest/assets?mimeTypes=image/...  — your own images (references for image-to-video).
 *  - /rest/media/post/list             — posts; with no filter this is the PUBLIC showcase, so posts
 *                                        are only used to add prompts/reference images to videos
 *                                        that already came from your assets, never to add new ones.
 * Field names are guessed defensively; the raw JSON of each video is kept so it can be inspected.
 */
object GrokCapture {
    private val promptKeys = listOf("prompt", "originalPrompt", "userPrompt", "inputPrompt", "caption", "summary", "description", "title", "name")
    private val enhancedKeys = listOf("upsampledPrompt", "enhancedPrompt", "revisedPrompt", "rewrittenPrompt", "expandedPrompt", "modelPrompt", "finalPrompt", "refinedPrompt")
    private val urlKeys = listOf("mediaUrl", "videoUrl", "hdMediaUrl", "url", "key", "src", "path")
    private val thumbKeys = listOf("thumbnailImageUrl", "thumbnailUrl", "previewImageUrl", "previewImageKey", "previewUrl", "posterUrl", "thumbnail")
    private val idKeys = listOf("assetId", "id", "postId", "mediaId", "videoId")
    private val refIdKeys = listOf("parentAssetId", "sourceAssetId", "inputAssetId", "inputImageAssetId", "imageAssetId", "referenceAssetId", "rootAssetId", "originalAssetId", "originalPostId", "parentPostId")
    private val timeKeys = listOf("createTime", "createdAt", "created_at", "timestamp", "lastUseTime")

    fun isAssets(url: String) = "/rest/assets" in url
    fun isPosts(url: String) = "/rest/media/post" in url
    fun isRelevant(url: String) = isAssets(url) || isPosts(url)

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
     * Pages through your own assets (images first so references resolve, then videos),
     * then your saved posts for prompt details. Results flow through the fetch hook.
     */
    val SYNC_JS = """
        (async function(){
          async function pageAssets(mime){
            let token = null, pages = 0, n = 0;
            do {
              let u = '/rest/assets?pageSize=50&mimeTypes=' + encodeURIComponent(mime);
              if (token) u += '&pageToken=' + encodeURIComponent(token);
              let r, t;
              try { r = await fetch(u, {credentials:'include'}); t = await r.text(); }
              catch(e) { Android.onLog(mime + ' failed: ' + e); return; }
              if (!r.ok) { Android.onLog(mime + ' -> HTTP ' + r.status + ' ' + t.slice(0,100)); return; }
              let j = {}; try { j = JSON.parse(t); } catch(e) { return; }
              n += (j.assets || []).length;
              token = j.nextPageToken || j.pageToken || null; pages++;
            } while (token && pages < 400);
            Android.onLog(mime + ': ' + n + ' asset(s) in ' + pages + ' page(s)');
          }
          for (const m of ['image/jpeg','image/png','image/webp']) await pageAssets(m);
          await pageAssets('video/mp4');
          // Your generations live in the post lists; non-owned posts are filtered out in the app.
          // Known list plus other source names Grok may use for your own generations; unknown ones just fail.
          const sources = ['MEDIA_POST_SOURCE_LIKED','MEDIA_POST_SOURCE_OWNED','MEDIA_POST_SOURCE_SELF','MEDIA_POST_SOURCE_USER',
                           'MEDIA_POST_SOURCE_CREATED','MEDIA_POST_SOURCE_GENERATED','MEDIA_POST_SOURCE_MY_POSTS','MEDIA_POST_SOURCE_HISTORY'];
          for (const flt of sources.map(function(x){ return {source:x}; }).concat([{}])) {
            let cursor = null, pages = 0, n = 0;
            do {
              const body = {limit: 40, filter: flt}; if (cursor) body.cursor = cursor;
              let r; try { r = await fetch('/rest/media/post/list', {method:'POST', credentials:'include',
                  headers:{'content-type':'application/json'}, body: JSON.stringify(body)}); } catch(e) { break; }
              if (!r.ok) { Android.onLog('posts -> HTTP ' + r.status); break; }
              let j = {}; try { j = await r.json(); } catch(e) { break; }
              n += (j.posts || []).length;
              cursor = j.nextCursor || j.cursor || null; pages++;
            } while (cursor && pages < 200);
            Android.onLog('posts ' + JSON.stringify(flt) + ': ' + n + ' in ' + pages + ' page(s)');
          }
          Android.onLog('Sync finished');
        })();
    """.trimIndent()

    /**
     * Scrolls the page's main list to the bottom over and over, so the site loads (and the hook
     * captures) your whole catalogue. Stops after the content stops growing; reports via onScrollDone.
     */
    val AUTOSCROLL_JS = """
        (function(){
          if (window.__vvScrolling) return; window.__vvScrolling = true;
          function scroller(){
            var best = document.scrollingElement, bh = best ? best.scrollHeight : 0;
            document.querySelectorAll('*').forEach(function(el){
              var oy = getComputedStyle(el).overflowY;
              if ((oy == 'auto' || oy == 'scroll') && el.scrollHeight > el.clientHeight + 50 && el.scrollHeight > bh) { best = el; bh = el.scrollHeight; }
            });
            return best;
          }
          var still = 0, last = -1, rounds = 0;
          var t = setInterval(function(){
            var el = scroller(); if (!el) return;
            el.scrollTop = el.scrollHeight; window.scrollTo(0, document.body.scrollHeight);
            rounds++;
            if (el.scrollHeight == last) still++; else { still = 0; last = el.scrollHeight; }
            if (rounds % 10 == 0) Android.onLog('auto-scrolling… round ' + rounds);
            if (still >= 8 || rounds > 2000) { clearInterval(t); window.__vvScrolling = false; Android.onScrollDone(rounds); }
          }, 1200);
        })();
    """.trimIndent()

    fun parse(url: String, json: String): Captured {
        val root = runCatching { if (json.trimStart().startsWith("[")) JSONArray(json) else JSONObject(json) }.getOrNull()
            ?: return Captured()
        return if (isAssets(url)) parseAssets(root) else if (isPosts(url)) Captured(posts = parsePosts(root)) else Captured()
    }

    // ---- assets -------------------------------------------------------------------------

    private fun parseAssets(root: Any): Captured {
        val videos = mutableListOf<CapturedVideo>()
        val images = mutableMapOf<String, String>()
        val myIds = mutableSetOf<String>()
        objects(root).forEach { o ->
            owners(o, first(o, urlKeys)).let(myIds::addAll)
            val mime = (o.optString("mimeType") + o.optString("contentType")).lowercase()
            if (o.optBoolean("isDeleted", false)) return@forEach
            val id = first(o, idKeys) ?: return@forEach
            val url = first(o, urlKeys)?.let(::absolute) ?: return@forEach
            when {
                mime.startsWith("image/") -> images[id] = url
                mime.startsWith("video/") || url.contains(".mp4") -> videos += CapturedVideo(
                    id = id,
                    url = url,
                    thumb = first(o, thumbKeys)?.let(::absolute),
                    prompt = deepFirst(o, promptKeys) { !looksLikeFile(it) }.orEmpty(),
                    createdAt = parseTime(first(o, timeKeys)),
                    enhancedPrompt = deepFirst(o, enhancedKeys),
                    refImageUrl = deepImageRef(o, setOfNotNull(first(o, thumbKeys))),
                    refAssetId = deepFirst(o, refIdKeys)?.takeIf { it != id },
                    raw = o.toString(2).take(20_000),
                )
            }
        }
        return Captured(videos = videos, images = images, myIds = myIds)
    }

    // ---- posts (enrichment only) ----------------------------------------------------------

    private fun parsePosts(root: Any): List<PostInfo> {
        val out = mutableListOf<PostInfo>()
        fun visit(o: JSONObject, parentImage: String?, parentPrompt: String?, parentOwners: Set<String>) {
            // Best quality first: HD file if Grok offers one.
            val media = first(o, listOf("hdMediaUrl", "mediaUrl", "videoUrl", "url"))?.let(::absolute)
            val type = (o.optString("mediaType") + o.optString("mimeType")).lowercase()
            val isVideo = "video" in type || media?.contains(".mp4") == true
            val prompt = first(o, listOf("originalPrompt", "prompt")) ?: parentPrompt
            val myOwners = owners(o, media).ifEmpty { parentOwners }
            if (isVideo && media != null) {
                val id = first(o, listOf("id", "postId", "assetId")) ?: assetIdIn(media) ?: media.hashCode().toString()
                val ids = setOfNotNull(id, first(o, listOf("assetId")), assetIdIn(media))
                out += PostInfo(ids, media, prompt, deepFirst(o, enhancedKeys),
                    deepImageRef(o, emptySet()) ?: parentImage,
                    id = id,
                    thumb = first(o, thumbKeys)?.let(::absolute) ?: parentImage,
                    createdAt = parseTime(first(o, timeKeys)),
                    owners = myOwners,
                    raw = o.toString(2).take(20_000))
            }
            val myImage = if (!isVideo) media else parentImage
            for (k in listOf("childPosts", "children", "videos", "posts")) {
                val arr = o.optJSONArray(k) ?: continue
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { visit(it, myImage, prompt, myOwners) }
            }
        }
        val arr = (root as? JSONObject)?.optJSONArray("posts") ?: (root as? JSONArray) ?: JSONArray()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { visit(it, null, null, emptySet()) }
        (root as? JSONObject)?.optJSONObject("post")?.let { visit(it, null, null, emptySet()) }
        return out
    }

    private val uidInPath = Regex("users/([0-9a-fA-F-]{16,})/")

    /** Who an item belongs to: explicit user-id fields plus the users/<id>/ segment of its URL. */
    private fun owners(o: JSONObject, url: String?): Set<String> {
        val ids = mutableSetOf<String>()
        listOf("userId", "ownerId", "creatorId", "authorId", "uid").forEach { k ->
            o.optString(k).takeIf { it.isNotBlank() && it != "null" }?.let(ids::add)
        }
        url?.let { u -> uidInPath.find(u)?.groupValues?.get(1)?.let(ids::add) }
        return ids
    }

    /** Asset URLs look like .../users/<uid>/generated/<assetId>/generated_video.mp4 */
    fun assetIdIn(url: String): String? =
        Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").findAll(url).lastOrNull()?.value

    // ---- helpers ------------------------------------------------------------------------

    private fun objects(node: Any?, depth: Int = 0): Sequence<JSONObject> = sequence {
        if (depth > 6) return@sequence
        when (node) {
            is JSONArray -> for (i in 0 until node.length()) yieldAll(objects(node.opt(i), depth + 1))
            is JSONObject -> {
                if (node.has("mimeType") || node.has("contentType")) yield(node)
                else node.keys().forEach { yieldAll(objects(node.opt(it), depth + 1)) }
            }
        }
    }

    /** First matching key anywhere inside the object (nested metadata included), up to depth 4. */
    private fun deepFirst(o: JSONObject, keys: List<String>, ok: (String) -> Boolean = { true }): String? {
        first(o, keys)?.takeIf(ok)?.let { return it }
        fun rec(n: Any?, d: Int): String? {
            if (d > 4) return null
            return when (n) {
                is JSONObject -> keys.firstNotNullOfOrNull { k -> n.optString(k).takeIf { it.isNotBlank() && it != "null" && ok(it) } }
                    ?: n.keys().asSequence().firstNotNullOfOrNull { rec(n.opt(it), d + 1) }
                is JSONArray -> (0 until n.length()).firstNotNullOfOrNull { rec(n.opt(it), d + 1) }
                else -> null
            }
        }
        return o.keys().asSequence().firstNotNullOfOrNull { rec(o.opt(it), 1) }
    }

    /** Any image-looking value under an image/input/reference-ish key, excluding the video's own preview. */
    private fun deepImageRef(o: JSONObject, exclude: Set<String>): String? {
        val keyHint = Regex("(?i)(input|source|reference|ref|parent|original|init).*(image|img|url|key)|image(url|key)")
        fun rec(n: Any?, d: Int): String? {
            if (d > 4 || n !is JSONObject) return (n as? JSONArray)?.let { a -> (0 until a.length()).firstNotNullOfOrNull { rec(a.opt(it), d + 1) } }
            for (k in n.keys()) {
                val v = n.opt(k)
                if (v is String && keyHint.containsMatchIn(k) && v !in exclude && looksLikeImage(v) && !k.contains("preview", true) && !k.contains("thumb", true))
                    return absolute(v)
                rec(v, d + 1)?.let { return it }
            }
            return null
        }
        return rec(o, 0)
    }

    private fun looksLikeImage(s: String) = Regex("(?i)\\.(jpe?g|png|webp)(\\?|$)").containsMatchIn(s)
    private fun looksLikeFile(s: String) = Regex("(?i)\\.(mp4|webm|mov|jpe?g|png|webp)$").containsMatchIn(s.trim())

    fun absolute(u: String) = when {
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
