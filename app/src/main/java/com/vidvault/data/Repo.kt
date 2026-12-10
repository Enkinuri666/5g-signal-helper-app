package com.vidvault.data

import android.content.Context
import com.vidvault.grok.Captured
import com.vidvault.grok.GrokCapture
import java.io.File

class Repo(ctx: Context) {
    val dao = AppDb.get(ctx).dao()

    /** Adds new videos from your assets, stores image assets, and enriches existing videos from posts. Returns new-video count. */
    suspend fun ingest(c: Captured): Int {
        if (c.images.isNotEmpty()) dao.putImages(c.images.map { ImageAsset(it.key, it.value) })
        val hidden = dao.hiddenIds().toSet()
        var added = 0
        for (cv in c.videos) {
            if (cv.id in hidden) continue
            val v = Video(cv.id, cv.url, cv.thumb, cv.prompt, cv.createdAt,
                enhancedPrompt = cv.enhancedPrompt, refImageUrl = cv.refImageUrl, refAssetId = cv.refAssetId, raw = cv.raw)
            if (dao.insertNew(v) != -1L) { added++; retag(v) }
        }
        if (c.posts.isNotEmpty()) {
            val all = dao.allNow()
            for (p in c.posts) {
                val match = all.firstOrNull { v ->
                    v.id in p.ids || (p.mediaUrl != null && (v.remoteUrl == p.mediaUrl ||
                        GrokCapture.assetIdIn(v.remoteUrl)?.let { it in p.ids } == true))
                } ?: continue
                val upd = match.copy(
                    prompt = match.prompt.ifBlank { p.prompt.orEmpty() },
                    enhancedPrompt = match.enhancedPrompt ?: p.enhancedPrompt,
                    refImageUrl = match.refImageUrl ?: p.refImageUrl,
                )
                if (upd != match) { dao.update(upd); retag(upd) }
            }
        }
        return added
    }

    private suspend fun retag(v: Video) {
        dao.clearAutoTags(v.id)
        val text = listOfNotNull(v.prompt, v.enhancedPrompt).joinToString(" ")
        dao.addTags(Tagger.tags(text, v.durationMs).map { VideoTag(v.id, it) })
        if (v.refImageUrl != null || v.refAssetId != null) dao.addTags(listOf(VideoTag(v.id, "source:image")))
    }

    /** Removes videos from VidVault (and their downloaded files). Optionally stops sync re-adding them. */
    suspend fun delete(ids: List<String>, hide: Boolean) {
        dao.byIds(ids).forEach { v -> v.localPath?.let { File(it).delete() } }
        dao.deleteTagsFor(ids); dao.deleteVideos(ids)
        if (hide) dao.hide(ids.map { Hidden(it) })
    }
}
