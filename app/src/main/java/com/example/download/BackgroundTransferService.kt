package com.example.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.i18n.AppLocale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Long-lived dataSync foreground service shared by book downloads, comic chapter queues, and
 * in-app APK updates so active transfers keep CPU/Wi-Fi awake and survive backgrounding or
 * screen-off without hitting Android 12+ ForegroundServiceStartNotAllowedException between
 * sequential WorkManager jobs.
 */
class BackgroundTransferService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        activeInstance = this
        isForegroundActive = true
        if (sessions.isEmpty()) {
            stopForegroundCompat()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        acquireLocks()
        publishNotification(force = true)
        return START_NOT_STICKY
    }

    private fun acquireLocks() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            val lock = wakeLock ?: pm?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "$packageName:background_transfer",
            )?.apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            lock?.acquire(WAKELOCK_TIMEOUT_MS)
        }
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val lock = wifiLock ?: wm?.createWifiLock(mode, "$packageName:background_transfer_wifi")?.apply {
                setReferenceCounted(false)
                wifiLock = this
            }
            if (lock?.isHeld != true) {
                lock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    internal fun publishNotification(force: Boolean = false) {
        if (sessions.isEmpty()) {
            stopForegroundCompat()
            stopSelf()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val prev = lastNotifyMs.get()
        if (!force && now - prev < NOTIFY_THROTTLE_MS) return
        if (!lastNotifyMs.compareAndSet(prev, now) && !force) return
        // Renew WakeLock lease while long transfers continue making progress.
        runCatching { wakeLock?.acquire(WAKELOCK_TIMEOUT_MS) }
        runCatching {
            ensureChannel()
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    AppLocale.t("后台下载与更新"),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    private fun buildNotification(): Notification {
        val snapshot = sessions.values.toList()
        val primary = snapshot.firstOrNull()
        val title = when {
            snapshot.size > 1 -> AppLocale.t("正在进行后台任务") + " (${snapshot.size})"
            primary != null -> primary.title
            else -> AppLocale.t("正在进行后台任务")
        }
        val text = when {
            snapshot.size > 1 -> snapshot.take(2).joinToString(" · ") { it.text }.take(120)
            primary != null -> primary.text
            else -> AppLocale.t("后台下载与更新")
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .apply { if (open != null) setContentIntent(open) }
        if (snapshot.size == 1 && primary != null && !primary.indeterminate && primary.max > 0) {
            builder.setProgress(primary.max, primary.progress.coerceIn(0, primary.max), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    override fun onDestroy() {
        isForegroundActive = false
        if (activeInstance === this) {
            activeInstance = null
        }
        releaseLocks()
        super.onDestroy()
    }

    internal data class TransferSession(
        val title: String,
        val text: String,
        val progress: Int = -1,
        val max: Int = 0,
        val indeterminate: Boolean = true,
    )

    companion object {
        private const val CHANNEL = "background_transfers"
        private const val NOTIFICATION_ID = 304
        private const val NOTIFY_THROTTLE_MS = 350L
        private const val WAKELOCK_TIMEOUT_MS = 60L * 60L * 1000L

        private val sessions = ConcurrentHashMap<String, TransferSession>()
        private val lastNotifyMs = AtomicLong(0L)

        @Volatile
        private var activeInstance: BackgroundTransferService? = null

        @Volatile
        internal var isForegroundActive: Boolean = false
            private set

        internal fun activeCount(): Int = sessions.size

        internal fun acquire(
            context: Context,
            key: String,
            title: String,
            text: String,
            progress: Int = -1,
            max: Int = 0,
            indeterminate: Boolean = true,
            forceNotify: Boolean = false,
        ) {
            val isNew = !sessions.containsKey(key)
            sessions[key] = TransferSession(title, text, progress, max, indeterminate)
            val service = activeInstance
            if (service != null && isForegroundActive) {
                service.publishNotification(force = isNew || forceNotify)
                return
            }
            val appContext = context.applicationContext
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    Intent(appContext, BackgroundTransferService::class.java),
                )
            }
        }

        internal fun release(context: Context, key: String) {
            if (sessions.remove(key) == null) return
            val service = activeInstance
            if (service != null) {
                if (sessions.isEmpty()) {
                    service.stopForegroundCompat()
                    service.stopSelf()
                } else {
                    service.publishNotification(force = true)
                }
            } else if (sessions.isEmpty()) {
                runCatching {
                    context.applicationContext.stopService(
                        Intent(context.applicationContext, BackgroundTransferService::class.java),
                    )
                }
            }
        }
    }
}
