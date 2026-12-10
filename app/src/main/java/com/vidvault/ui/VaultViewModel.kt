package com.vidvault.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vidvault.VidVaultApp
import com.vidvault.data.Video
import com.vidvault.data.VideoTag
import com.vidvault.grok.Captured
import com.vidvault.grok.Downloader
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File

enum class Sort { NEWEST, OLDEST, PROMPT_AZ, LONGEST }
enum class DlFilter { ALL, DOWNLOADED, ONLINE }

data class Filters(
    val query: String = "",
    val tags: Set<String> = emptySet(),
    val matchAll: Boolean = true,
    val sort: Sort = Sort.NEWEST,
    val dl: DlFilter = DlFilter.ALL,
    val favoritesOnly: Boolean = false,
    val folder: String? = null,
    val fromMs: Long? = null,
)

class VaultViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as VidVaultApp).repo
    private val dao = repo.dao

    val filters = MutableStateFlow(Filters())
    val selection = MutableStateFlow<List<String>>(emptyList())
    val status = MutableStateFlow<String?>(null)

    private val tagMap = dao.allTags().map { l -> l.groupBy({ it.videoId }, { it.tag }) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val tagCounts = dao.tagCounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allVideos = dao.all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val visible = combine(allVideos, tagMap, filters) { vs, tm, f ->
        vs.filter { v ->
            val tags = tm[v.id].orEmpty()
            (f.query.isBlank() || v.prompt.contains(f.query, true) || tags.any { it.contains(f.query, true) }) &&
            (f.tags.isEmpty() || if (f.matchAll) tags.containsAll(f.tags) else tags.any { it in f.tags }) &&
            (!f.favoritesOnly || v.favorite) &&
            (f.folder == null || v.userFolder == f.folder || f.folder in tags) &&
            (f.fromMs == null || v.createdAt >= f.fromMs) &&
            when (f.dl) { DlFilter.ALL -> true; DlFilter.DOWNLOADED -> v.localPath != null; DlFilter.ONLINE -> v.localPath == null }
        }.let { l ->
            when (f.sort) {
                Sort.NEWEST -> l.sortedByDescending { it.createdAt }
                Sort.OLDEST -> l.sortedBy { it.createdAt }
                Sort.PROMPT_AZ -> l.sortedBy { it.prompt.lowercase() }
                Sort.LONGEST -> l.sortedByDescending { it.durationMs }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun tagsOf(id: String) = tagMap.value[id].orEmpty()

    /** Auto folders: every metatag namespace ("style", "setting", ...) with its values. */
    val autoFolders = tagCounts.map { tc ->
        tc.filter { ':' in it.tag }.groupBy { it.tag.substringBefore(':') }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val userFolders = allVideos.map { vs -> vs.mapNotNull { it.userFolder }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Ingests captured data; new videos are downloaded right away when auto-download is on. */
    fun ingest(c: Captured, log: (String) -> Unit = {}) = viewModelScope.launch {
        val r = repo.ingest(c)
        if (r.added.isNotEmpty()) log("added ${r.added.size} of your video(s)")
        r.note?.let(log)
        if (r.added.isNotEmpty() && repo.autoDownload) downloadQueue.send(r.added)
    }

    val autoDownload = MutableStateFlow(repo.autoDownload)
    fun setAutoDownload(on: Boolean) { repo.autoDownload = on; autoDownload.value = on }

    /** Serialises downloads so batches from several sync pages don't run in parallel. */
    private val downloadQueue = kotlinx.coroutines.channels.Channel<List<String>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    init { viewModelScope.launch { for (ids in downloadQueue) download(ids).join() } }

    private val imageMap = dao.images().map { l -> l.associate { it.id to it.url } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** The image a video was generated from, if known. */
    fun refImage(v: Video): String? = v.refImageUrl ?: v.refAssetId?.let { imageMap.value[it] }

    val hiddenCount = dao.hiddenCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    fun delete(ids: List<String>) = viewModelScope.launch {
        repo.delete(ids, hide = true)
        selection.update { it - ids.toSet() }
        status.value = "Deleted ${ids.size} video(s)"
    }

    fun restoreDeleted() = viewModelScope.launch {
        dao.clearHidden(); status.value = "Deleted videos will come back on the next Sync all"
    }

    fun clearLibrary() = viewModelScope.launch {
        repo.delete(dao.allNow().map { it.id }, hide = false); selection.value = emptyList(); status.value = "Library cleared"
    }

    fun toggleSelect(id: String) = selection.update { if (id in it) it - id else it + id }
    fun clearSelection() { selection.value = emptyList() }
    fun moveSelected(i: Int, d: Int) = selection.update { l ->
        val j = i + d; if (j !in l.indices) l else l.toMutableList().apply { add(j, removeAt(i)) }
    }

    fun toggleFavorite(v: Video) = viewModelScope.launch { dao.update(v.copy(favorite = !v.favorite)) }
    fun setFolder(ids: List<String>, folder: String?) = viewModelScope.launch {
        dao.byIds(ids).forEach { dao.update(it.copy(userFolder = folder?.takeIf { f -> f.isNotBlank() })) }
    }
    fun addTag(id: String, tag: String) = viewModelScope.launch {
        if (tag.isNotBlank()) dao.addTags(listOf(VideoTag(id, tag.trim().lowercase(), auto = false)))
    }
    fun removeTag(id: String, tag: String) = viewModelScope.launch { dao.removeTag(id, tag) }

    /** Downloads into a folder named after the user folder, else the video's first metatag. */
    fun download(ids: List<String>) = viewModelScope.launch {
        var ok = 0; var fail = 0
        for (v in dao.byIds(ids)) {
            if (v.localPath != null && File(v.localPath).exists()) continue
            val folder = v.userFolder ?: tagsOf(v.id).firstOrNull { ':' in it } ?: "unsorted"
            status.value = "Downloading ${ok + fail + 1}/${ids.size}…"
            runCatching { Downloader.download(getApplication(), v.remoteUrl, v.id, folder) }
                .onSuccess { f ->
                    val dur = probeDuration(f)
                    dao.update(v.copy(localPath = f.absolutePath, durationMs = dur))
                    if (dur > 0) dao.addTags(com.vidvault.data.Tagger.tags("", dur).map { VideoTag(v.id, it) })
                    ok++
                }
                .onFailure { fail++ }
        }
        status.value = "Downloaded $ok" + if (fail > 0) ", $fail failed (sign in again?)" else ""
    }

    suspend fun videos(ids: List<String>) = dao.byIds(ids).sortedBy { ids.indexOf(it.id) }

    private fun probeDuration(f: File): Long = runCatching {
        android.media.MediaMetadataRetriever().use {
            it.setDataSource(f.absolutePath)
            it.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        }
    }.getOrDefault(0)
}
