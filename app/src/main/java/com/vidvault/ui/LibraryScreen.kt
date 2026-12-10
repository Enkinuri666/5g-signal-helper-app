package com.vidvault.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.vidvault.data.Video

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(vm: VaultViewModel, openEditor: () -> Unit, openSync: () -> Unit) {
    val vids by vm.visible.collectAsState()
    val all by vm.allVideos.collectAsState()
    val f by vm.filters.collectAsState()
    val sel by vm.selection.collectAsState()
    val tagCounts by vm.tagCounts.collectAsState()
    var showFilters by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Video?>(null) }
    var folderPrompt by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(f.query, { q -> vm.filters.value = f.copy(query = q) }, Modifier.weight(1f),
                placeholder = { Text("Search prompts & tags") }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) })
            var sortMenu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { sortMenu = true }) { Icon(Icons.Default.Sort, "Sort") }
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    Sort.entries.forEach { s ->
                        DropdownMenuItem(text = { Text(s.label) }, onClick = { vm.filters.value = f.copy(sort = s); sortMenu = false },
                            leadingIcon = { if (f.sort == s) Icon(Icons.Default.Check, null) })
                    }
                }
            }
            IconButton(onClick = vm::selectAllVisible) { Icon(Icons.Default.SelectAll, "Select all") }
            BadgedBox(badge = { val n = activeCount(f); if (n > 0) Badge { Text("$n") } }) {
                IconButton(onClick = { showFilters = true }) { Icon(Icons.Default.FilterList, "Filters") }
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(tagCounts.take(30)) { t ->
                FilterChip(t.tag in f.tags, onClick = {
                    vm.filters.value = f.copy(tags = if (t.tag in f.tags) f.tags - t.tag else f.tags + t.tag)
                }, label = { Text("${t.tag} · ${t.n}") })
            }
        }
        if (sel.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("${sel.size} selected", Modifier.padding(start = 8.dp).weight(1f))
                IconButton(onClick = vm::selectAllVisible) { Icon(Icons.Default.SelectAll, "Select all") }
                IconButton(onClick = { vm.download(sel) }) { Icon(Icons.Default.Download, "Download") }
                IconButton(onClick = { folderPrompt = true }) { Icon(Icons.Default.CreateNewFolder, "Move to folder") }
                IconButton(onClick = openEditor) { Icon(Icons.Default.Movie, "Merge") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete", tint = MaterialTheme.colorScheme.error) }
                IconButton(onClick = vm::clearSelection) { Icon(Icons.Default.Close, "Clear") }
            }
        }
        if (all.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No videos yet"); Spacer(Modifier.height(8.dp))
                Button(onClick = openSync) { Text("Sign in & sync from Grok") }
            }
        } else LazyVerticalGrid(GridCells.Adaptive(160.dp), contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vids, key = { it.id }) { v ->
                val idx = sel.indexOf(v.id)
                Column(Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface)
                    .border(if (idx >= 0) 2.dp else 0.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                    .combinedClickable(
                        onClick = { if (sel.isNotEmpty()) vm.toggleSelect(v.id) else detail = v },
                        onLongClick = { vm.toggleSelect(v.id) })) {
                    Box {
                        AsyncImage(v.thumbUrl ?: v.localPath, null, Modifier.fillMaxWidth().aspectRatio(16 / 9f)
                            .background(Color.Black), contentScale = ContentScale.Crop)
                        vm.refImage(v)?.let { ref ->
                            AsyncImage(ref, "Reference image", Modifier.align(Alignment.BottomStart).padding(4.dp)
                                .size(40.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, Color.White, RoundedCornerShape(6.dp)),
                                contentScale = ContentScale.Crop)
                        }
                        if (idx >= 0) Badge(Modifier.align(Alignment.TopStart).padding(4.dp)) { Text("${idx + 1}") }
                        Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                            if (v.favorite) Icon(Icons.Default.Star, null, tint = Color(0xFFF2B880))
                            if (v.localPath != null) Icon(Icons.Default.DownloadDone, null, tint = Color.White)
                        }
                    }
                    Text(v.prompt.ifBlank { "(no prompt)" }, Modifier.padding(8.dp), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (showFilters) ModalBottomSheet(onDismissRequest = { showFilters = false }) { FilterPanel(vm, f) }
    detail?.let { v -> DetailDialog(vm, v) { detail = null } }
    if (confirmDelete) DeleteConfirm(sel.size, { confirmDelete = false }) { vm.delete(sel); confirmDelete = false }
    if (folderPrompt) TextPrompt("Move to folder", "Folder name (blank = none)", { folderPrompt = false }) {
        vm.setFolder(sel, it); folderPrompt = false
    }
}

private fun activeCount(f: Filters) = listOf(f.tags.isNotEmpty(), f.favoritesOnly, f.dl != DlFilter.ALL,
    f.folder != null, f.fromMs != null, f.sort != Sort.NEWEST).count { it }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterPanel(vm: VaultViewModel, f: Filters) {
    val folders by vm.autoFolders.collectAsState()
    val userFolders by vm.userFolders.collectAsState()
    fun set(n: Filters) { vm.filters.value = n }
    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Sort", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Sort.entries.forEach { s -> FilterChip(f.sort == s, { set(f.copy(sort = s)) }, { Text(s.label) }) }
        }
        Text("Availability", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DlFilter.entries.forEach { d -> FilterChip(f.dl == d, { set(f.copy(dl = d)) }, { Text(d.name.lowercase()) }) }
            FilterChip(f.favoritesOnly, { set(f.copy(favoritesOnly = !f.favoritesOnly)) }, { Text("favourites") })
        }
        Text("Created", style = MaterialTheme.typography.titleSmall)
        val day = 86_400_000L
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("any" to null, "24h" to day, "7 days" to 7 * day, "30 days" to 30 * day).forEach { (l, d) ->
                val from = d?.let { System.currentTimeMillis() - it }
                FilterChip((f.fromMs == null) == (d == null) && (d == null || f.fromMs != null && kotlin.math.abs(f.fromMs - from!!) < day / 2),
                    { set(f.copy(fromMs = from)) }, { Text(l) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Tag match: ", style = MaterialTheme.typography.titleSmall)
            FilterChip(f.matchAll, { set(f.copy(matchAll = true)) }, { Text("all") })
            Spacer(Modifier.width(6.dp))
            FilterChip(!f.matchAll, { set(f.copy(matchAll = false)) }, { Text("any") })
        }
        if (userFolders.isNotEmpty()) {
            Text("My folders", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                userFolders.forEach { u -> FilterChip(f.folder == u, { set(f.copy(folder = if (f.folder == u) null else u)) }, { Text(u) }) }
            }
        }
        folders.forEach { (ns, tags) ->
            Text(ns.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tags.forEach { t -> FilterChip(t.tag in f.tags,
                    { set(f.copy(tags = if (t.tag in f.tags) f.tags - t.tag else f.tags + t.tag)) },
                    { Text("${t.tag.substringAfter(':')} (${t.n})") }) }
            }
        }
        var confirm by remember { mutableStateOf(false) }
        Row {
            TextButton(onClick = { set(Filters(query = f.query)) }) { Text("Reset filters") }
            TextButton(onClick = { confirm = true }) { Text("Clear library…", color = MaterialTheme.colorScheme.error) }
        }
        val hidden by vm.hiddenCount.collectAsState()
        if (hidden > 0) TextButton(onClick = { vm.restoreDeleted() }) { Text("Restore $hidden deleted video(s) on next sync") }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Clear library?") },
            text = { Text("Removes all videos and tags from VidVault. Downloaded files stay on the device; your Grok account is not touched.") },
            confirmButton = { TextButton({ vm.clearLibrary(); confirm = false }) { Text("Clear") } },
            dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
        Spacer(Modifier.height(24.dp))
    }
}
