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
    private var job: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading Brotato game files")
            .setOngoing(true)
        startForeground(1, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        // One download at a time: two DepotDownloaders in the same folder corrupt each
        // other's state (one sees the other's saved manifest, declares the game up to date,
        // and stops the service under the rest).
        if (job?.isActive == true) return START_NOT_STICKY
        job = scope.launch {
            val app = application as TwiceBakedApp
            try {
                val branch = intent?.getStringExtra(EXTRA_BRANCH) ?: Branches.PUBLIC
                val buildId = intent?.getLongExtra(EXTRA_BUILD, 0L) ?: 0L
                var lastNotified = -1
                app.downloader.download(branch, buildId) { p ->
                    _status.value = Status.Running(p)
                    val pct = p.fraction?.let { (it * 100).toInt() } ?: -1
                    if (pct != lastNotified) { // a notification per chunk would flood the system
                        lastNotified = pct
                        nm.notify(1, builder.setProgress(100, maxOf(pct, 0), pct < 0)
                            .setContentText(if (pct < 0) p.stage else "${p.stage}: $pct%").build())
                    }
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
        fun start(context: Context, branch: Branch) {
            if (_status.value is Status.Running) return
            // Show progress right away: the first real update can take several seconds.
            _status.value = Status.Running(GameDownloader.Progress("Starting", null))
            context.startForegroundService(
                Intent(context, DownloadService::class.java)
                    .putExtra(EXTRA_BRANCH, branch.name).putExtra(EXTRA_BUILD, branch.buildId)
            )
        }
    }
}
