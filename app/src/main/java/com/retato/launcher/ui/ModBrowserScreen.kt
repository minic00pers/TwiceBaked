package com.retato.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.retato.launcher.ModManager
import com.retato.launcher.RetatoApp
import com.retato.launcher.steam.SteamSession
import com.retato.launcher.steam.WorkshopClient
import kotlinx.coroutines.launch

@Composable
fun ModBrowserScreen(app: RetatoApp) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Workshop") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Installed") })
        }
        if (tab == 0) WorkshopTab(app) else InstalledTab(app.mods)
    }
}

@Composable
private fun WorkshopTab(app: RetatoApp) {
    val steam by app.steam.state.collectAsState()
    if (steam !is SteamSession.State.LoggedIn) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Sign in with Steam to browse the Workshop.") }
        return
    }
    val scope = rememberCoroutineScope()
    var sort by remember { mutableStateOf(WorkshopClient.Sort.Trending) }
    var search by remember { mutableStateOf("") }
    val items = remember { mutableStateListOf<WorkshopClient.Item>() }
    var cursor by remember { mutableStateOf<String?>("*") }
    var error by remember { mutableStateOf<String?>(null) }
    val progress = remember { mutableStateMapOf<Long, Float>() }

    suspend fun loadMore(reset: Boolean) {
        if (reset) { items.clear(); cursor = "*" }
        val c = cursor ?: return
        runCatching { app.workshop.query(sort, search, cursor = c) }
            .onSuccess { items += it.items; cursor = it.nextCursor; error = null }
            .onFailure { error = it.message }
    }
    LaunchedEffect(sort) { loadMore(reset = true) }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(search, { search = it }, Modifier.weight(1f), label = { Text("Search") }, singleLine = true)
            Spacer(Modifier.width(8.dp))
            Button(onClick = { scope.launch { loadMore(reset = true) } }) { Text("Go") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WorkshopClient.Sort.entries.forEach {
                FilterChip(sort == it, { sort = it }, label = { Text(it.name) })
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                WorkshopRow(item, progress[item.id]) {
                    scope.launch {
                        progress[item.id] = 0f
                        runCatching {
                            app.workshop.download(item) { d, t -> progress[item.id] = if (t > 0) d / t.toFloat() else 0f }
                        }.onFailure { error = "${item.title}: ${it.message}" }
                        progress[item.id] = 1f
                    }
                }
            }
            if (cursor != null) item {
                LaunchedEffect(items.size) { loadMore(reset = false) }
            }
        }
    }
}

@Composable
private fun WorkshopRow(item: WorkshopClient.Item, progress: Float?, onInstall: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(item.previewUrl, null, Modifier.size(72.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${item.subscriptions} subscribers · ${item.sizeBytes / 1024} KB", style = MaterialTheme.typography.labelSmall)
        }
        when {
            progress == null -> Button(onClick = onInstall) { Text("Install") }
            progress < 1f -> CircularProgressIndicator(progress = { progress })
            else -> Text("Installed")
        }
    }
}

@Composable
private fun InstalledTab(mods: ModManager) {
    val list = remember { mods.installed().toMutableStateList() }
    LazyColumn(Modifier.fillMaxSize().padding(8.dp)) {
        itemsIndexed(list) { i, mod ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(mod.enabled, { on -> list[i] = mod.copy(enabled = on); mods.save(list) })
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(mod.name)
                    Text("${mod.namespace} · ${mod.version}", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(enabled = i > 0, onClick = { list.add(i - 1, list.removeAt(i)); mods.save(list) }) { Text("↑") }
                TextButton(enabled = i < list.lastIndex, onClick = { list.add(i + 1, list.removeAt(i)); mods.save(list) }) { Text("↓") }
                TextButton(onClick = { mods.uninstall(mod.workshopId); list.removeAt(i); mods.save(list) }) { Text("Remove") }
            }
        }
    }
}

private fun <T> androidx.compose.foundation.lazy.LazyListScope.itemsIndexed(
    list: List<T>, content: @Composable (Int, T) -> Unit,
) = items(list.size) { i -> content(i, list[i]) }
