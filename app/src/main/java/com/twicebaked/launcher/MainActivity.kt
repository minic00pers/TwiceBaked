package com.twicebaked.launcher

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.twicebaked.launcher.game.GameActivity
import com.twicebaked.launcher.steam.Branch
import com.twicebaked.launcher.steam.Branches
import com.twicebaked.launcher.steam.DownloadService
import com.twicebaked.launcher.steam.InstalledBuild
import com.twicebaked.launcher.steam.SteamSession
import com.twicebaked.launcher.ui.ModBrowserScreen
import com.twicebaked.launcher.ui.QrLoginScreen
import com.twicebaked.launcher.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TwiceBakedApp
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { LauncherNav(app) }
        }
    }
}

@Composable
private fun LauncherNav(app: TwiceBakedApp) {
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    Scaffold(bottomBar = {
        CompactNavBar(route) { r -> nav.navigate(r) { launchSingleTop = true; popUpTo("home") } }
    }) { pad ->
        NavHost(nav, "home", Modifier.padding(pad)) {
            composable("home") { HomeScreen(app, onSignIn = { nav.navigate("login") }) }
            composable("login") { QrLoginScreen(app.steam, onDone = { nav.popBackStack() }) }
            composable("mods") { ModBrowserScreen(app) }
            composable("settings") { SettingsScreen(app) }
        }
    }
}

/**
 * Bottom navigation with the icon beside its label: 48dp instead of NavigationBar's 80dp,
 * which matters on a ~470dp-tall landscape screen.
 */
@Composable
private fun CompactNavBar(route: String?, onSelect: (String) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(48.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                Triple("home", "Play", Icons.Default.PlayArrow),
                Triple("mods", "Mods", Icons.Default.Extension),
                Triple("settings", "Settings", Icons.Default.Settings),
            ).forEach { (r, label, icon) ->
                val selected = route == r
                val color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                Box(Modifier.weight(1f), Alignment.Center) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .selectable(selected, role = Role.Tab) { onSelect(r) }
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, tint = color)
                        Spacer(Modifier.width(8.dp))
                        Text(label, color = color, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(app: TwiceBakedApp, onSignIn: () -> Unit) {
    val steam by app.steam.state.collectAsState()
    val download by DownloadService.status.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var importStatus by remember { mutableStateOf<String?>(null) }
    var imported by remember { mutableStateOf(false) }
    val downloading = download is DownloadService.Status.Running
    val installed = !downloading && (imported || app.downloader.isInstalled || download is DownloadService.Status.Done)
    val installedBuild = remember(download, imported) { app.downloader.installedBuild }

    // Branches come from Steam, so they're only known once signed in.
    val loggedIn = (steam as? SteamSession.State.LoggedIn)?.takeIf { it.ownsBrotato }
    var branches by remember { mutableStateOf<List<Branch>>(emptyList()) }
    var branchError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(loggedIn != null) {
        if (loggedIn == null) return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { Branches.list(app.steam) } }
            .onSuccess { branches = it; branchError = null }
            .onFailure { branchError = "Couldn't load branches: ${it.message}" }
    }
    var selectedName by remember { mutableStateOf(installedBuild?.branch ?: Branches.PUBLIC) }
    val selected = branches.firstOrNull { it.name == selectedName }

    // "Pick Brotato.pck on this device": for copying the file over without Steam or adb.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importStatus = "Copying Brotato.pck…"
            importStatus = withContext(Dispatchers.IO) {
                runCatching { PckImport.import(context, uri, app.paths.pck); app.paths.gameComplete.createNewFile() }
                    .fold({ imported = true; null }, { it.message ?: "Import failed" })
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("TwiceBaked", style = MaterialTheme.typography.displayMedium)
        when (val s = steam) {
            is SteamSession.State.LoggedIn -> {
                Text("Signed in as ${s.accountName}" + if (!s.ownsBrotato) " — this account doesn't own Brotato" else "")
                val names = mapOf(2868390 to "Abyssal Terrors", 4498220 to "Primal Dread")
                Text(
                    "DLC: " + (s.ownedDlc.mapNotNull { names[it] }.sorted().joinToString().ifEmpty { "none owned" }),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            is SteamSession.State.Failed -> Text(s.reason, color = MaterialTheme.colorScheme.error)
            else -> {}
        }

        if (installed) InstalledLabel(installedBuild)
        if (loggedIn != null && !downloading && branches.isNotEmpty()) {
            BranchPicker(branches, selectedName) { selectedName = it }
        }
        branchError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        when {
            installed -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    app.mods.prepareForLaunch()
                    GameActivity.start(context, ownedDlc = app.steam.cachedOwnedDlc)
                }) { Text("Play") }
                // Offer the selected branch when it isn't exactly what's on disk. Only changed
                // files are fetched; an unrecorded install that already matches downloads nothing.
                if (loggedIn != null && selected != null && !selected.passwordRequired) {
                    val label = when {
                        installedBuild == null -> "Update from Steam (${selected.name})"
                        installedBuild.branch != selected.name -> "Switch to ${selected.name}"
                        installedBuild.buildId != selected.buildId -> "Update to build ${selected.buildId}"
                        else -> null
                    }
                    if (label != null) OutlinedButton(onClick = { DownloadService.start(context, selected) }) { Text(label) }
                }
            }

            download is DownloadService.Status.Running -> {
                DownloadProgress((download as DownloadService.Status.Running).progress)
            }

            steam is SteamSession.State.LoggedIn && (steam as SteamSession.State.LoggedIn).ownsBrotato ->
                Button(
                    enabled = selected != null && !selected.passwordRequired,
                    onClick = { selected?.let { DownloadService.start(context, it) } },
                ) { Text(if (selectedName == Branches.PUBLIC) "Download from Steam" else "Download $selectedName from Steam") }

            else -> Button(onClick = onSignIn) { Text("Sign in with Steam (QR code)") }
        }
        if (!installed && !downloading) {
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Pick Brotato.pck on this device") }
        }
        // Signing in matters even with the game already copied over: DLC ownership and
        // Workshop mods both come from the Steam account.
        if (installed && steam !is SteamSession.State.LoggedIn && steam !is SteamSession.State.LoggingOn) {
            OutlinedButton(onClick = onSignIn) { Text("Sign in with Steam for DLC and mods") }
        }
        (download as? DownloadService.Status.Failed)?.let {
            Text("Download failed: ${it.reason}", color = MaterialTheme.colorScheme.error)
        }
        importStatus?.let { Text(it) }
    }
}

