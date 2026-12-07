package com.twicebaked.launcher.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ModBrowserScreen(app: TwiceBakedApp) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(tab) {
            Tab(tab == 0, { tab = 0 }, Modifier.height(40.dp), text = { Text("Workshop") })
            Tab(tab == 1, { tab = 1 }, Modifier.height(40.dp), text = { Text("Installed") })
        }
        if (tab == 0) WorkshopTab(app) else InstalledTab(app)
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

    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        // Search and sort share one line so more of the list fits on short landscape screens.
        Row(
            Modifier.padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactSearchField(search, { search = it }, ::submitSearch, Modifier.weight(1f))
            WorkshopClient.Sort.entries.forEach {
                FilterChip(sort == it, { sort = it }, label = { Text(it.label) })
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

/** A 40dp-tall search box; Material's OutlinedTextField can't go below 56dp. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactSearchField(value: String, onChange: (String) -> Unit, onSearch: () -> Unit, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()
    BasicTextField(
        value, onChange, modifier.height(40.dp),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        interactionSource = interaction,
    ) { inner ->
        OutlinedTextFieldDefaults.DecorationBox(
            value = value, innerTextField = inner, enabled = true, singleLine = true,
            visualTransformation = VisualTransformation.None, interactionSource = interaction,
            placeholder = { Text("Search the Workshop") },
            trailingIcon = {
                IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Search") }
            },
            colors = colors,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            container = { OutlinedTextFieldDefaults.Container(true, false, interaction, colors = colors) },
        )
    }
}

private val WorkshopClient.Sort.label: String
    get() = when (this) {
        WorkshopClient.Sort.Trending -> "Trending"
        WorkshopClient.Sort.MostSubscribed -> "Most subscribed"
        WorkshopClient.Sort.Recent -> "Recent"
        WorkshopClient.Sort.TopRated -> "Top rated"
    }

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "${maxOf(1, (bytes + 1023) / 1024)} KB"
}

@Composable
private fun WorkshopRow(item: WorkshopClient.Item, state: WorkshopClient.Install?, onInstall: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(item.previewUrl, null, Modifier.size(60.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.description, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun InstalledTab(app: TwiceBakedApp) {
    val mods = app.mods
    val list = remember { mods.installed().toMutableStateList() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }

    // Workshop mods with a newer version on the Workshop, checked each time the tab opens.
    val steam by app.steam.state.collectAsState()
    val signedIn = steam is SteamSession.State.LoggedIn
    val installs by app.workshop.installs.collectAsState()
    var updates by remember { mutableStateOf<Map<Long, WorkshopClient.Item>>(emptyMap()) }
    var updateNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(signedIn) {
        if (!signedIn) {
            updateNote = if (list.any { it.workshopId >= ModManager.IMPORTED_ID_LIMIT }) "Sign in with Steam to check for mod updates." else null
            return@LaunchedEffect
        }
        updateNote = "Checking for mod updates…"
        updateNote = runCatching { app.workshop.outdated() }.fold(
            { found ->
                updates = found.associateBy { it.id }
                when (found.size) { 0 -> "Mods are up to date."; 1 -> "1 mod update available."; else -> "${found.size} mod updates available." }
            },
            { "Couldn't check for mod updates: ${it.message}" },
        )
    }
    // An update that finished: drop its button and reread the mod (its version may have changed).
    LaunchedEffect(installs) {
        val finished = updates.keys.filter { installs[it] == WorkshopClient.Install.Done }
        if (finished.isEmpty()) return@LaunchedEffect
        updates = updates - finished.toSet()
        val fresh = mods.installed().associateBy { it.workshopId }
        for (i in list.indices) fresh[list[i].workshopId]?.let { list[i] = it.copy(enabled = list[i].enabled) }
        updateNote = when (updates.size) { 0 -> "Mods are up to date."; 1 -> "1 mod update available."; else -> "${updates.size} mod updates available." }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = "Importing…"
            status = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    mods.importZip(context, uri, name)
                }.fold({ "Imported ${it.name}." }, { it.message ?: "Import failed" })
            }
            list.clear(); list.addAll(mods.installed())
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp), modifier = Modifier.height(36.dp),
        ) { Text("Import mod (.zip)…") }
        Spacer(Modifier.width(12.dp))
        Text(status ?: updateNote ?: "For mods from outside the Workshop, e.g. Thunderstore",
            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    LazyColumn(Modifier.fillMaxSize().padding(8.dp)) {
        itemsIndexed(list) { i, mod ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(mod.enabled, { on -> list[i] = mod.copy(enabled = on); mods.save(list) })
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(mod.name)
                    Text("${mod.namespace} · ${mod.version}" + if (mod.workshopId < ModManager.IMPORTED_ID_LIMIT) " · imported" else "", style = MaterialTheme.typography.labelSmall)
                    (installs[mod.workshopId] as? WorkshopClient.Install.Failed)?.takeIf { mod.workshopId in updates }?.let {
                        Text("Update failed: ${it.reason}", color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                updates[mod.workshopId]?.let { item ->
                    when (val state = installs[mod.workshopId]) {
                        is WorkshopClient.Install.Running ->
                            if (state.fraction > 0f) CircularProgressIndicator(progress = { state.fraction }, Modifier.size(28.dp))
                            else CircularProgressIndicator(Modifier.size(28.dp))
                        else -> Button(onClick = { app.workshop.install(item) }, enabled = signedIn) {
                            Text(if (state is WorkshopClient.Install.Failed) "Retry" else "Update")
                        }
                    }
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
