package com.twicebaked.launcher.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.twicebaked.launcher.ModManager
import com.twicebaked.launcher.TwiceBakedApp
import com.twicebaked.launcher.steam.SteamSession
import com.twicebaked.launcher.steam.WorkshopClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun ModBrowserScreen(app: TwiceBakedApp) {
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
private fun WorkshopTab(app: TwiceBakedApp) {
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
    val installs by app.workshop.installs.collectAsState()
    // Items already on disk from earlier sessions.
    var installedIds by remember { mutableStateOf(app.mods.installed().map { it.workshopId }.toSet()) }

    var loading by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var loadJob by remember { mutableStateOf<Job?>(null) }
    val focus = LocalFocusManager.current

    // One query in flight at a time. A reset (new sort or search) cancels the old one;
    // a "load more" while one is running is dropped. Without this, the footer's trigger
    // and the reset raced and every page arrived twice.
    fun load(reset: Boolean) {
        if (!reset && (loading || cursor == null)) return
        loadJob?.cancel()
        if (reset) { items.clear(); cursor = "*" }
        val c = cursor ?: return
        val gen = ++generation
        loading = true
        loadJob = scope.launch {
            try {
                val page = app.workshop.query(sort, search.trim(), cursor = c)
                if (gen != generation) return@launch
                val seen = items.mapTo(HashSet()) { it.id }
                items += page.items.filter { seen.add(it.id) } // LazyColumn keys must be unique
                cursor = page.nextCursor.takeIf { it != c && page.items.isNotEmpty() }
                error = null
            } catch (e: CancellationException) {
                throw e // superseded, or the screen went away; not an error worth showing
            } catch (e: Exception) {
                if (gen == generation) error = e.message
            } finally {
                if (gen == generation) loading = false
            }
        }
    }
    fun submitSearch() { focus.clearFocus(); load(reset = true) }
    LaunchedEffect(sort) { load(reset = true) }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                search, { search = it }, Modifier.weight(1f), label = { Text("Search") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { submitSearch() }) { Text("Go") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WorkshopClient.Sort.entries.forEach {
                FilterChip(sort == it, { sort = it }, label = { Text(it.name) })
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                val state = installs[item.id] ?: if (item.id in installedIds) WorkshopClient.Install.Done else null
                WorkshopRow(item, state) {
                    app.workshop.install(item) { installedIds = installedIds + item.id }
                }
            }
            if (cursor != null || loading) item {
                Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) {
                    if (loading) CircularProgressIndicator(Modifier.size(28.dp))
                }
                LaunchedEffect(items.size, loading) { if (!loading) load(reset = false) }
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "${maxOf(1, (bytes + 1023) / 1024)} KB"
}

@Composable
private fun WorkshopRow(item: WorkshopClient.Item, state: WorkshopClient.Install?, onInstall: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(item.previewUrl, null, Modifier.size(72.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${item.subscriptions} subscribers · ${formatSize(item.sizeBytes)}", style = MaterialTheme.typography.labelSmall)
            if (state is WorkshopClient.Install.Failed) {
                Text("Install failed: ${state.reason}", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        when (state) {
            null -> Button(onClick = onInstall) { Text("Install") }
            is WorkshopClient.Install.Failed -> OutlinedButton(onClick = onInstall) { Text("Retry") }
            is WorkshopClient.Install.Running ->
                if (state.fraction > 0f) CircularProgressIndicator(progress = { state.fraction })
                else CircularProgressIndicator()
            WorkshopClient.Install.Done -> Text("Installed")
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
