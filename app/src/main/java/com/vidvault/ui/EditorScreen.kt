package com.vidvault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vidvault.data.Video
import com.vidvault.media.Clip
import com.vidvault.media.Merger
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun EditorScreen(vm: VaultViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sel by vm.selection.collectAsState()
    val all by vm.allVideos.collectAsState()
    val clips = sel.mapNotNull { id -> all.firstOrNull { it.id == id } }
    val trims = remember { mutableStateMapOf<String, ClosedFloatingPointRange<Float>>() }
    var progress by remember { mutableStateOf<Int?>(null) }
    var preview by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }

    val suggestions by vm.suggestions.collectAsState()
    val autoProgress by vm.mergeProgress.collectAsState()
    var showSuggestions by remember { mutableStateOf(true) }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Suggested merges (${suggestions.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ showSuggestions = !showSuggestions }) { Text(if (showSuggestions) "Hide" else "Show") }
        }
        autoProgress?.let { Text(it, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (showSuggestions) {
            if (suggestions.isEmpty()) Text("No groups yet. Sync more videos; clips from the same reference image or with similar prompts are grouped.",
                style = MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(suggestions.size) { i ->
                    val sg = suggestions[i]
                    val first = all.firstOrNull { it.id == sg.ids.first() }
                    Card(Modifier.width(220.dp)) {
                        Column(Modifier.padding(8.dp)) {
                            coil.compose.AsyncImage(first?.thumbUrl ?: first?.localPath, null,
                                Modifier.fillMaxWidth().height(100.dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            Text(sg.reason, style = MaterialTheme.typography.labelMedium)
                            Text(first?.prompt.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            if (sg.totalMs > 0) Text("≈ ${sg.totalMs / 1000}s total", style = MaterialTheme.typography.labelSmall)
                            Row {
                                Button({ vm.autoMerge(sg) }, enabled = autoProgress == null && progress == null) { Text("Merge now") }
                                TextButton({ vm.loadIntoEditor(sg) }) { Text("Edit") }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Merge (${clips.size} clips)", style = MaterialTheme.typography.titleLarge)
        Text("Select clips in the Library (long-press). Reorder, trim, then export. Smooth fades are added at every cut automatically.",
            style = MaterialTheme.typography.bodySmall)
        val missing = clips.filter { it.localPath == null }
        if (missing.isNotEmpty()) Button({ vm.download(missing.map { it.id }) }, Modifier.padding(vertical = 6.dp)) {
            Text("Download ${missing.size} clip(s) first")
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(clips, key = { _, v -> v.id }) { i, v ->
                ClipRow(v, i, clips.size, trims[v.id] ?: 0f..1f, { trims[v.id] = it },
                    onMove = { d -> vm.moveSelected(i, d) }, onRemove = { vm.toggleSelect(v.id) },
                    onPreview = { preview = v.localPath ?: v.remoteUrl })
            }
        }
        progress?.let { LinearProgressIndicator({ it / 100f }, Modifier.fillMaxWidth()); Text("Exporting $it%") }
        Button(onClick = { naming = true }, Modifier.fillMaxWidth(),
            enabled = clips.size >= 2 && missing.isEmpty() && progress == null) {
            Icon(Icons.Default.Movie, null); Spacer(Modifier.width(8.dp)); Text("Merge & save to device")
        }
    }

    if (naming) TextPrompt("Save as", "File name", { naming = false }) { name ->
        naming = false
        val list = clips.map { v ->
            val r = trims[v.id] ?: 0f..1f
            val d = v.durationMs.takeIf { it > 0 } ?: 6000
            Clip(File(v.localPath!!), (r.start * d).toLong(), (r.endInclusive * d).toLong())
        }
        scope.launch {
            progress = 0
            runCatching { Merger.merge(ctx, list, name.ifBlank { "vidvault_${System.currentTimeMillis()}" }) { progress = it } }
                .onSuccess { vm.status.value = "Saved to Movies/VidVault" }
                .onFailure { vm.status.value = "Merge failed: ${it.message}" }
            progress = null
        }
    }
    preview?.let { p ->
        AlertDialog({ preview = null }, confirmButton = { TextButton({ preview = null }) { Text("Close") } },
            text = { VideoPlayer(p, Modifier.fillMaxWidth().aspectRatio(16 / 9f)) })
    }
}

@Composable
private fun ClipRow(
    v: Video, i: Int, n: Int, range: ClosedFloatingPointRange<Float>, onRange: (ClosedFloatingPointRange<Float>) -> Unit,
    onMove: (Int) -> Unit, onRemove: () -> Unit, onPreview: () -> Unit,
) {
    val d = v.durationMs
    fun fmt(f: Float) = if (d > 0) "%.1fs".format(f * d / 1000f) else "${(f * 100).toInt()}%"
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. ${v.prompt}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton({ onMove(-1) }, enabled = i > 0) { Icon(Icons.Default.ArrowUpward, "Up") }
                IconButton({ onMove(1) }, enabled = i < n - 1) { Icon(Icons.Default.ArrowDownward, "Down") }
                IconButton(onPreview) { Icon(Icons.Default.PlayArrow, "Preview") }
                IconButton(onRemove) { Icon(Icons.Default.Delete, "Remove") }
            }
            RangeSlider(range, { if (it.endInclusive - it.start > 0.05f) onRange(it) })
            Text("Trim: ${fmt(range.start)} – ${fmt(range.endInclusive)}", style = MaterialTheme.typography.labelSmall)
        }
    }
}
