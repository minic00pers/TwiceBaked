package com.twicebaked.launcher.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.twicebaked.launcher.steam.SteamSession

@Composable
fun QrLoginScreen(steam: SteamSession, onDone: () -> Unit) {
    val state by steam.state.collectAsState()
    LaunchedEffect(Unit) { if (state !is SteamSession.State.LoggedIn) steam.startQrLogin() }
    LaunchedEffect(state) { if (state is SteamSession.State.LoggedIn) onDone() }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        when (val s = state) {
            is SteamSession.State.AwaitingQr -> {
                val qr = remember(s.challengeUrl) { qrBitmap(s.challengeUrl, 512) }
                Image(qr.asImageBitmap(), "Steam sign-in QR code", Modifier.size(280.dp))
                Text("Open the Steam app on your phone → Steam Guard → scan this code.")
                Text(
                    "Your password is never entered here. TwiceBaked keeps only Steam's sign-in token.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            is SteamSession.State.Failed -> {
                Text(s.reason, color = MaterialTheme.colorScheme.error)
                Button(onClick = { steam.startQrLogin() }) { Text("Try again") }
            }
            else -> CircularProgressIndicator()
        }
    }
}

private fun qrBitmap(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF000000.toInt() else -1 }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}
