package com.vidvault.data

import android.content.Context
import com.vidvault.grok.Captured
import com.vidvault.grok.GrokCapture
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class IngestResult(val added: List<String>, val note: String?)

class Repo(ctx: Context) {
    val dao = AppDb.get(ctx).dao()
    private val prefs = ctx.getSharedPreferences("vidvault", Context.MODE_PRIVATE)
    private val lock = Mutex()

    /** Your grok.com account id(s), learned from your own uploaded assets. */
    var myIds: Set<String>
        get() = prefs.getStringSet("myIds", emptySet()).orEmpty()
        private set(v) { prefs.edit().putStringSet("myIds", v).apply() }

    var autoDownload: Boolean
        get() = prefs.getBoolean("autoDownload", true)
        set(v) { prefs.edit().putBoolean("autoDownload", v).apply() }

    /**
     * Adds your videos. Posts are only added when they carry your account id; posts from
     * anyone else (the public showcase) are used solely to fill in details of videos you own.
     */
    suspend fun ingest(c: Captured): IngestResult = lock.withLock {
        if (c.myIds.isNotEmpty()) myIds = myIds + c.myIds
        if (c.images.isNotEmpty()) dao.putImages(c.images.map { ImageAsset(it.key, it.value) })
        val hidden = dao.hiddenIds().toSet()
        val added = mutableListOf<String>()

        for (cv in c.videos) {
            if (cv.id in hidden) continue
            val v = Video(cv.id, cv.url, cv.thumb, cv.prompt, cv.createdAt,
                enhancedPrompt = cv.enhancedPrompt, refImageUrl = cv.refImageUrl, refAssetId = cv.refAssetId, raw = cv.raw)
            if (dao.insertNew(v) != -1L) { added += v.id; retag(v) }
        }

        var notMine = 0
        var note: String? = null
        if (c.posts.isNotEmpty()) {
            val me = myIds
            if (me.isEmpty()) note = "Account id not known yet: tap Sync all again"
            val all = dao.allNow().associateBy { it.id }.toMutableMap()
            for (p in c.posts) {
                val existing = all.values.firstOrNull { v ->
                    v.id in p.ids || v.remoteUrl == p.mediaUrl || GrokCapture.assetIdIn(v.remoteUrl)?.let { it in p.ids } == true
                }
                if (existing != null) {
                    val upd = existing.copy(
                        remoteUrl = if (p.mediaUrl != null && existing.localPath == null) p.mediaUrl else existing.remoteUrl,
                        prompt = existing.prompt.ifBlank { p.prompt.orEmpty() },
                        enhancedPrompt = existing.enhancedPrompt ?: p.enhancedPrompt,
                        refImageUrl = existing.refImageUrl ?: p.refImageUrl,
                        thumbUrl = existing.thumbUrl ?: p.thumb,
                    )
                    if (upd != existing) { dao.update(upd); retag(upd); all[upd.id] = upd }
                    continue
                }
                val mine = me.isNotEmpty() && p.owners.any { it in me }
                if (!mine) { notMine++; continue }
                val id = p.id ?: continue
                if (id in hidden || p.mediaUrl == null) continue
                val v = Video(id, p.mediaUrl, p.thumb, p.prompt.orEmpty(),
                    if (p.createdAt > 0) p.createdAt else System.currentTimeMillis(),
                    enhancedPrompt = p.enhancedPrompt, refImageUrl = p.refImageUrl, raw = p.raw)
                if (dao.insertNew(v) != -1L) { added += id; retag(v); all[id] = v }
            }
        }
        if (notMine > 0 && note == null) note = "skipped $notMine video(s) not made by you"
        IngestResult(added, note)
    }

    private suspend fun retag(v: Video) {
        dao.clearAutoTags(v.id)
        val text = listOfNotNull(v.prompt, v.enhancedPrompt).joinToString(" ")
        dao.addTags(Tagger.tags(text, v.durationMs).map { VideoTag(v.id, it) })
        if (v.refImageUrl != null || v.refAssetId != null) dao.addTags(listOf(VideoTag(v.id, "source:image")))
    }

    /** Removes videos from VidVault (and their downloaded files). Optionally stops sync re-adding them. */
    suspend fun delete(ids: List<String>, hide: Boolean) {
        val vids = dao.byIds(ids)
        if (hide) {
            val tags = dao.allTagsNow().groupBy({ it.videoId }, { it.tag })
            dao.putDeletedPrompts(vids.filter { it.prompt.isNotBlank() }
                .map { DeletedPrompt(it.id, it.prompt, tags[it.id].orEmpty().joinToString(",")) })
        }
        vids.forEach { v -> v.localPath?.let { File(it).delete() } }
        dao.deleteTagsFor(ids); dao.deleteVideos(ids)
        if (hide) dao.hide(ids.map { Hidden(it) })
    }
}
