package com.twicebaked.launcher.steam

import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.ExecutorService
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The OkHttp client for our SteamClient.
 *
 * JavaSteam's CDN Client.close() (also called by DepotDownloader.close()) shuts down the
 * executor of the SteamConfiguration's shared OkHttpClient, after which every later CDN
 * request fails with "executor rejected". Giving OkHttp an executor that ignores shutdown
 * keeps the connection usable for the life of the app.
 */
object SharedHttp {
    private val pool = ThreadPoolExecutor(0, Int.MAX_VALUE, 60, TimeUnit.SECONDS, SynchronousQueue()) { r ->
        Thread(r, "twicebaked-okhttp").apply { isDaemon = true }
    }

    private val unclosable: ExecutorService = object : AbstractExecutorService() {
        override fun execute(command: Runnable) = pool.execute(command)
        override fun shutdown() {}                       // ignored on purpose
        override fun shutdownNow(): MutableList<Runnable> = mutableListOf()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = false
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher(unclosable))
        .build()
}
