package com.vidvault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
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
    val tags = vm.tagsOf(v.id)
    val ref = vm.refImage(v)
    var addTag by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showRaw by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onDismiss) { Text("Close") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                VideoPlayer(v.localPath ?: v.remoteUrl, Modifier.fillMaxWidth().aspectRatio(16 / 9f))
                if (ref != null) {
                    Text("Reference image", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                    AsyncImage(ref, "Reference image", Modifier.fillMaxWidth().heightIn(max = 220.dp).padding(top = 4.dp),
                        contentScale = ContentScale.Fit)
                }
                Text("Prompt", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                Text(v.prompt.ifBlank { "(not provided by Grok for this video)" }, style = MaterialTheme.typography.bodySmall)
                v.enhancedPrompt?.takeIf { it != v.prompt }?.let {
                    Text("Grok enhanced prompt", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tags.forEach { t -> InputChip(true, { vm.removeTag(v.id, t) }, { Text(t) },
                        trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(14.dp)) }) }
                    AssistChip({ addTag = true }, { Text("+ tag") })
                }
                Row {
                    IconButton({ vm.toggleFavorite(v) }) { Icon(if (v.favorite) Icons.Default.Star else Icons.Default.StarBorder, "Favourite") }
                    IconButton({ vm.download(listOf(v.id)) }, enabled = v.localPath == null) { Icon(Icons.Default.Download, "Download") }
                    IconButton({ vm.toggleSelect(v.id); onDismiss() }) { Icon(Icons.Default.AddToQueue, "Add to merge") }
                    IconButton({ showRaw = !showRaw }) { Icon(Icons.Default.Code, "Raw data") }
                    IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete", tint = MaterialTheme.colorScheme.error) }
                }
                if (showRaw) {
                    TextButton({ clipboard.setText(androidx.compose.ui.text.AnnotatedString(v.raw ?: "")) }) { Text("Copy raw data") }
                    Text(v.raw ?: "(none)", style = MaterialTheme.typography.labelSmall)
                }
            }
        })
    if (addTag) TextPrompt("Add tag", "e.g. favourite-scenes or style:anime", { addTag = false }) { vm.addTag(v.id, it); addTag = false }
    if (confirmDelete) DeleteConfirm(1, { confirmDelete = false }) { vm.delete(listOf(v.id)); confirmDelete = false; onDismiss() }
}

@Composable
fun DeleteConfirm(n: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (n == 1) "Delete video?" else "Delete $n videos?") },
    text = { Text("Removes from VidVault, including any downloaded copy. Sync won't add it back. Nothing is deleted from your Grok account.") },
    confirmButton = { TextButton(onConfirm) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)
