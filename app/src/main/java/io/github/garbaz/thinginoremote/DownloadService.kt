package io.github.garbaz.thinginoremote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.text.format.Formatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Keeps the app and Wi-Fi running while [Downloads] works, and shows its progress as a notification. */
class DownloadService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main)
    private val downloads get() = controller.downloads
    private lateinit var cpu: PowerManager.WakeLock
    private lateinit var wifi: WifiManager.WifiLock

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "thinginoremote:downloads")
        cpu.acquire(LONGEST_MS)
        @Suppress("DEPRECATION") // The one that replaces it only works with the screen on.
        wifi = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "thinginoremote:downloads")
        wifi.acquire()
        scope.launch {
            while (isActive) {
                delay(1000)
                getSystemService(NotificationManager::class.java).notify(ID, notification())
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) downloads.cancelAll()
        return START_NOT_STICKY
    }

    /** The system allows six hours a day in the background. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        downloads.cancelAll()
        controller.message = "Download: Android ended it after six hours"
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (cpu.isHeld) cpu.release()
        wifi.release()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val (done, total) = downloads.doneBytes to downloads.totalBytes
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 0, Intent(this, DownloadService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading recordings")
            .setContentText("${Formatter.formatShortFileSize(this, done)} of ${Formatter.formatShortFileSize(this, total)}")
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, false)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val CANCEL = "cancel"
        private const val ID = 1
        private const val LONGEST_MS = 6 * 60 * 60 * 1000L

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, DownloadService::class.java))
            } catch (e: IllegalStateException) {
                // Not allowed from the background; the download goes on as long as Android lets the app run.
                AppLog.warn("Download service", e)
            }
        }
    }
}
