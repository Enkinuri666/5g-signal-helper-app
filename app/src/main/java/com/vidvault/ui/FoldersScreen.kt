package com.vidvault.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Auto folders come from metatags (style, setting, subject…); user folders are manual. */
@Composable
fun FoldersScreen(vm: VaultViewModel, open: () -> Unit) {
    val auto by vm.autoFolders.collectAsState()
    val user by vm.userFolders.collectAsState()
    val all by vm.allVideos.collectAsState()
    var expanded by remember { mutableStateOf(setOf<String>()) }
    fun go(f: Filters) { vm.filters.value = f; open() }
    LazyColumn(contentPadding = PaddingValues(8.dp)) {
        item { ListItem({ Text("All videos") }, leadingContent = { Icon(Icons.Default.VideoLibrary, null) },
            trailingContent = { Text("${all.size}") }, modifier = Modifier.clickable { go(Filters()) }) }
        item { ListItem({ Text("Favourites") }, leadingContent = { Icon(Icons.Default.Star, null) },
            trailingContent = { Text("${all.count { it.favorite }}") }, modifier = Modifier.clickable { go(Filters(favoritesOnly = true)) }) }
        item { ListItem({ Text("Downloaded") }, leadingContent = { Icon(Icons.Default.DownloadDone, null) },
            trailingContent = { Text("${all.count { it.localPath != null }}") }, modifier = Modifier.clickable { go(Filters(dl = DlFilter.DOWNLOADED)) }) }
        if (user.isNotEmpty()) item { Text("My folders", Modifier.padding(12.dp), style = MaterialTheme.typography.titleMedium) }
        user.forEach { u -> item {
            ListItem({ Text(u) }, leadingContent = { Icon(Icons.Default.Folder, null) },
                trailingContent = { Text("${all.count { it.userFolder == u }}") }, modifier = Modifier.clickable { go(Filters(folder = u)) })
        } }
        item { Text("Auto folders (from prompts)", Modifier.padding(12.dp), style = MaterialTheme.typography.titleMedium) }
        auto.forEach { (ns, tags) ->
            item {
                ListItem({ Text(ns.replaceFirstChar { it.uppercase() }) },
                    leadingContent = { Icon(Icons.Default.AutoAwesome, null) },
                    trailingContent = { Icon(if (ns in expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) },
                    modifier = Modifier.clickable { expanded = if (ns in expanded) expanded - ns else expanded + ns })
            }
            if (ns in expanded) tags.forEach { t -> item {
                ListItem({ Text(t.tag.substringAfter(':')) }, Modifier.padding(start = 32.dp).clickable { go(Filters(tags = setOf(t.tag))) },
                    leadingContent = { Icon(Icons.Default.FolderOpen, null) }, trailingContent = { Text("${t.n}") })
            } }
        }
    }
}
