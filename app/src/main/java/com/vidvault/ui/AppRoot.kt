package com.vidvault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel

private val scheme = darkColorScheme(
    primary = Color(0xFF7DD3C0), secondary = Color(0xFFF2B880),
    background = Color(0xFF101418), surface = Color(0xFF161B21),
)

enum class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    LIBRARY("Library", Icons.Default.VideoLibrary),
    FOLDERS("Folders", Icons.Default.Folder),
    EDITOR("Editor", Icons.Default.Movie),
    PROMPTS("Prompts", Icons.Default.EditNote),
    SYNC("Sync", Icons.Default.Sync),
}

@Composable
fun AppRoot() = MaterialTheme(colorScheme = scheme) {
    val vm: VaultViewModel = viewModel()
    var tab by remember { mutableStateOf(Tab.LIBRARY) }
    val status by vm.status.collectAsState()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(status) { status?.let { snack.showSnackbar(it); vm.status.value = null } }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.LIBRARY -> LibraryScreen(vm, openEditor = { tab = Tab.EDITOR }, openSync = { tab = Tab.SYNC })
                Tab.FOLDERS -> FoldersScreen(vm) { tab = Tab.LIBRARY }
                Tab.EDITOR -> EditorScreen(vm)
                Tab.PROMPTS -> PromptsScreen(vm, openLibrary = { tab = Tab.LIBRARY })
                Tab.SYNC -> SyncScreen(vm)
            }
        }
    }
}
