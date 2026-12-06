package com.twicebaked.launcher.steam

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.twicebaked.launcher.TwiceBakedApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Keeps the game download alive when the user leaves the app. */
class DownloadService : Service() {

    sealed interface Status {
        data object Idle : Status
        data class Running(val progress: GameDownloader.Progress) : Status
        data object Done : Status
        data class Failed(val reason: String) : Status
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading Brotato game files")
            .setOngoing(true)
        startForeground(1, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        scope.launch {
            val app = application as TwiceBakedApp
            try {
                val branch = intent?.getStringExtra(EXTRA_BRANCH) ?: Branches.PUBLIC
                val buildId = intent?.getLongExtra(EXTRA_BUILD, 0L) ?: 0L
                app.downloader.download(branch, buildId) { p ->
                    _status.value = Status.Running(p)
                    val pct = if (p.bytesTotal > 0) (p.bytesDone * 100 / p.bytesTotal).toInt() else 0
                    nm.notify(1, builder.setProgress(100, pct, false).setContentText("$pct%").build())
                }
                _status.value = Status.Done
            } catch (e: Exception) {
                Log.e("TwiceBaked.Download", "Game download failed", e)
                _status.value = Status.Failed(e.message ?: "Download failed")
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "downloads"
        private const val EXTRA_BRANCH = "branch"
        private const val EXTRA_BUILD = "build"
        private val _status = MutableStateFlow<Status>(Status.Idle)
        val status: StateFlow<Status> = _status
        fun start(context: Context, branch: Branch) = context.startForegroundService(
            Intent(context, DownloadService::class.java)
                .putExtra(EXTRA_BRANCH, branch.name).putExtra(EXTRA_BUILD, branch.buildId)
        )
    }
}
