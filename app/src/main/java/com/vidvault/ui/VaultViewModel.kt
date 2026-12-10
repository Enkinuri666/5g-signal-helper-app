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

enum class Sort(val label: String) {
    NEWEST("Date: newest first"), OLDEST("Date: oldest first"),
    LONGEST("Length: longest first"), SHORTEST("Length: shortest first"),
    PROMPT_AZ("Prompt: A–Z"),
}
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

@OptIn(kotlinx.coroutines.FlowPreview::class)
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
                // Unknown lengths (0) go last either way.
                Sort.SHORTEST -> l.sortedWith(compareBy<Video> { it.durationMs == 0L }.thenBy { it.durationMs })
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
        if (r.added.isNotEmpty() && !repo.autoDownload) probeMissingLengths()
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

    /** Selects every video currently shown (after search and filters), keeping existing order first. */
    fun selectAllVisible() = selection.update { cur -> cur + visible.value.map { it.id }.filter { it !in cur } }

    // ---- merge suggestions --------------------------------------------------------------

    val suggestions = combine(allVideos, tagMap, imageMap) { vs, _, _ ->
        com.vidvault.data.Suggester.suggest(vs, ::tagsOf, ::refImage)
    }.debounce(500).flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val mergeProgress = MutableStateFlow<String?>(null)

    /** Downloads whatever is missing, then merges the suggestion with automatic transitions and saves it. */
    fun autoMerge(s: com.vidvault.data.Suggestion) = viewModelScope.launch {
        if (mergeProgress.value != null) return@launch
        try {
            mergeProgress.value = "Downloading clips…"
            download(s.ids).join()
            val vids = videos(s.ids).filter { it.localPath != null && File(it.localPath).exists() }
            if (vids.size < 2) { status.value = "Couldn't download enough clips to merge"; return@launch }
            val clips = vids.map { v ->
                val d = v.durationMs.takeIf { it > 0 } ?: probeDuration(File(v.localPath!!))
                com.vidvault.media.Clip(File(v.localPath!!), 0, d)
            }
            val name = "vidvault_auto_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            com.vidvault.media.Merger.merge(getApplication(), clips, name) { mergeProgress.value = "Merging $it%" }
            status.value = "Saved $name.mp4 to Movies/VidVault"
        } catch (e: Exception) {
            status.value = "Merge failed: ${e.message}"
        } finally { mergeProgress.value = null }
    }

    fun loadIntoEditor(s: com.vidvault.data.Suggestion) { selection.value = s.ids }

    // ---- lengths for videos not downloaded yet --------------------------------------------

    /** Reads each online video's length from its header so length sorting works before download. */
    fun probeMissingLengths() = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        for (v in dao.allNow().filter { it.durationMs == 0L && it.localPath == null }) {
            val d = runCatching {
                android.media.MediaMetadataRetriever().use { r ->
                    val cookie = android.webkit.CookieManager.getInstance().getCookie(v.remoteUrl).orEmpty()
                    r.setDataSource(v.remoteUrl, mapOf("Cookie" to cookie, "Referer" to "https://grok.com/"))
                    r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                }
            }.getOrDefault(0L)
            if (d > 0) {
                dao.byId(v.id)?.let { cur -> dao.update(cur.copy(durationMs = d)) }
                dao.addTags(com.vidvault.data.Tagger.tags("", d).map { VideoTag(v.id, it) })
            }
        }
    }

    // ---- face groups --------------------------------------------------------------------

    private val facePrefs = app.getSharedPreferences("faces", android.content.Context.MODE_PRIVATE)
    val faceStrictness = MutableStateFlow(facePrefs.getFloat("strictness", 1.0f))
    val faceGroups = MutableStateFlow<List<com.vidvault.data.FaceGroup>>(emptyList())
    val faceProgress = MutableStateFlow<String?>(null)

    private fun faceNames(): Map<String, String> =
        facePrefs.all.filterKeys { it.startsWith("name:") }.mapKeys { it.key.removePrefix("name:") }.mapValues { it.value.toString() }

    init { viewModelScope.launch { regroupFaces(moveFiles = false) } }

    /** Scans videos not scanned yet (all of them with rescan=true), then regroups. */
    fun scanFaces(rescan: Boolean = false) = viewModelScope.launch {
        if (faceProgress.value != null) return@launch
        val scanner = com.vidvault.media.FaceScanner(getApplication())
        try {
            val done = if (rescan) emptySet() else dao.scannedIds().toSet()
            val todo = dao.allNow().filter { it.id !in done }
            todo.forEachIndexed { i, v ->
                faceProgress.value = "Looking for faces ${i + 1}/${todo.size}"
                val sig = scanner.scan(listOfNotNull(refImage(v), v.thumbUrl), v.localPath)
                dao.putFace(com.vidvault.data.FaceSig(v.id,
                    sig?.let { com.vidvault.data.FaceGrouper.format(it.geom) }.orEmpty(),
                    sig?.let { com.vidvault.data.FaceGrouper.format(it.hist) }.orEmpty(), sig != null))
            }
            faceProgress.value = "Grouping…"
            regroupFaces(moveFiles = true).join()
            status.value = "Found ${faceGroups.value.size} face group(s)"
        } finally { scanner.close(); faceProgress.value = null }
    }

    fun setFaceStrictness(v: Float) {
        faceStrictness.value = v; facePrefs.edit().putFloat("strictness", v).apply()
        regroupFaces(moveFiles = true)
    }

    fun renameFaceGroup(g: com.vidvault.data.FaceGroup, name: String) {
        if (name.isBlank()) return
        facePrefs.edit().putString("name:${g.key}", name.trim()).apply()
        regroupFaces(moveFiles = true)
    }

    /** Clusters stored signatures, re-tags videos face:<name>, and optionally files downloads into face folders. */
    fun regroupFaces(moveFiles: Boolean) = viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
        val vids = dao.allNow().associateBy { it.id }
        val groups = com.vidvault.data.FaceGrouper.group(dao.faces().filter { it.videoId in vids },
            vids.mapValues { it.value.createdAt }, faceStrictness.value, faceNames())
        dao.clearFaceTags()
        groups.forEach { g -> dao.addTags(g.ids.map { VideoTag(it, "face:" + g.name.lowercase().replace(' ', '-')) }) }
        faceGroups.value = groups
        if (moveFiles) groups.forEach { g ->
            val dir = File(getApplication<Application>().getExternalFilesDir(null),
                "library/faces/" + g.name.replace(Regex("[^A-Za-z0-9 _-]"), "_")).apply { mkdirs() }
            g.ids.mapNotNull { vids[it] }.filter { it.userFolder == null && it.localPath != null }.forEach { v ->
                val f = File(v.localPath!!)
                val dest = File(dir, f.name)
                if (f.exists() && f.parentFile != dir && f.renameTo(dest)) dao.update(v.copy(localPath = dest.absolutePath))
            }
        }
    }

    // ---- prompt studio ------------------------------------------------------------------

    data class PromptEntry(val prompt: String, val enhanced: String?, val ids: List<String>, val favs: Int, val downloaded: Int, val thumb: String?)
    data class TagInsight(val tag: String, val kept: Int, val favs: Int, val deleted: Int) {
        /** Share of uses that you kept, with favourites counting double. */
        val score get() = (kept + favs).toFloat() / (kept + favs + deleted * 2).coerceAtLeast(1)
    }

    val promptLibrary = allVideos.map { vs ->
        vs.filter { it.prompt.isNotBlank() }.groupBy { it.prompt.trim() }.map { (p, g) ->
            PromptEntry(p, g.firstNotNullOfOrNull { it.enhancedPrompt }, g.map { it.id }, g.count { it.favorite },
                g.count { it.localPath != null }, g.firstNotNullOfOrNull { it.thumbUrl })
        }.sortedWith(compareByDescending<PromptEntry> { it.favs }.thenByDescending { it.ids.size })
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val insights = combine(allVideos, tagMap, dao.deletedPrompts()) { vs, tm, del ->
        val kept = mutableMapOf<String, Int>(); val favs = mutableMapOf<String, Int>(); val gone = mutableMapOf<String, Int>()
        vs.forEach { v -> tm[v.id].orEmpty().forEach { t -> kept.merge(t, 1, Int::plus); if (v.favorite) favs.merge(t, 1, Int::plus) } }
        del.forEach { d -> d.tags.split(',').filter { it.isNotBlank() }.forEach { gone.merge(it, 1, Int::plus) } }
        (kept.keys + gone.keys).filterNot { it.startsWith("face:") || it.startsWith("length:") }
            .map { TagInsight(it, kept[it] ?: 0, favs[it] ?: 0, gone[it] ?: 0) }
            .filter { it.kept + it.deleted >= 3 }
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val studioPrefs = app.getSharedPreferences("studio", android.content.Context.MODE_PRIVATE)
    val templates = MutableStateFlow(com.vidvault.data.PromptKit.fromJson(studioPrefs.getString("templates", null)))
    fun saveTemplate(t: com.vidvault.data.PromptKit.Template) {
        templates.value = templates.value.filter { it.name != t.name } + t
        studioPrefs.edit().putString("templates", com.vidvault.data.PromptKit.toJson(templates.value)).apply()
        status.value = "Saved template \"${t.name}\""
    }
    fun deleteTemplate(name: String) {
        templates.value = templates.value.filter { it.name != name }
        studioPrefs.edit().putString("templates", com.vidvault.data.PromptKit.toJson(templates.value)).apply()
    }

    /** Text handed from the library to the composer. */
    val composerSeed = MutableStateFlow<String?>(null)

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
            val tags = tagsOf(v.id)
            val folder = v.userFolder ?: tags.firstOrNull { it.startsWith("face:") }?.let { "faces/" + it.removePrefix("face:") }
                ?: tags.firstOrNull { ':' in it } ?: "unsorted"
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
