package com.retato.launcher

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.retato.launcher.game.GameActivity
import com.retato.launcher.steam.DownloadService
import com.retato.launcher.steam.SteamSession
import com.retato.launcher.ui.ModBrowserScreen
import com.retato.launcher.ui.QrLoginScreen
import com.retato.launcher.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as RetatoApp
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { LauncherNav(app) }
        }
    }
}

@Composable
private fun LauncherNav(app: RetatoApp) {
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    Scaffold(bottomBar = {
        NavigationBar {
            listOf(
                Triple("home", "Play", Icons.Default.PlayArrow),
                Triple("mods", "Mods", Icons.Default.Extension),
                Triple("settings", "Settings", Icons.Default.Settings),
            ).forEach { (r, label, icon) ->
                NavigationBarItem(
                    selected = route == r,
                    onClick = { nav.navigate(r) { launchSingleTop = true; popUpTo("home") } },
                    icon = { Icon(icon, null) }, label = { Text(label) },
                )
            }
        }
    }) { pad ->
        NavHost(nav, "home", Modifier.padding(pad)) {
            composable("home") { HomeScreen(app, onSignIn = { nav.navigate("login") }) }
            composable("login") { QrLoginScreen(app.steam, onDone = { nav.popBackStack() }) }
            composable("mods") { ModBrowserScreen(app) }
            composable("settings") { SettingsScreen(app) }
        }
    }
}

@Composable
private fun HomeScreen(app: RetatoApp, onSignIn: () -> Unit) {
    val steam by app.steam.state.collectAsState()
    val download by DownloadService.status.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var importStatus by remember { mutableStateOf<String?>(null) }
    var imported by remember { mutableStateOf(false) }
    val installed = imported || app.downloader.isInstalled || download is DownloadService.Status.Done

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
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("ReTato", style = MaterialTheme.typography.displayMedium)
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

        when {
            installed -> Button(onClick = {
                app.mods.prepareForLaunch()
                GameActivity.start(context, ownedDlc = app.steam.cachedOwnedDlc)
            }) { Text("Play") }

            download is DownloadService.Status.Running -> {
                val p = (download as DownloadService.Status.Running).progress
                LinearProgressIndicator(
                    progress = { if (p.bytesTotal > 0) p.bytesDone / p.bytesTotal.toFloat() else 0f },
                    Modifier.fillMaxWidth(),
                )
                Text("Downloading ${p.file}…")
            }

            steam is SteamSession.State.LoggedIn && (steam as SteamSession.State.LoggedIn).ownsBrotato ->
                Button(onClick = { DownloadService.start(context) }) { Text("Download from Steam") }

            else -> Button(onClick = onSignIn) { Text("Sign in with Steam (QR code)") }
        }
        if (!installed) {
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
        Text(
            "ReTato doesn't include any game files. You need your own copy of Brotato on Steam.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