@Composable
private fun DownloadProgress(p: com.twicebaked.launcher.steam.GameDownloader.Progress) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val fraction = p.fraction
        if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp))
        else LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth().height(8.dp))
        Spacer(Modifier.height(8.dp))
        val mb = p.downloadedBytes / (1024 * 1024)
        Text(
            when {
                fraction == null -> "${p.stage}…"
                else -> "Downloading ${p.stage}: ${(fraction * 100).toInt()}% · $mb MB"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun InstalledLabel(build: InstalledBuild?) {
    val text = if (build == null) "Game files installed (branch not recorded)"
    else {
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(build.installedAt))
        "Installed: ${build.branch} · build ${build.buildId} · $date"
    }
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BranchPicker(branches: List<Branch>, selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = branches.firstOrNull { it.name == selected }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            current?.let(::branchLabel) ?: selected, {}, readOnly = true, singleLine = true,
            label = { Text("Steam branch") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).widthIn(min = 360.dp),
        )
        ExposedDropdownMenu(open, { open = false }) {
            branches.forEach { b ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(branchLabel(b))
                            if (b.description.isNotBlank()) Text(b.description, style = MaterialTheme.typography.bodySmall)
                            if (b.passwordRequired) Text("Needs a beta password (not supported)", style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    enabled = !b.passwordRequired,
                    onClick = { onSelect(b.name); open = false },
                )
            }
        }
    }
}

private fun branchLabel(b: Branch): String {
    val date = if (b.timeUpdated > 0)
        " · " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(b.timeUpdated * 1000))
    else ""
    return "${b.name} · build ${b.buildId}$date"
}
