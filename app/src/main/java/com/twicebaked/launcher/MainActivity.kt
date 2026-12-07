package com.twicebaked.launcher

import android.os.Bundle
import android.view.KeyEvent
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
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
    /** Set by the home screen while the game can be launched; the controller's Start runs it. */
    var onStartButton: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TwiceBakedApp
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { LauncherNav(app) }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val action = onStartButton
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_START && action != null) {
            // Launch on release, so the press doesn't carry over into the game.
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) action()
            return true
        }
        return super.dispatchKeyEvent(event)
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

    // Controller: Start launches the game (like Play), and Play starts out focused so A
    // presses it. Only once the game is installed and nothing is downloading.
    val launchGame = {
        app.mods.prepareForLaunch()
        GameActivity.start(context, ownedDlc = app.steam.cachedOwnedDlc)
    }
    val playFocus = remember { FocusRequester() }
    val canPlay = installed && !downloading
    val activity = context as? MainActivity
    DisposableEffect(canPlay) {
        activity?.onStartButton = if (canPlay) launchGame else null
        onDispose { activity?.onStartButton = null }
    }
    // Android ignores focus requests in touch mode; the first controller press leaves touch
    // mode and would focus the first item (the branch picker). Put focus on Play then.
    val inputMode = LocalInputModeManager.current.inputMode
    LaunchedEffect(canPlay, inputMode) {
        if (canPlay && inputMode == InputMode.Keyboard) runCatching { playFocus.requestFocus() }
    }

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
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        // Every row below is always present and only changes its text as Steam answers, so
        // nothing (the Play button above all) moves while the launcher signs back in.
        Text("TwiceBaked", style = MaterialTheme.typography.displayMedium)
        val signingIn = steam is SteamSession.State.Connecting || steam is SteamSession.State.LoggingOn ||
            (steam is SteamSession.State.Disconnected && app.steam.hasSavedLogin)
        when (val s = steam) {
            is SteamSession.State.LoggedIn ->
                Text("Signed in as ${s.accountName}" + if (!s.ownsBrotato) " — this account doesn't own Brotato" else "")
            is SteamSession.State.Failed -> Text(s.reason, color = MaterialTheme.colorScheme.error)
            else -> Text(
                if (signingIn) "Signing in as ${app.steam.savedAccountName ?: "…"}…" else "Not signed in to Steam",
            )
        }
        val dlcNames = mapOf(2868390 to "Abyssal Terrors", 4498220 to "Primal Dread")
        Text(
            when (val s = steam) {
                is SteamSession.State.LoggedIn ->
                    "DLC: " + (s.ownedDlc.mapNotNull { dlcNames[it] }.sorted().joinToString().ifEmpty { "none owned" })
                else -> if (signingIn) "DLC: checking…" else "Sign in for DLC and Workshop mods"
            },
            style = MaterialTheme.typography.bodyMedium,
        )

        if (installed) InstalledLabel(installedBuild)
        BranchPicker(
            branches = branches,
            selected = selectedName,
            enabled = loggedIn != null && !downloading && branches.isNotEmpty(),
            placeholder = if (signingIn || (loggedIn != null && branchError == null)) "Loading branches…"
            else installedBuild?.branch ?: "Sign in to choose a branch",
        ) { selectedName = it }
        branchError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        // Always shown; greyed out once signed in. Signing in matters even with the game
        // copied over by hand: DLC ownership and Workshop mods come from the Steam account.
        val canSignIn = !signingIn && steam !is SteamSession.State.LoggedIn
        val signInLabel: @Composable RowScope.() -> Unit = {
            // Sized for its longest label, so the button (and the centred group around it)
            // keeps its width as the text changes.
            Box(contentAlignment = Alignment.Center) {
                Text("Signed in to Steam", Modifier.alpha(0f))
                Text(
                    when {
                        steam is SteamSession.State.LoggedIn -> "Signed in to Steam"
                        signingIn -> "Signing in…"
                        else -> "Sign in with Steam"
                    }
                )
            }
        }

        if (downloading) {
            DownloadProgress((download as DownloadService.Status.Running).progress)
        } else {
            // The main action and the Steam button are centred as a group; an update button,
            // when there is one, sits off to the right without moving them.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                if (installed) {
                    Button(onClick = launchGame, modifier = Modifier.focusRequester(playFocus)) { Text("Play") }
                } else {
                    Button(
                        enabled = loggedIn != null && selected != null && !selected.passwordRequired,
                        onClick = { selected?.let { DownloadService.start(context, it) } },
                    ) { Text(if (selectedName == Branches.PUBLIC) "Download from Steam" else "Download $selectedName") }
                }
                Spacer(Modifier.width(12.dp))
                // Filled when signing in is the next step (nothing installed yet).
                if (canSignIn && !installed) Button(onClick = onSignIn, content = signInLabel)
                else OutlinedButton(onClick = onSignIn, enabled = canSignIn, content = signInLabel)
                Box(Modifier.weight(1f).padding(start = 12.dp), contentAlignment = Alignment.CenterStart) {
                    // Offer the selected branch when it isn't exactly what's on disk. Only changed
                    // files are fetched; an unrecorded install that already matches downloads nothing.
                    if (installed && loggedIn != null && selected != null && !selected.passwordRequired) {
                        val label = when {
                            installedBuild == null -> "Update from Steam (${selected.name})"
                            installedBuild.branch != selected.name -> "Switch to ${selected.name}"
                            installedBuild.buildId != selected.buildId -> "Update to build ${selected.buildId}"
                            else -> null
                        }
                        if (label != null) OutlinedButton(onClick = { DownloadService.start(context, selected) }) { Text(label) }
                    }
                }
            }
        }
        if (!installed && !downloading) {
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Pick Brotato.pck on this device") }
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
private fun BranchPicker(
    branches: List<Branch>,
    selected: String,
    enabled: Boolean,
    placeholder: String,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val current = branches.firstOrNull { it.name == selected }
    ExposedDropdownMenuBox(open && enabled, { if (enabled) open = it }) {
        OutlinedTextField(
            if (branches.isEmpty()) placeholder else current?.let(::branchLabel) ?: selected,
            {}, readOnly = true, singleLine = true, enabled = enabled,
            label = { Text("Steam branch") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).widthIn(min = 360.dp),
        )
        ExposedDropdownMenu(open && enabled, { open = false }) {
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
