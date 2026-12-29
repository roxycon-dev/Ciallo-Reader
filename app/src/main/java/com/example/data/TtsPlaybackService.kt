package com.example.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import com.example.R
import com.example.data.listening.SleepMode
import com.example.data.listening.SleepTimerState
import com.example.data.listening.listeningMedia
import com.example.i18n.AppLocale
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class TtsPlaybackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var owner: TtsManager? = null
    private var session = -1L
    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastSegment = -1L
    private var updates: Job? = null
    private var mediaUpdates: Job? = null
    private var artJob: Job? = null
    private var artKey: String? = null
    private var art: Bitmap? = null
    private var inForeground = false
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private val open by lazy {
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra("session", -1L) ?: -1L
        val action = intent?.action
        if (action == "stop") {
            (manager ?: owner)?.stop()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        val commandOwner = (manager ?: owner)?.takeIf { it.hasServiceSession(id) }
        val liveOwner = owner?.takeIf { it.ownsService(session) }
        val active = commandOwner ?: liveOwner
        val activeId = if (commandOwner != null) id else session
        val mustPromote = action == null || intent?.getBooleanExtra("fg", false) == true
        ensureChannel()
        if (active != null) startMediaSession()
        if (mustPromote && !promote(activeId, active?.state?.value, active?.redactMedia() ?: true)) {
            active?.foregroundPromotionFailed(activeId)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (active == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        val changedOwner = owner !== active || session != activeId
        if (changedOwner) {
            owner = active
            session = activeId
            lastSegment = -1L
        }
        if (mustPromote) active.serviceStarted(activeId)
        when (action) {
            "toggle" -> commandOwner?.state?.value?.chapter?.bookKey?.let { commandOwner.toggleFromMiniPlayer(it) }
            "previous" -> commandOwner?.moveSentence(-1)
            "next" -> commandOwner?.moveSentence(1)
            "extend" -> commandOwner?.extendTimer()
        }
        if (changedOwner) observe(active, activeId)
        if (!active.ownsService(activeId)) detach()
        return START_NOT_STICKY
    }

    private data class NotificationState(
        val chapter: ListeningChapter?,
        val playing: Boolean,
        val preparing: Boolean,
        val sleep: SleepTimerState,
        val segment: Long,
        val redacted: Boolean,
        val retainForeground: Boolean,
        val usingNetwork: Boolean,
    )

    private fun observe(manager: TtsManager, id: Long) {
        updates?.cancel()
        mediaUpdates?.cancel()
        updates = scope.launch {
            combine(manager.state, manager.mediaRevision) { state, _ ->
                NotificationState(state.chapter, state.playing, state.preparing,
                    state.sleep.copy(fading = false), state.segmentStarted, manager.redactMedia(),
                    manager.retainsForeground, manager.usingNetworkAudio)
            }.distinctUntilChanged().collect { model ->
                if (!manager.hasServiceSession(id)) {
                    releaseLocks()
                    mediaSession?.isActive = false
                    return@collect
                }
                val running = model.playing || model.preparing
                if (running && (model.segment != lastSegment || wakeLock?.isHeld != true)) {
                    refreshWakeLock()
                    lastSegment = model.segment
                }
                if (running) updateWifiLock(model.usingNetwork)
                else {
                    releaseLocks()
                    if (!model.retainForeground) detach()
                }
                if ((running || model.retainForeground) && !inForeground) {
                    if (promote(id, manager.state.value, model.redacted)) manager.serviceStarted(id)
                    else {
                        manager.foregroundPromotionFailed(id)
                        return@collect
                    }
                }
                updateArtwork(listeningMedia(model.chapter, model.redacted).cover)
                publishNotification()
                publishMedia()
            }
        }
        mediaUpdates = scope.launch {
            combine(manager.state, manager.mediaRevision) { state, revision ->
                listOf(state.paragraph, state.chunkStart, state.playing, state.preparing,
                    state.buffering != null, state.chapterDurationMs, revision)
            }.distinctUntilChanged().collect { if (manager.hasServiceSession(id)) publishMedia() }
        }
    }

    private fun startMediaSession() {
        if (mediaSession != null) return
        mediaSession = MediaSession(this, "CialloListening").apply {
            setSessionActivity(open)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { owner?.resume() }
                override fun onPause() { owner?.pause() }
                override fun onStop() { owner?.stop() }
                override fun onSkipToNext() { owner?.moveSentence(1) }
                override fun onSkipToPrevious() { owner?.moveSentence(-1) }
                override fun onFastForward() { owner?.skipSeconds(15) }
                override fun onRewind() { owner?.skipSeconds(-15) }
                override fun onSeekTo(pos: Long) { owner?.seekChapterTime(pos) }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                    if (action == "extend") owner?.extendTimer()
                }
            }, Handler(Looper.getMainLooper()))
        }
    }

    private fun publishMedia() {
        val manager = owner ?: return
        val state = manager.state.value
        val redact = manager.redactMedia()
        val details = listeningMedia(state.chapter, redact)
        mediaSession?.isActive = state.chapter != null
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, if (redact || state.chapter == null) AppLocale.t("听书") else details.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, details.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, details.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.chapterDurationMs)
        if (!redact && details.cover == artKey) art?.let { metadata.putBitmap(MediaMetadata.METADATA_KEY_ART, it) }
        mediaSession?.setMetadata(metadata.build())
        val buffering = state.preparing || state.buffering != null
        val status = when {
            buffering -> PlaybackState.STATE_BUFFERING
            state.playing -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val playback = PlaybackState.Builder().setActions(
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_SEEK_TO
        ).setState(status, state.chapterPositionMs, if (state.playing && !buffering) 1f else 0f,
            SystemClock.elapsedRealtime())
        if (state.sleep.mode == SleepMode.Minutes && state.sleep.runningSince != null) {
            playback.addCustomAction("extend", AppLocale.t("+5 分钟"), R.drawable.ic_listen_timer_plus)
        }
        mediaSession?.setPlaybackState(playback.build())
    }

    private fun updateArtwork(cover: String?) {
        if (cover == artKey) return
        artKey = cover
        art = null
        artJob?.cancel()
        if (cover.isNullOrBlank()) return
        artJob = scope.launch {
            val bitmap = withTimeoutOrNull(8_000) {
                withContext(Dispatchers.IO) {
                    val file = File(cover)
                    val request = ImageRequest.Builder(this@TtsPlaybackService).data(if (file.isFile) file else cover)
                        .size(512).scale(Scale.FIT).allowHardware(false).build()
                    val drawable = (imageLoader.execute(request) as? SuccessResult)?.drawable ?: return@withContext null
                    val scale = minOf(1f, 512f / maxOf(drawable.intrinsicWidth, drawable.intrinsicHeight, 1))
                    runCatching {
                        drawable.toBitmap((drawable.intrinsicWidth * scale).toInt().coerceAtLeast(1),
                            (drawable.intrinsicHeight * scale).toInt().coerceAtLeast(1))
                    }.getOrNull()
                }
            }
            if (cover == artKey && owner?.redactMedia() != true) {
                art = bitmap
                if (bitmap == null) artKey = null
                publishMedia()
                publishNotification()
            }
        }
    }

    private fun refreshWakeLock() {
        runCatching {
            val lock = wakeLock ?: getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:reading")?.apply {
                    setReferenceCounted(false)
                    wakeLock = this
                }
            lock?.acquire(10 * 60_000L)
        }
    }

    @Suppress("DEPRECATION")
    private fun updateWifiLock(needed: Boolean) {
        runCatching {
            if (!needed) {
                wifiLock?.takeIf { it.isHeld }?.release()
            } else if (wifiLock?.isHeld != true) {
                val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                val lock = wifiLock ?: applicationContext.getSystemService(WifiManager::class.java)
                    ?.createWifiLock(mode, "$packageName:reading-network")?.also {
                        it.setReferenceCounted(false)
                        wifiLock = it
                    }
                lock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        updateWifiLock(false)
    }

    private fun promote(id: Long, state: ListeningState?, redact: Boolean): Boolean = runCatching {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(id, state, redact),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        inForeground = true
    }.isSuccess

    private fun detach() {
        if (!inForeground) return
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        inForeground = false
        owner?.serviceDetached(session)
    }

    private fun publishNotification() {
        val manager = owner ?: return
        if (manager.state.value.chapter == null) return
        notifications.notify(NOTIFICATION_ID, notification(session, manager.state.value, manager.redactMedia()))
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, AppLocale.t("听书"), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(id: Long, state: ListeningState?, redact: Boolean): Notification {
        val details = listeningMedia(state?.chapter, redact)
        val running = state?.playing == true || state?.preparing == true
        val style = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2)
        mediaSession?.sessionToken?.let(style::setMediaSession)
        val builder = notificationBuilder()
            .setContentTitle(if (redact || state?.chapter == null) AppLocale.t("听书") else details.title)
            .setContentText(details.artist)
            .setStyle(style).setOnlyAlertOnce(true).setOngoing(running)
            .setVisibility(if (redact) Notification.VISIBILITY_SECRET else Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(notificationBuilder().setContentTitle(AppLocale.t("听书")).build())
            .setDeleteIntent(action(id, "stop"))
            .addAction(notificationAction(id, "previous", "上一句", R.drawable.ic_listen_prev_sentence))
            .addAction(notificationAction(id, "toggle", if (running) "暂停" else "播放",
                if (running) R.drawable.ic_listen_pause else R.drawable.ic_listen_play))
            .addAction(notificationAction(id, "next", "下一句", R.drawable.ic_listen_next_sentence))
            .addAction(notificationAction(id, "stop", "停止听书", R.drawable.ic_listen_close))
        if (!redact && details.cover == artKey) art?.let { builder.setLargeIcon(it) }
        val sleep = state?.sleep
        if (sleep?.mode == SleepMode.Minutes && sleep.runningSince != null) {
            builder.setUsesChronometer(true).setChronometerCountDown(true)
                .setWhen(System.currentTimeMillis() + sleep.remaining(SystemClock.elapsedRealtime()))
                .addAction(notificationAction(id, "extend", "+5 分钟", R.drawable.ic_listen_timer_plus))
        }
        return builder.build()
    }

    @Suppress("DEPRECATION")
    private fun notificationBuilder(): Notification.Builder =
        (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_stat_listening).setCategory(Notification.CATEGORY_TRANSPORT).setContentIntent(open)

    private fun notificationAction(id: Long, name: String, label: String, icon: Int): Notification.Action =
        Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), AppLocale.t(label), action(id, name)).build()

    private fun action(id: Long, action: String): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val target = if (action == "stop") TtsPlaybackActionReceiver::class.java else TtsPlaybackService::class.java
        val intent = Intent(this, target).setAction(action)
            .setData(Uri.parse("ciallo-tts://playback/$action")).putExtra("session", id)
        return when {
            action == "stop" -> PendingIntent.getBroadcast(this, 0, intent, flags)
            Build.VERSION.SDK_INT >= 26 -> PendingIntent.getForegroundService(this, 0, intent.putExtra("fg", true), flags)
            else -> PendingIntent.getService(this, 0, intent, flags)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        owner?.flushCheckpointSync()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        owner?.onAppBackgrounded()
        scope.cancel()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        notifications.cancel(NOTIFICATION_ID)
        releaseLocks()
        owner?.serviceEnded(session)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "reading_tts"
        internal const val NOTIFICATION_ID = 302
        private var managerRef = java.lang.ref.WeakReference<TtsManager>(null)
        internal var manager: TtsManager?
            get() = managerRef.get()
            set(value) { managerRef = java.lang.ref.WeakReference(value) }
    }
}

class TtsPlaybackActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "stop") return
        TtsPlaybackService.manager?.stop()
        context.getSystemService(NotificationManager::class.java)?.cancel(TtsPlaybackService.NOTIFICATION_ID)
    }
}
