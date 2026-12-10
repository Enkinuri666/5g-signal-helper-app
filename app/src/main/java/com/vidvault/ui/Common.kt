package com.vidvault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.vidvault.data.Video

@Composable
fun TextPrompt(title: String, hint: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(t, { t = it }, placeholder = { Text(hint) }, singleLine = true) },
        confirmButton = { TextButton({ onOk(t) }) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
fun VideoPlayer(uri: String, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val player = remember(uri) { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(uri)); prepare() } }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView({ PlayerView(it).apply { this.player = player } }, modifier)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailDialog(vm: VaultViewModel, v0: Video, onDismiss: () -> Unit) {
    val all by vm.allVideos.collectAsState()
    val v = all.firstOrNull { it.id == v0.id } ?: v0
    vm.allVideos.collectAsState() // recompose on tag changes too
    val tags = vm.tagsOf(v.id)
    var addTag by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onDismiss) { Text("Close") } },
        text = {
            Column {
                VideoPlayer(v.localPath ?: v.remoteUrl, Modifier.fillMaxWidth().aspectRatio(16 / 9f))
                Text(v.prompt, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tags.forEach { t -> InputChip(true, { vm.removeTag(v.id, t) }, { Text(t) },
                        trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(14.dp)) }) }
                    AssistChip({ addTag = true }, { Text("+ tag") })
                }
                Row {
                    IconButton({ vm.toggleFavorite(v) }) { Icon(if (v.favorite) Icons.Default.Star else Icons.Default.StarBorder, "Favourite") }
                    IconButton({ vm.download(listOf(v.id)) }, enabled = v.localPath == null) { Icon(Icons.Default.Download, "Download") }
                    IconButton({ vm.toggleSelect(v.id); onDismiss() }) { Icon(Icons.Default.AddToQueue, "Add to merge") }
                }
            }
        })
    if (addTag) TextPrompt("Add tag", "e.g. favourite-scenes or style:anime", { addTag = false }) { vm.addTag(v.id, it); addTag = false }
}
