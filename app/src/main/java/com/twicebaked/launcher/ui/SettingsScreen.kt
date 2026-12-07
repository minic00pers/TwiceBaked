package com.twicebaked.launcher.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.twicebaked.launcher.SaveTransfer
import com.twicebaked.launcher.TwiceBakedApp
import com.twicebaked.launcher.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(app: TwiceBakedApp) {
    val settings = remember { Settings(app) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Toggle("Use the second screen (bottom panel on dual-screen devices)", settings.useSecondScreen) {
            settings.useSecondScreen = it
        }
        Toggle("Compatibility renderer (GLES2)", settings.forceGles2) { settings.forceGles2 = it }
        Spacer(Modifier.height(8.dp))
        TouchSection(settings)
        Spacer(Modifier.height(8.dp))
        SavesSection(app)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { app.steam.signOut() }) { Text("Sign out of Steam") }
    }
}

@Composable
private fun TouchSection(settings: Settings) {
    var mode by remember { mutableStateOf(settings.touchControls) }
    Text("Touch controls", style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("On-screen sticks during waves", Modifier.weight(1f))
        SingleChoiceSegmentedButtonRow {
            val options = Settings.TouchControls.entries
            options.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = mode == option,
                    onClick = { mode = option; settings.touchControls = option },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                ) { Text(option.label) }
            }
        }
    }
    Text(
        "Auto shows them only when no controller is connected. Left half moves, right half " +
            "aims. To aim with the right stick, turn on \"Manual Aim on mouse press\" in " +
            "Brotato's Options > Gameplay; without it, weapons aim themselves.",
        style = MaterialTheme.typography.bodySmall,
    )
    Toggle("Swap sticks (aim on the left)", settings.swapSticks) { settings.swapSticks = it }
}

/** Export saves to a zip anywhere the file picker reaches, or replace them from one. */
@Composable
private fun SavesSection(app: TwiceBakedApp) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching { SaveTransfer.export(app, uri) }
                    .fold({ "Saves exported." }, { "Export failed: ${it.message}" })
            }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingImport = uri
    }

    Text("Saves", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            if (SaveTransfer.hasSaves(app)) exporter.launch(SaveTransfer.defaultFileName())
            else status = "No saves yet: play once first."
        }) { Text("Export saves…") }
        OutlinedButton(onClick = { importer.launch(arrayOf("application/zip", "application/octet-stream")) }) {
            Text("Import saves…")
        }
    }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    pendingImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Replace saves on this device?") },
            text = {
                Text("Your progress, settings and challenge completions on this device are replaced " +
                    "by the ones in the zip. A backup of the current saves goes to " +
                    "Android/data/com.twicebaked.launcher/files/save-backups first.")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    scope.launch {
                        status = withContext(Dispatchers.IO) {
                            runCatching { SaveTransfer.import(app, uri) }.fold(
                                { backup -> "Saves imported." + (backup?.let { " Old saves backed up as ${it.name}." } ?: "") },
                                { "Import failed: ${it.message}" },
                            )
                        }
                    }
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Toggle(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, { on = it; onChange(it) })
    }
}
