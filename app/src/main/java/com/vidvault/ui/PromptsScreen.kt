package com.vidvault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.vidvault.data.PromptKit

@Composable
fun PromptsScreen(vm: VaultViewModel, openLibrary: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val seed by vm.composerSeed.collectAsState()
    LaunchedEffect(seed) { if (seed != null) tab = 2 }
    Column(Modifier.fillMaxSize()) {
        TabRow(tab) {
            listOf("Library", "What works", "Compose").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
        }
        when (tab) {
            0 -> PromptLibrary(vm, openLibrary)
            1 -> Insights(vm)
            else -> Composer(vm)
        }
    }
}

@Composable
private fun PromptLibrary(vm: VaultViewModel, openLibrary: () -> Unit) {
    val entries by vm.promptLibrary.collectAsState()
    var q by remember { mutableStateOf("") }
    val clip = LocalClipboardManager.current
    Column {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(8.dp), placeholder = { Text("Search ${entries.size} prompts") },
            singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) })
        LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries.filter { q.isBlank() || it.prompt.contains(q, true) }, key = { it.prompt }) { e ->
                var expanded by remember { mutableStateOf(false) }
                Card {
                    Row(Modifier.padding(8.dp)) {
                        AsyncImage(e.thumb, null, Modifier.size(64.dp), contentScale = ContentScale.Crop)
                        Column(Modifier.padding(start = 8.dp).weight(1f)) {
                            Text(e.prompt, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall)
                            if (expanded) e.enhanced?.takeIf { it != e.prompt }?.let {
                                Text("Grok enhanced:", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall)
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                            Text("${e.ids.size} video(s) · ${e.favs} ★ · ${e.downloaded} downloaded", style = MaterialTheme.typography.labelSmall)
                            Row {
                                IconButton({ clip.setText(AnnotatedString(e.prompt)); vm.status.value = "Prompt copied" }) { Icon(Icons.Default.ContentCopy, "Copy") }
                                IconButton({ vm.composerSeed.value = e.prompt }) { Icon(Icons.Default.AutoFixHigh, "Enhance") }
                                IconButton({ vm.selection.value = emptyList(); vm.filters.value = Filters(query = e.prompt.take(60)); openLibrary() }) {
                                    Icon(Icons.Default.VideoLibrary, "Show videos") }
                                IconButton({ expanded = !expanded }) { Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "More") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Insights(vm: VaultViewModel) {
    val all by vm.insights.collectAsState()
    val good = all.sortedByDescending { it.score * kotlin.math.ln(1.0 + it.kept + it.favs).toFloat() }.take(25)
    val bad = all.filter { it.deleted > 0 }.sortedBy { it.score }.take(25)
    LazyColumn(contentPadding = PaddingValues(12.dp)) {
        item {
            Text("Based on tags from your prompts: what you kept and starred, versus what you deleted. Deleting videos teaches this list.",
                style = MaterialTheme.typography.bodySmall)
            Text("Works well", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
        }
        items(good, key = { "g" + it.tag }) { InsightRow(it) }
        item { Text("Often deleted", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
        if (bad.isEmpty()) item { Text("Nothing yet: delete videos you don't like to fill this in.", style = MaterialTheme.typography.bodySmall) }
        items(bad, key = { "b" + it.tag }) { InsightRow(it) }
    }
}

@Composable
private fun InsightRow(t: VaultViewModel.TagInsight) = ListItem(
    headlineContent = { Text(t.tag) },
    supportingContent = { LinearProgressIndicator({ t.score }, Modifier.fillMaxWidth()) },
    trailingContent = { Text("${t.kept} kept · ${t.favs}★ · ${t.deleted} del", style = MaterialTheme.typography.labelSmall) },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Composer(vm: VaultViewModel) {
    val clip = LocalClipboardManager.current
    val seed by vm.composerSeed.collectAsState()
    val templates by vm.templates.collectAsState()
    var base by remember { mutableStateOf("") }
    var picks by remember { mutableStateOf(mapOf<String, Set<String>>()) }
    var video by remember { mutableStateOf(true) }
    var structured by remember { mutableStateOf(true) }
    var keep by remember { mutableStateOf(true) }
    var naming by remember { mutableStateOf(false) }
    LaunchedEffect(seed) { seed?.let { base = it; vm.composerSeed.value = null } }
    val out = PromptKit.compose(base, picks, video, structured, keep)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (templates.isNotEmpty()) {
            Text("Templates", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                templates.forEach { t ->
                    InputChip(false, { base = t.base; picks = t.picks; video = t.video; structured = t.structured; keep = t.keepIdentity },
                        { Text(t.name) }, trailingIcon = {
                            IconButton({ vm.deleteTemplate(t.name) }, Modifier.size(20.dp)) { Icon(Icons.Default.Close, "Delete template", Modifier.size(14.dp)) }
                        })
                }
            }
        }
        OutlinedTextField(base, { base = it }, Modifier.fillMaxWidth(), label = { Text("Your idea / base prompt") }, minLines = 3)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(!video, { video = false }, { Text("Image") }); Spacer(Modifier.width(6.dp))
            FilterChip(video, { video = true }, { Text("Video") }); Spacer(Modifier.width(12.dp))
            FilterChip(structured, { structured = !structured }, { Text("Sections") }); Spacer(Modifier.width(6.dp))
            FilterChip(keep, { keep = !keep }, { Text("Match reference") })
        }
        PromptKit.categories.filter { video || !it.forVideo }.forEach { c ->
            Text(c.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                c.options.forEach { o ->
                    val on = o.label in picks[c.name].orEmpty()
                    FilterChip(on, { picks = picks + (c.name to (picks[c.name].orEmpty().let { if (on) it - o.label else it + o.label })) },
                        { Text(o.label) })
                }
            }
        }
        Text("Result", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        Card(Modifier.fillMaxWidth()) { Text(out, Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.padding(top = 8.dp)) {
            Button({ clip.setText(AnnotatedString(out)); vm.status.value = "Copied: paste it into Grok" }) {
                Icon(Icons.Default.ContentCopy, null); Spacer(Modifier.width(6.dp)); Text("Copy")
            }
            TextButton({ naming = true }) { Text("Save as template") }
            TextButton({ base = ""; picks = emptyMap() }) { Text("Clear") }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (naming) TextPrompt("Template name", "e.g. Golden hour pinup", { naming = false }) {
        if (it.isNotBlank()) vm.saveTemplate(PromptKit.Template(it.trim(), base, picks, video, structured, keep)); naming = false
    }
}
