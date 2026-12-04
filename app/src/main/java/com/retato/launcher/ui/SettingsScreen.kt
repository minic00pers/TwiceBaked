package com.retato.launcher.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retato.launcher.RetatoApp
import com.retato.launcher.Settings

@Composable
fun SettingsScreen(app: RetatoApp) {
    val settings = remember { Settings(app) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Toggle("Use the second screen (bottom panel on dual-screen devices)", settings.useSecondScreen) {
            settings.useSecondScreen = it
        }
        Toggle("Compatibility renderer (GLES2)", settings.forceGles2) { settings.forceGles2 = it }
        Toggle("Unlock Steam achievements", settings.syncAchievements) { settings.syncAchievements = it }
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = { app.steam.signOut() }) { Text("Sign out of Steam") }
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
